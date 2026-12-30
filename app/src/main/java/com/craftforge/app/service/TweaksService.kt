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
import android.provider.Settings
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.ui.screens.label
import com.craftforge.app.ui.screens.profileTitle
import com.craftforge.app.ui.screens.tweakScope
import com.craftforge.app.util.AutoEngine
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.AutoTrigger
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.DeviceStateWatcher
import com.craftforge.app.util.GpuController
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SavedNodeTweaks
import com.craftforge.app.util.ServiceLog
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakGroup
import com.craftforge.app.util.TweakMonitor
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import com.craftforge.app.util.TweakTrial
import com.craftforge.app.util.ZramApplyStage
import com.craftforge.app.util.release
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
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

        /** Одразу після вмикання екрана система ще зайнята. */
        private const val SCREEN_ON_DELAY_MS = 5_000L

        /** Без root питаємо зрідка: root-менеджер може щоразу показувати запит. */
        private const val ROOT_RECHECK_MS = 300_000L

        /** Перебудова ZRAM разом з очікуванням root. */
        private const val APPLY_WAKE_MS = 300_000L

        private val _running = MutableStateFlow(false)

        /** Служба працює в процесі застосунку, тож прапорця досить: разом із процесом зникають обоє. */
        val running: StateFlow<Boolean> = _running.asStateFlow()
        val isRunning: Boolean get() = _running.value

        private const val ACTION_STOP = "com.craftforge.app.STOP"
        private const val ACTION_HOLD = "com.craftforge.app.HOLD"
        private const val EXTRA_TEXT = "text"
        private const val KEY_WANTED_BOOT = "service_wanted_boot"

        /** Система може відмовити у запуску; застосунок через це падати не повинен. */
        fun start(context: Context): Boolean {
            TweakPrefs.open(context).edit { putInt(KEY_WANTED_BOOT, bootCount(context)) }
            return send(context) { context.startForegroundService(it) }
        }

        /**
         * Чи просив користувач службу працювати. Діє до перезавантаження: далі вирішує «Застосовувати при
         * старті», інакше небезпечні твіки поверталися б, щойно відкрити застосунок.
         */
        fun isWanted(context: Context): Boolean {
            val boot = bootCount(context)
            return boot > 0 && TweakPrefs.open(context).getInt(KEY_WANTED_BOOT, 0) == boot
        }

        internal fun bootCount(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

        /** Тримає процес, доки тривають [LongTasks]. Коли служба й так працює, більше нічого не треба. */
        internal fun hold(context: Context, @StringRes text: Int): Boolean =
            isRunning || send(context) { context.startForegroundService(it.setAction(ACTION_HOLD).putExtra(EXTRA_TEXT, text)) }

        /**
         * Команда, а не `stopService`: якщо зупинити службу раніше, ніж вона встигне показати сповіщення,
         * система завершить увесь застосунок.
         */
        fun stop(context: Context): Boolean {
            TweakPrefs.open(context).edit { remove(KEY_WANTED_BOOT) }
            return send(context) { context.startService(it.setAction(ACTION_STOP)) }
        }

        private fun send(context: Context, action: (Intent) -> Unit): Boolean =
            runCatching { action(Intent(context, TweaksService::class.java)) }
                .onFailure {
                    Log.e(TAG, "Unable to reach the service", it)
                    ServiceLog.open(context).add(TAG, it)
                }
                .isSuccess
    }

    /** Необроблена помилка завершила б застосунок, система знову запустила б службу, і так по колу. */
    private val serviceScope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() + CoroutineExceptionHandler { _, error -> report(error) }
    )
    private val applyMutex = Mutex()
    private var applyJob: Job? = null
    private var autoJob: Job? = null

    /** Підсумок останнього застосування. */
    @Volatile
    private var applied: TweakApplier.Summary? = null
    @Volatile
    private var isZramShown = false

    /** Запущено лише заради [LongTasks]. */
    private var isOnlyHeld = false
    @Volatile
    private var isDestroyed = false
    private lateinit var notificationManager: NotificationManager
    private lateinit var notificationBuilder: NotificationCompat.Builder

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pendingIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        // Команда до служби, яка вже працює, не повинна стирати її сповіщення.
        if (!::notificationBuilder.isInitialized) notificationBuilder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(getString(R.string.service_notification_init))
            .setSmallIcon(R.drawable.ic_logo)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)

        val isHold = intent?.action == ACTION_HOLD && applyJob == null
        // Більшість таких дій триває мить, і сповіщення лише блимнуло б: з відкладеним Android чекає 10 секунд.
        notificationBuilder.setForegroundServiceBehavior(
            if (isHold) NotificationCompat.FOREGROUND_SERVICE_DEFERRED else NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
        )
        if (isHold) notificationBuilder.setContentText(getString(intent.getIntExtra(EXTRA_TEXT, R.string.long_task_running)))

        try {
            startForeground(NOTIFICATION_ID, notificationBuilder.build())
        } catch (e: Exception) {
            // Без foreground-стану система однаково вб'є сервіс посеред застосування.
            Log.e(TAG, "startForeground rejected", e)
            ServiceLog.open(this).add(TAG, e)
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP -> {
                isOnlyHeld = false
                // Із номером: службу могли щойно запустити знову, і та команда вже в дорозі.
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_HOLD -> {
                if (applyJob != null) return START_STICKY
                isOnlyHeld = true
                serviceScope.launch {
                    LongTasks.awaitAll()
                    // Не зупинить, якщо тим часом службу запустили по-справжньому.
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }

        isOnlyHeld = false
        _running.value = true
        applyJob?.cancel()
        applyJob = serviceScope.launch {
            val guard = BootGuard(TweakPrefs.open(this@TweaksService))
            val isBoot = guard.isPending
            safely { applyMutex.withLock { applyWhenRootAnswers(guard, isBoot) } }
            startAutoProfiles()
            // Після завантаження не даємо заснути: інакше вікно розтяглося б, і звичайне перезавантаження
            // здалося б збоєм через твіки.
            if (isBoot) awake { settle() } else settle()
            guard.markStable()
            keepRunning { keepTweaks() }
        }

        return START_STICKY
    }

    /** Окремо від застосування: повторний запуск служби не повинен переривати перемикання. */
    @Synchronized
    private fun startAutoProfiles() {
        if (autoJob == null) autoJob = serviceScope.launch { keepRunning { switchProfiles() } }
    }

    /** Робота, що має тривати весь час: після помилки починаємо її знову. */
    private suspend fun keepRunning(work: suspend () -> Unit) {
        while (true) {
            safely(work)
            delay(CHECK_INTERVAL_MS)
        }
    }

    /** Foreground-служба не заважає процесору заснути, а твіки застосовуються і з вимкненим екраном. */
    private suspend fun <T> awake(work: suspend () -> T): T {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CraftForge:apply")
        lock.setReferenceCounted(false)
        lock.acquire(APPLY_WAKE_MS)
        return try {
            work()
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    /**
     * Виконує [check], лише поки екран увімкнено, і завершується, коли той поверне true. У сні [delay] не
     * йде, тож після вмикання екрана відлік починаємо знову, а не чекаємо решту старого.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun whileScreenOn(firstMs: Long, everyMs: Long, check: suspend () -> Boolean) {
        DeviceStateWatcher(this, flowOf()).powerStates().map { it.isScreenOn }.distinctUntilChanged()
            .transformLatest { isOn ->
                if (!isOn) return@transformLatest
                delay(firstMs)
                while (true) {
                    if (check()) emit(Unit)
                    delay(everyMs)
                }
            }
            .first()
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
     * увімкнено: будити пристрій заради твіків не варто.
     */
    private suspend fun keepTweaks() {
        val prefs = TweakPrefs.open(this)
        val monitor = TweakMonitor(
            targets = {
                if (TweakPrefs.savedCount(prefs) == 0) emptyList()
                else KernelControlEngine.savedTargets(prefs) + GpuController.default.savedTargets(prefs) + SavedNodeTweaks.default.targets(prefs)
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
        whileScreenOn(SCREEN_ON_DELAY_MS, CHECK_INTERVAL_MS) {
            if (!RootManager.hasRoot()) return@whileScreenOn false
            val report = try {
                monitor.check()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Unable to check tweaks", e)
                return@whileScreenOn false
            }
            // Поки втручань не було, лишаємо підсумок застосування: у ньому видно й відмови.
            if (report != shown && (report.restored > 0 || report.abandoned > 0)) {
                showFinal(getString(R.string.service_notification_watching, report.watched, report.restored, report.abandoned))
            }
            shown = report
            false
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
                val rules = auto.rules.value
                if ((rules.enabled && rules.screenOff != null) || auto.active.value?.choice?.trigger == AutoTrigger.APP) {
                    wakeLock.acquire(HANDOVER_WAKE_MS)
                }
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

    /** Root-менеджер може відповісти й за кілька хвилин після завантаження: твіки тоді однаково потрібні. */
    private suspend fun applyWhenRootAnswers(guard: BootGuard, isBoot: Boolean) {
        if (!awake { awaitRoot() }) {
            Log.w(TAG, "No root access yet, saved tweaks are not applied")
            // Без збережених твіків немає й невдачі, про яку варто повідомляти.
            val isEmpty = TweakPrefs.savedCount(TweakPrefs.open(this)) == 0
            showFinal(getString(if (isEmpty) R.string.service_notification_nothing_saved else R.string.service_notification_no_root))
            // Поки нічого не застосовано, перезавантаження не означає, що винні твіки.
            if (isBoot) guard.disarm()
            startAutoProfiles()
            whileScreenOn(CHECK_INTERVAL_MS, ROOT_RECHECK_MS) { RootManager.hasRoot() }
        }
        if (isBoot) guard.arm()
        awake { applySystemTweaksWithProgress() }
    }

    private suspend fun applySystemTweaksWithProgress() {
        applied = TweakApplier.applySaved(TweakPrefs.open(this), isLast = false, onStep = ::showStep, onZram = ::showZram).also(::showSummary)
    }

    /** Чекає, доки система переживе застосування, і за цей час доробляє те, що одразу після завантаження не вдалося. */
    private suspend fun settle() = BootGuard.awaitStable { isLast ->
        var isChanged = false
        safely {
            val before = applied
            val now = awake { TweakApplier.recheck(TweakPrefs.open(this), isLast, ::showZram) }
            if (now != null) {
                isChanged = now.isZramRebuilt || now.applied > (before?.applied ?: 0)
                applied = now
                // Напис про автоматичний профіль не затираємо; а хід перебудови ZRAM треба прибрати завжди.
                val isSame = before != null && before.applied == now.applied && before.failed == now.failed
                if (isZramShown || (!isSame && AutoProfiles.get(this).active.value == null)) showSummary(now)
            }
        }
        isChanged
    }

    private fun showZram(stage: ZramApplyStage, progress: Int) {
        val text = when (stage) {
            ZramApplyStage.PREPARING -> R.string.zram_progress_preparing
            ZramApplyStage.SWAPOFF -> R.string.zram_progress_swapoff
            ZramApplyStage.RESETTING -> R.string.zram_progress_reset
            ZramApplyStage.SETTING_ALGO -> R.string.zram_progress_set_algo
            ZramApplyStage.RESTORING_SIZE -> R.string.zram_progress_restore_size
            ZramApplyStage.REENABLING_SWAP -> R.string.zram_progress_reenable_swap
            ZramApplyStage.VERIFYING -> R.string.zram_progress_verify
            ZramApplyStage.DONE -> R.string.zram_progress_done
        }
        isZramShown = true
        show { setContentText(getString(text)).setProgress(100, progress, false) }
    }

    private fun showSummary(summary: TweakApplier.Summary) {
        val (applied, failed) = summary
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
        show {
            setContentText(getString(R.string.service_notification_step_format, getString(text), step.ordinal + 1, total))
                .setProgress(total, step.ordinal + 1, false)
        }
    }

    private fun showFinal(finalText: String) {
        isZramShown = false
        show { setContentText(finalText).setProgress(0, 0, false) }
    }

    /** Пишуть кілька корутин. Після зупинки мовчимо: сповіщення лишилося б висіти без служби. */
    @Synchronized
    private fun show(change: NotificationCompat.Builder.() -> Unit) {
        if (isDestroyed) return
        notificationBuilder.change()
        notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        synchronized(this) { isDestroyed = true }
        _running.value = false
        serviceScope.cancel()
        notificationManager.cancel(NOTIFICATION_ID)
        if (isOnlyHeld) return
        // Сервіс зупинили штатно — це не ознака нестабільних твіків.
        BootGuard(TweakPrefs.open(this@TweaksService)).markStable()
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
suspend fun releaseAutoProfile(context: Context) {
    val auto = AutoProfiles.get(context)
    // Ще в потоці того, хто викликав: інакше стерли б умови вже нової служби.
    auto.forget()
    withContext(Dispatchers.IO) {
        auto.release(TweakPrefs.open(context), TweakTrial.default?.pending?.map { it != null } ?: flowOf(false)) { TweaksService.isRunning }
    }
}
