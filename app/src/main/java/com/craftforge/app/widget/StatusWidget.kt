package com.craftforge.app.widget

import android.app.ActivityManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.widget.RemoteViews
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.util.BatteryNow
import java.util.Date

/**
 * Батарея, температура й пам'ять на робочому столі. Оновлюється, коли відкрито застосунок або працює служба
 * батареї, а без них — раз на пів години: частіше Android віджети не оновлює.
 */
class StatusWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) update(context) else super.onReceive(context, intent)
    }

    companion object {
        internal const val ACTION_REFRESH = "com.craftforge.app.REFRESH_WIDGET"

        fun update(context: Context, battery: BatteryNow? = BatteryNow.read(context)) {
            val app = context.applicationContext
            // На частині пристроїв віджетів немає зовсім.
            val manager = AppWidgetManager.getInstance(app) ?: return
            val widget = ComponentName(app, StatusWidget::class.java)
            if (manager.getAppWidgetIds(widget).isNotEmpty()) manager.updateAppWidget(widget, views(app, battery))
        }

        internal fun views(context: Context, battery: BatteryNow?): RemoteViews {
            val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            val used = if (memory.totalMem > 0) "${(memory.totalMem - memory.availMem) * 100 / memory.totalMem}%" else "—"
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val refresh = PendingIntent.getBroadcast(
                context, 0, Intent(context, StatusWidget::class.java).setAction(ACTION_REFRESH), PendingIntent.FLAG_IMMUTABLE
            )
            return RemoteViews(context.packageName, R.layout.widget_status).apply {
                setTextViewText(R.id.widget_battery, battery?.percent?.let { "$it%" } ?: "—")
                setTextViewText(R.id.widget_temperature, battery?.temperatureC?.let { "%.1f°C".format(it) } ?: "—")
                setTextViewText(R.id.widget_memory, used)
                setTextViewText(R.id.widget_updated, context.getString(R.string.widget_updated, DateFormat.getTimeFormat(context).format(Date())))
                setOnClickPendingIntent(R.id.widget_root, open)
                setOnClickPendingIntent(R.id.widget_refresh, refresh)
            }
        }
    }
}
