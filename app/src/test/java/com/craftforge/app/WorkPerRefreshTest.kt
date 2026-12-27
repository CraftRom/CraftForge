package com.craftforge.app

import android.appwidget.AppWidgetManager
import android.os.PowerManager
import android.os.SystemClock
import com.craftforge.app.data.DeviceInfoProvider
import com.craftforge.app.data.LivePart
import com.craftforge.app.ui.screens.InfoTab
import com.craftforge.app.util.CountingContext
import com.craftforge.app.util.RootManager
import com.craftforge.app.widget.ChargeChartWidget
import com.craftforge.app.widget.MemoryWidget
import com.craftforge.app.widget.ProfileDrainWidget
import com.craftforge.app.widget.Refresh
import com.craftforge.app.widget.SleepWidget
import com.craftforge.app.widget.StatusWidget
import com.craftforge.app.widget.StorageWidget
import com.craftforge.app.widget.WidgetUpdates
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Скільки разів одне оновлення звертається до системи. На відміну від часу, це число однакове на кожному
 * комп'ютері. Рядки "work|назва|кількість|межа" показує підсумок перевірки в PR (build_summary.py).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkPerRefreshTest {
    private val app = CountingContext()

    @Before
    fun setUp() {
        RootManager.resetForTests(emptyList())
        WidgetUpdates.background = Dispatchers.Unconfined
    }

    @After
    fun tearDown() { WidgetUpdates.background = Dispatchers.IO }

    private fun check(name: String, limit: Int, refresh: () -> Unit) {
        app.calls.clear()
        refresh()
        println("work|$name|${app.calls.size}|$limit")
        assertTrue("$name: ${app.calls}", app.calls.size <= limit)
    }

    @Test
    fun `a tab asks the system only for what it shows`() {
        val provider = DeviceInfoProvider(app)
        fun read(parts: Set<LivePart>) {
            // Інакше частину відповідей дав би кеш.
            SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 60_000)
            provider.getDynamicDeviceInfo(provider.getStorageBytes(isShown = LivePart.MEMORY in parts), parts)
        }
        read(LivePart.entries.toSet())
        for (tab in InfoTab.entries) {
            val limit = when (tab) {
                InfoTab.SYSTEM -> 0
                InfoTab.OVERVIEW -> 2
                else -> 1
            }
            check("Tab ${tab.name}", limit) { read(tab.parts) }
        }
    }

    @Test
    fun `more widgets and copies do not repeat the readings`() {
        val host = shadowOf(AppWidgetManager.getInstance(RuntimeEnvironment.getApplication()))
        val kinds = listOf(
            StatusWidget::class.java to R.layout.widget_status, ChargeChartWidget::class.java to R.layout.widget_chart,
            ProfileDrainWidget::class.java to R.layout.widget_drain, MemoryWidget::class.java to R.layout.widget_memory,
            StorageWidget::class.java to R.layout.widget_storage, SleepWidget::class.java to R.layout.widget_sleep
        )
        check("Widgets: 0", 3) { WidgetUpdates.refresh(app, Refresh.MANUAL) }
        kinds.forEachIndexed { index, (provider, layout) ->
            host.createWidgets(provider, layout, 2)
            // Стан екрана, список віджетів, батарея та пам'ять.
            if (index + 1 in setOf(1, 3, 6)) check("Widgets: ${index + 1}, two copies each", 4) { WidgetUpdates.refresh(app, Refresh.MANUAL) }
        }
        check("RAM widget button", 3) { WidgetUpdates.refresh(app, Refresh.MANUAL, MemoryWidget::class.java) }
        assertTrue("battery" !in app.calls)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        check("Widget timer, screen off", 1) { WidgetUpdates.refresh(app, Refresh.PERIODIC) }
    }
}
