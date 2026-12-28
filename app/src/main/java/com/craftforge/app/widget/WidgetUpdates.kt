package com.craftforge.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.craftforge.app.util.BatteryNow
import com.craftforge.app.util.CrashLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ChargeChartWidget : SharedWidget()
class ProfileDrainWidget : SharedWidget()

abstract class SharedWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            StatusWidget.ACTION_REFRESH -> dispatch(context, Refresh.MANUAL)
            WidgetUpdates.TICK -> dispatch(context, Refresh.PERIODIC)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> dispatch(context, Refresh.RESTORE)
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = dispatch(context, Refresh.ADDED)
    override fun onDisabled(context: Context) = dispatch(context, Refresh.RESTORE)

    /** Кнопка та нова копія стосуються лише свого віджета. */
    private fun dispatch(context: Context, reason: Refresh) {
        val only = javaClass.takeIf { reason == Refresh.MANUAL || reason == Refresh.ADDED }
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(WidgetUpdates.background + CrashLog.handler("Widgets")).launch {
            try {
                WidgetUpdates.refresh(app, reason, only)
            } finally {
                pending?.finish()
            }
        }
    }
}

internal enum class Refresh { ADDED, RESTORE, MANUAL, PERIODIC, BATTERY, OPEN, CLEARED }

internal class RefreshGate {
    private var last: Long? = null

    fun allow(reason: Refresh, interactive: Boolean, now: Long): Boolean {
        if (reason == Refresh.RESTORE) return false
        if (reason == Refresh.CLEARED || reason == Refresh.ADDED || reason == Refresh.MANUAL) return true
        if (!interactive) return false
        return last?.let { now - it >= 60_000L } ?: true
    }

    fun completed(now: Long) { last = now }
}

/** One non-wakeup alarm and one serialized pass for the installed widgets, including copies. */
internal object WidgetUpdates {
    const val TICK = "com.craftforge.app.WIDGET_TICK"

    /** Змінюють лише тести: створення віджета теж запускає оновлення, і воно не має спізнюватися. */
    @Volatile
    var background: CoroutineDispatcher = Dispatchers.IO

    private val gate = RefreshGate()
    private val providers = Metric.entries.map { it.provider } + listOf(
        StatusWidget::class.java, ChargeChartWidget::class.java, ProfileDrainWidget::class.java
    )

    private fun schedule(context: Context, enabled: Boolean, reset: Boolean) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, StatusWidget::class.java).setAction(TICK)
        val existing = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if (!enabled) {
            existing?.let { alarms.cancel(it); it.cancel() }
        } else if (existing == null || reset) {
            val operation = existing ?: PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            val interval = AlarmManager.INTERVAL_FIFTEEN_MINUTES
            alarms.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + interval, interval, operation)
        }
    }

    private data class Request(val reason: Refresh, val only: Class<out SharedWidget>?)

    private val waiting = mutableSetOf<Request>()

    /**
     * Requests that arrive during a pass are merged into the next one. Returns after its own request is handled.
     *
     * @param only the single provider to redraw; null means every installed one.
     */
    fun refresh(context: Context, reason: Refresh, only: Class<out SharedWidget>? = null) {
        synchronized(waiting) { waiting += Request(reason, only) }
        synchronized(this) {
            val requests = synchronized(waiting) { waiting.toList().also { waiting.clear() } }
            if (requests.isEmpty()) return
            try {
                refreshInstalled(context.applicationContext, requests)
            } catch (e: Exception) {
                Log.w("WidgetUpdates", "Cannot refresh widgets", e)
            }
        }
    }

    private fun refreshInstalled(app: Context, requests: List<Request>) {
        val interactive = app.getSystemService(PowerManager::class.java)?.isInteractive == true
        val now = SystemClock.elapsedRealtime()
        val accepted = requests.filter { gate.allow(it.reason, interactive, now) }
        val isEvery = accepted.any { it.only == null }
        val allowed = accepted.isNotEmpty()
        val reasons = requests.map { it.reason }
        val reconcile = reasons.any { it == Refresh.RESTORE || it == Refresh.ADDED || it == Refresh.OPEN }
        if (!allowed && !reconcile) return
        val manager = AppWidgetManager.getInstance(app) ?: return
        val installed = providers.associateWith { manager.getAppWidgetIds(ComponentName(app, it)) }
            .filterValues { it.isNotEmpty() }
        if (reconcile || installed.isEmpty()) schedule(app, installed.isNotEmpty(), Refresh.RESTORE in reasons)
        if (installed.isEmpty()) {
            gate.completed(SystemClock.elapsedRealtime())
            return
        }
        if (!allowed) return

        val memory by lazy { Metric.MEMORY.safeRead(app) }
        val battery by lazy { BatteryNow.read(app) }
        val history by lazy { WidgetHistory.read(app) }
        for ((provider, ids) in installed) {
            if (!isEvery && accepted.none { it.only == provider }) continue
            try {
                val views = when (provider) {
                    StatusWidget::class.java -> StatusWidget.views(app, battery, memory)
                    ChargeChartWidget::class.java -> history.chart(app, battery)
                    ProfileDrainWidget::class.java -> history.profiles(app)
                    else -> {
                        val metric = Metric.entries.first { it.provider == provider }
                        metric.views(app, if (metric == Metric.MEMORY) memory else metric.safeRead(app))
                    }
                }
                manager.updateAppWidget(ids, views)
            } catch (e: Exception) {
                Log.w("WidgetUpdates", "Cannot update ${provider.simpleName}", e)
            }
        }
        // Redrawing one widget must not delay the next shared pass for the others.
        if (isEvery) gate.completed(SystemClock.elapsedRealtime())
    }
}
