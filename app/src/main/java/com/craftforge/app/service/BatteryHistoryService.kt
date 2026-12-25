package com.craftforge.app.service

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
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.craftforge.app.MainActivity
import com.craftforge.app.R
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
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import com.craftforge.app.widget.StatusWidget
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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

        private val _limitRejected = MutableStateFlow(false)

        /** Ядро не прийняло обмеження заряду. */
        val limitRejected: StateFlow<Boolean> = _limitRejected.asStateFlow()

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
            if (limits.isAny) return send(context) { context.startForegroundService(it) }
            refresh(context)
            return true
        }

        /** 0 — без обмеження. */
        fun chargeLimit(prefs: SharedPreferences): Int = prefs.getInt(KEY_LIMIT, 0)

        fun setChargeLimit(context: Context, percent: Int): Boolean {
            prefs(context).edit { putInt(KEY_LIMIT, percent) }
            if (percent > 0) return send(context) { context.startForegroundService(it) }
            refresh(context)
            return true
        }

        fun enable(context: Context): Boolean {
            prefs(context).edit { putBoolean(KEY_ENABLED, true) }
            return send(context) { context.startForegroundService(it) }
        }

        fun disable(context: Context) {
            prefs(context).edit { putBoolean(KEY_ENABLED, false) }
            refresh(context)
        }

        /**
         * Служба сама вирішить, чи вона ще потрібна. Команда, а не stopService: інакше система завершить
         * застосунок, якщо сповіщення ще не показано.
         */
        private fun refresh(context: Context) {
            if (isAlive) send(context) { context.startService(it) }
        }

        /** Повертає службу після завантаження, оновлення чи зупинки системою. @return false, якщо система відмовила. */
        fun restore(context: Context): Boolean = isAlive || !isNeeded(context) || send(context) { context.startForegroundService(it) }

        /** Без служби нікому ввімкнути заряджання знову. */
        private fun releaseCharge(context: Context) {
            val limiter = ChargeLimiter.get(context)
            if (limiter.isActive && !isAlive) limiter.release()
        }

        private fun send(context: Context, action: (Intent) -> Unit): Boolean =
            runCatching { action(Intent(context, BatteryHistoryService::class.java)) }
                .onFailure { Log.e(TAG, "Unable to reach the service", it) }
                .isSuccess
    }

    private val scope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() + CoroutineExceptionHandler { _, error -> report(error) }
    )
    private var job: Job? = null
    private var isDestroyed = false
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    @Volatile
    private var shownText = ""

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
            stopSelf()
            return START_NOT_STICKY
        }
        // Кнопка в сповіщенні приходить сюди напряму.
        if (intent?.action == ACTION_STOP) prefs(this).edit { putBoolean(KEY_ENABLED, false).remove(KEY_CHARGE).remove(KEY_HEAT).remove(KEY_LIMIT) }
        // Вимкнути могли й раніше, ніж служба встигла запуститися.
        if (!isNeeded(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        isAlive = true
        _running.value = isEnabled(this)
        if (job == null) job = scope.launch { keepRecording() }
        return START_STICKY
    }

    /** Після помилки починаємо знову, інакше сповіщення обіцяло б запис, якого немає. */
    private suspend fun keepRecording() {
        while (true) {
            try {
                coroutineScope {
                    launch { record() }
                    launch { limitCharge() }
                    watchBattery()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            }
            delay(RETRY_MS)
        }
    }

    private suspend fun watchBattery() {
        val prefs = prefs(this)
        val alerts = BatteryAlerts()
        BatteryNow.watch(this).collect { now ->
            alerts.check(now, limits(prefs)).forEach { KernelOperationNotifier.showBatteryAlert(this, it, now) }
            StatusWidget.update(this, now)
        }
    }

    private suspend fun limitCharge() {
        val prefs = prefs(this)
        val limiter = ChargeLimiter.get(this)
        var askedAt = 0L
        val limit = callbackFlow {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(chargeLimit(prefs)) }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            send(chargeLimit(prefs))
            awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }.conflate()
        combine(BatteryNow.watch(this).map { it.percent to it.isPlugged }, limit) { battery, percent -> battery to percent }
            .distinctUntilChanged()
            .collect { (battery, percent) ->
                val level = battery.first ?: return@collect
                if (percent == 0 && !limiter.isActive) return@collect
                // Без root питаємо зрідка: менеджер може щоразу показувати запит.
                val now = SystemClock.elapsedRealtime()
                if (RootManager.rootState != true && askedAt != 0L && now - askedAt < ROOT_RETRY_MS) return@collect
                askedAt = now
                if (!RootManager.hasRoot()) return@collect
                val ok = if (percent > 0) limiter.update(level, percent) else limiter.release()
                _limitRejected.value = percent > 0 && !ok
            }
    }

    /** Пишемо лише зміни, про які система повідомляє сама, тож зайвої витрати це не додає. */
    private suspend fun record() {
        val history = BatteryHistory.get(this)
        val prefs = TweakPrefs.open(this)
        val auto = AutoProfiles.get(this)
        val profiles = TweakProfiles.open(this)
        val battery = getSystemService(BatteryManager::class.java)
        var isStart = true
        combine(DeviceStateWatcher(this, auto.rules).powerStates(), auto.active, running) { state, _, isRecording -> state to isRecording }
            .map { (state, isRecording) -> Triple(state, profiles.activeRef(prefs, auto), isRecording) }
            .distinctUntilChanged()
            .collect { (state, profile, isRecording) ->
                val percent = state.batteryPercent ?: return@collect
                if (!isRecording) {
                    // Коли запис увімкнуть знову, попередній проміжок лишиться невідомим.
                    isStart = true
                    show(textFor(state, percent))
                    return@collect
                }
                val charge = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                runCatching {
                    history.add(
                        BatterySample(
                            System.currentTimeMillis(), percent, state.isCharging, state.isScreenOn, profile,
                            chargeMah = BatteryHistory.chargeMah(charge, percent), isStart = isStart
                        )
                    )
                }.onSuccess {
                    isStart = false
                    show(textFor(state, percent))
                }.onFailure {
                    Log.w(TAG, "Unable to save battery history", it)
                    show(getString(R.string.battery_not_saved))
                }
            }
    }

    private fun textFor(state: DeviceState, percent: Int) =
        "$percent% · ${getString(if (state.isCharging) R.string.battery_charging else R.string.battery_on_battery)}"

    /** Після зупинки мовчимо: сповіщення лишилося б висіти без служби. */
    @Synchronized
    private fun show(text: String) {
        if (isDestroyed || text == shownText) return
        shownText = text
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
            .setSmallIcon(R.drawable.ic_battery_history)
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
        isAlive = false
        _running.value = false
        _limitRejected.value = false
        scope.cancel()
        notifications.cancel(NOTIFICATION_ID)
        val app = applicationContext
        if (RootManager.rootState == true) CoroutineScope(Dispatchers.IO).launch { releaseCharge(app) }
    }
}
