package com.craftforge.app.data

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.util.Range
import android.util.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowCameraCharacteristics

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35], qualifiers = "uk")
class HardwareReaderTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun `adapter support is reported even without a connected network`() {
        val wifi = shadowOf(app.getSystemService(android.net.wifi.WifiManager::class.java))
        wifi.setIs5GHzBandSupported(true)
        wifi.setWpa3SaeSupported(true)
        val features = NetworkReader(app, null).capabilities().orEmpty()
        assertTrue("5 GHz" in features)
        assertTrue("WPA3-SAE" in features)
    }

    @Test
    fun `identical camera modules remain distinct without camera access`() {
        val cameras = shadowOf(app.getSystemService(CameraManager::class.java))
        for (id in listOf("10", "11")) {
            val camera = ShadowCameraCharacteristics.newCameraCharacteristics()
            shadowOf(camera).apply {
                set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
                set(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE, Size(4000, 3000))
                set(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE, Range(50, 3200))
                set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
                set(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES, intArrayOf(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW))
            }
            cameras.addCamera(id, camera)
        }
        val info = CameraReader(app).read()
        assertEquals("12 MP", info.rearMegapixels)
        assertEquals(setOf("10", "11"), info.lenses.map { it.id }.toSet())
        assertTrue(info.lenses.all { it.resolution == "4000×3000" && it.sensitivity == "ISO 50–3200" })
        assertTrue(info.lenses.all { "RAW" in it.capabilities && "Спалах" in it.capabilities })
    }

    @Test
    fun `battery counters use Android units and reject missing values`() {
        val battery = shadowOf(app.getSystemService(BatteryManager::class.java))
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, 2_345_000)
        battery.setLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER, 9_123_000_000L)
        val sample = BatteryReader(app, false).snapshot()
        assertEquals(2345, sample.remainingMah)
        assertEquals(9123L, sample.remainingMwh)
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, Int.MIN_VALUE)
        battery.setLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER, Long.MIN_VALUE)
        val missing = BatteryReader(app, false).snapshot()
        assertNull(missing.remainingMah)
        assertNull(missing.remainingMwh)
    }
}
