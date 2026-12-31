package com.craftforge.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.util.AutoTrigger
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.DeviceState
import com.craftforge.app.util.DeviceStateWatcher
import com.craftforge.app.util.ModeRules
import com.craftforge.app.util.ServiceLog
import com.craftforge.app.util.SystemMode
import com.craftforge.app.util.SystemModes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Вмикає енергозбереження, темну тему чи вимикає анімації за умовами. Root не потрібен. */
class SystemModesService : Service() {

    companion object {
        private const val TAG = "SystemModesService"
        private const val CHANNEL_ID = "craftforge_modes"
        private const val NOTIFICATION_ID = 1004
        private const val RETRY_MS = 60_000L

        /** Стільки процесор не засне після вимкнення екрана: інакше зміна чекала б на наступне пробудження. */
        private const val AWAKE_MS = 10_000L

        @Volatile
        private var isAlive = false

        fun setRules(context: Context, rules: ModeRules): Boolean {
            SystemModes.get(context).setRules(rules)
            // Навіть коли служба ще є: вона може саме зупинятися через попереднє вимкнення.
            if (rules.isActive) return send(context) { context.startForegroundService(it) }
            refresh(context)
            return true
        }

        /** Правила вимкнено деінде: служба побачить це й зупиниться. */
        fun refresh(context: Context) {
            // Команда, а не stopService: інакше система завершить застосунок, якщо сповіщення ще не показано.
            if (isAlive) send(context) { context.startService(it) }
        }

        /** Повертає службу після завантаження, оновлення чи зупинки системою. @return false, якщо система відмовила. */
        fun restore(context: Context): Boolean =
            isAlive || !SystemModes.get(context).rules.value.isActive || send(context) { context.startForegroundService(it) }

        /** Служба зникла, не повернувши початкового; викликати поза головним потоком. */
        fun cleanUp(context: Context) {
            val modes = SystemModes.get(context)
            if (!isAlive && modes.isAnyChanged && !modes.rules.value.isActive) modes.restoreAll()
        }

        private fun send(context: Context, action: (Intent) -> Unit): Boolean =
            runCatching { action(Intent(context, SystemModesService::class.java)) }
                .onFailure {
                    Log.e(TAG, "Unable to reach the service", it)
                    ServiceLog.open(context).add(TAG, it)
                }
                .isSuccess
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob() + CoroutineExceptionHandler { _, error -> report(error) })
    private var job: Job? = null
    private var isDestroyed = false
    private var shownText = ""
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CraftForge:modes").apply { setReferenceCounted(false) }
    }

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.modes_title), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION_ID, notification(shownText.ifEmpty { getString(R.string.modes_waiting) }))
        } catch (e: Exception) {
            Log.e(TAG, "startForeground rejected", e)
            ServiceLog.open(this).add(TAG, e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!SystemModes.get(this).rules.value.isActive) {
            // Із номером: правила могли щойно ввімкнути знову, і та команда вже в дорозі.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        isAlive = true
        if (job == null) job = scope.launch { keepSwitching() }
        return START_STICKY
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun keepSwitching() {
        while (true) {
            try {
                val modes = SystemModes.get(this)
                val watcher = DeviceStateWatcher(this, flowOf(), onScreenOff = {
                    // Решта умов від екрана не залежить, і тримати процесор щоразу було б марно.
                    if (AutoTrigger.SCREEN_OFF in modes.rules.value.modes.values) wakeLock.acquire(AWAKE_MS)
                })
                val states = modes.rules.map { it.needsBattery }.distinctUntilChanged().flatMapLatest { watcher.powerStates(withBattery = it) }
                ModeEngine(modes, states, ShizukuAccess.state) { wanted, ok ->
                    show(getString(if (!ok) R.string.modes_no_access else if (wanted.isEmpty()) R.string.modes_waiting else R.string.modes_working))
                }.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            }
            delay(RETRY_MS)
        }
    }

    @Synchronized
    private fun show(text: String) {
        if (isDestroyed || text == shownText) return
        shownText = text
        notifications.notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle(getString(R.string.modes_title))
        .setContentText(text)
        .setSmallIcon(R.drawable.ic_logo)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setGroup(CHANNEL_ID)
        .setOngoing(true)
        .setSilent(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .build()

    private fun report(error: Throwable) {
        Log.e(TAG, "Switching failed", error)
        runCatching { CrashLog.open(this).add("SystemModesService\n${error.stackTraceToString()}") }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        synchronized(this) { isDestroyed = true }
        isAlive = false
        scope.cancel()
        notifications.cancel(NOTIFICATION_ID)
        val modes = SystemModes.get(this)
        CoroutineScope(Dispatchers.IO + CrashLog.handler(TAG)).launch { if (!isAlive) modes.restoreAll() }
    }
}

/** @param access подія про зміну прав: після відмови пробуємо ще раз. */
internal class ModeEngine(
    private val modes: SystemModes,
    private val states: Flow<DeviceState>,
    private val access: Flow<Any>,
    private val settleMs: Long = 1_500,
    private val retryMs: Long = SWITCH_RETRY_MS,
    private val onSwitched: (wanted: Set<SystemMode>, ok: Boolean) -> Unit = { _, _ -> }
) {
    suspend fun run() = combine(modes.rules, states, access) { rules, state, granted -> rules.wanted(state) to granted }
        .distinctUntilChanged()
        .collectLatest { (wanted, _) ->
            // Екран часто вмикають лише на мить.
            delay(settleMs)
            switchWithRetries(retryMs) {
                val results = SystemMode.entries.map { if (it in wanted) modes.turnOn(it) else modes.restore(it) }
                results.all { it }.also { onSwitched(wanted, it) }
            }
        }
}

internal const val SWITCH_RETRY_MS = 30_000L

/** Небагато: без прав кожна спроба може показати запит root-менеджера. */
private const val SWITCH_ATTEMPTS = 5

/**
 * Після завантаження root-менеджер може піднятися пізніше за службу, і про це, на відміну від Shizuku, ніхто не
 * повідомляє. З однією спробою зміна чекала б, доки умова справдиться знову.
 */
internal suspend fun switchWithRetries(retryMs: Long, switch: () -> Boolean) {
    repeat(SWITCH_ATTEMPTS) { attempt ->
        if (attempt > 0) delay(retryMs)
        if (withContext(NonCancellable) { switch() }) return
    }
}
