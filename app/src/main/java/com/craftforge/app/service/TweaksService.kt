package com.craftforge.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.ui.screens.label
import com.craftforge.app.ui.screens.profileTitle
import com.craftforge.app.ui.screens.tweakScope
import com.craftforge.app.util.AutoEngine
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.DeviceStateWatcher
import com.craftforge.app.util.GpuController
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SavedNodeTweaks
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakGroup
import com.craftforge.app.util.TweakMonitor
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import com.craftforge.app.util.TweakTrial
import com.craftforge.app.util.ZramApplyStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class TweaksService : Service() {

    companion object {
        private const val TAG = "TweaksService"
        private const val CHANNEL_ID = "craftforge_core_service_v3"
        private const val NOTIFICATION_ID = 1001
        private const val CHECK_INTERVAL_MS = 60_000L

        /** Доки подія про екран дійде від приймача до [AutoEngine]. */
        private const val HANDOVER_WAKE_MS = 3_000L

        /** Лише межа на випадок зависання: зазвичай перемикання триває кілька секунд. */
        private const val SWITCH_WAKE_MS = 60_000L

        /** Після завантаження root-менеджер може підніматися довше за сам BOOT_COMPLETED. */
        private const val ROOT_ATTEMPTS = 6
        private const val ROOT_RETRY_MS = 10_000L

        /** Служба працює в процесі застосунку, тож прапорця досить: разом із процесом зникають обоє. */
        @Volatile
        var isRunning = false
            private set

        private const val ACTION_STOP = "com.craftforge.app.STOP"

        /** Система може відмовити у запуску; застосунок через це падати не повинен. */
        fun start(context: Context): Boolean = send(context) { context.startForegroundService(it) }

        /**
         * Команда, а не `stopService`: якщо зупинити службу раніше, ніж вона встигне показати сповіщення,
         * система завершить увесь застосунок.
         */
        fun stop(context: Context): Boolean = send(context) { context.startService(it.setAction(ACTION_STOP)) }

        private fun send(context: Context, action: (Intent) -> Unit): Boolean =
            runCatching { action(Intent(context, TweaksService::class.java)) }
                .onFailure { Log.e(TAG, "Unable to reach the service", it) }
                .isSuccess
    }

    /** Необроблена помилка завершила б застосунок, система знову запустила б службу, і так по колу. */
    private val serviceScope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() + CoroutineExceptionHandler { _, error -> report(error) }
    )
    private val applyMutex = Mutex()
    private var applyJob: Job? = null
    private var autoJob: Job? = null
    private var historyJob: Job? = null
    private lateinit var notificationManager: NotificationManager
    private lateinit var notificationBuilder: NotificationCompat.Builder

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pendingIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        notificationBuilder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(getString(R.string.service_notification_init))
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        try {
            startForeground(NOTIFICATION_ID, notificationBuilder.build())
        } catch (e: Exception) {
            // Без foreground-стану система однаково вб'є сервіс посеред застосування.
            Log.e(TAG, "startForeground rejected", e)
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (historyJob == null) historyJob = serviceScope.launch { recordBattery() }
        applyJob?.cancel()
        applyJob = serviceScope.launch {
            safely { applyMutex.withLock { applySystemTweaksWithProgress() } }
            // Окремо від цієї роботи: повторний запуск служби не повинен переривати перемикання.
            if (autoJob == null) autoJob = serviceScope.launch {
                while (true) {
                    safely { switchProfiles() }
                    delay(CHECK_INTERVAL_MS)
                }
            }
            delay(BootGuard.STABILITY_WINDOW_MS)
            BootGuard(TweakPrefs.open(this@TweaksService)).markStable()
            keepTweaks()
        }

        return START_STICKY
    }

    private suspend fun safely(action: suspend () -> Unit) = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        report(e)
    }

    private fun report(error: Throwable) {
        Log.e(TAG, "Background work failed", error)
        runCatching { CrashLog.open(this).add("TweaksService\n${error.stackTraceToString()}") }
    }

    /**
     * Прошивка й служби виробника самі міняють частоти та параметри ядра. Перевіряємо, лише поки екран
     * увімкнено: у сні [delay] не йде, а будити пристрій заради твіків не варто.
     */
    private suspend fun keepTweaks() {
        val prefs = TweakPrefs.open(this)
        val power = getSystemService(PowerManager::class.java)
        val monitor = TweakMonitor(
            targets = {
                KernelControlEngine.savedTargets(prefs) + GpuController.default.savedTargets(prefs) + SavedNodeTweaks.default.targets(prefs)
            },
            readNodes = { RootManager.readNodes(it) },
            reapply = { groups ->
                RootManager.clearNodeCaches()
                if (TweakGroup.CPU in groups) KernelControlEngine.applySavedCpuTweaks(prefs)
                if (TweakGroup.GPU in groups) GpuController.default.applySaved(prefs)
                if (TweakGroup.NODES in groups) SavedNodeTweaks.default.apply(prefs)
            }
        )
        var shown = TweakMonitor.Report(watched = 0, restored = 0, abandoned = 0)
        while (true) {
            delay(CHECK_INTERVAL_MS)
            if (!power.isInteractive || !RootManager.hasRoot()) continue
            val report = try {
                monitor.check()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Unable to check tweaks", e)
                continue
            }
            // Поки втручань не було, лишаємо підсумок застосування: у ньому видно й відмови.
            if (report != shown && (report.restored > 0 || report.abandoned > 0)) {
                showFinal(getString(R.string.service_notification_watching, report.watched, report.restored, report.abandoned))
            }
            shown = report
        }
    }

    /** Пишемо лише зміни, про які система повідомляє сама, тож зайвої витрати це не додає. */
    private suspend fun recordBattery() {
        val history = BatteryHistory.get(this)
        val prefs = TweakPrefs.open(this)
        val auto = AutoProfiles.get(this)
        val profiles = TweakProfiles.open(this)
        val battery = getSystemService(BatteryManager::class.java)
        var isStart = true
        combine(DeviceStateWatcher(this, auto.rules).powerStates(), auto.active) { state, _ -> state }
            .map { state -> state to profiles.activeRef(prefs, auto) }
            .distinctUntilChanged()
            .collect { (state, profile) ->
                val percent = state.batteryPercent ?: return@collect
                val charge = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                runCatching {
                    history.add(
                        BatterySample(
                            System.currentTimeMillis(), percent, state.isCharging, state.isScreenOn, profile,
                            chargeMah = BatteryHistory.chargeMah(charge, percent), isStart = isStart
                        )
                    )
                }.onFailure { Log.w(TAG, "Unable to save battery history", it) }
                isStart = false
            }
    }

    private suspend fun switchProfiles() {
        val auto = AutoProfiles.get(this)
        val wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CraftForge:profile")
        wakeLock.setReferenceCounted(false)
        AutoEngine(
            prefs = TweakPrefs.open(this),
            auto = auto,
            profiles = TweakProfiles.open(this),
            states = DeviceStateWatcher(this, auto.rules) {
                if (auto.rules.value.run { enabled && screenOff != null }) wakeLock.acquire(HANDOVER_WAKE_MS)
            }.states(),
            isTrialPending = TweakTrial.default?.pending?.map { it != null } ?: flowOf(false),
            onSwitched = { choice ->
                showFinal(
                    if (choice == null) getString(R.string.auto_notification_base)
                    else getString(R.string.auto_notification, profileTitle(choice.profile), getString(choice.trigger.label))
                )
            },
            keepAwake = { on -> if (on) wakeLock.acquire(SWITCH_WAKE_MS) else if (wakeLock.isHeld) wakeLock.release() }
        ).run()
    }

    private suspend fun applySystemTweaksWithProgress() {
        val prefs = TweakPrefs.open(this)
        if (!awaitRoot()) {
            Log.w(TAG, "No root access, saved tweaks are not applied")
            showFinal(getString(R.string.service_notification_no_root))
            return
        }
        val (applied, failed) = TweakApplier.applySaved(prefs, onStep = ::showStep) { stage, progress ->
            val text = when (stage) {
                ZramApplyStage.PREPARING -> getString(R.string.zram_progress_preparing)
                ZramApplyStage.SWAPOFF -> getString(R.string.zram_progress_swapoff)
                ZramApplyStage.RESETTING -> getString(R.string.zram_progress_reset)
                ZramApplyStage.SETTING_ALGO -> getString(R.string.zram_progress_set_algo)
                ZramApplyStage.RESTORING_SIZE -> getString(R.string.zram_progress_restore_size)
                ZramApplyStage.REENABLING_SWAP -> getString(R.string.zram_progress_reenable_swap)
                ZramApplyStage.VERIFYING -> getString(R.string.zram_progress_verify)
                ZramApplyStage.DONE -> getString(R.string.zram_progress_done)
            }
            notificationBuilder.setContentText(text).setProgress(100, progress, false)
            notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
        }
        showFinal(
            when {
                applied + failed == 0 -> getString(R.string.service_notification_nothing_saved)
                failed == 0 -> getString(R.string.service_notification_active_ok, applied)
                else -> getString(R.string.service_notification_active_mixed, applied, failed)
            }
        )
    }

    private suspend fun awaitRoot(): Boolean {
        repeat(ROOT_ATTEMPTS) { attempt ->
            if (RootManager.hasRoot()) return true
            if (attempt < ROOT_ATTEMPTS - 1) delay(ROOT_RETRY_MS)
        }
        return false
    }

    private fun showStep(step: TweakApplier.Step) {
        val text = when (step) {
            TweakApplier.Step.CPU -> R.string.service_notification_cpu_scan
            TweakApplier.Step.ZRAM -> R.string.service_notification_zram
            TweakApplier.Step.NODES -> R.string.service_notification_other
            TweakApplier.Step.DONE -> R.string.service_notification_finalize
        }
        val total = TweakApplier.Step.entries.size
        notificationBuilder
            .setContentText(getString(R.string.service_notification_step_format, getString(text), step.ordinal + 1, total))
            .setProgress(total, step.ordinal + 1, false)
        notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
    }

    private fun showFinal(finalText: String) {
        notificationBuilder.setContentText(finalText)
            .setProgress(0, 0, false)
        notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        // Сервіс зупинили штатно — це не ознака нестабільних твіків.
        BootGuard(TweakPrefs.open(this@TweaksService)).markStable()
        serviceScope.cancel()
        // Без служби нікому помітити, що умова вже не діє.
        val app = applicationContext
        tweakScope.launch { releaseAutoProfile(app) }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.service_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.service_channel_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }
}

/** Повертає вибір користувача, якщо діє автоматичний профіль. */
suspend fun releaseAutoProfile(context: Context) = withContext(Dispatchers.IO) {
    val auto = AutoProfiles.get(context)
    auto.forget()
    TweakTrial.default?.pending?.first { it == null }
    if (auto.active.value != null) TweakApplier.switchAuto(TweakPrefs.open(context), auto, choice = null, tweaks = emptyMap())
}
