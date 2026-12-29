package com.craftforge.app.widget

import android.appwidget.AppWidgetManager
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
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
        assertEquals(1, profiles.findViewById<android.view.ViewGroup>(R.id.widget_blocks).childCount)
        assertEquals("5,0%/год", profiles.findViewById<TextView>(R.id.widget_on_rate).text.toString())
        assertEquals("1,0%/год", profiles.findViewById<TextView>(R.id.widget_off_rate).text.toString())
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
        val minute = 60_000L
        val gate = RefreshGate()
        fun allow(reason: Refresh, at: Long, interactive: Boolean = true, isSaving: Boolean = false) = gate.allow(reason, interactive, isSaving, at)
        // Процес щойно створено: коли оновлювали востаннє, невідомо, тож дані після сну мають бути свіжі.
        assertTrue(allow(Refresh.PERIODIC, 0, interactive = false))
        assertFalse(allow(Refresh.BATTERY, 0, interactive = false))
        assertTrue(allow(Refresh.OPEN, 0))
        gate.completed(0)
        assertFalse(allow(Refresh.BATTERY, 5000))
        assertTrue(allow(Refresh.MANUAL, 5000))
        assertTrue(allow(Refresh.BATTERY, minute))
        assertFalse(allow(Refresh.PERIODIC, 9 * minute))
        assertTrue(allow(Refresh.PERIODIC, 10 * minute))
        assertFalse(allow(Refresh.PERIODIC, 15 * minute, isSaving = true))
        assertTrue(allow(Refresh.PERIODIC, 30 * minute, isSaving = true))
        assertFalse(allow(Refresh.PERIODIC, 45 * minute, interactive = false))
        assertTrue(allow(Refresh.PERIODIC, 60 * minute, interactive = false))
        assertTrue(allow(Refresh.CLEARED, 100, interactive = false))
        assertTrue(allow(Refresh.CHANGED, 100, interactive = false))
    }

    @Test
    fun theChartIsDrawnForTheSizeOfItsWidget() {
        val history = BatteryHistory.get(app)
        history.clear()
        try {
            history.add(BatterySample(System.currentTimeMillis() - 60_000, 50, false, true, TweakProfiles.STOCK))
            val manager = AppWidgetManager.getInstance(app)
            val (small, large) = shadowOf(manager).createWidgets(ChargeChartWidget::class.java, R.layout.widget_chart, 2).toList()
            fun resize(id: Int, width: Int, height: Int) = manager.updateAppWidgetOptions(id, android.os.Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
            })
            resize(small, 230, 158)
            resize(large, 380, 300)
            WidgetUpdates.refresh(app, Refresh.MANUAL)
            fun graph(id: Int) = ((shownAt(R.id.widget_graph, id) as ImageView).drawable as BitmapDrawable).bitmap.let { it.width to it.height }
            assertEquals(202 to 60, graph(small))
            assertEquals(352 to 202, graph(large))
        } finally {
            history.clear()
        }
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

    @Test
    fun afterRebootTheTimerReturnsAndTheSystemUpdateFillsTheWidget() {
        val manager = AppWidgetManager.getInstance(app)
        val id = shadowOf(manager).createWidget(MemoryWidget::class.java, R.layout.widget_memory)
        val alarms = shadowOf(app.getSystemService(android.app.AlarmManager::class.java))
        // Перезавантаження стирає таймери й вигляд віджетів.
        android.app.PendingIntent.getBroadcast(
            app, 0, android.content.Intent(app, StatusWidget::class.java).setAction(WidgetUpdates.TICK),
            android.app.PendingIntent.FLAG_NO_CREATE or android.app.PendingIntent.FLAG_IMMUTABLE
        )?.let { app.getSystemService(android.app.AlarmManager::class.java).cancel(it); it.cancel() }
        assertEquals(0, alarms.scheduledAlarms.size)
        shadowOf(manager).getViewFor(id).findViewById<android.widget.TextView>(R.id.widget_value).text = "?"

        WidgetUpdates.refresh(app, Refresh.RESTORE)
        val alarm = alarms.scheduledAlarms.single()
        // Без пробудження телефона.
        assertEquals(android.app.AlarmManager.ELAPSED_REALTIME, alarm.getType())
        assertEquals(android.app.AlarmManager.INTERVAL_FIFTEEN_MINUTES, alarm.getIntervalMs())
        WidgetUpdates.refresh(app, Refresh.RESTORE)
        assertEquals(1, alarms.scheduledAlarms.size)

        WidgetUpdates.refresh(app, Refresh.ADDED, MemoryWidget::class.java)
        assertTrue(shadowOf(manager).getViewFor(id).findViewById<android.widget.TextView>(R.id.widget_value).text.toString() != "?")
    }

    @Test
    fun sixWidgetsWithCopiesShareOneTimerAndTheLastOneTakesItAway() {
        val host = shadowOf(AppWidgetManager.getInstance(app))
        val manager = app.getSystemService(android.app.AlarmManager::class.java)
        val alarms = shadowOf(manager)
        // Немає жодного віджета: немає й таймера.
        WidgetUpdates.refresh(app, Refresh.OPEN)
        assertEquals(0, alarms.scheduledAlarms.size)

        // Таймер лишився від видаленого віджета: останній onDisabled його скасовує.
        val tick = android.content.Intent(app, StatusWidget::class.java).setAction(WidgetUpdates.TICK)
        manager.set(android.app.AlarmManager.ELAPSED_REALTIME, 1, android.app.PendingIntent.getBroadcast(app, 0, tick, android.app.PendingIntent.FLAG_IMMUTABLE))
        assertEquals(1, alarms.scheduledAlarms.size)
        WidgetUpdates.refresh(app, Refresh.RESTORE)
        assertEquals(0, alarms.scheduledAlarms.size)

        val history = BatteryHistory.get(app)
        history.clear()
        try {
            history.add(BatterySample(System.currentTimeMillis() - 60_000, 50, false, true, TweakProfiles.STOCK))
            val times = listOf(
                StatusWidget::class.java to R.layout.widget_status, MemoryWidget::class.java to R.layout.widget_memory,
                StorageWidget::class.java to R.layout.widget_storage, SleepWidget::class.java to R.layout.widget_sleep,
                ChargeChartWidget::class.java to R.layout.widget_chart, ProfileDrainWidget::class.java to R.layout.widget_drain
            ).associate { (provider, layout) -> provider to host.createWidgets(provider, layout, 2) }
            WidgetUpdates.refresh(app, Refresh.ADDED)
            assertEquals(1, alarms.scheduledAlarms.size)
            times.forEach { (provider, ids) ->
                ids.forEach { id ->
                    val view = host.getViewFor(id)
                    val updated = view.findViewById<TextView>(R.id.widget_updated) ?: view.findViewById(R.id.widget_time)
                    assertTrue(provider.simpleName, updated.text.isNotBlank())
                }
            }
            // Очищення видно відразу в усіх копіях.
            history.clear()
            WidgetUpdates.refresh(app, Refresh.CLEARED)
            times.getValue(ChargeChartWidget::class.java).forEach { assertEquals(View.VISIBLE, shownAt(R.id.widget_message, it).visibility) }
        } finally {
            history.clear()
        }
    }
}
