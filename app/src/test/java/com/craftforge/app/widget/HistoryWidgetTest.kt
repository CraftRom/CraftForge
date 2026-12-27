package com.craftforge.app.widget

import android.appwidget.AppWidgetManager
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import com.craftforge.app.R
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.TweakProfiles
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35], qualifiers = "uk")
class HistoryWidgetTest {
    private val app = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() { WidgetUpdates.background = Dispatchers.Unconfined }

    @After
    fun tearDown() { WidgetUpdates.background = Dispatchers.IO }

    private val samples = listOf(
        BatterySample(0, 80, false, true, TweakProfiles.STOCK),
        BatterySample(3600000, 75, false, false, TweakProfiles.STOCK),
        BatterySample(7200000, 74, true, false, TweakProfiles.STOCK)
    )

    @Test
    fun threeCopiesAndAnotherProviderShareRefresh() {
        val host = shadowOf(AppWidgetManager.getInstance(app))
        val copies = host.createWidgets(SleepWidget::class.java, R.layout.widget_sleep, 3)
        val status = host.createWidget(StatusWidget::class.java, R.layout.widget_status)
        WidgetUpdates.refresh(app, Refresh.MANUAL)
        val times = copies.map { host.getViewFor(it).findViewById<TextView>(R.id.widget_time).text.toString() }
        assertEquals(3, times.size)
        assertTrue(times.first().isNotBlank())
        assertEquals(1, times.distinct().size)
        assertTrue(host.getViewFor(status).findViewById<TextView>(R.id.widget_updated).text.isNotBlank())
    }

    @Test
    fun historyRendersBothWidgets() {
        val history = WidgetHistory(BatteryHistory.period(samples, 7300000 - BatteryHistory.DAY_MS, 7300000, true), true)
        val chart = history.chart(app).apply(app, FrameLayout(app))
        val graph = chart.findViewById<ImageView>(R.id.widget_graph)
        assertEquals(View.VISIBLE, graph.visibility)
        assertTrue((graph.drawable as BitmapDrawable).bitmap.byteCount < 300000)
        val profiles = history.profiles(app).apply(app, android.appwidget.AppWidgetHostView(app))
        val list = profiles.findViewById<ListView>(R.id.widget_profiles)
        assertEquals(1, list.count)
        val row = list.adapter.getView(0, null, list)
        assertTrue(row.findViewById<TextView>(R.id.widget_on).text.contains("5"))
        assertTrue(row.findViewById<TextView>(R.id.widget_off).text.contains("1"))
    }

    @Test
    fun noHistoryDoesNotInventASample() {
        val history = WidgetHistory(BatteryHistory.period(emptyList(), 0, 7300000, false), false)
        for (views in listOf(history.chart(app), history.profiles(app))) {
            val view = views.apply(app, FrameLayout(app))
            assertEquals(app.getString(R.string.widget_enable_history), view.findViewById<TextView>(R.id.widget_message).text)
        }
    }

    @Test
    fun automaticUpdatesRespectSleepAndShareThrottle() {
        val gate = RefreshGate()
        assertFalse(gate.allow(Refresh.PERIODIC, false, 0))
        assertFalse(gate.allow(Refresh.BATTERY, false, 0))
        assertTrue(gate.allow(Refresh.OPEN, true, 0))
        gate.completed(0)
        assertFalse(gate.allow(Refresh.BATTERY, true, 5000))
        assertFalse(gate.allow(Refresh.PERIODIC, true, 5000))
        assertTrue(gate.allow(Refresh.MANUAL, true, 5000))
        assertTrue(gate.allow(Refresh.BATTERY, true, 60000))
        assertTrue(gate.allow(Refresh.CLEARED, false, 100))
    }

    private fun shownAt(id: Int, widget: Int) = shadowOf(AppWidgetManager.getInstance(app)).getViewFor(widget).findViewById<View>(id)

    @Test
    fun manualRefreshRedrawsOnlyItsOwnWidget() {
        val history = BatteryHistory.get(app)
        history.clear()
        val host = shadowOf(AppWidgetManager.getInstance(app))
        val memory = host.createWidgets(MemoryWidget::class.java, R.layout.widget_memory, 2)
        val chart = host.createWidget(ChargeChartWidget::class.java, R.layout.widget_chart)
        WidgetUpdates.refresh(app, Refresh.MANUAL)
        assertEquals(View.VISIBLE, shownAt(R.id.widget_message, chart).visibility)
        try {
            history.add(BatterySample(System.currentTimeMillis() - 60_000, 50, false, true, TweakProfiles.STOCK))
            host.setAlwaysRecreateViewsDuringUpdate(true)
            val before = memory.map { host.getViewFor(it) }
            val chartBefore = host.getViewFor(chart)
            WidgetUpdates.refresh(app, Refresh.MANUAL, MemoryWidget::class.java)
            memory.forEachIndexed { index, id -> assertNotSame(before[index], host.getViewFor(id)) }
            assertSame(chartBefore, host.getViewFor(chart))
            WidgetUpdates.refresh(app, Refresh.MANUAL, ChargeChartWidget::class.java)
            assertEquals(View.GONE, shownAt(R.id.widget_message, chart).visibility)
        } finally {
            history.clear()
        }
    }

    @Test
    fun addingWidgetsDoesNotTurnRecordingOn() {
        BatteryHistory.get(app).clear()
        BatteryHistoryService.prefs(app).edit().clear().commit()
        shadowOf(AppWidgetManager.getInstance(app)).createWidget(ChargeChartWidget::class.java, R.layout.widget_chart)
        WidgetUpdates.refresh(app, Refresh.ADDED, ChargeChartWidget::class.java)
        assertFalse(BatteryHistoryService.isEnabled(app))
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test
    fun parallelRequestsAllReturnHandled() {
        val host = shadowOf(AppWidgetManager.getInstance(app))
        val providers = listOf(MemoryWidget::class.java to R.layout.widget_memory, StorageWidget::class.java to R.layout.widget_storage, SleepWidget::class.java to R.layout.widget_sleep)
        val ids = providers.map { (provider, layout) -> host.createWidget(provider, layout) }
        val threads = (0 until 12).map { n -> Thread { WidgetUpdates.refresh(app, Refresh.MANUAL, providers[n % 3].first) }.apply { start() } }
        threads.forEach { it.join(20_000) }
        assertTrue(threads.none { it.isAlive })
        ids.forEach { assertTrue(host.getViewFor(it).findViewById<TextView>(R.id.widget_time).text.isNotBlank()) }
    }
}
