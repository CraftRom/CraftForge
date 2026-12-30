package com.craftforge.app.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.craftforge.app.BuildConfig
import com.craftforge.app.R
import com.craftforge.app.data.HiddenSettingsResolver
import com.craftforge.app.service.LongTasks
import com.craftforge.app.util.CrashLog
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class UpdateProblem { NETWORK, LIMIT, SERVER, DAMAGED, OTHER_KEY, WRONG_APP, INSTALL }

enum class UpdateStep { NONE, DOWNLOADING, INSTALLING }

data class UpdateState(
    val releases: List<Release> = emptyList(),
    val checkedAt: Long = 0L,
    val isChecking: Boolean = false,
    val step: UpdateStep = UpdateStep.NONE,
    val progress: Float = 0f,
    val problem: UpdateProblem? = null,
    /** Пояснення системи, якщо воно є. */
    val details: String? = null
) {
    /** Нові випуски, від найновішого: журнал показуємо й за пропущені версії. */
    fun newer(installed: Int = BuildConfig.VERSION_CODE): List<Release> = releases.filter { !it.isPrerelease && it.versionCode > installed }
}

private class UpdateException(val problem: UpdateProblem, message: String? = null) : IOException(message)

/**
 * Оновлення з випусків на GitHub. Перед встановленням перевіряємо контрольну суму, назву пакета, номер
 * версії та ключ підпису; остаточно підпис перевіряє сам Android.
 */
class Updater internal constructor(
    context: Context,
    private val api: String = "https://api.github.com/repos/$REPOSITORY/releases?per_page=20",
    private val downloads: String = "https://github.com/$REPOSITORY/releases/download/",
    /** MIUI та HyperOS обмежують встановлення через сеанс, тож там одразу відкриваємо системне вікно. */
    private val needsInstaller: () -> Boolean = { HiddenSettingsResolver(context).isXiaomi },
    /** Через Shizuku чи root, якщо доступ уже надано. Відмова не страшна: далі йде звичайний шлях. */
    private val installSilently: (File) -> Boolean = SilentInstaller(context.applicationContext)::install
) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("Updates", Context.MODE_PRIVATE)
    private val folder = File(app.cacheDir, "updates")
    private val saved = File(folder, "releases.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashLog.handler("Updater"))
    private var work: Job? = null

    @Volatile
    private var connection: HttpURLConnection? = null

    /** Сеанс, чиєї відповіді чекаємо; null — невідомо (процес щойно почався), [NO_SESSION] — жодного. */
    @Volatile
    private var session: Int? = null

    /** Перевірений файл, який зараз встановлюємо. */
    @Volatile
    private var apk: File? = null
    @Volatile
    private var isConfirmShown = false
    private var isVisible = false
    private var waiting: Intent? = null

    private val _state = MutableStateFlow(UpdateState(checkedAt = prefs.getLong(KEY_CHECKED, 0L)))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    var isAutomatic: Boolean
        get() = prefs.getBoolean(KEY_AUTOMATIC, true)
        set(value) = prefs.edit { putBoolean(KEY_AUTOMATIC, value) }

    init {
        scope.launch {
            // Файл уже встановленої версії більше не потрібен.
            folder.listFiles { file -> file.apkCode()?.let { it <= BuildConfig.VERSION_CODE } == true }?.forEach(File::delete)
            val releases = runCatching { Release.parse(saved.readText(), downloads) }.getOrNull() ?: return@launch
            _state.update { if (it.releases.isEmpty()) it.copy(releases = releases) else it }
        }
    }

    /** Не частіше, ніж раз на добу, і лише коли застосунок відкрито. */
    fun checkIfDue(now: Long = System.currentTimeMillis()) {
        // Кеш могла очистити система: без списку випусків свіжий час перевірки означав би «оновлень немає».
        val isDue = now - prefs.getLong(KEY_CHECKED, 0L) !in 0 until CHECK_INTERVAL_MS || !saved.exists()
        if (isAutomatic && isDue) check(isQuiet = true)
    }

    /** @param isQuiet без повідомлення про помилку: користувач про перевірку не просив. */
    fun check(isQuiet: Boolean = false) {
        if (_state.value.isChecking || _state.value.step != UpdateStep.NONE) return
        _state.update { it.copy(isChecking = true, problem = null, details = null) }
        scope.launch {
            try {
                val json = fetch()
                val releases = Release.parse(json, downloads)
                val now = System.currentTimeMillis()
                runCatching { folder.mkdirs(); saved.writeText(json) }
                prefs.edit { putLong(KEY_CHECKED, now) }
                _state.update { it.copy(releases = releases, checkedAt = now) }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to check for updates", e)
                // Перевірка могла йти одночасно із завантаженням, тож його стану не чіпаємо.
                if (!isQuiet) _state.update { it.withProblem(e, UpdateProblem.SERVER) }
            } finally {
                _state.update { it.copy(isChecking = false) }
            }
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        setRequestProperty("User-Agent", "CraftForge")
    }

    private fun fetch(): String {
        val connection = open(api)
        try {
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> return connection.inputStream.bufferedReader().use { it.readText() }
                HttpURLConnection.HTTP_FORBIDDEN, 429 -> throw UpdateException(UpdateProblem.LIMIT)
                else -> throw UpdateException(UpdateProblem.SERVER, "HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun File.apkCode(): Int? = name.takeIf { extension == "apk" }?.removeSurrounding("CraftForge-", ".apk")?.toIntOrNull()

    fun canInstall(): Boolean = app.packageManager.canRequestPackageInstalls()

    fun downloadAndInstall(release: Release) {
        if (_state.value.step != UpdateStep.NONE) return
        _state.update { it.copy(step = UpdateStep.DOWNLOADING, progress = 0f, problem = null, details = null) }
        session = NO_SESSION
        val previous = work
        work = scope.launch {
            // Скасована спроба ще може писати в той самий файл. Дочекатися треба навіть скасованим: на нас чекає наступна.
            withContext(NonCancellable) { previous?.join() }
            try {
                LongTasks.run(app, R.string.update_running) {
                    val apk = download(release)
                    verify(apk, release)
                    startInstall(apk)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Після скасування запис у закритий сеанс теж завершується помилкою, але користувачеві вона не потрібна.
                report { it.withProblem(e, UpdateProblem.INSTALL).copy(step = UpdateStep.NONE) }
                Log.w(TAG, "Unable to update", e)
            }
        }
    }

    internal suspend fun startInstall(file: File) {
        report { it.copy(step = UpdateStep.INSTALLING) }
        apk = file
        isConfirmShown = false
        val isInstalled = runCatching { installSilently(file) }.onFailure { Log.w(TAG, "Unable to install silently", it) }.getOrDefault(false)
        if (isInstalled) return report { it.copy(step = UpdateStep.NONE) }
        // Поки тривала спроба, оновлення могли скасувати.
        currentCoroutineContext().ensureActive()
        if (needsInstaller()) return openInstaller()
        try {
            install(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Прошивки відмовляють по-різному: забороняють сеанси чи скаржаться, що їх забагато. Системне вікно працює і там.
            Log.w(TAG, "Unable to use a session", e)
            currentCoroutineContext().ensureActive()
            openInstaller(e.message)
        }
    }

    /** Скасована спроба стану вже не змінює: його задав [cancel], а може, і нова спроба. */
    private suspend fun report(change: (UpdateState) -> UpdateState) {
        val job = currentCoroutineContext().job
        synchronized(this) {
            job.ensureActive()
            _state.update(change)
        }
    }

    fun cancel() {
        val cancelled = work
        // Стан змінюємо одразу: читання з мережі, яка зависла, триває до тайм-ауту, а деякі прошивки
        // закривають вікно встановлення без жодної відповіді.
        val step = synchronized(this) {
            cancelled?.cancel()
            session = NO_SESSION
            waiting = null
            _state.getAndUpdate { it.copy(step = UpdateStep.NONE, problem = null, details = null) }.step
        }
        if (step == UpdateStep.NONE) return
        work = scope.launch {
            runCatching { connection?.disconnect() }
            cancelled?.join()
            if (step == UpdateStep.INSTALLING) abandonSessions()
        }
    }

    private fun abandonSessions() = app.packageManager.packageInstaller.run {
        mySessions.forEach { runCatching { abandonSession(it.sessionId) } }
    }

    private fun UpdateState.withProblem(error: Exception, unknown: UpdateProblem) = copy(
        problem = (error as? UpdateException)?.problem ?: if (error is IOException) UpdateProblem.NETWORK else unknown,
        details = error.message
    )

    internal suspend fun download(release: Release): File {
        folder.mkdirs()
        val target = File(folder, "CraftForge-${release.versionCode}.apk")
        folder.listFiles { file -> file.extension in setOf("apk", "part") && file != target }?.forEach(File::delete)
        if (target.exists() && release.sha256 != null && sha256(target) == release.sha256) return target

        val part = File(folder, "${target.name}.part")
        val connection = open(release.apkUrl)
        this.connection = connection
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw UpdateException(UpdateProblem.SERVER, "HTTP ${connection.responseCode}")
            var done = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        done += count
                        if (done > release.size) throw UpdateException(UpdateProblem.DAMAGED)
                        output.write(buffer, 0, count)
                        report { it.copy(progress = done.toFloat() / release.size) }
                    }
                }
            }
            if (done != release.size || (release.sha256 != null && sha256(part) != release.sha256)) throw UpdateException(UpdateProblem.DAMAGED)
            target.delete()
            if (!part.renameTo(target)) throw UpdateException(UpdateProblem.INSTALL, "rename failed")
            return target
        } finally {
            this.connection = null
            connection.disconnect()
            part.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verify(apk: File, release: Release) {
        val packages = app.packageManager
        val new = packages.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: throw UpdateException(UpdateProblem.DAMAGED)
        val current = packages.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        checkArchive(new, current, release)?.let {
            apk.delete()
            throw UpdateException(it)
        }
    }

    private suspend fun install(apk: File) {
        val installer = app.packageManager.packageInstaller
        // Попередня спроба могла обірватися й тримати місце.
        abandonSessions()
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            // Якщо попередню версію встановив сам CraftForge, Android може обійтися без запиту.
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        val job = currentCoroutineContext().job
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val result = PendingIntent.getBroadcast(
                    app, id, Intent(app, InstallReceiver::class.java),
                    // Систему просимо дописати до наміру результат.
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                synchronized(this) {
                    job.ensureActive()
                    this.session = id
                    session.commit(result.intentSender)
                }
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** Система може відповісти про скасований сеанс, коли вже триває нова спроба. */
    internal fun isExpected(id: Int): Boolean = session.let { it == null || it == id }

    /** @param confirm вікно, у якому користувач має підтвердити оновлення. */
    internal fun onSessionResult(id: Int, status: Int, message: String?, confirm: Intent?) {
        if (!isExpected(id)) return
        when {
            status == PackageInstaller.STATUS_PENDING_USER_ACTION && confirm != null -> {
                isConfirmShown = true
                show(confirm)
            }
            status == PackageInstaller.STATUS_SUCCESS -> finish(null)
            // Відмовив сам користувач, а не система без жодного вікна.
            status == PackageInstaller.STATUS_FAILURE_ABORTED && isConfirmShown -> finish(null)
            else -> {
                Log.w(TAG, "Session failed: $status $message")
                openInstaller(message)
            }
        }
    }

    /**
     * Звичайне системне вікно встановлення. Працює й там, де прошивка обмежує сеанси, але про результат
     * не повідомляє: після успіху процес просто завершиться.
     */
    fun openInstaller(reason: String? = null) {
        val file = apk?.takeIf { it.exists() } ?: return finish(UpdateProblem.INSTALL, reason)
        session = NO_SESSION
        // Незавершений сеанс тримав би копію файлу й міг би згодом показати друге вікно.
        runCatching { abandonSessions() }
        val uri = runCatching { FileProvider.getUriForFile(app, "${app.packageName}.files", file) }
            .getOrElse { return finish(UpdateProblem.INSTALL, it.message) }
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_TYPE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri("", uri)
        show(intent)
    }

    /** Згорнутому застосунку Android мовчки не дає відкрити вікно, тож показуємо його після повернення. */
    private fun show(window: Intent) {
        synchronized(this) {
            waiting = window
            if (!isVisible) return
            waiting = null
        }
        runCatching { app.startActivity(window.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
            Log.w(TAG, "Unable to open the installer", it)
            if (window.action == Intent.ACTION_VIEW) finish(UpdateProblem.INSTALL, it.message) else openInstaller(it.message)
        }
    }

    /** Повідомляє екран застосунку: коли його видно, а коли ні. */
    fun setVisible(visible: Boolean) {
        val window = synchronized(this) {
            isVisible = visible
            waiting.takeIf { visible }
        }
        window?.let(::show)
    }

    private fun finish(problem: UpdateProblem?, reason: String? = null) = _state.update {
        it.copy(step = UpdateStep.NONE, problem = problem, details = reason)
    }

    companion object {
        const val REPOSITORY = "CraftRom/CraftForge"
        const val PROJECT_PAGE = "https://github.com/$REPOSITORY"

        private const val TAG = "Updater"
        private const val KEY_CHECKED = "checked_at"
        private const val KEY_AUTOMATIC = "automatic"
        private const val CHECK_INTERVAL_MS = 24 * 3_600_000L
        private const val TIMEOUT_MS = 15_000
        private const val BUFFER = 64 * 1024
        private const val NO_SESSION = -1
        private const val APK_TYPE = "application/vnd.android.package-archive"

        /** Випуски мають власну назву пакета, тож збірка для розробки оновитися з них не може. */
        val isSupported: Boolean = BuildConfig.APPLICATION_ID.endsWith(".release")

        internal fun checkArchive(new: PackageInfo, current: PackageInfo, release: Release): UpdateProblem? = when {
            new.packageName != current.packageName -> UpdateProblem.WRONG_APP
            new.longVersionCode != release.versionCode.toLong() || new.longVersionCode <= current.longVersionCode -> UpdateProblem.WRONG_APP
            signers(new).isEmpty() || signers(new) != signers(current) -> UpdateProblem.OTHER_KEY
            else -> null
        }

        private fun signers(info: PackageInfo): Set<String> =
            info.signingInfo?.apkContentsSigners.orEmpty().mapTo(mutableSetOf()) { it.toCharsString() }

        // Тримає лише контекст застосунку, а він живе стільки ж, скільки й процес.
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: Updater? = null

        fun get(context: Context): Updater = instance ?: synchronized(this) { instance ?: Updater(context).also { instance = it } }
    }
}
