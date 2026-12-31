package com.craftforge.app.update

import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdaterTest {

    private val apk = ByteArray(300_000) { it.toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private var status = 200
    private var requests = 0
    private val filesGate = java.util.concurrent.CountDownLatch(1)
    private var holdFiles = false
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/api") { exchange ->
            requests++
            if (status != 200) Thread.sleep(300)
            val body = json().toByteArray()
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        executor = java.util.concurrent.Executors.newCachedThreadPool()
        createContext("/files/") { exchange ->
            if (holdFiles) filesGate.await()
            exchange.sendResponseHeaders(200, apk.size.toLong())
            exchange.responseBody.use { it.write(apk) }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val updater = Updater(RuntimeEnvironment.getApplication(), "$base/api", "$base/files/")

    /** FileProvider пам'ятає теки застосунку, а в кожного тесту вони свої. */
    @Before
    fun forgetFolders() {
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    @After
    fun tearDown() = server.stop(0)

    private fun entry(tag: String, build: Int, prerelease: Boolean = false, url: String = "$base/files/a.apk", sha: String = digest) = """
        {"tag_name":"$tag","name":"CraftForge","prerelease":$prerelease,"draft":false,"published_at":"2026-12-24T10:00:00Z","body":"## [1]\\n\\n### New\\n\\n- First",
         "html_url":"https://github.com/x","assets":[{"name":"notes.txt"},{"name":"CraftForge-$tag-build$build.apk","size":${apk.size},"digest":"sha256:$sha","browser_download_url":"$url"}]}
    """

    private fun json() = "[" + listOf(
        entry("v0.2.2", 4), entry("v0.3.0", 7), entry("v0.4.0-rc.1", 8, prerelease = true),
        entry("v0.9.0", 9, url = "https://evil.example/a.apk"), """{"tag_name":"v9.9.9","assets":[]}"""
    ).joinToString(",") + "]"

    private fun await(done: (UpdateState) -> Boolean): UpdateState {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!done(updater.state.value) && System.nanoTime() < deadline) Thread.sleep(10)
        return updater.state.value
    }

    @Test
    fun `version code matches the release workflow`() {
        assertEquals(20204, Release.versionCode("CraftForge-v0.2.2-build4.apk"))
        assertEquals(1_020_317, Release.versionCode("CraftForge-v1.2.3-build117.apk"))
        assertEquals(40008, Release.versionCode("CraftForge-v0.4.0-rc.1-build8.apk"))
        assertNull(Release.versionCode("CraftForge-v0.2.2.apk"))
        // Один незвичний файл не повинен зламати читання всього списку випусків.
        assertNull(Release.versionCode("CraftForge-v0.2.2-build99999999999.apk"))
        assertNull(Release.versionCode("CraftForge-v99999999999.0.0-build1.apk"))
        assertTrue("10#\$MAJOR * 1000000 + 10#\$MINOR * 10000 + 10#\$PATCH * 100 + BUILD % 100" in java.io.File("../.github/workflows/release.yml").readText())
    }

    @Test
    fun `only newer stable releases of this project are offered`() {
        updater.check()
        val state = await { it.checkedAt > 0 }
        assertEquals(listOf("v0.4.0-rc.1", "v0.3.0", "v0.2.2"), state.releases.map { it.tag })
        assertEquals(listOf("v0.3.0"), state.newer(20204).map { it.tag })
        assertTrue(state.newer(30007).isEmpty())
    }

    @Test
    fun `automatic check runs once a day and stays quiet about errors`() {
        status = 500
        updater.checkIfDue(1_000_000_000_000)
        assertNull(await { requests == 1 && !it.isChecking }.problem)
        updater.check()
        assertEquals(UpdateProblem.SERVER, await { requests == 2 && !it.isChecking }.problem)
        status = 200
        updater.check()
        val checked = await { it.checkedAt > 0 && !it.isChecking }.checkedAt
        updater.checkIfDue(checked + 3_600_000)
        assertFalse(updater.state.value.isChecking)
        updater.isAutomatic = false
        updater.checkIfDue(checked + 90_000_000)
        assertFalse(updater.state.value.isChecking)
        assertEquals(3, requests)
    }

    @Test
    fun `releases lost with the cache are asked for again`() {
        updater.check()
        val checked = await { it.checkedAt > 0 && !it.isChecking }.checkedAt
        java.io.File(RuntimeEnvironment.getApplication().cacheDir, "updates").deleteRecursively()
        val restarted = Updater(RuntimeEnvironment.getApplication(), "$base/api", "$base/files/")
        restarted.checkIfDue(checked + 60_000)
        val deadline = System.nanoTime() + 10_000_000_000
        while (restarted.state.value.releases.isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(listOf("v0.3.0"), restarted.state.value.newer(20204).map { it.tag })
    }

    @Test
    fun `failed check does not hide a running download`() {
        updater.check()
        val release = await { it.releases.isNotEmpty() && !it.isChecking }.newer(installed = 20204).first()
        status = 500
        holdFiles = true
        updater.check()
        updater.downloadAndInstall(release)
        val state = await { !it.isChecking }
        assertEquals(UpdateProblem.SERVER, state.problem)
        assertEquals(UpdateStep.DOWNLOADING, state.step)
        updater.cancel()
        filesGate.countDown()
        assertEquals(UpdateStep.NONE, await { it.step == UpdateStep.NONE }.step)
    }

    @Test
    fun `download is checked and damaged files are not kept`() {
        val good = Release.parse("[${entry("v0.3.0", 7)}]", base).single()
        assertArrayEquals(apk, runBlocking { updater.download(good) }.readBytes())
        for (bad in listOf(good.copy(versionCode = 1, sha256 = "00"), good.copy(versionCode = 2, size = 10L), good.copy(versionCode = 3, size = 900_000L))) {
            assertTrue(runCatching { runBlocking { updater.download(bad) } }.isFailure)
        }
        val folder = java.io.File(RuntimeEnvironment.getApplication().cacheDir, "updates")
        assertTrue(folder.listFiles().orEmpty().none { it.extension == "part" || it.name == "CraftForge-1.apk" })
    }

    @Test
    fun `archive must be a newer version of this app with the same key`() {
        fun info(name: String, code: Long, key: String) = PackageInfo().apply {
            packageName = name
            longVersionCode = code
            signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature(key))) }
        }
        val release = Release.parse("[${entry("v0.3.0", 7)}]", base).single()
        val current = info("app", 20204, "aa")
        assertNull(Updater.checkArchive(info("app", 30007, "aa"), current, release))
        assertEquals(UpdateProblem.OTHER_KEY, Updater.checkArchive(info("app", 30007, "bb"), current, release))
        assertEquals(UpdateProblem.WRONG_APP, Updater.checkArchive(info("other", 30007, "aa"), current, release))
        assertEquals(UpdateProblem.WRONG_APP, Updater.checkArchive(info("app", 30008, "aa"), current, release))
        assertEquals(UpdateProblem.WRONG_APP, Updater.checkArchive(info("app", 30007, "aa"), info("app", 30007, "aa"), release))
    }

    @Test
    fun `release without a description has no notes`() {
        val json = JSONObject(entry("v0.3.0", 7)).put("body", JSONObject.NULL)
        assertEquals("", Release.parse("[$json]", base).single().notes)
    }

    @Test
    fun `one broken entry does not hide other releases`() =
        assertEquals(listOf("v0.3.0"), Release.parse("[null, ${entry("v0.3.0", 7)}, {\"assets\": [null]}]", base).map { it.tag })

    @Test
    fun `notes lose markdown marks`() = assertEquals(
        listOf(NoteLine.Heading("🚀 New"), NoteLine.Item("[Breaking] Add x"), NoteLine.Plain("Note: temporary")),
        parseNotes("## [0.3.0] - 2026\n\n### 🚀 New\n\n- **[Breaking]** Add `x`\n\n> **Note:** temporary\n")
    )

    @Test
    fun `cancelled download frees the screen at once and can be repeated`() {
        val release = Release.parse("[${entry("v0.3.0", 7)}]", base).single()
        holdFiles = true
        updater.downloadAndInstall(release)
        Thread.sleep(300)
        updater.cancel()
        // Сервер досі мовчить, а стан уже вільний.
        assertEquals(UpdateStep.NONE, updater.state.value.step)

        holdFiles = false
        updater.downloadAndInstall(release)
        assertEquals(UpdateStep.DOWNLOADING, updater.state.value.step)
        assertFalse(updater.isExpected(5))
        filesGate.countDown()
        // Це не APK, тож друга спроба доходить до перевірки файлу й чесно про це каже.
        val state = await { it.step == UpdateStep.NONE }
        assertEquals(UpdateProblem.DAMAGED, state.problem)
    }

    @Test
    fun `lost connection is reported and leaves no partial file`() {
        val release = Release.parse("[${entry("v0.3.0", 7)}]", base).single()
        server.stop(0)
        updater.downloadAndInstall(release)
        val state = await { it.step == UpdateStep.NONE }
        assertEquals(UpdateProblem.NETWORK, state.problem)
        val folder = java.io.File(RuntimeEnvironment.getApplication().cacheDir, "updates")
        assertTrue(folder.listFiles().orEmpty().none { it.extension == "part" })
    }

    private val app = RuntimeEnvironment.getApplication()
    private fun file() = java.io.File(app.cacheDir, "updates/test.apk").apply { parentFile!!.mkdirs(); writeBytes(apk) }
    private fun opened() = shadowOf(app).nextStartedActivity
    private var silent: (java.io.File) -> Boolean = { false }
    private fun started(isXiaomi: Boolean, isVisible: Boolean = true) = Updater(app, "$base/api", "$base/files/", needsInstaller = { isXiaomi }, installSilently = silent).also {
        it.setVisible(isVisible)
        runBlocking { it.startInstall(file()) }
    }
    private fun sessionId() = app.packageManager.packageInstaller.mySessions.single().sessionId

    @Test
    fun `hyperos gets the system installer window`() {
        val updater = started(isXiaomi = true)
        val window = opened()
        assertEquals(Intent.ACTION_VIEW, window.action)
        assertEquals("application/vnd.android.package-archive", window.type)
        assertTrue(window.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertArrayEquals(apk, app.contentResolver.openInputStream(window.data!!)!!.use { it.readBytes() })
        assertEquals(UpdateStep.INSTALLING, updater.state.value.step)
        // Вікно закрили без відповіді: його можна відкрити ще раз.
        updater.openInstaller()
        assertEquals(Intent.ACTION_VIEW, opened().action)
    }

    @Test
    fun `window waits until the app is on screen`() {
        val updater = started(isXiaomi = true, isVisible = false)
        assertNull(opened())
        updater.setVisible(true)
        assertEquals(Intent.ACTION_VIEW, opened().action)
        updater.setVisible(false)
        updater.setVisible(true)
        assertNull(opened())

        val cancelled = started(isXiaomi = true, isVisible = false)
        cancelled.cancel()
        cancelled.setVisible(true)
        assertNull(opened())
    }

    @Test
    fun `failed session falls back to the installer, a refusal does not`() {
        val confirm = Intent("confirm")
        val refused = started(isXiaomi = false)
        val first = sessionId()
        refused.onSessionResult(first, PackageInstaller.STATUS_PENDING_USER_ACTION, null, confirm)
        assertEquals("confirm", opened().action)
        refused.onSessionResult(first, PackageInstaller.STATUS_FAILURE_ABORTED, "User rejected", null)
        assertNull(opened())
        assertEquals(UpdateStep.NONE, refused.state.value.step)

        // Система відмовила, нічого не спитавши.
        val blocked = started(isXiaomi = false)
        val second = sessionId()
        blocked.onSessionResult(second, PackageInstaller.STATUS_FAILURE_ABORTED, "User rejected permissions", null)
        assertEquals(Intent.ACTION_VIEW, opened().action)
        assertEquals(UpdateStep.INSTALLING, blocked.state.value.step)
        blocked.onSessionResult(second, PackageInstaller.STATUS_FAILURE, null, null)
        assertNull(opened())
    }

    @Test
    fun `firmware that forbids sessions gets the installer window`() {
        // Перше звернення — по сеанс; далі той самий менеджер потрібен, щоб відкрити вікно.
        var isRefused = false
        val strict = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getPackageManager(): PackageManager =
                if (isRefused) super.getPackageManager() else throw SecurityException("Sessions are not allowed").also { isRefused = true }
        }
        val updater = Updater(strict, "$base/api", "$base/files/", needsInstaller = { false }, installSilently = silent)
        updater.setVisible(true)
        runBlocking { updater.startInstall(file()) }
        assertTrue(isRefused)
        assertEquals(Intent.ACTION_VIEW, opened().action)
        assertEquals(UpdateStep.INSTALLING, updater.state.value.step)
    }

    @Test
    fun `installed version leaves no file behind`() {
        val folder = java.io.File(app.cacheDir, "updates").apply { mkdirs() }
        val old = java.io.File(folder, "CraftForge-${com.craftforge.app.BuildConfig.VERSION_CODE}.apk").apply { writeBytes(apk) }
        val next = java.io.File(folder, "CraftForge-${com.craftforge.app.BuildConfig.VERSION_CODE + 1}.apk").apply { writeBytes(apk) }
        Updater(app, "$base/api", "$base/files/")
        repeat(100) { if (old.exists()) Thread.sleep(20) }
        assertFalse(old.exists())
        assertTrue(next.exists())
    }

    @Test
    fun `Shizuku installs without a window and its refusal changes nothing`() {
        silent = { true }
        assertEquals(UpdateStep.NONE, started(isXiaomi = true).state.value.step)
        assertNull(opened())
        silent = { error("no answer") }
        assertEquals(UpdateStep.INSTALLING, started(isXiaomi = true).state.value.step)
        assertNotNull(opened())
    }

    @Test
    fun `silent installer hands the whole file over and cleans up`() {
        val commands = mutableListOf<String>()
        var seen = 0L
        var out = "Success"
        val installer = SilentInstaller(app, { true }) { command ->
            commands += command
            seen = java.io.File(app.externalCacheDir, "update.apk").length()
            com.craftforge.app.util.RootManager.CmdResult(0, out, "")
        }
        assertTrue(installer.install(file()))
        assertEquals(apk.size.toLong(), seen)
        assertTrue(commands.single(), "-S ${apk.size}" in commands.single() && "-i ${app.packageName}" in commands.single())
        assertFalse(java.io.File(app.externalCacheDir, "update.apk").exists())
        out = "Failure [INSTALL_FAILED_USER_RESTRICTED]"
        assertFalse(installer.install(file()))
        assertFalse(SilentInstaller(app, { false }) { error("no access") }.install(file()))
    }
}
