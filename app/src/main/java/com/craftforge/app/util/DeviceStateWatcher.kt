package com.craftforge.app.util

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import androidx.core.content.ContextCompat
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.take

/** Стан, від якого залежать автоматичні профілі. Самі по собі ці спостереження пристрій не будять. */
class DeviceStateWatcher(
    private val context: Context,
    private val rules: Flow<AutoRules>,
    /** Викликається просто в приймачі: щойно він завершиться, процесор може заснути. */
    private val onScreenOff: () -> Unit = {}
) {

    @OptIn(ExperimentalCoroutinesApi::class)
    fun states(): Flow<DeviceState> = channelFlow {
        // Обидві гілки мають отримувати події з одного приймача, особливо ACTION_SCREEN_OFF.
        val power = rules.map(::needsOf).distinctUntilChanged()
            // Без таких правил вистачить одного стану: чекати на події, які нічого не змінять, — марно витрачати заряд.
            .flatMapLatest { if (it.power) powerStates(it.temperature, it.battery) else powerStates(withBattery = false).take(1) }
            .shareIn(this, SharingStarted.Eagerly, replay = 1)
        val needsApp = combine(rules, power) { rules, state -> rules.enabled && rules.apps.isNotEmpty() && state.isScreenOn }
        val app = needsApp.distinctUntilChanged()
            // Порожній потік лишає останнє значення: після вмикання екрана профіль не блимає.
            .flatMapLatest { if (it) ForegroundApp.watch(context) else emptyFlow() }
            .onStart { emit(null) }
        val minutes = rules.map { it.enabled && it.time != null }.distinctUntilChanged()
            .flatMapLatest { if (it) minutes() else flowOf(null) }
        combine(power, app.distinctUntilChanged(), minutes) { state, name, minute -> state.copy(app = name, minute = minute) }
            .distinctUntilChanged().collect { send(it) }
    }

    private data class Needs(val power: Boolean, val battery: Boolean, val temperature: Boolean)

    private fun needsOf(rules: AutoRules): Needs {
        val temperature = rules.enabled && rules.hot != null
        val battery = temperature || (rules.enabled && (rules.lowBattery != null || rules.charging != null))
        return Needs(battery || (rules.enabled && (rules.screenOff != null || rules.apps.isNotEmpty())), battery, temperature)
    }

    /** Лише вмикання й вимикання екрана. */
    fun screenStates(): Flow<Boolean> = powerStates(withBattery = false).map { it.isScreenOn }.distinctUntilChanged()

    /** Телефон, що спить, це не будить: пропущену хвилину система надішле, щойно він прокинеться. */
    private fun minutes(): Flow<Int> = callbackFlow {
        fun send() { trySend(Calendar.getInstance().run { get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE) }) }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = send()
        }
        val filter = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        send()
        awaitClose { context.unregisterReceiver(receiver) }
    }.conflate()

    /**
     * @param withTemperature вона змінюється часто, а історія батареї записує кожну зміну стану.
     * @param withBattery false — лише екран: про батарею система повідомляє щокілька секунд, навіть коли змінилася сама напруга.
     */
    fun powerStates(withTemperature: Boolean = false, withBattery: Boolean = true): Flow<DeviceState> = callbackFlow {
        val power = context.getSystemService(PowerManager::class.java)
        var battery: Intent? = null
        fun send() {
            trySend(
                DeviceState(
                    isScreenOn = power.isInteractive,
                    isCharging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
                    batteryPercent = battery?.levelPercent(),
                    temperatureC = if (withTemperature) battery?.let(BatteryNow::from)?.temperatureC else null
                )
            )
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_BATTERY_CHANGED -> battery = intent
                    Intent.ACTION_SCREEN_OFF -> onScreenOff()
                }
                send()
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            if (withBattery) addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        battery = ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED).takeIf { withBattery }
        send()
        awaitClose { context.unregisterReceiver(receiver) }
    }.conflate()
}

/** Застосунок на екрані за статистикою використання; доступ до неї користувач дає в налаштуваннях системи. */
class ForegroundApp(private val context: Context) {

    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private var last: String? = null
    private var lastClass: String? = null
    private var checkedAt = 0L

    private fun reset() {
        last = null
        lastClass = null
        checkedAt = 0L
    }

    internal fun current(now: Long = System.currentTimeMillis()): String? {
        if (!hasAccess(context)) {
            reset()
            return null
        }
        // Годинник могли перевести назад, а давніх подій система вже не зберігає.
        if (now < checkedAt || now - checkedAt > KEEP_MS) reset()
        // Події ж система записує з невеликим запізненням.
        val from = if (checkedAt > 0) checkedAt - OVERLAP_MS else now - FIRST_LOOK_MS
        val events = runCatching { usage.queryEvents(from, now) }.getOrNull() ?: return last
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) {
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    last = event.packageName
                    lastClass = event.className
                }
                // Стара Activity може закритися вже після відкриття іншої в тому самому застосунку.
                UsageEvents.Event.ACTIVITY_PAUSED -> if (last == event.packageName && lastClass == event.className) {
                    last = null
                    lastClass = null
                }
            }
        }
        checkedAt = now
        return last
    }

    companion object {
        private const val POLL_MS = 2_000L

        /** Доступ дають зрідка, тож без нього питати щодві секунди нема чого. */
        private const val NO_ACCESS_POLL_MS = 10_000L
        private const val OVERLAP_MS = 5_000L
        private const val FIRST_LOOK_MS = 3_600_000L
        private const val KEEP_MS = 24 * 3_600_000L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var shared: Pair<Context, Flow<String?>>? = null

        /** Автопрофілі й частота екрана слухають одне опитування; без слухачів воно зупиняється. */
        @Synchronized
        fun watch(context: Context): Flow<String?> {
            val app = context.applicationContext
            shared?.takeIf { it.first === app }?.let { return it.second }
            // Один на всі запуски: інакше після кожного вмикання екрана довелося б знову читати події за годину.
            val reader = ForegroundApp(app)
            val apps = flow {
                while (true) {
                    // Помилка зупинила б спільне опитування, і слухачі більше нічого не отримали б.
                    val hasAccess = runCatching { hasAccess(app) }.getOrDefault(false)
                    emit(if (hasAccess) runCatching { reader.current() }.getOrNull() else null)
                    delay(if (hasAccess) POLL_MS else NO_ACCESS_POLL_MS)
                }
            }.shareIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
            shared = app to apps
            return apps
        }

        fun hasAccess(context: Context): Boolean =
            context.getSystemService(AppOpsManager::class.java)
                .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }
}
