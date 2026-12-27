package com.craftforge.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableString
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.ui.screens.profileTitle
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatteryNow
import com.craftforge.app.util.BatteryPeriod
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.Drain
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.roundToInt

internal class WidgetHistory(
    private val period: BatteryPeriod,
    private val recording: Boolean
) {
    private val samples = period.samples
    private val now = period.to

    companion object {
        internal const val MAX_PROFILES = 20

        /**
         * Від батареї, заряджання, екран. Картинка не змінюється разом із темою телефона, тож кожен колір має
         * бути помітним і на світлому, і на темному тлі.
         */
        internal val COLORS = listOf(0xff3f7fd6, 0xffa75fca, 0xff7d8088).map { it.toInt() }

        fun read(app: Context) = WidgetHistory(
            BatteryHistory.get(app).period(BatteryHistory.DAY_MS, BatteryHistoryService.isLastSampleCurrent), BatteryHistoryService.isRunning
        )
    }

    private fun base(app: Context, chart: Boolean, empty: Boolean): RemoteViews {
        val provider = if (chart) ChargeChartWidget::class.java else ProfileDrainWidget::class.java
        val refresh = Intent(app, provider).setAction(StatusWidget.ACTION_REFRESH)
        val open = PendingIntent.getActivity(app, 182, MainActivity.batteryHistoryIntent(app), PendingIntent.FLAG_IMMUTABLE)
        return RemoteViews(app.packageName, if (chart) R.layout.widget_chart else R.layout.widget_drain).apply {
            setOnClickPendingIntent(R.id.widget_root, open)
            setOnClickPendingIntent(R.id.widget_refresh, PendingIntent.getBroadcast(app, 0, refresh, PendingIntent.FLAG_IMMUTABLE))
            val updated = app.getString(R.string.widget_updated, DateFormat.getTimeFormat(app).format(Date(now)))
            setTextViewText(R.id.widget_updated, if (chart) moment(app, now)
                else app.getString(R.string.widget_pair, app.getString(R.string.battery_day), updated))
            setContentDescription(R.id.widget_updated, updated)
            setViewVisibility(R.id.widget_message, if (empty) View.VISIBLE else View.GONE)
            setTextViewText(R.id.widget_message, app.getString(if (recording) R.string.battery_drain_little else R.string.widget_enable_history))
            setViewVisibility(if (chart) R.id.widget_graph else R.id.widget_profiles, if (empty) View.GONE else View.VISIBLE)
        }
    }

    /** З днем тижня: початок і кінець доби припадають на ту саму годину. */
    private fun moment(app: Context, time: Long): String {
        val locale = app.resources.configuration.locales[0]
        val hours = if (DateFormat.is24HourFormat(app)) "Hm" else "hm"
        return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEE$hours"), locale).format(Date(time))
    }

    private fun duration(app: Context, ms: Long) = app.getString(R.string.value_duration_hours, ms / 3_600_000, ms / 60_000 % 60)

    /** Те саме, що видно на графіку, одним реченням для TalkBack. */
    private fun summary(app: Context): String {
        val spans = samples.zipWithNext().filterNot { (_, to) -> to.isStart }
        fun time(filter: (BatterySample) -> Boolean) = duration(app, spans.filter { filter(it.first) }.sumOf { (from, to) -> to.timeMs - from.timeMs })
        return app.getString(
            R.string.widget_chart_summary, samples.minOf { it.percent }, samples.maxOf { it.percent },
            time { it.isCharging }, time { it.isScreenOn }, time { true }
        )
    }

    fun chart(app: Context, battery: BatteryNow? = BatteryNow.read(app)): RemoteViews {
        val labels = listOf(R.string.battery_on_battery, R.string.battery_charging, R.string.battery_screen_on)
        // Нерозривні пропуски: рядок переноситься між пунктами, а не між кружечком і назвою.
        val legend = SpannableString(labels.joinToString("   ") { "● ${app.getString(it)}".replace(' ', '\u00a0') })
        var start = 0
        COLORS.forEach { color ->
            val dot = legend.indexOf('●', start)
            legend.setSpan(ForegroundColorSpan(color), dot, dot + 1, 0)
            start = dot + 1
        }
        val views = base(app, true, samples.isEmpty())
        val level = battery?.percent?.let { "$it%" } ?: "—"
        views.setTextViewText(R.id.widget_heading, app.getString(R.string.widget_pair, app.getString(R.string.battery_level), level))
        views.setTextViewText(R.id.widget_legend, legend)
        views.setViewVisibility(R.id.widget_legend, if (samples.isEmpty()) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_from, if (samples.isEmpty()) View.INVISIBLE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_middle, if (samples.isEmpty()) View.INVISIBLE else View.VISIBLE)
        if (samples.isEmpty()) return views
        views.setTextViewText(R.id.widget_from, moment(app, now - BatteryHistory.DAY_MS))
        views.setTextViewText(R.id.widget_middle, moment(app, now - BatteryHistory.DAY_MS / 2))
        views.setContentDescription(R.id.widget_graph, summary(app))

        // The horizontal axis always spans 24 hours. Never bridge a recording gap.
        val image = createBitmap(480, 144)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f; color = 0x60808080 }
        for (y in listOf(4f, 64f, 124f)) canvas.drawLine(0f, y, 480f, y, paint)
        canvas.drawLine(240f, 4f, 240f, 124f, paint)
        fun x(sample: BatterySample) = 4f + 472f * (1f - (now - sample.timeMs).toFloat() / BatteryHistory.DAY_MS)
        fun y(sample: BatterySample) = 124f - 1.2f * sample.percent
        var previous: BatterySample? = null
        fun draw(point: BatterySample) {
            val from = previous
            paint.strokeWidth = 4f
            paint.color = COLORS[if (from?.isCharging ?: point.isCharging) 1 else 0]
            if (from == null || point.isStart) {
                canvas.drawCircle(x(point), y(point), 3f, paint)
            } else {
                canvas.drawLine(x(from), y(from), x(point), y(point), paint)
                if (from.isScreenOn) {
                    paint.strokeWidth = 7f
                    paint.color = COLORS[2]
                    canvas.drawLine(x(from), 139f, x(point), 139f, paint)
                }
            }
            previous = point
        }
        samples.forEach(::draw)
        views.setImageViewBitmap(R.id.widget_graph, image)
        return views
    }

    fun profiles(app: Context): RemoteViews {
        // Bound the RemoteViews parcel for devices with many saved or deleted profiles.
        val profiles = period.drain.take(MAX_PROFILES)
        val views = base(app, false, profiles.isEmpty())
        val peak = profiles.maxOfOrNull { maxOf(it.screenOn.perHour ?: 0.0, it.screenOff.perHour ?: 0.0) } ?: 0.0
        val items = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(2)
        profiles.forEachIndexed { index, profile ->
            val row = RemoteViews(app.packageName, R.layout.widget_profile_row)
            row.setTextViewText(R.id.widget_profile, app.profileTitle(profile.profile).ifBlank { profile.profile }.take(80))
            fun bind(drain: Drain, label: Int, text: Int, bar: Int) {
                val minutes = drain.timeMs / 60_000
                val duration = app.getString(R.string.value_duration_hours, minutes / 60, minutes % 60)
                val rate = drain.perHour
                val line = if (rate == null) app.getString(R.string.widget_pair, app.getString(label), app.getString(R.string.battery_drain_little))
                    else app.getString(R.string.widget_rate, app.getString(label), "%.1f".format(rate), duration)
                row.setTextViewText(text, line)
                row.setProgressBar(bar, 100, if (peak > 0 && rate != null) (100 * rate / peak).roundToInt() else 0, false)
            }
            bind(profile.screenOn, R.string.battery_drain_on, R.id.widget_on, R.id.widget_on_bar)
            bind(profile.screenOff, R.string.battery_drain_off, R.id.widget_off, R.id.widget_off_bar)
            items.addItem(index.toLong(), row)
        }
        if (period.drain.size > profiles.size) {
            val note = RemoteViews(app.packageName, R.layout.widget_note_row)
            note.setTextViewText(R.id.widget_note, app.getString(R.string.widget_profiles_limit, profiles.size, period.drain.size))
            items.addItem(MAX_PROFILES.toLong(), note)
        }
        views.setRemoteAdapter(R.id.widget_profiles, items.build())
        return views
    }
}
