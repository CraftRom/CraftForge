package com.craftforge.app.util

import android.Manifest.permission.INTERNET
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.core.content.edit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class NetBlocksTest {

    private val app = RuntimeEnvironment.getApplication()
    private val packages = shadowOf(app.packageManager)
    private var isChainOn = false
    private val denied = mutableSetOf<String>()
    private var works = true

    private var archived = emptySet<String>()

    private val blocks = NetBlocks(app, { it in archived }) { command ->
        val out = command.replace(" 2>&1", "").split("; ").mapNotNull { part ->
            val words = part.split(' ')
            val name = words.last().trim('\'')
            when (words[2]) {
                "get-chain3-enabled" -> "chain:${if (isChainOn) "enabled" else "disabled"}"
                "get-package-networking-enabled" -> "$name:${if (name in denied) "deny" else "allow"}"
                "set-chain3-enabled" -> null.also { if (works) isChainOn = true }
                else -> if (!works) "SecurityException: no" else "ok".also { if (words[3] == "false") denied += name else denied -= name }
            }
        }
        RootManager.CmdResult(0, out.joinToString("\n"), "")
    }

    /** Застосунок попереднього тесту ще слухає доступ і повертав би заборони вже під час наступного. */
    @After
    fun tearDown() = app.getSharedPreferences("NetBlocks", android.content.Context.MODE_PRIVATE).edit(commit = true) { clear() }

    private fun install(name: String, id: Int = 10_100, isOnline: Boolean = true) {
        packages.installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply { packageName = name; uid = id; flags = ApplicationInfo.FLAG_INSTALLED; enabled = true }
            if (isOnline) {
                requestedPermissions = arrayOf(INTERNET)
                requestedPermissionsFlags = intArrayOf(PackageInfo.REQUESTED_PERMISSION_GRANTED)
            }
        })
        packages.setPackagesForUid(id, *(app.packageManager.getPackagesForUid(id).orEmpty().toSet() + name).toTypedArray())
    }

    @Test
    fun `block survives a restart and can be lifted`() {
        install("x.game")
        assertNull(blocks.set("x.game", true))
        assertEquals(setOf("x.game"), denied)
        // Після перезавантаження система все забула.
        denied.clear()
        isChainOn = false
        assertTrue(blocks.apply())
        assertTrue(isChainOn && "x.game" in denied)
        assertNull(blocks.set("x.game", false))
        assertTrue(denied.isEmpty() && blocks.blocked().isEmpty())
    }

    @Test
    fun `archived app keeps its block and a removed one does not`() {
        install("x.game")
        install("x.other", id = 10_101)
        blocks.set("x.game", true)
        blocks.set("x.other", true)
        packages.removePackage("x.game")
        packages.removePackage("x.other")
        archived = setOf("x.game")
        denied.clear()
        assertTrue(blocks.apply())
        assertEquals(setOf("x.game"), blocks.blocked())
        assertTrue("there is nothing to block yet", denied.isEmpty())
        install("x.game")
        assertTrue(blocks.apply())
        assertEquals(setOf("x.game"), denied)
    }

    @Test
    fun `blocks are restored once for each boot`() {
        fun boot(count: Int) = android.provider.Settings.Global.putInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, count)
        install("x.game")
        boot(5)
        assertNull(blocks.set("x.game", true))
        assertFalse(blocks.isApplied)
        works = false
        denied.clear()
        assertFalse(blocks.apply())
        assertFalse("a failed attempt is repeated", blocks.isApplied)
        works = true
        assertTrue(blocks.apply())
        assertTrue(blocks.isApplied)
        boot(6)
        assertFalse(blocks.isApplied)
    }

    @Test
    fun `refusal is not shown as a block`() {
        install("x.game")
        works = false
        assertEquals("SecurityException: no", blocks.set("x.game", true))
        assertTrue(blocks.blocked().isEmpty())
        works = true
        blocks.set("x.game", true)
        denied.clear()
        works = false
        assertFalse(blocks.apply())
        assertEquals("the wish stays for the next time", setOf("x.game"), blocks.blocked())
    }

    @Test
    fun `apps that share a number with a needed one stay online`() {
        install("com.miui.securitycenter", id = 10_200)
        install("x.shared", id = 10_200)
        install("x.offline", id = 10_300, isOnline = false)
        install("x.game")
        val names = blocks.list().map { it.packageName }
        assertTrue("x.game" in names)
        assertTrue(names.none { it in setOf("com.miui.securitycenter", "x.shared", "x.offline", app.packageName) })
        assertEquals("protected", blocks.set("x.shared", true))
        assertTrue(denied.isEmpty())
    }

    @Test
    fun `command closed by the manufacturer is not an old Android`() =
        assertEquals(BlockSupport.REFUSED, NetBlocks(app) { RootManager.CmdResult(255, "java.lang.SecurityException: Neither user 2000", "") }.support())

    @Test
    fun `uninstalled app is forgotten and old Android is recognised`() {
        install("x.game")
        blocks.set("x.game", true)
        packages.removePackage("x.game")
        assertTrue(blocks.apply())
        assertTrue(blocks.blocked().isEmpty())
        assertEquals(BlockSupport.READY, blocks.support())
        assertEquals(BlockSupport.UNSUPPORTED, NetBlocks(app) { RootManager.CmdResult(255, "Unknown command: get-chain3-enabled", "") }.support())
        assertEquals(BlockSupport.REFUSED, NetBlocks(app) { RootManager.CmdResult(-1, "", "no_shizuku") }.support())
    }
}
