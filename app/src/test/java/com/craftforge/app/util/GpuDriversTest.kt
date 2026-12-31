package com.craftforge.app.util

import androidx.core.content.edit
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GpuDriversTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var gpu: GpuController
    private val prefs by lazy { TweakPrefs.open(RuntimeEnvironment.getApplication()) }

    @Before
    fun setUp() {
        root = tmp.newFolder("fs")
        gpu = GpuController(root.path)
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun node(path: String, value: String) =
        File(root, path).apply { parentFile!!.mkdirs(); writeText(value) }

    @Test
    fun `no gpu nodes`() = runBlocking {
        assertNull(gpu.read())
    }

    @Test
    fun `adreno`() = runBlocking {
        val base = "sys/class/kgsl/kgsl-3d0"
        node("$base/devfreq/governor", "msm-adreno-tz")
        node("$base/devfreq/available_governors", "msm-adreno-tz performance")
        node("$base/devfreq/available_frequencies", "680000000 305000000")
        node("$base/devfreq/min_freq", "305000000")
        node("$base/devfreq/max_freq", "680000000")
        node("$base/gpuclk", "305000000")
        node("$base/gpu_busy_percentage", "12 %")

        val state = gpu.read()!!

        assertEquals("Adreno", state.device.driver)
        assertEquals(listOf(305_000_000L, 680_000_000L), state.frequencies)
        assertEquals(1_000_000L, state.unitsPerMhz)
        assertNull(state.adrenoBoost)
        assertEquals(GpuLoad(305, 12), gpu.readLoad(state.device))
    }

    @Test
    fun `adreno without devfreq keeps its limits in kgsl`() = runBlocking {
        val base = "sys/class/kgsl/kgsl-3d0"
        // Пасивний пристрій devfreq лишається, але всі його файли драйвер прибирає.
        File(root, "sys/class/devfreq/3d00000.qcom,kgsl-3d0").mkdirs()
        node("$base/freq_table_mhz", "1200 902 390 160 ")
        val min = node("$base/min_clock_mhz", "160")
        val max = node("$base/max_clock_mhz", "1200")
        node("$base/clock_mhz", "390")
        node("$base/gpu_busy_percentage", "35 %")

        val state = gpu.read()!!
        assertEquals("Adreno (GMU)", state.device.driver)
        assertNull(state.governor)
        assertEquals(listOf(160L, 390L, 902L, 1200L), state.frequencies)
        assertEquals("902 MHz", FrequencyLimits.label(state.frequencies[2], state.unitsPerMhz))
        assertEquals(GpuLoad(390, 35), gpu.readLoad(state.device))
        assertTrue(gpu.setFrequencies(state.device, newMin = 390, newMax = 902).all { it.ok })
        assertEquals(listOf("390", "902"), listOf(min.readText(), max.readText()))
        assertTrue(gpu.setFrequencies(state.device, newMax = 900).none { it.ok })
    }

    @Test
    fun `tensor`() = runBlocking {
        val base = "sys/class/misc/mali0/device"
        node("$base/governor", "quickstep")
        node("$base/available_governors", "basic quickstep")
        node("$base/available_frequencies", "150000 202000 890000")
        node("$base/scaling_min_freq", "150000")
        val max = node("$base/scaling_max_freq", "890000")

        val state = gpu.read()!!
        assertEquals(890_000L, state.maxFreq)
        assertEquals(1_000L, state.unitsPerMhz)

        assertTrue(gpu.setFrequencies(state.device, newMax = 202_000).all { it.ok })
        assertEquals("202000", max.readText())
    }

    @Test
    fun `exynos`() = runBlocking {
        val base = "sys/kernel/gpu"
        node("$base/gpu_governor", "Interactive")
        node("$base/gpu_available_governor", "Default Interactive Booster")
        node("$base/gpu_freq_table", "1300 1000 455 ")
        node("$base/gpu_min_clock", "455")
        node("$base/gpu_max_clock", "1300")

        val state = gpu.read()!!

        assertEquals("Exynos", state.device.driver)
        assertEquals("Interactive", state.governor)
        assertEquals(listOf(455L, 1000L, 1300L), state.frequencies)
        assertEquals("1000 MHz", FrequencyLimits.label(state.frequencies[1], state.unitsPerMhz))
    }

    /** Формат драйвера sgpu з ядра Exynos 2200. */
    @Test
    fun `exynos xclipse counts in kilohertz`() = runBlocking {
        val base = "sys/kernel/gpu"
        node("$base/gpu_governor", "conservative")
        node("$base/gpu_freq_table", "303000 605000 1306000 ")
        node("$base/gpu_min_clock", "0")
        val max = node("$base/gpu_max_clock", "2147483647")
        node("$base/gpu_clock", "605000")

        val state = gpu.read()!!
        assertEquals("1306 MHz", FrequencyLimits.label(state.maxFreq, state.unitsPerMhz))
        assertEquals(605, gpu.readLoad(state.device).mhz)
        assertTrue(gpu.setFrequencies(state.device, newMax = 605_000).all { it.ok })
        assertEquals("605000", max.readText())
        assertEquals(605_000L, gpu.read()!!.maxFreq)
    }

    /** На Dimensity 9400 драйвер після межі показує, хто її змінив. */
    @Test
    fun `mediatek limit is read apart from its journal`() = runBlocking {
        val base = "sys/kernel/ged/hal"
        val limit = node("$base/custom_upbound_gpu_freq", "1\n81234567:pid:123 ori:1 value:1 user_id:0() \n")
        node("proc/gpufreqv2/stack_working_opp_table", "[00] freq: 1612000, volt: 90000\n[01] freq: 900000, volt: 70000")

        val state = gpu.read()!!
        assertEquals(900_000L, state.maxFreq)
        assertEquals("1", RootManager.readNodes(listOf(limit.path))[limit.path])
        // Те саме значення не переписуємо: отже, рядок журналу порівнянню не заважає.
        val same = gpu.setFrequencies(state.device, newMax = 900_000).single()
        assertEquals("noop_same_value" to "1", same.err to same.out)
        assertTrue(gpu.setFrequencies(state.device, newMax = 1_612_000).single().ok)
        assertEquals("0", limit.readText())
    }

    @Test
    fun `mediatek reads and writes explicit indices when the table has gaps`() = runBlocking {
        val base = "sys/kernel/ged/hal"
        val limit = node("$base/custom_upbound_gpu_freq", "3")
        node("$base/current_frequency", "500000")
        node("proc/gpufreqv2/gpu_working_opp_table", "[01] freq: 900000\n[03] freq: 500000")
        val state = gpu.read()!!
        assertEquals(500_000L, state.maxFreq)
        assertEquals(GpuLoad(500, null), gpu.readLoad(state.device))
        assertTrue(gpu.setFrequencies(state.device, newMax = 900_000).single().ok)
        assertEquals("1", limit.readText())
        assertFalse(gpu.setFrequencies(state.device, newMax = 700_000).single().ok)
        assertEquals("1", limit.readText())
    }

    @Test
    fun `mediatek limit is a row of the opp table`() = runBlocking {
        val base = "sys/kernel/ged/hal"
        val limit = node("$base/custom_upbound_gpu_freq", "0")
        node("$base/current_freqency", "2 500000")
        node("$base/gpu_utilization", "40 10 50")
        // Окремої таблиці STACK на чипах з однією шиною живлення немає.
        node("proc/gpufreqv2/stack_working_opp_table", "")
        node(
            "proc/gpufreqv2/gpu_working_opp_table",
            "[00] freq: 950000, volt: 85000\n[01] freq: 800000, volt: 80000\n[02] freq: 500000, volt: 70000\n"
        )

        val state = gpu.read()!!
        assertEquals(listOf(500_000L, 800_000L, 950_000L), state.frequencies)
        assertEquals(950_000L, state.maxFreq)
        assertNull(state.governor)
        assertNull(state.device.minPath)
        assertEquals(GpuLoad(500, 40), gpu.readLoad(state.device))

        prefs.edit { putString(GpuController.KEY_MAX, "800000"); putString(GpuController.KEY_MIN, "500000") }
        assertEquals(listOf(true), gpu.applySaved(prefs).map { it.ok })
        assertEquals("1", limit.readText())
        assertEquals(listOf("1"), gpu.savedTargets(prefs).map { it.value })
        assertEquals("unknown_frequency", gpu.setFrequencies(state.device, newMax = 1L).single().err)
    }

    @Test
    fun `mali power policy is one of those the driver lists`() = runBlocking {
        val base = "sys/class/misc/mali0/device"
        node("$base/governor", "quickstep")
        node("$base/available_frequencies", "150000 890000")
        node("$base/scaling_max_freq", "890000")
        assertTrue(gpu.read()!!.powerPolicies.isEmpty())

        val policy = node("$base/power_policy", "[coarse_demand] always_on \n")
        RootManager.clearNodeCaches()
        val state = gpu.read()!!
        assertEquals("coarse_demand", state.powerPolicy)
        assertEquals(listOf("coarse_demand", "always_on"), state.powerPolicies)

        prefs.edit(commit = true) { clear().putString(GpuController.KEY_POWER_POLICY, "demand") }
        val rejected = mutableListOf<String>()
        assertFalse(gpu.applySaved(prefs) { rejected += it }.single().ok)
        assertEquals(listOf(GpuController.KEY_POWER_POLICY), rejected)
        assertTrue(policy.readText().startsWith("[coarse_demand]"))

        prefs.edit(commit = true) { putString(GpuController.KEY_POWER_POLICY, "always_on") }
        assertTrue(gpu.applySaved(prefs).single().ok)
        assertEquals("always_on", policy.readText())
        assertEquals(listOf("always_on"), gpu.savedTargets(prefs).map { it.value })
    }

    @Test
    fun `older mediatek table`() {
        val raw = "[00] freq = 836000, vgpu = 65000\n[01] freq = 700000, vgpu = 60000\n"
        assertEquals(listOf(836_000L, 700_000L), GpuController.parseFrequencies(raw, isOppTable = true))
    }

    @Test
    fun `saved choice without a gpu is a failure`() = runBlocking {
        prefs.edit().clear().commit()
        assertTrue(GpuController(tmp.root.path).applySaved(prefs).isEmpty())
        prefs.edit().putString(GpuController.KEY_GOVERNOR, "performance").commit()
        assertFalse(GpuController(tmp.root.path).applySaved(prefs).single().ok)
    }

    @Test
    fun `unreadable GPU minimum is not an unrestricted zero`() = runBlocking {
        val base = "sys/class/misc/mali0/device"
        node("$base/governor", "quickstep")
        node("$base/available_frequencies", "150000 202000 890000")
        val min = node("$base/scaling_min_freq", "unavailable")
        val max = node("$base/scaling_max_freq", "890000")
        val device = gpu.read()!!.device
        assertFalse(gpu.setFrequencies(device, newMax = 202000).single().ok)
        assertEquals("890000", max.readText())
        min.writeText("0")
        assertTrue(gpu.setFrequencies(device, newMax = 202000).single().ok)
    }
}
