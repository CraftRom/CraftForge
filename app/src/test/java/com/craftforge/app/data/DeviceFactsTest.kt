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
        assertEquals("HarmonyOS", rom("hw_sc.build.platform.version" to "4.0.0", "ro.build.version.emui" to "EmotionUI_14.0.0")?.name)
        // Кастомна прошивка, що видає себе за HyperOS.
        assertEquals("LineageOS", rom("ro.lineage.version" to "24", "ro.mi.os.version.name" to "OS4.0")?.name)
        assertNull(rom())
    }

    @Test
    fun `xiaomi versions are read from the full build number`() {
        val hyper = rom(
            "ro.miui.ui.version.name" to "V816",
            "ro.mi.os.version.name" to "OS3.0",
            "ro.mi.os.version.incremental" to "OS3.0.305.0.WOPCNXM"
        )
        assertEquals("HyperOS" to "3.0.305.0", hyper?.name to hyper?.version)
        assertEquals("2.0", rom("ro.mi.os.version.name" to "OS2.0")?.version)
        // V816 — стале значення HyperOS, а не MIUI 81.6.
        assertEquals("HyperOS", rom("ro.miui.ui.version.name" to "V816", "ro.build.version.incremental" to "OS1.0.5.0.UNCMIXM")?.name)
        assertEquals("1.0.5.0", rom("ro.miui.ui.version.name" to "V816", "ro.build.version.incremental" to "OS1.0.5.0.UNCMIXM")?.version)
        assertEquals("14.0.6.0", rom("ro.miui.ui.version.name" to "V140", "ro.build.version.incremental" to "V14.0.6.0.TKACNXM")?.version)
        assertEquals("12.5", rom("ro.miui.ui.version.name" to "V125", "ro.build.version.incremental" to "21.4.8")?.version)
        assertEquals("14", rom("ro.miui.ui.version.name" to "V140")?.version)
    }

    @Test
    fun `global oneplus runs oxygen os and the chinese one color os`() {
        fun onePlus(region: String) = rom(
            "ro.build.version.oplusrom" to "V15.0.0", "ro.product.brand" to "OnePlus", "ro.vendor.oplus.regionmark" to region
        )
        assertEquals("OxygenOS" to "15.0.0", onePlus("EUEX")?.let { it.name to it.version })
        assertEquals("ColorOS", onePlus("CN")?.name)
    }

    @Test
    fun `origin os is told apart by the display id`() {
        val origin = rom(
            "ro.vivo.os.name" to "Funtouch", "ro.vivo.os.version" to "15.0", "ro.vivo.os.build.display.id" to "OriginOS 5"
        )
        assertEquals("OriginOS" to "5", origin?.let { it.name to it.version })
        assertEquals("Funtouch OS", rom("ro.vivo.os.version" to "15.0", "ro.vivo.os.build.display.id" to "Funtouch OS_15")?.name)
    }

    @Test
    fun `battery current is normalized to milliamps`() {
        assertEquals(1500, DeviceFacts.currentMa(-1_500_000, isFull = false))
        assertEquals(1500, DeviceFacts.currentMa(1_500, isFull = false))
        assertEquals(8, DeviceFacts.currentMa(8_000, isFull = true))
    }

    @Test
    fun `kernel branch and gpu vendor are recognized`() {
        assertEquals(true, DeviceFacts.isAndroidCommonKernel("Linux version 6.18.2-android17-5-g0a1"))
        assertEquals(false, DeviceFacts.isAndroidCommonKernel("Linux version 4.19.157-perf+"))
        assertEquals("Qualcomm", DeviceFacts.gpuVendor("Adreno (TM) 740 Qualcomm"))
        assertEquals("ARM", DeviceFacts.gpuVendor("Immortalis-G720 MC12"))
        assertNull(DeviceFacts.gpuVendor("smtx"))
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

    @Test
    fun `widevine id matches the registered one`() =
        assertEquals("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", WIDEVINE_UUID.toString())
}
