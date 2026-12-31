package com.craftforge.app.data

import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `current pixel os and derpfest builds are recognised`() {
        val pixelOs = rom("ro.custom.version" to "PixelOS_a52q-17.2-20261010")
        assertEquals("PixelOS" to "17.2", pixelOs?.name to pixelOs?.version)
        assertNull(rom("ro.custom.version" to "OtherRom_husky-17.2-20261010"))
        val derp = rom("ro.lineage.version" to "22.2", "ro.derpfest.build.version" to "15.1")
        assertEquals("DerpFest" to "15.1", derp?.name to derp?.version)
    }

    /** Значення складено за `version.mk` кожної прошивки. */
    @Test
    fun `roms built on lineage are not mistaken for it`() {
        val builds = mapOf(
            ("AxionOS" to "2.9") to mapOf("ro.axion.version" to "2.9-NOESIS-20261010-OFFICIAL-GMS-a52q", "ro.axion.build.version" to "2.9"),
            ("Infinity X" to "2.9") to mapOf("ro.infinity.version" to "2.9"),
            ("VoltageOS" to "6.4") to mapOf("ro.voltage.version" to "VoltageOS-6.4-UNOFFICIAL"),
            ("YAAP" to "17") to mapOf("ro.yaap.version" to "17-Banshee-a52q-20261010", "ro.yaap.build.version" to "17"),
            ("Matrixx" to "11.9.0") to mapOf(
                "ro.matrixx.version" to "15.0", "ro.matrixx.build.version" to "Matrixx-v11.9.0-Official-a52q-Vanilla-202610101200"
            ),
            ("Lunaris" to "3.15") to mapOf("ro.lunaris.version" to "16.0", "ro.lunaris.build.version" to "3.15"),
            ("AlphaDroid" to "4.7") to mapOf("ro.alpha.version" to "17-20261010-gapps-a52q-v4.7", "ro.alpha.build.version" to "4.7"),
            ("Clover" to "4.3") to mapOf("ro.clover.version" to "CloverProject-4.3-20261010-OFFICIAL-a52q-GMS", "ro.clover.build.version" to "4.3"),
            ("BlissRoms" to "19.5") to mapOf("ro.bliss.version" to "19.5")
        )
        for ((expected, props) in builds) {
            val found = rom("ro.lineage.version" to "23.2-20261010-UNOFFICIAL-a52q", *props.toList().toTypedArray())
            assertEquals(expected, found?.name to found?.version)
            assertTrue(props.keys.all { it in DeviceFacts.CUSTOM_ROM_PROPS })
        }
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
        assertEquals(1500, DeviceFacts.currentMa(-1_500_000, isMicro = false))
        assertEquals(1500, DeviceFacts.currentMa(1_500, isMicro = false))
        assertEquals(8, DeviceFacts.currentMa(8_000, isMicro = true))
    }

    @Test
    fun `kernel branch and gpu vendor are recognized`() {
        assertEquals(true, DeviceFacts.isAndroidCommonKernel("Linux version 6.18.2-android17-5-g0a1"))
        assertEquals(false, DeviceFacts.isAndroidCommonKernel("Linux version 4.19.157-perf+"))
        assertEquals(false, DeviceFacts.hasCustomKernelMarks("Linux version 4.19.157-perf+ (builder@release-7)"))
        assertEquals(true, DeviceFacts.hasCustomKernelMarks("Linux version 4.14.190-SilverCore_v3"))
        assertEquals(true, DeviceFacts.hasCustomKernelMarks("Linux version 4.9.300-EAS-r5"))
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
            ThermalZone("zone3", "cpu-1-0", "47500"),
            ThermalZone("zone4", "CPU-big", "52000")
        )
        assertEquals(listOf("zone3", "zone4"), DeviceFacts.cpuThermalZones(zones).map { it.path })
        assertEquals(listOf("zone2"), DeviceFacts.cpuThermalZones(zones.take(3)).map { it.path })
        assertTrue(DeviceFacts.cpuThermalZones(zones.take(1)).isEmpty())
    }

    @Test
    fun `cluster sensors take priority over generic SoC without losing the hotter cluster`() {
        val zones = listOf(
            ThermalZone("zone0", "soc_max", "40000"),
            ThermalZone("zone1", "LITTLE", "42000"),
            ThermalZone("zone2", "big-thermal", "58000"),
            ThermalZone("zone3", "cluster2", "-273")
        )
        assertEquals(listOf("zone1", "zone2"), DeviceFacts.cpuThermalZones(zones).map { it.path })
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

    @Test
    fun `cpu cores are named from their part numbers`() {
        fun core(maker: String, part: String) = "processor\t: 0\nCPU implementer\t: $maker\nCPU variant\t: 0x1\nCPU part\t: $part\n\n"
        val tensor = core("0x41", "0xd05").repeat(4) + core("0x41", "0xd41").repeat(2) + core("0x41", "0xd44").repeat(2)
        assertEquals("4× Cortex-A55 + 2× Cortex-A78 + 2× Cortex-X1", DeviceFacts.cpuCores(tensor))
        assertEquals("1× Oryon", DeviceFacts.cpuCores(core("0x51", "0x001")))
        assertEquals("1× 0x41:0xfff", DeviceFacts.cpuCores(core("0x41", "0xfff")))
        assertNull(DeviceFacts.cpuCores("model name: Intel"))
    }

    @Test
    fun `installed memory is the next standard size`() {
        fun gib(value: Double) = (value * 1_073_741_824).toLong()
        assertEquals(8, DeviceFacts.installedRamGb(gib(7.2)))
        assertEquals(12, DeviceFacts.installedRamGb(gib(11.1)))
        assertEquals(6, DeviceFacts.installedRamGb(gib(5.4)))
        assertNull(DeviceFacts.installedRamGb(0))
    }

    @Test
    fun `battery capacity is read in either unit and estimated only from a sufficient charge`() {
        assertEquals(5000, DeviceFacts.capacityMah("5000000\n"))
        assertEquals(4500, DeviceFacts.capacityMah("4500"))
        assertNull(DeviceFacts.capacityMah("0"))
        assertNull(DeviceFacts.capacityMah(null))
        assertEquals(4800, DeviceFacts.estimatedCapacityMah(2_400_000, 50))
        assertNull(DeviceFacts.estimatedCapacityMah(240_000, 5))
        assertNull(DeviceFacts.estimatedCapacityMah(Int.MIN_VALUE, 50))
        assertEquals(2400, DeviceFacts.remainingMah(2_400_000, 50))
        assertEquals("counter in mAh", 2400, DeviceFacts.remainingMah(2_400, 50))
        assertEquals(50, DeviceFacts.remainingMah(50_000, 1))
        assertNull("impossible capacity", DeviceFacts.remainingMah(24, 50))
        assertNull(DeviceFacts.remainingMah(Int.MIN_VALUE, 50))
        assertEquals("only the unit is known", 2400, DeviceFacts.remainingMah(2_400_000, null))
        assertNull(DeviceFacts.remainingMah(2_400, null))
    }

    @Test
    fun `storage type comes from the boot controller`() {
        assertEquals("UFS", DeviceFacts.storageType("1d84000.ufshc"))
        assertEquals("UFS", DeviceFacts.storageType("soc/11270000.ufshci"))
        assertEquals("eMMC", DeviceFacts.storageType("7c4000.sdhci"))
        assertEquals("eMMC", DeviceFacts.storageType("bootdevice 11230000.msdc"))
        assertNull(DeviceFacts.storageType(" "))
    }

    @Test
    fun `nsa network is reported as 5g although the data type is lte`() {
        assertEquals("5G (NSA)", DeviceFacts.mobileNetwork(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA))
        assertEquals("4G (LTE)", DeviceFacts.mobileNetwork(TelephonyManager.NETWORK_TYPE_LTE, null))
        assertEquals("5G (SA)", DeviceFacts.mobileNetwork(TelephonyManager.NETWORK_TYPE_NR, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE))
        assertNull(DeviceFacts.mobileNetwork(TelephonyManager.NETWORK_TYPE_UNKNOWN, null))
        // CDMA: 1xRTT і EV-DO rev. A
        assertEquals("2G", DeviceFacts.mobileNetwork(7, null))
        assertEquals("3G", DeviceFacts.mobileNetwork(6, null))
    }

    @Test
    fun `focal length is converted to full frame`() {
        assertEquals(24, DeviceFacts.equivalentFocalMm(6.9f, 9.95f, 7.48f))
        assertNull(DeviceFacts.equivalentFocalMm(0f, 9f, 7f))
    }

    @Test
    fun `nameless rom on an unlocked old phone is not the factory one`() {
        assertTrue(DeviceFacts.isUnofficialAndroid("orange", 28, 37))
        assertFalse(DeviceFacts.isUnofficialAndroid("green", 28, 37))
        assertFalse(DeviceFacts.isUnofficialAndroid("orange", 34, 37))
        assertFalse(DeviceFacts.isUnofficialAndroid("orange", null, 37))
    }
}
