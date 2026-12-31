package com.craftforge.app.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.data.suspendedMs
import com.craftforge.app.util.AlertLimits
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.BatteryAlerts
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatteryNow
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.ChargeLimiter
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.DeviceState
import com.craftforge.app.util.DeviceStateWatcher
import com.craftforge.app.util.KernelOperationNotifier
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.ServiceLog
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import com.craftforge.app.util.TweakQueue
import com.craftforge.app.widget.Refresh
import com.craftforge.app.widget.WidgetUpdates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Чому запису немає, хоча користувач його ввімкнув. */
sealed interface StartFailure {
    /** Android не дозволяє запускати служби, доки застосунок не на екрані. */
    data object Background : StartFailure
    data object Denied : StartFailure
    /** Служба працювала, але система її завершила. */
    data object Stopped : StartFailure
    data class Other(val error: String) : StartFailure

    companion object {
        internal fun of(error: Throwable): StartFailure = when (error) {
            is ForegroundServiceStartNotAllowedException -> Background
            is SecurityException -> Denied
            else -> Other(error.javaClass.simpleName)
        }
    }
}

/**
 * Записує історію батареї та сповіщає про заряд і перегрів. Окрема від [TweaksService]: root їй не потрібен, а захист від небезпечних
 * твіків не повинен її вимикати. Процес спільний: окремий займав би ще десятки мегабайтів пам'яті й не
 * бачив би, який профіль діє.
 */
class BatteryHistoryService : Service() {

    companion object {
        private const val TAG = "BatteryHistoryService"
        private const val CHANNEL_ID = "craftforge_battery_history"
        private const val NOTIFICATION_ID = 1002
        private const val STOP_REQUEST = 1
        private const val RETRY_MS = 60_000L
        private const val KEY_ENABLED = "enabled"
        private const val KEY_CHARGE = "alert_charge"
        private const val KEY_HEAT = "alert_heat"
        private const val KEY_LIMIT = "charge_limit"
        private const val ROOT_RETRY_MS = 300_000L
        internal const val ACTION_STOP = "com.craftforge.app.STOP_BATTERY_HISTORY"

        /** Служба працює, хоча б лише заради сповіщень. */
        @Volatile
        private var isAlive = false

        private val _running = MutableStateFlow(false)

        /** Триває запис історії. */
        val running: StateFlow<Boolean> = _running.asStateFlow()
        val isRunning: Boolean get() = _running.value

        private val _startFailure = MutableStateFlow<StartFailure?>(null)

        /** Остання відмова; null, якщо служба працює, ще запускається або не потрібна. */
        val startFailure: StateFlow<StartFailure?> = _startFailure.asStateFlow()

        /**
         * Останній рядок історії записала ця служба й відтоді не зупинялася. Відразу після запуску це ще не так:
         * останній рядок міг лишитися від минулого запису, а що було після нього, невідомо.
         */
        @Volatile
        var isLastSampleCurrent = false
            private set

        private val _limitRejected = MutableStateFlow(false)

        /** Ядро не прийняло обмеження заряду. */
        val limitRejected: StateFlow<Boolean> = _limitRejected.asStateFlow()

        private val _limitUnrestored = MutableStateFlow(false)

        /** Обмеження вже вимкнено, але повернути вузол заряджання до початкового стану поки не вдалося. */
        val limitUnrestored: StateFlow<Boolean> = _limitUnrestored.asStateFlow()

        internal fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("BatteryHistory", Context.MODE_PRIVATE)

        /**
         * Вибір користувача; діє й після перезавантаження. Раніше історію писала служба твіків, тож у кого
         * вона вже є, у того запис продовжується.
         */
        fun isEnabled(context: Context): Boolean {
            val prefs = prefs(context)
            if (!prefs.contains(KEY_ENABLED)) prefs.edit { putBoolean(KEY_ENABLED, BatteryHistory.get(context).isStarted) }
            return prefs.getBoolean(KEY_ENABLED, false)
        }

        fun limits(prefs: SharedPreferences) = AlertLimits(prefs.getInt(KEY_CHARGE, 0), prefs.getInt(KEY_HEAT, 0))

        private fun isNeeded(context: Context) = isEnabled(context) || limits(prefs(context)).isAny || chargeLimit(prefs(context)) > 0

        /** @return false, якщо система не дала запустити службу. */
        fun setLimits(context: Context, limits: AlertLimits): Boolean {
            prefs(context).edit { putInt(KEY_CHARGE, limits.chargePercent).putInt(KEY_HEAT, limits.temperatureC) }
            if (limits.isAny) return start(context)
            refresh(context)
            return true
        }

        /** 0 — без обмеження. */
        fun chargeLimit(prefs: SharedPreferences): Int = prefs.getInt(KEY_LIMIT, 0)

        fun setChargeLimit(context: Context, percent: Int): Boolean {
            prefs(context).edit { putInt(KEY_LIMIT, percent) }
            if (percent > 0) return start(context)
            refresh(context)
            return true
        }

        /** Вибір зберігаємо й після відмови: службу спробуємо запустити знову, а доти екран показує причину. */
        fun enable(context: Context): Boolean {
            prefs(context).edit { putBoolean(KEY_ENABLED, true) }
            return start(context)
        }

        fun disable(context: Context) {
            prefs(context).edit { putBoolean(KEY_ENABLED, false) }
            _startFailure.value = null
            refresh(context)
        }

        /**
         * Служба сама вирішить, чи вона ще потрібна. Команда, а не stopService: інакше система завершить
         * застосунок, якщо сповіщення ще не показано.
         */
        private fun refresh(context: Context) {
            if (isAlive) runCatching { context.startService(Intent(context, BatteryHistoryService::class.java)) }
                .onFailure { Log.e(TAG, "Unable to reach the service", it) }
        }

        /** Стільки триває анімація `ic_battery_plugged`. */
        private const val PLUG_ANIMATION_MS = 900L

        /** Анімація починається з чверті, до якої батарея вже заряджена; повна не рухається. */
        @DrawableRes
        internal fun chargingIcon(percent: Int): Int = when {
            percent >= 100 -> R.drawable.ic_battery_charge_4
            percent >= 75 -> R.drawable.ic_battery_charging_3
            percent >= 50 -> R.drawable.ic_battery_charging_2
            percent >= 25 -> R.drawable.ic_battery_charging_1
            else -> R.drawable.ic_battery_charging_0
        }

        /** Повертає службу після завантаження, оновлення чи зупинки системою. @return false, якщо система відмовила. */
        fun restore(context: Context): Boolean {
            if (isAlive) return true
            if (isNeeded(context)) return start(context)
            // Минулого разу повернути початковий стан могли не встигнути або не мати root.
            releaseCharge(context)
            return true
        }

        /** Без служби нікому повернути заряджання до початкового стану. */
        private fun releaseCharge(context: Context) {
            val app = context.applicationContext
            CoroutineScope(Dispatchers.IO + CrashLog.handler(TAG)).launch {
                val limiter = ChargeLimiter.get(app)
                if (limiter.isActive) TweakQueue.run { if (!isAlive) _limitUnrestored.value = !limiter.release() }
            }
        }

        private fun start(context: Context): Boolean {
            _startFailure.value = null
            return runCatching { context.startForegroundService(Intent(context, BatteryHistoryService::class.java)) }.onFailure {
                Log.e(TAG, "Unable to start the service", it)
                ServiceLog.open(context).add(TAG, it)
                _startFailure.value = StartFailure.of(it)
            }.isSuccess
        }
    }

    private val scope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() + CoroutineExceptionHandler { _, error -> report(error) }
    )
    private var job: Job? = null
    private var isDestroyed = false
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    @Volatile
    private var shownText = ""

    @Volatile
    @DrawableRes
    private var shownIcon = R.drawable.ic_battery_history

    /** null — чи був кабель раніше, невідомо, тож і реагувати на нього не треба. */
    private var wasCharging: Boolean? = null

    /** Заряд, за якого під'єднали кабель, доки на це ще реагуємо. */
    private var pluggedAt: Int? = null
    private var plugAnimation: Job? = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.battery_history), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.battery_channel_desc)
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION_ID, notification(shownText.ifEmpty { getString(R.string.battery_recording) }))
        } catch (e: Exception) {
            Log.e(TAG, "startForeground rejected", e)
            ServiceLog.open(this).add(TAG, e)
            _startFailure.value = StartFailure.of(e)
            stopSelf()
            return START_NOT_STICKY
        }
        // Кнопка в сповіщенні приходить сюди напряму.
        if (intent?.action == ACTION_STOP) prefs(this).edit { putBoolean(KEY_ENABLED, false).remove(KEY_CHARGE).remove(KEY_HEAT).remove(KEY_LIMIT) }
        // Вимкнути могли й раніше, ніж служба встигла запуститися.
        if (!isNeeded(this)) {
            // Із номером: службу могли щойно попросити знову, і та команда вже в дорозі.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        isAlive = true
        _startFailure.value = null
        _running.value = isEnabled(this)
        if (job == null) job = scope.launch { keepRecording() }
        return START_STICKY
    }

    /** Після помилки починаємо знову, інакше сповіщення обіцяло б запис, якого немає. */
    private suspend fun keepRecording() {
        while (true) {
            try {
                coroutineScope {
                    val battery = BatteryNow.watch(this@BatteryHistoryService)
                        .shareIn(this, SharingStarted.Eagerly, replay = 1)
                    launch { record() }
                    launch { limitCharge(battery) }
                    launch {
                        // Десяті частки градуса міняються щомиті, і заради них малювати віджети не варто.
                        battery.map { Triple(it.percent, it.isPlugged, it.temperatureC?.roundToInt()) }.distinctUntilChanged().collect {
                            if (!isRunning) WidgetUpdates.refresh(applicationContext, Refresh.BATTERY)
                        }
                    }
                    watchAlerts(battery)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            }
            delay(RETRY_MS)
        }
    }

    private fun <T> settings(read: (SharedPreferences) -> T): Flow<T> = callbackFlow {
        val prefs = prefs(this@BatteryHistoryService)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(read(prefs)) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(read(prefs))
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate().distinctUntilChanged()

    private suspend fun watchAlerts(battery: Flow<BatteryNow>) {
        val alerts = BatteryAlerts()
        combine(battery, settings(::limits)) { now, thresholds -> now to thresholds }
            .collect { (now, thresholds) ->
                alerts.check(now, thresholds).forEach { KernelOperationNotifier.showBatteryAlert(this, it, now) }
            }
    }

    private suspend fun limitCharge(battery: Flow<BatteryNow>) {
        val limiter = ChargeLimiter.get(this)
        var askedAt = 0L
        combine(battery, settings(::chargeLimit)) { now, limit -> Triple(now.percent, now.isPlugged, limit) }
            .distinctUntilChanged()
            .collect { (level, _, percent) ->
                if (percent == 0) {
                    _limitRejected.value = false
                    if (!limiter.isActive) {
                        _limitUnrestored.value = false
                        return@collect
                    }
                } else if (level == null) return@collect
                // Без root питаємо зрідка: менеджер може щоразу показувати запит.
                val now = SystemClock.elapsedRealtime()
                if (RootManager.rootState != true && askedAt != 0L && now - askedAt < ROOT_RETRY_MS) return@collect
                askedAt = now
                if (!RootManager.hasRoot()) {
                    _limitUnrestored.value = percent == 0
                    return@collect
                }
                val ok = TweakQueue.run {
                    if (percent != chargeLimit(prefs(this@BatteryHistoryService))) return@run true
                    if (percent > 0 && level != null) limiter.update(level, percent) else limiter.release()
                }
                _limitRejected.value = percent > 0 && !ok
                _limitUnrestored.value = percent == 0 && !ok
            }
    }

    /** Пишемо лише зміни, про які система повідомляє сама, тож зайвої витрати це не додає. */
    private suspend fun record() {
        val history = BatteryHistory.get(this)
        val prefs = TweakPrefs.open(this)
        val auto = AutoProfiles.get(this)
        val profiles = TweakProfiles.open(this)
        val battery = runCatching { getSystemService(BatteryManager::class.java) }.getOrNull()
        var isStart = true
        isLastSampleCurrent = false
        combine(DeviceStateWatcher(this, auto.rules).powerStates(), auto.active, running) { state, _, isRecording -> state to isRecording }
            .map { (state, isRecording) -> Triple(state, profiles.activeRef(prefs, auto), isRecording) }
            .distinctUntilChanged()
            .collect { (state, profile, isRecording) ->
                val percent = state.batteryPercent
                if (!isRecording || percent == null) {
                    // Коли запис увімкнуть знову, попередній проміжок лишиться невідомим.
                    isStart = true
                    isLastSampleCurrent = false
                    if (percent != null) showState(state, percent)
                    return@collect
                }
                val charge = runCatching { battery?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) }
                    .getOrNull()?.let { BatteryHistory.chargeMah(it, percent) }
                runCatching {
                    history.add(
                        BatterySample(
                            System.currentTimeMillis(), percent, state.isCharging, state.isScreenOn, profile,
                            chargeMah = charge, isStart = isStart, sleepMs = suspendedMs(SystemClock.elapsedRealtime(), SystemClock.uptimeMillis())
                        )
                    )
                }.onSuccess {
                    isStart = false
                    isLastSampleCurrent = isRunning
                    showState(state, percent)
                    if (state.isScreenOn) WidgetUpdates.refresh(applicationContext, Refresh.BATTERY)
                }.onFailure {
                    isStart = true
                    isLastSampleCurrent = false
                    Log.w(TAG, "Unable to save battery history", it)
                    show(getString(R.string.battery_not_saved))
                }
            }
    }

    private fun textFor(state: DeviceState, percent: Int) =
        "$percent% · ${getString(if (state.isCharging) R.string.battery_charging else R.string.battery_on_battery)}"

    /**
     * Щойно під'єднаний кабель показуємо окремою анімацією, а вже після неї — саме заряджання. Кабель зазвичай ще й
     * вмикає екран, тож ця подія не обриває анімацію, а навпаки: до неї показувати було нікому.
     */
    @Synchronized
    private fun showState(state: DeviceState, percent: Int) {
        if (state.isCharging && wasCharging == false) pluggedAt = percent
        // Екран міг лишатися вимкненим довго, і реагувати вже пізно.
        else if (!state.isCharging || percent != pluggedAt) pluggedAt = null
        wasCharging = state.isCharging
        val icon = when {
            pluggedAt != null -> R.drawable.ic_battery_plugged
            state.isCharging -> chargingIcon(percent)
            else -> R.drawable.ic_battery_history
        }
        show(textFor(state, percent), icon)
        if (pluggedAt == null) plugAnimation?.cancel()
        else if (state.isScreenOn && plugAnimation?.isActive != true) plugAnimation = scope.launch {
            delay(PLUG_ANIMATION_MS)
            synchronized(this@BatteryHistoryService) {
                // Поки чекали на замок, кабель могли від'єднати.
                if (!isActive) return@synchronized
                pluggedAt = null
                show(shownText, chargingIcon(percent))
            }
        }
    }

    /** Після зупинки мовчимо: сповіщення лишилося б висіти без служби. */
    @Synchronized
    private fun show(text: String, @DrawableRes icon: Int = R.drawable.ic_battery_history) {
        if (isDestroyed || (text == shownText && icon == shownIcon)) return
        shownText = text
        shownIcon = icon
        notifications.notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID, MainActivity.batteryHistoryIntent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, STOP_REQUEST, Intent(this, BatteryHistoryService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(if (isEnabled(this)) R.string.battery_history else R.string.battery_watch))
            .setContentText(text)
            .setSmallIcon(shownIcon)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(0, getString(R.string.battery_stop), stop)
            // Своя група: інакше Android згорнув би обидві служби в одне сповіщення.
            .setGroup(CHANNEL_ID)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun report(error: Throwable) {
        Log.e(TAG, "Recording failed", error)
        runCatching { CrashLog.open(this).add("BatteryHistoryService\n${error.stackTraceToString()}") }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        synchronized(this) { isDestroyed = true }
        if (_running.value && isEnabled(this)) {
            _startFailure.value = StartFailure.Stopped
            ServiceLog.open(this).add(TAG, "stopped by the system")
        }
        isAlive = false
        _running.value = false
        isLastSampleCurrent = false
        _limitRejected.value = false
        scope.cancel()
        notifications.cancel(NOTIFICATION_ID)
        releaseCharge(this)
    }
}
