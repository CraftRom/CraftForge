package com.craftforge.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.DeviceStateWatcher
import com.craftforge.app.util.ForegroundApp
import com.craftforge.app.util.RateRules
import com.craftforge.app.util.RefreshRates
import com.craftforge.app.util.ServiceLog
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
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Змінює частоту екрана під застосунок, який зараз на ньому. Root не потрібен, досить Shizuku. */
class RefreshRateService : Service() {

    companion object {
        private const val TAG = "RefreshRateService"
        private const val CHANNEL_ID = "craftforge_refresh_rate"
        private const val NOTIFICATION_ID = 1003
        private const val RETRY_MS = 60_000L

        @Volatile
        private var isAlive = false

        fun setRules(context: Context, rules: RateRules): Boolean {
            val rates = RefreshRates.get(context)
            rates.setRules(rules)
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
            isAlive || !RefreshRates.get(context).rules.value.isActive || send(context) { context.startForegroundService(it) }

        /** Служба зникла, не повернувши частоти; викликати поза головним потоком. */
        fun cleanUp(context: Context) {
            val rates = RefreshRates.get(context)
            if (!isAlive && rates.isChanged && !rates.rules.value.isActive) rates.restore()
        }

        private fun send(context: Context, action: (Intent) -> Unit): Boolean =
            runCatching { action(Intent(context, RefreshRateService::class.java)) }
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

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.rate_title), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION_ID, notification(shownText.ifEmpty { getString(R.string.rate_system) }))
        } catch (e: Exception) {
            Log.e(TAG, "startForeground rejected", e)
            ServiceLog.open(this).add(TAG, e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!RefreshRates.get(this).rules.value.isActive) {
            // Із номером: правила могли щойно ввімкнути знову, і та команда вже в дорозі.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        isAlive = true
        if (job == null) job = scope.launch { keepSwitching() }
        return START_STICKY
    }

    private suspend fun keepSwitching() {
        while (true) {
            try {
                RateEngine(RefreshRates.get(this), apps(), ShizukuAccess.state) { rate, ok ->
                    show(
                        when {
                            !ok -> getString(R.string.rate_no_access)
                            rate == null -> getString(R.string.rate_system)
                            else -> getString(R.string.rate_value, rate)
                        }
                    )
                }.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            }
            delay(RETRY_MS)
        }
    }

    /** З вимкненим екраном не питаємо: лишається останній застосунок. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun apps(): Flow<String?> = DeviceStateWatcher(this, flowOf()).powerStates().map { it.isScreenOn }.distinctUntilChanged()
        .flatMapLatest { if (it) ForegroundApp.watch(this) else emptyFlow() }

    @Synchronized
    private fun show(text: String) {
        if (isDestroyed || text == shownText) return
        shownText = text
        notifications.notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle(getString(R.string.rate_title))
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
        runCatching { CrashLog.open(this).add("RefreshRateService\n${error.stackTraceToString()}") }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        synchronized(this) { isDestroyed = true }
        isAlive = false
        scope.cancel()
        notifications.cancel(NOTIFICATION_ID)
        val rates = RefreshRates.get(this)
        CoroutineScope(Dispatchers.IO + CrashLog.handler(TAG)).launch { if (!isAlive) rates.restore() }
    }
}

/** @param access подія про зміну прав: після відмови пробуємо ще раз. */
internal class RateEngine(
    private val rates: RefreshRates,
    private val apps: Flow<String?>,
    private val access: Flow<Any>,
    private val settleMs: Long = 300,
    private val onSwitched: (rate: Int?, ok: Boolean) -> Unit = { _, _ -> }
) {
    suspend fun run() = combine(rates.rules, apps, access) { rules, app, state -> (if (rules.enabled) rules.apps[app] else null) to state }
        .distinctUntilChanged()
        .collectLatest { (rate, _) ->
            // Під час переходу між застосунками на мить з'являється робочий стіл.
            delay(settleMs)
            withContext(NonCancellable) { onSwitched(rate, if (rate == null) rates.restore() else rates.set(rate)) }
        }
}
