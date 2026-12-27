package com.craftforge.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.widget.RemoteViews
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.util.BatteryNow
import java.util.Date

class StatusWidget : SharedWidget() {
    companion object {
        internal const val ACTION_REFRESH = "com.craftforge.app.REFRESH_WIDGET"

        internal fun views(context: Context, battery: BatteryNow?, memory: Reading? = Metric.MEMORY.safeRead(context)): RemoteViews {
            val used = memory?.percent()?.let { "${100 - it}%" }
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val refresh = PendingIntent.getBroadcast(
                context, 0, Intent(context, StatusWidget::class.java).setAction(ACTION_REFRESH), PendingIntent.FLAG_IMMUTABLE
            )
            return RemoteViews(context.packageName, R.layout.widget_status).apply {
                fun show(id: Int, value: String?) {
                    setTextViewText(id, value ?: context.getString(R.string.widget_empty))
                    // «—» TalkBack читає як «тире».
                    setContentDescription(id, if (value == null) context.getString(R.string.widget_no_data) else null)
                }
                show(R.id.widget_battery, battery?.percent?.let { "$it%" })
                show(R.id.widget_temperature, battery?.temperatureC?.let { "%.1f°C".format(it) })
                show(R.id.widget_memory, used)
                setTextViewText(R.id.widget_updated, context.getString(R.string.widget_updated, DateFormat.getTimeFormat(context).format(Date())))
                setOnClickPendingIntent(R.id.widget_root, open)
                setOnClickPendingIntent(R.id.widget_refresh, refresh)
            }
        }
    }
}
