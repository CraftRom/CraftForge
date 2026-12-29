package com.craftforge.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.SpannableString
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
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
import com.craftforge.app.util.ProfileDrain
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class WidgetHistory(
    private val period: BatteryPeriod,
    private val recording: Boolean
) {
    private val samples = period.samples
    private val now = period.to

    companion object {
        internal const val MAX_PROFILES = 20

        /** Менший розмір, ніж дозволяє віджет: його Android бере, коли інший не вміщується. */
        private val SMALL = SizeF(230f, 158f)

        /** Заголовок і час оновлення, а нижче — місце, з якого блок профілю читається краще за рядок списку. */
        private const val FRAME_DP = 72f
        private const val BLOCK_DP = 80f

        /** Висота єдиного профілю над графіком і найменша висота віджета, у якій вони вміщуються обоє. */
        private const val SINGLE_DP = 92f
        private const val GRAPH_FROM_DP = 250f

        /** Найбільше точок у картинці: разом із нею вигляд має пройти до лаунчера. */
        private const val MAX_PIXELS = 400_000f
        private const val LABELS_DP = 20f
        private const val GRID = 0x40808080

        /** Поки лаунчер не повідомив справжнього розміру. */
        internal val DEFAULT_SIZE = SizeF(320f, 180f)

        /** Вищих віджетів майже не буває, а кожен вигляд збільшує посилку для лаунчера. */
        private const val MAX_BLOCKS = 4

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

    private fun legend(app: Context): CharSequence {
        val labels = listOf(R.string.battery_on_battery, R.string.battery_charging, R.string.battery_screen_on)
        // Нерозривні пропуски: рядок переноситься між пунктами, а не між кружечком і назвою.
        val legend = SpannableString(labels.joinToString("   ") { "● ${app.getString(it)}".replace(' ', '\u00a0') })
        var start = 0
        COLORS.forEach { color ->
            val dot = legend.indexOf('●', start)
            legend.setSpan(ForegroundColorSpan(color), dot, dot + 1, 0)
            start = dot + 1
        }
        return legend
    }

    fun chart(app: Context, battery: BatteryNow? = BatteryNow.read(app), size: SizeF = DEFAULT_SIZE): RemoteViews {
        val views = base(app, true, samples.isEmpty())
        val level = battery?.percent?.let { "$it%" }
        views.setTextViewText(R.id.widget_level, level ?: app.getString(R.string.widget_empty))
        views.setContentDescription(R.id.widget_level, if (level == null) app.getString(R.string.widget_no_data) else null)
        views.setTextViewText(R.id.widget_legend, legend(app))
        views.setViewVisibility(R.id.widget_legend, if (samples.isEmpty()) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_from, if (samples.isEmpty()) View.INVISIBLE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_middle, if (samples.isEmpty()) View.INVISIBLE else View.VISIBLE)
        if (samples.isEmpty()) return views
        views.setTextViewText(R.id.widget_from, moment(app, now - BatteryHistory.DAY_MS))
        views.setTextViewText(R.id.widget_middle, moment(app, now - BatteryHistory.DAY_MS / 2))
        views.setContentDescription(R.id.widget_graph, summary(app))
        views.setImageViewBitmap(R.id.widget_graph, graph(app, (size.width - 28f).coerceAtLeast(100f), (size.height - 98f).coerceAtLeast(40f)))
        return views
    }

    /**
     * Уздовж завжди доба, а перерву в записі не з'єднуємо.
     *
     * @param width розмір місця для графіка в dp: розтягнута картинка була б розмита, а лінії — різної товщини.
     */
    private fun graph(app: Context, width: Float, height: Float): Bitmap {
        val density = app.resources.displayMetrics.density
        val scale = minOf(density, sqrt(MAX_PIXELS / (width * height)))
        val image = createBitmap((width * scale).roundToInt(), (height * scale).roundToInt())
        val canvas = Canvas(image).apply { scale(image.width / width, image.height / height) }
        val top = 5f
        val bottom = height - 10f
        val right = width - LABELS_DP
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; textAlign = Paint.Align.RIGHT; strokeCap = Paint.Cap.ROUND }
        fun x(time: Long) = 2f + (right - 4f) * (1f - (now - time).toFloat() / BatteryHistory.DAY_MS)
        fun y(percent: Int) = bottom - (bottom - top) * percent / 100
        for (percent in listOf(100, 50, 0)) {
            paint.color = GRID
            paint.strokeWidth = 1f
            canvas.drawLine(0f, y(percent), right, y(percent), paint)
            paint.color = COLORS[2]
            canvas.drawText("$percent", width, y(percent) + 3.5f, paint)
        }
        paint.color = GRID
        x(now - BatteryHistory.DAY_MS / 2).let { canvas.drawLine(it, top, it, bottom, paint) }
        // Підкладку малюємо раніше за лінії, щоб сусідній відрізок їх не перекривав, і без згладжування: воно лишало б шви.
        paint.isAntiAlias = false
        val spans = samples.zipWithNext().filterNot { (_, to) -> to.isStart }
        fun color(from: BatterySample) = COLORS[if (from.isCharging) 1 else 0]
        spans.forEach { (from, to) ->
            paint.color = ColorUtils.setAlphaComponent(color(from), 46)
            canvas.drawPath(Path().apply {
                moveTo(x(from.timeMs), bottom)
                lineTo(x(from.timeMs), y(from.percent))
                lineTo(x(to.timeMs), y(to.percent))
                lineTo(x(to.timeMs), bottom)
                close()
            }, paint)
        }
        paint.isAntiAlias = true
        spans.forEach { (from, to) ->
            paint.color = color(from)
            paint.strokeWidth = 2f
            canvas.drawLine(x(from.timeMs), y(from.percent), x(to.timeMs), y(to.percent), paint)
            if (from.isScreenOn) {
                paint.color = COLORS[2]
                paint.strokeWidth = 3f
                canvas.drawLine(x(from.timeMs), height - 3f, x(to.timeMs), height - 3f, paint)
            }
        }
        samples.lastOrNull()?.let {
            paint.color = color(it)
            canvas.drawCircle(x(it.timeMs), y(it.percent), 3f, paint)
        }
        return image
    }

    /** Коли профілів мало, список лишав би порожнечу, тож на достатній висоті вони займають її всю. */
    fun profiles(app: Context, size: SizeF = DEFAULT_SIZE): RemoteViews {
        val count = period.drain.size
        if (count !in 1..MAX_BLOCKS) return list(app)
        // Один вміщується й у найменший віджет, а у вищому лишає місце ще й для графіка.
        if (count == 1) return RemoteViews(mapOf(SMALL to blocks(app), SizeF(SMALL.width, GRAPH_FROM_DP) to blocks(app).apply {
            setViewLayoutHeight(R.id.widget_blocks, SINGLE_DP, TypedValue.COMPLEX_UNIT_DIP)
            setViewVisibility(R.id.widget_extra, View.VISIBLE)
            setImageViewBitmap(R.id.widget_graph, graph(app, (size.width - 28f).coerceAtLeast(100f), (0.9f * (size.height - FRAME_DP - SINGLE_DP) - 28f).coerceAtLeast(40f)))
            setContentDescription(R.id.widget_graph, summary(app))
            setTextViewText(R.id.widget_legend, legend(app))
        }))
        return RemoteViews(mapOf(SMALL to list(app), SizeF(SMALL.width, FRAME_DP + BLOCK_DP * count) to blocks(app)))
    }

    private fun peak(profiles: List<ProfileDrain>) = profiles.maxOfOrNull { maxOf(it.screenOn.perHour ?: 0.0, it.screenOff.perHour ?: 0.0) } ?: 0.0

    private fun title(app: Context, profile: ProfileDrain) = app.profileTitle(profile.profile).ifBlank { profile.profile }.take(80)

    private fun share(rate: Double?, peak: Double) = if (peak > 0 && rate != null) (100 * rate / peak).roundToInt() else 0

    private fun blocks(app: Context): RemoteViews {
        val views = base(app, chart = false, empty = false)
        views.setViewVisibility(R.id.widget_profiles, View.GONE)
        views.setViewVisibility(R.id.widget_blocks, View.VISIBLE)
        views.removeAllViews(R.id.widget_blocks)
        val peak = peak(period.drain)
        period.drain.forEach { profile ->
            val block = RemoteViews(app.packageName, R.layout.widget_profile_block)
            block.setTextViewText(R.id.widget_profile, title(app, profile))
            fun bind(drain: Drain, label: Int, text: Int, value: Int, bar: Int) {
                val rate = drain.perHour
                val note = if (rate == null) app.getString(R.string.battery_drain_little) else duration(app, drain.timeMs)
                block.setTextViewText(text, "${app.getString(label)}\n$note")
                block.setTextViewText(value, rate?.let { app.getString(R.string.widget_per_hour, "%.1f".format(it)) } ?: "—")
                block.setContentDescription(value, if (rate == null) app.getString(R.string.widget_no_data) else null)
                block.setProgressBar(bar, 100, share(rate, peak), false)
            }
            bind(profile.screenOn, R.string.battery_drain_on, R.id.widget_on, R.id.widget_on_rate, R.id.widget_on_bar)
            bind(profile.screenOff, R.string.battery_drain_off, R.id.widget_off, R.id.widget_off_rate, R.id.widget_off_bar)
            views.addView(R.id.widget_blocks, block)
        }
        return views
    }

    private fun list(app: Context): RemoteViews {
        // Bound the RemoteViews parcel for devices with many saved or deleted profiles.
        val profiles = period.drain.take(MAX_PROFILES)
        val views = base(app, false, profiles.isEmpty())
        val peak = peak(profiles)
        val items = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(2)
        profiles.forEachIndexed { index, profile ->
            val row = RemoteViews(app.packageName, R.layout.widget_profile_row)
            row.setTextViewText(R.id.widget_profile, title(app, profile))
            fun bind(drain: Drain, label: Int, text: Int, bar: Int) {
                val rate = drain.perHour
                val line = if (rate == null) app.getString(R.string.widget_pair, app.getString(label), app.getString(R.string.battery_drain_little))
                    else app.getString(R.string.widget_rate, app.getString(label), "%.1f".format(rate), duration(app, drain.timeMs))
                row.setTextViewText(text, line)
                row.setProgressBar(bar, 100, share(rate, peak), false)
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
