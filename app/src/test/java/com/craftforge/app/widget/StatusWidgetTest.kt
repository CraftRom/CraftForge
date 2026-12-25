package com.craftforge.app.widget

import android.widget.FrameLayout
import android.widget.TextView
import com.craftforge.app.R
import com.craftforge.app.util.BatteryNow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35], qualifiers = "en")
class StatusWidgetTest {

    private val app = RuntimeEnvironment.getApplication()
    private fun text(battery: BatteryNow?, id: Int) =
        StatusWidget.views(app, battery).apply(app, FrameLayout(app)).findViewById<TextView>(id).text.toString()

    @Test
    fun `values are shown, unknown ones are marked`() {
        val battery = BatteryNow(73, false, 31.5f)
        assertEquals("73%", text(battery, R.id.widget_battery))
        assertEquals("31.5°C", text(battery, R.id.widget_temperature))
        assertEquals("—", text(null, R.id.widget_battery))
        assertEquals("—", text(null, R.id.widget_temperature))
    }
}
