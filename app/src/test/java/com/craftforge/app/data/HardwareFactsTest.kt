package com.craftforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HardwareFactsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `public GPU clock skips the memory bus and accepts Hz or kHz`() {
        folder.newFolder("devfreq", "gpu-bw")
        folder.newFolder("devfreq", "mali")
        var raw = "650000000"
        val clock = PublicGpuClock(folder.root) { path ->
            when {
                "gpu-bw" in path -> "900000000"
                "mali" in path -> raw
                else -> null
            }
        }
        assertEquals(650, clock.mhz())
        raw = "451000"
        assertEquals(451, clock.mhz())
        raw = "0"
        assertNull(clock.mhz())
        raw = "unavailable"
        assertNull(clock.mhz())
    }

    @Test
    fun `blocked GPU paths are probed only once`() {
        var calls = 0
        val clock = PublicGpuClock(folder.root) { calls++; null }
        assertNull(clock.mhz())
        val first = calls
        assertNull(clock.mhz())
        assertEquals(first, calls)
    }

    @Test
    fun `unknown chips fall through to vendor codes without inventing models`() {
        assertEquals("Snapdragon 439 (sdm439)", HardwareFacts.model("unknown", " sdm439 "))
        assertEquals("Dimensity 9300 (MT6989)", HardwareFacts.model("MT6989", "other"))
        assertEquals("Tensor G2 (GS201)", HardwareFacts.model(null, "GS201"))
        assertEquals("SM8250", HardwareFacts.model("SM8250"))
        assertEquals("Qualcomm", DeviceFacts.socFamily("", "SDM439", ""))
        assertNull(HardwareFacts.model("Unknown", "N/A", null))
    }

    @Test
    fun `a board name alone cannot determine the graphics vendor`() {
        assertNull(DeviceFacts.gpuVendor("exynos2200"))
        assertNull(DeviceFacts.gpuVendor("mt6893"))
        assertEquals("Samsung / AMD", DeviceFacts.gpuVendor("Xclipse 920"))
        assertEquals("Imagination", DeviceFacts.gpuVendor("PowerVR GE8320"))
    }

    @Test
    fun `only instruction sets shared across reported cores appear`() {
        assertEquals("NEON · AES", HardwareFacts.instructions("Features : asimd aes sve2\nFeatures : aes asimd"))
        assertEquals("SSE4.2 · AVX2", HardwareFacts.instructions("flags : avx2 sse4_2"))
        assertNull(HardwareFacts.instructions("Hardware : unknown"))
    }

    @Test
    fun `storage ignores other partitions and inaccessible swap is distinct from zero`() {
        assertEquals("f2fs", HardwareFacts.dataFs(sequenceOf("x /data/vendor ext4 rw", "y /data f2fs rw")))
        assertNull(HardwareFacts.dataFs(sequenceOf("missing")))
        assertEquals(2048L, HardwareFacts.swapMiB(sequenceOf("SwapTotal:  2097152 kB")))
        assertEquals(0L, HardwareFacts.swapMiB(sequenceOf("SwapTotal:  0 kB")))
        assertNull(HardwareFacts.swapMiB(emptySequence()))
    }

    @Test
    fun `unknown HDR extensions do not obscure supported formats`() {
        assertEquals("HDR10 · HLG", HardwareFacts.hdr(intArrayOf(2, 3, 3, 99)))
        assertNull(HardwareFacts.hdr(intArrayOf(99)))
    }

    @Test
    fun `an inaccessible camera does not suppress the next camera`() {
        val cameras = CameraReader.readable(listOf("0", "1", "2")) {
            if (it == "1") throw SecurityException()
            it
        }
        assertEquals(listOf("0", "2"), cameras.keys.toList())
    }
}
