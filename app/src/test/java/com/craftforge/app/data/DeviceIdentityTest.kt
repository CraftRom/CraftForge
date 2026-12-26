package com.craftforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceIdentityTest {
    private fun identity(model: String?, maker: String?, brand: String?, vararg props: Pair<String, String>) =
        DeviceIdentity.read(model, maker, brand) { props.toMap()[it].orEmpty() }

    @Test
    fun `subbrands and Motorola names do not get duplicate prefixes`() {
        assertEquals("Redmi Note 13", identity("Redmi Note 13", "Xiaomi", "Redmi").name)
        assertEquals("POCO F5", identity("F5", "Xiaomi", "poco").name)
        assertEquals("moto g54 5G", identity("moto g54 5G", "motorola", "motorola").name)
        assertEquals("Google Pixel 8", identity("Pixel 8", "Google", "google").name)
        assertEquals("realme RMX1234", identity("RMX1234", "OPPO", "Realme").name)
    }

    @Test
    fun `partial or conflicting vendor information stays identifiable`() {
        val device = identity("GSI", "unknown", "generic", "ro.product.vendor.model" to "CPH1234",
            "ro.product.vendor.brand" to "oppo", "ro.product.marketname" to "unknown",
            "ro.oppo.market.name" to "OPPO Reno", "ro.product.vendor.device" to "vendor_code")
        assertEquals("OPPO Reno", device.name)
        assertEquals("GSI", device.model)
        assertEquals("CPH1234", device.vendorModel)
        assertEquals("vendor_code", device.vendorDevice)
        assertEquals("OPPO", device.brand)
        assertNull(identity("unknown", "unknown", "unknown").name)
        assertEquals("OnePlus 12", identity(null, "OnePlus", null, "ro.product.odm.model" to "OnePlus 12").name)
    }

    @Test
    fun `firmware channels are specific to the device family`() {
        val props = arrayOf("ro.carrier" to "reteu", "ro.boot.hwc" to "GLOBAL", "ro.oplus.regionmark" to "IN")
        assertEquals("reteu", identity("moto g", "Motorola", "motorola", *props).firmwareChannel)
        assertEquals("GLOBAL", identity("F5", "Xiaomi", "poco", *props).firmwareChannel)
        assertEquals("IN", identity("12", "OnePlus", "oneplus", *props).firmwareChannel)
        assertNull(identity("Pixel 8", "Google", "google", *props).firmwareChannel)
    }

    @Test
    fun `being made by Google alone does not imply a Pixel`() {
        assertFalse(DeviceFacts.isPixel("google", "Google", "Nexus 5X"))
        assertFalse(DeviceFacts.isPixel("Xiaomi", "Xiaomi", "Pixel 9"))
        assertTrue(DeviceFacts.isPixel("google", null, "Pixel 9 Pro"))
    }

    @Test
    fun `shared vendor fingerprints do not imply a generic system image`() {
        assertFalse(DeviceFacts.differentVendors("POCO", "Xiaomi"))
        assertFalse(DeviceFacts.differentVendors("OPLUS", "OnePlus"))
        assertFalse(DeviceFacts.differentVendors("realme", "OPPO"))
        assertTrue(DeviceFacts.differentVendors("Google", "Redmi"))
    }

    @Test
    fun `shared OPlus code does not reveal a realme version or OnePlus region`() {
        fun rom(brand: String, region: String = "") = DeviceFacts.detectRom {
            when (it) {
                "ro.product.vendor.brand" -> brand
                "ro.build.version.oplusrom" -> "V15.0"
                "ro.vendor.oplus.regionmark" -> region
                else -> "unknown"
            }
        }
        assertEquals("OxygenOS / ColorOS", rom("OnePlus")?.name)
        assertEquals("ColorOS", rom("OnePlus", "CN")?.name)
        assertEquals("OxygenOS", rom("OnePlus", "IN")?.name)
        assertEquals("ColorOS", rom("OPPO")?.name)
        assertEquals("realme UI", rom("realme")?.name)
        assertEquals("", rom("realme")?.version)
    }

    @Test
    fun `HyperOS prefers complete build over short UI version`() {
        val props = mapOf("ro.mi.os.version.name" to "OS2.0", "ro.build.version.incremental" to "OS2.0.103.0.VMREUXM")
        assertEquals("2.0.103.0", DeviceFacts.detectRom { props[it].orEmpty() }?.version)
    }
}
