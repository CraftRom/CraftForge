package com.craftforge.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class BatteryReaderTest {
    private val intent = Intent(Intent.ACTION_BATTERY_CHANGED)
        .putExtra(BatteryManager.EXTRA_LEVEL, 42)
        .putExtra(BatteryManager.EXTRA_SCALE, 200)
        .putExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)

    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? =
            if (name == BATTERY_SERVICE) null else super.getSystemService(name)
        override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter): Intent = intent
    }

    @Test
    fun `home and details agree without battery service`() {
        val reader = BatteryReader(context, false)
        val summary = reader.summary()
        val details = reader.snapshot()
        assertEquals(21, summary.percent)
        assertEquals(summary.percent, details.percent)
        assertEquals(0f, details.temperatureC)
        assertTrue(summary.isCharging && details.isCharging)
        assertEquals(-1L, details.chargeTimeRemainingMs)
        assertNull(reader.summary(null).percent)
    }

    @Test
    fun `full battery without a cable is not charging`() {
        intent.putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_FULL).putExtra(BatteryManager.EXTRA_PLUGGED, 0)
        assertFalse(BatteryReader(context, false).snapshot().isCharging)
        intent.putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_AC)
        assertTrue(BatteryReader(context, false).snapshot().isCharging)
    }

    @Test
    @Config(sdk = [35])
    fun `explicit zero cycles are valid`() {
        intent.putExtra(BatteryManager.EXTRA_CYCLE_COUNT, 0)
        assertEquals(0, BatteryReader(context, false).snapshot().cycleCount)
    }
}
