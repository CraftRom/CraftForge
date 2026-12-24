package com.craftforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceFactsTest {

    private fun rom(vararg props: Pair<String, String>) = DeviceFacts.detectRom { props.toMap()[it].orEmpty() }

    @Test
    fun `one ui version is decoded`() {
        assertEquals("6.1.1", DeviceFacts.oneUiVersion("60101"))
        assertEquals("7.0", DeviceFacts.oneUiVersion("70000"))
        assertEquals("custom", DeviceFacts.oneUiVersion("custom"))
    }

    @Test
    fun `specific rom wins over the one it is based on`() {
        assertEquals("realme UI", rom("ro.build.version.oplusrom" to "V14", "ro.build.version.realmeui" to "V5.0")?.name)
        assertEquals("OxygenOS", rom("ro.build.version.oplusrom" to "V14", "ro.oxygen.version" to "14")?.name)
        assertEquals("crDroid", rom("ro.lineage.version" to "21", "ro.crdroid.version" to "10")?.name)
        assertEquals("MagicOS", rom("ro.build.magic_api_level" to "35", "ro.build.version.emui" to "x")?.name)
        assertEquals("OriginOS", rom("ro.vivo.os.version" to "5", "ro.vivo.os.name" to "OriginOS")?.name)
        assertEquals("2.0", rom("ro.mi.os.version.name" to "OS2.0")?.version)
        assertNull(rom())
    }

    @Test
    fun `soc family comes from the reported manufacturer`() {
        assertEquals("Google Tensor", DeviceFacts.socFamily("Google", "shiba", "shiba"))
        assertEquals("Samsung Exynos", DeviceFacts.socFamily("Samsung", "s5e9945", "s5e9945"))
        assertEquals("Qualcomm", DeviceFacts.socFamily("QTI", "qcom", "kalama"))
        assertEquals("MediaTek", DeviceFacts.socFamily("unknown", "mt6893", "k6893"))
        assertEquals("Generic", DeviceFacts.socFamily("unknown", "smt-box", "cosmos"))
    }

    @Test
    fun `cpu sensor is chosen by type and must report a plausible value`() {
        val zones = listOf(
            ThermalZone("zone0", "battery", "31000"),
            ThermalZone("zone1", "cpu-0-0", "-273000"),
            ThermalZone("zone2", "soc_max", "44000"),
            ThermalZone("zone3", "cpu-1-0", "47500")
        )
        assertEquals("zone3", DeviceFacts.cpuThermalZone(zones)?.path)
        assertEquals("zone2", DeviceFacts.cpuThermalZone(zones.take(3))?.path)
        assertNull(DeviceFacts.cpuThermalZone(zones.take(1)))
    }

    @Test
    fun `temperature units are normalized`() {
        assertEquals(47.5f, DeviceFacts.celsius("47500")!!, 0.01f)
        assertEquals(45.1f, DeviceFacts.celsius("451")!!, 0.01f)
        assertEquals(45f, DeviceFacts.celsius("45")!!, 0.01f)
        assertEquals(-12f, DeviceFacts.celsius("-12000")!!, 0.01f)
        assertNull(DeviceFacts.celsius("0"))
        assertNull(DeviceFacts.celsius("n/a"))
    }
}
