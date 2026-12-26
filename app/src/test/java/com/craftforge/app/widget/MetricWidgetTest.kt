package com.craftforge.app.widget

import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.craftforge.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35], qualifiers = "en")
class MetricWidgetTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun render(metric: Metric, reading: Reading?) =
        metric.views(app, reading).apply(app, FrameLayout(app))

    @Test
    fun metricsUseSeparateReceiversAndRenderRealRemoteViews() {
        assertEquals(3, Metric.entries.map { it.provider }.distinct().size)
        for (metric in Metric.entries) {
            val view = render(metric, Reading(3_600_000, 14_400_000))
            assertEquals("25%", view.findViewById<TextView>(R.id.widget_share).text.toString())
            assertEquals(25, view.findViewById<ProgressBar>(R.id.widget_bar).progress)
            assertTrue(view.findViewById<View>(R.id.widget_refresh).hasOnClickListeners())
            assertTrue(view.hasOnClickListeners())
            val value = view.findViewById<TextView>(R.id.widget_value).text.toString()
            if (metric == Metric.SLEEP) assertEquals("1h 0m", value) else assertTrue(value.contains("MB"))
        }
    }

    @Test
    fun missingDataIsDistinctFromZero() {
        assertNull(Reading(1, 0).percent())
        assertNull(Reading(-1, 10).percent())
        assertNull(Reading(11, 10).percent())
        assertEquals(0, Reading(0, 10).percent())
        assertEquals(100, Reading(Long.MAX_VALUE, Long.MAX_VALUE).percent())
        val view = render(Metric.MEMORY, null)
        assertEquals("—", view.findViewById<TextView>(R.id.widget_value).text.toString())
        assertEquals(View.INVISIBLE, view.findViewById<ProgressBar>(R.id.widget_bar).visibility)
    }
}
