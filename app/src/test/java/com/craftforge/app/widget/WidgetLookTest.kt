package com.craftforge.app.widget

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.TextUtils
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ListView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.craftforge.app.R
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatteryNow
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.TweakProfiles
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Віджети на справжній розмітці: найменший і широкий розмір, обидві теми, звичайний шрифт і 150%. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetLookTest {
    private val app = RuntimeEnvironment.getApplication()
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    /** Каталог для знімків; без нього тест лише перевіряє. */
    private val shots = System.getenv("WIDGET_SHOTS")?.let { File(it).apply { mkdirs() } }

    /** 24 години з перервою запису: 10 год від батареї, 3 год заряджання. */
    private fun history(profile: (Int) -> String = { if (it < 30) TweakProfiles.STOCK else TweakProfiles.refOf("Гра") }): WidgetHistory {
        val samples = (0..48).map { i ->
            val percent = when { i < 20 -> 90 - 3 * i; i <= 26 -> 30 + (i - 20) * 10; else -> 90 - 2 * (i - 26) }
            BatterySample(now - 24 * hour + i * hour / 2, percent, i in 20..25, i % 5 == 0, profile(i), isStart = i == 36 || i == 0)
        }
        return WidgetHistory(BatteryHistory.period(samples, now - 24 * hour, now, true), true)
    }

    private fun context(font: Float = 1f, isNight: Boolean = false, language: String = "uk"): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply {
            fontScale = font
            setLocale(Locale.forLanguageTag(language))
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (isNight) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }).apply { setTheme(android.R.style.Theme_DeviceDefault_DayNight) }

    private fun show(context: Context, views: RemoteViews, width: Int, height: Int): View {
        val host = AppWidgetHostView(context)
        // Лаунчер так само вибирає вигляд за розміром.
        val sized = ReflectionHelpers.callInstanceMethod<RemoteViews>(
            views, "getRemoteViewsToApply", ClassParameter.from(Context::class.java, context), ClassParameter.from(SizeF::class.java, SizeF(width.toFloat(), height.toFloat()))
        )
        val view = sized.apply(context, host)
        fun spec(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * context.resources.displayMetrics.density).toInt(), View.MeasureSpec.EXACTLY)
        repeat(2) {
            view.measure(spec(width), spec(height))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        }
        return view
    }

    /** Рядки списку можна прогорнути, решта має вміститися повністю. */
    private fun checkTexts(name: String, view: View, bottom: Int = view.height) {
        if (view.visibility != View.VISIBLE || view is ListView) return
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) view.getChildAt(i).let { checkTexts(name, it, bottom - it.top) }
        } else if (view is TextView && view.text.isNotEmpty() && view.ellipsize != TextUtils.TruncateAt.END) {
            val label = "$name: «${view.text}»"
            val layout = view.layout
            assertTrue("$label takes ${layout.lineCount} lines", layout.lineCount <= view.maxLines)
            assertTrue("$label is cut by its height", layout.height <= view.height)
            assertTrue("$label is wider than its place", (0 until layout.lineCount).all { layout.getLineMax(it) <= view.width + 1 })
            assertTrue("$label is below the edge", view.height <= bottom)
        }
    }

    private fun save(name: String, view: View) {
        val dir = shots ?: return
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(image))
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `no text is cut at any size, font scale or language`() {
        val history = history()
        val empty = WidgetHistory(BatteryHistory.period(emptyList(), 0, now, false), false)
        for (language in listOf("uk", "en-US")) for (font in listOf(1f, 1.5f)) for (isNight in listOf(false, true)) {
            val context = context(font, isNight, language)
            fun check(name: String, views: RemoteViews, width: Int, height: Int) {
                val full = "$name-$width-$height-$language-$font-${if (isNight) "night" else "day"}"
                val view = show(context, views, width, height)
                save(full, view)
                checkTexts(full, view)
            }
            for ((width, height) in listOf(230 to 158, 380 to 200)) {
                check("chart", history.chart(context, BatteryNow(100, false, 31f), SizeF(width.toFloat(), height.toFloat())), width, height)
                check("chart-empty", empty.chart(context, null), width, height)
                check("drain", history.profiles(context), width, height)
            }
            val single = history { TweakProfiles.STOCK }
            for ((width, height) in listOf(230 to 158, 230 to 234, 230 to 250, 335 to 264, 335 to 400)) {
                check("drain-one", single.profiles(context, SizeF(width.toFloat(), height.toFloat())), width, height)
            }
            for ((width, height) in listOf(230 to 234, 335 to 264)) check("drain-two", history.profiles(context), width, height)
            for (width in listOf(180, 320)) check("status", StatusWidget.views(context, BatteryNow(100, false, 41.5f), Reading(1, 100)), width, 90)
            Metric.entries.forEach { metric ->
                val reading = if (metric == Metric.SLEEP) Reading(123 * hour + 45 * 60_000, 200 * hour) else Reading(107_400_000_000, 107_400_000_000)
                check(metric.name, metric.views(context, reading), 120, 116)
            }
        }
    }

    @Test
    fun `the picker shows sample data for every widget`() {
        val previews = mapOf(
            R.layout.widget_preview_status to (250 to 90), R.layout.widget_preview_chart to (250 to 158), R.layout.widget_preview_drain to (250 to 158),
            R.layout.widget_preview_memory to (120 to 116), R.layout.widget_preview_storage to (120 to 116), R.layout.widget_preview_sleep to (120 to 116)
        )
        val used = AppWidgetManager.getInstance(app).getInstalledProvidersForPackage(app.packageName, null).map { it.previewLayout }
        if (used.isNotEmpty()) assertEquals(previews.keys, used.toSet())
        fun texts(view: View): List<TextView> = if (view is ViewGroup) (0 until view.childCount).flatMap { texts(view.getChildAt(it)) } else listOfNotNull(view as? TextView)
        for (language in listOf("uk", "en-US")) for (isNight in listOf(false, true)) for ((layout, size) in previews) {
            val context = context(isNight = isNight, language = language)
            val name = "${app.resources.getResourceEntryName(layout)}-$language-${if (isNight) "night" else "day"}"
            val view = show(context, RemoteViews(app.packageName, layout), size.first, size.second)
            save(name, view)
            checkTexts(name, view)
            texts(view).forEach { assertTrue("$name: empty text", it.text.isNotBlank() && it.text.toString() != "—") }
        }
    }

    @Test
    fun `few profiles fill the whole widget`() {
        fun blocks(history: WidgetHistory, height: Int): ViewGroup? {
            val view = show(context(), history.profiles(context()), 335, height)
            val blocks = view.findViewById<ViewGroup>(R.id.widget_blocks)
            // Графік додаємо, лише коли профіль один і місце лишається.
            assertEquals(blocks.childCount == 1 && height >= 250, view.findViewById<View>(R.id.widget_extra).visibility == View.VISIBLE)
            assertEquals(blocks.visibility == View.VISIBLE, view.findViewById<View>(R.id.widget_profiles).visibility != View.VISIBLE)
            return blocks.takeIf { it.visibility == View.VISIBLE }
        }
        val one = history { TweakProfiles.STOCK }
        for (height in listOf(158, 264, 400)) blocks(one, height)!!.let { assertEquals(it.height, it.getChildAt(0).bottom) }
        val two = history()
        assertNull("too low for two blocks", blocks(two, 200))
        blocks(two, 264)!!.let {
            assertEquals(2, it.childCount)
            assertEquals(it.height, it.getChildAt(1).bottom)
        }
    }

    @Test
    fun `chart colors are visible in both themes`() {
        for (isNight in listOf(false, true)) {
            val background = context(isNight = isNight).getColor(R.color.widget_background)
            WidgetHistory.COLORS.forEach { color ->
                val contrast = ColorUtils.calculateContrast(color, background)
                assertTrue("${Integer.toHexString(color)}, night $isNight: $contrast", contrast >= 3)
            }
        }
    }

    @Test
    fun `chart is described with the same numbers it shows`() {
        val view = show(context(), history().chart(context(), BatteryNow(46, false, null)), 380, 200)
        assertEquals(
            "За 24 години заряд змінювався від 30% до 90%. Заряджання: 3 год 0 хв. Екран увімкнено: 4 год 30 хв. Записано: 23 год 30 хв.",
            view.findViewById<ImageView>(R.id.widget_graph).contentDescription.toString()
        )
        val axis = listOf(R.id.widget_from, R.id.widget_middle, R.id.widget_updated).map { view.findViewById<TextView>(it) }
        assertEquals(3, axis.map { it.text.toString() }.distinct().size)
        assertTrue(axis.last().contentDescription.startsWith("Оновлено о"))
    }

    @Test
    fun `a shortened list says so`() {
        fun last(count: Int): View {
            val list = show(context(), history { "own:$it".takeIf { _ -> it < count } ?: "own:0" }.profiles(context()), 380, 4000)
                .findViewById<ListView>(R.id.widget_profiles)
            assertEquals(minOf(count, 20) + if (count > 20) 1 else 0, list.count)
            return list.adapter.getView(list.count - 1, null, list)
        }
        // Шість із 27 працювали лише під час заряджання, тож витрати не мають.
        assertEquals("Показано профілів: 20 з 21", last(27).findViewById<TextView>(R.id.widget_note).text.toString())
        assertNull(last(20).findViewById<View>(R.id.widget_note))
    }

    @Test
    fun `a missing reading is not read out as a dash`() {
        val status = show(context(), StatusWidget.views(context(), null, null), 320, 90)
        listOf(R.id.widget_battery, R.id.widget_temperature, R.id.widget_memory).forEach {
            assertEquals("Немає даних", status.findViewById<View>(it).contentDescription)
        }
        val memory = show(context(), Metric.MEMORY.views(context(), null), 120, 116)
        assertEquals("Немає даних", memory.findViewById<View>(R.id.widget_value).contentDescription)
        val known = show(context(), Metric.MEMORY.views(context(), Reading(1, 2)), 120, 116)
        assertNull(known.findViewById<View>(R.id.widget_value).contentDescription)
    }
}
