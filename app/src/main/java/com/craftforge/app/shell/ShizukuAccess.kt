package com.craftforge.app.shell

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.craftforge.app.BuildConfig
import com.craftforge.app.util.RootManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

enum class ShizukuState { MISSING, STOPPED, NEEDS_PERMISSION, DENIED, READY }

/** З'єднання із Shizuku (або Sui): команди від імені shell, а якщо її запущено через root, то й root. */
object ShizukuAccess {
    const val PACKAGE = "moe.shizuku.privileged.api"
    private const val TAG = "ShizukuAccess"
    private const val REQUEST_CODE = 1
    private const val BIND_TIMEOUT_SEC = 10L

    private val _state = MutableStateFlow(ShizukuState.MISSING)
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    /** 0 — root, 2000 — shell. */
    @Volatile
    var uid: Int? = null
        private set

    private var isInstalled: () -> Boolean = { false }

    /** Цей дозвіл оголошує сам застосунок Shizuku, тож за ним видно й відгалуження з іншою назвою пакета. */
    private const val PERMISSION = "moe.shizuku.manager.permission.API_V23"

    /** @return null, якщо застосунку немає; Sui працює й без нього. */
    fun managerPackage(context: Context): String? {
        val packages = context.packageManager
        return runCatching { packages.getPermissionInfo(PERMISSION, 0).packageName }.getOrNull()
            ?: PACKAGE.takeIf { runCatching { packages.getPackageInfo(it, 0) }.isSuccess }
    }

    @Volatile
    private var service: IShellService? = null
    private val bindLock = Any()

    private var testShell: ((String) -> RootManager.CmdResult)? = null

    /** Shizuku 13.6.0 на Android 17 працює, але показує порожній список застосунків: новий доступ у ній не дати. */
    fun cannotAuthorize(context: Context): Boolean = Build.VERSION.SDK_INT >= 37 && managerPackage(context) == PACKAGE &&
        runCatching { isBefore17(context.packageManager.getPackageInfo(PACKAGE, 0).versionName.orEmpty()) }.getOrDefault(false)

    /** Версія виглядає як `13.6.0.r1086.2650830c`. */
    internal fun isBefore17(version: String): Boolean {
        val parts = version.split('.').take(3).map { it.toIntOrNull() ?: return false }
        if (parts.size < 3) return false
        return compareValuesBy(parts, listOf(13, 6, 0), { it[0] }, { it[1] }, { it[2] }) <= 0
    }

    fun init(context: Context) {
        val app = context.applicationContext
        isInstalled = { managerPackage(app) != null }
        RootManager.shizukuRoot = ::execAsRoot
        Shizuku.addBinderReceivedListenerSticky(::refresh)
        Shizuku.addBinderDeadListener {
            service = null
            refresh()
        }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        refresh()
    }

    /** Про встановлення та зміну дозволу в самій Shizuku ніхто не повідомляє, тож викликаємо й після повернення на екран. */
    fun refresh() {
        if (testShell != null) return
        _state.value = runCatching(::readState).getOrElse {
            Log.w(TAG, "Unable to read Shizuku state", it)
            ShizukuState.STOPPED
        }
    }

    private fun readState(): ShizukuState {
        if (!Shizuku.pingBinder()) {
            uid = null
            return if (isInstalled()) ShizukuState.STOPPED else ShizukuState.MISSING
        }
        uid = Shizuku.getUid()
        return when {
            Shizuku.isPreV11() -> ShizukuState.STOPPED
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuState.READY
            Shizuku.shouldShowRequestPermissionRationale() -> ShizukuState.DENIED
            else -> ShizukuState.NEEDS_PERMISSION
        }
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(REQUEST_CODE) }.onFailure { refresh() }
    }

    /** Викликати поза головним потоком: відповідь про з'єднання приходить саме в нього. */
    fun exec(command: String, timeoutSec: Long = 12): RootManager.CmdResult {
        testShell?.let { return it(command) }
        if (_state.value != ShizukuState.READY) return failure("no_shizuku")
        return runCatching {
            val reply = (connect() ?: throw IllegalStateException("shizuku_no_answer")).exec(command, timeoutSec)
            RootManager.CmdResult(
                reply.getInt(ShellService.CODE, -1),
                reply.getString(ShellService.OUT).orEmpty(),
                reply.getString(ShellService.ERR).orEmpty(),
                used = "shizuku"
            )
        }.getOrElse {
            Log.w(TAG, "Command failed", it)
            service = null
            // Дозвіл могли відкликати в самій Shizuku, а вона про це не повідомляє.
            refresh()
            failure(it.message ?: it.javaClass.simpleName)
        }
    }

    /** Для [RootManager.shizukuRoot]. Обрив з'єднання не повинен виглядати як відмова ядра: через неї твік забувається. */
    internal fun execAsRoot(command: String, timeoutSec: Long): RootManager.CmdResult? {
        if (_state.value != ShizukuState.READY || uid != 0) return null
        val result = exec(command, timeoutSec)
        return if (result.used == null) result.copy(err = RootManager.ERR_SHELL_DEAD) else result
    }

    private fun failure(reason: String) = RootManager.CmdResult(-1, "", reason)

    private fun connect(): IShellService? = synchronized(bindLock) {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        val connected = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder != null) service = IShellService.Stub.asInterface(binder)
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }
        Shizuku.bindUserService(
            Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ShellService::class.java.name))
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE),
            connection
        )
        connected.await(BIND_TIMEOUT_SEC, TimeUnit.SECONDS)
        service
    }

    internal fun resetForTests(uid: Int = 2000, shell: ((String) -> RootManager.CmdResult)?) {
        testShell = shell
        this.uid = uid.takeIf { shell != null }
        _state.value = if (shell == null) ShizukuState.MISSING else ShizukuState.READY
    }
}
