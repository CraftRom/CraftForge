package com.craftforge.app.widget

import android.app.ActivityManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.text.format.DateFormat
import android.text.format.Formatter
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.LayoutRes
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.data.suspendedMs
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MemoryWidget : MetricWidget(Metric.MEMORY)
class StorageWidget : MetricWidget(Metric.STORAGE)
class SleepWidget : MetricWidget(Metric.SLEEP)

internal data class Reading(val amount: Long, val total: Long) {
    fun percent(): Int? = if (total > 0 && amount in 0..total) {
        (amount * 100.0 / total).roundToInt()
    } else null
}

internal enum class Metric(@param:LayoutRes val layout: Int, val provider: Class<out MetricWidget>) {
    MEMORY(R.layout.widget_memory, MemoryWidget::class.java),
    STORAGE(R.layout.widget_storage, StorageWidget::class.java),
    SLEEP(R.layout.widget_sleep, SleepWidget::class.java);

    fun read(context: Context): Reading? = when (this) {
        MEMORY -> context.getSystemService(ActivityManager::class.java)?.let { manager ->
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            Reading(info.availMem, info.totalMem)
        }
        STORAGE -> StatFs(Environment.getDataDirectory().path).run { Reading(availableBytes, totalBytes) }
        SLEEP -> {
            val elapsed = SystemClock.elapsedRealtime()
            Reading(suspendedMs(elapsed, SystemClock.uptimeMillis()), elapsed)
        }
    }

    fun views(context: Context, reading: Reading?): RemoteViews {
        val percent = reading?.percent()
        val value = when {
            reading == null || percent == null -> context.getString(R.string.widget_empty)
            this == SLEEP -> context.getString(R.string.value_duration_hours, reading.amount / 3600000, reading.amount / 60000 % 60)
            else -> Formatter.formatShortFileSize(context, reading.amount)
        }
        val refresh = Intent(context, provider).setAction(StatusWidget.ACTION_REFRESH)
        val open = Intent(context, MainActivity::class.java)
        return RemoteViews(context.packageName, layout).apply {
            setTextViewText(R.id.widget_value, value)
            setTextViewText(R.id.widget_share, percent?.let { "$it%" }.orEmpty())
            setViewVisibility(R.id.widget_bar, if (percent == null) View.INVISIBLE else View.VISIBLE)
            setProgressBar(R.id.widget_bar, 100, percent ?: 0, false)
            val time = DateFormat.getTimeFormat(context).format(Date())
            setTextViewText(R.id.widget_time, time)
            setContentDescription(R.id.widget_time, context.getString(R.string.widget_updated, time))
            setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
            setOnClickPendingIntent(R.id.widget_refresh, PendingIntent.getBroadcast(context, 0, refresh, PendingIntent.FLAG_IMMUTABLE))
        }
    }

    fun update(context: Context) {
        try {
            updateInstalled(context)
        } catch (e: RuntimeException) {
            Log.w("MetricWidget", "Cannot update $name", e)
        }
    }

    private fun updateInstalled(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val component = ComponentName(context, provider)
        if (manager.getAppWidgetIds(component).isEmpty()) return
        val reading = try {
            read(context)
        } catch (e: RuntimeException) {
            Log.w("MetricWidget", "Cannot read $name", e)
            null
        }
        manager.updateAppWidget(component, views(context, reading))
    }
}

abstract class MetricWidget internal constructor(private val metric: Metric) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == StatusWidget.ACTION_REFRESH) refresh(context) else super.onReceive(context, intent)
    }

    private fun refresh(context: Context) {
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                metric.update(app)
            } finally {
                pending?.finish()
            }
        }
    }
}
