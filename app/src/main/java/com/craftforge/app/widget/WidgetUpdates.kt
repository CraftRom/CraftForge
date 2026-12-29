package com.craftforge.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import com.craftforge.app.util.BatteryNow
import com.craftforge.app.util.CrashLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ChargeChartWidget : SizedWidget()
class ProfileDrainWidget : SizedWidget()

abstract class SharedWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            StatusWidget.ACTION_REFRESH -> dispatch(context, Refresh.MANUAL)
            WidgetUpdates.TICK -> dispatch(context, Refresh.PERIODIC)
            // Час і назви у віджетах уже не відповідають телефону.
            Intent.ACTION_LOCALE_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> dispatch(context, Refresh.CHANGED)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> dispatch(context, Refresh.RESTORE)
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = dispatch(context, Refresh.ADDED)
    override fun onDisabled(context: Context) = dispatch(context, Refresh.RESTORE)

    /** Кнопка та нова копія стосуються лише свого віджета. */
    internal fun dispatch(context: Context, reason: Refresh) {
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

/** Графік малюємо точно під розмір віджета, тож після зміни розміру — знову. */
abstract class SizedWidget : SharedWidget() {
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = dispatch(context, Refresh.ADDED)
}

/** Дані змінилися через користувача чи систему ([CLEARED], [CHANGED]) або просто минув час. */
internal enum class Refresh { ADDED, RESTORE, MANUAL, PERIODIC, BATTERY, OPEN, CLEARED, CHANGED }

/**
 * Вирішує, чи варто оновлювати зараз. Телефон заради віджетів не будимо: таймер спрацьовує, лише коли він і так не спить.
 */
internal class RefreshGate {
    private var last: Long? = null

    fun allow(reason: Refresh, interactive: Boolean, isSaving: Boolean, now: Long): Boolean {
        val pause = when (reason) {
            Refresh.RESTORE -> return false
            Refresh.CLEARED, Refresh.CHANGED, Refresh.ADDED, Refresh.MANUAL -> return true
            // Зрідка оновлюємо й з вимкненим екраном, щоб після ночі не показати вчорашніх даних.
            Refresh.PERIODIC -> if (!interactive) DARK_MS else if (isSaving) SAVING_MS else PERIODIC_MS
            Refresh.BATTERY, Refresh.OPEN -> if (interactive) MIN_MS else return false
        }
        return last?.let { now - it >= pause } ?: true
    }

    fun completed(now: Long) { last = now }

    private companion object {
        const val MIN_MS = 60_000L

        /** Служба історії вже могла оновити віджети щойно: тоді таймеру робити нічого. */
        const val PERIODIC_MS = 10 * 60_000L
        const val SAVING_MS = 30 * 60_000L
        const val DARK_MS = 55 * 60_000L
    }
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
        val power = app.getSystemService(PowerManager::class.java)
        val interactive = power?.isInteractive == true
        val isSaving = power?.isPowerSaveMode == true
        val now = SystemClock.elapsedRealtime()
        val accepted = requests.filter { gate.allow(it.reason, interactive, isSaving, now) }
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

        val source = Source(app)
        for ((provider, ids) in installed) {
            if (!isEvery && accepted.none { it.only == provider }) continue
            // Невдача з однією копією не повинна зупиняти решту.
            ids.groupBy { if (SizedWidget::class.java.isAssignableFrom(provider)) size(manager, it) else null }.forEach { (size, same) ->
                try {
                    manager.updateAppWidget(same.toIntArray(), source.views(provider, size))
                } catch (e: Exception) {
                    CrashLog.record("Widget ${provider.simpleName}", e)
                }
            }
        }
        // Redrawing one widget must not delay the next shared pass for the others.
        if (isEvery) gate.completed(SystemClock.elapsedRealtime())
    }

    /** Кожне джерело читаємо не більше разу за прохід і лише тоді, коли його показує хоч один віджет. */
    private class Source(private val app: Context) {
        val memory by lazy { Metric.MEMORY.safeRead(app) }
        val battery by lazy { BatteryNow.read(app) }
        val history by lazy { WidgetHistory.read(app) }

        fun views(provider: Class<out SharedWidget>, size: SizeF?): RemoteViews = when (provider) {
            StatusWidget::class.java -> StatusWidget.views(app, battery, memory)
            ChargeChartWidget::class.java -> history.chart(app, battery, size ?: WidgetHistory.DEFAULT_SIZE)
            ProfileDrainWidget::class.java -> history.profiles(app, size ?: WidgetHistory.DEFAULT_SIZE)
            else -> Metric.entries.first { it.provider == provider }.let { it.views(app, if (it == Metric.MEMORY) memory else it.safeRead(app)) }
        }
    }

    /** Розмір у звичайному, вертикальному положенні; дехто з лаунчерів його не повідомляє. */
    private fun size(manager: AppWidgetManager, id: Int): SizeF? {
        val options = manager.getAppWidgetOptions(id) ?: return null
        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        return if (width > 0 && height > 0) SizeF(width.toFloat(), height.toFloat()) else null
    }
}
