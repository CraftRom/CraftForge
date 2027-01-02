package com.craftforge.app.util

import java.io.File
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

@RunWith(RobolectricTestRunner::class)
class CpuPoliciesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val root get() = tmp.root.path

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun node(path: String, value: String) = File(tmp.root, path).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    private fun policy(id: Int, cores: String, frequencies: String) {
        val folder = "sys/devices/system/cpu/cpufreq/policy$id"
        node("$folder/related_cpus", cores)
        node("$folder/scaling_available_frequencies", frequencies)
        node("$folder/cpuinfo_max_freq", frequencies.trim().substringAfterLast(' '))
    }

    /** Redmi 8: швидкі ядра мають менші номери. */
    private fun olive() {
        policy(0, "0 1 2 3", "960000 1305600 1804800 1958400 2016000")
        policy(4, "4 5 6 7", "768000 998400 1171200 1305600 1459200")
    }

    private fun option(leaf: String) = kernelOptions.single { it.leaf == leaf }

    @Test
    fun `efficient cores come first whatever their numbers are`() {
        olive()
        assertEquals(listOf(listOf(4, 5, 6, 7), listOf(0, 1, 2, 3)), cpuPolicies(root).map { it.cores })
    }

    @Test
    fun `touch boost speeds up only the efficient cores`() {
        olive()
        val path = "$root/sys/module/cpu_boost/parameters/input_boost_freq"
        node("sys/module/cpu_boost/parameters/input_boost_freq", "0:0 1:0 2:0 3:0 4:0 5:0 6:0 7:0 ")
        // 65 % від 1459 МГц — це 948, найближча доступна — 998.
        assertEquals(listOf("0", "4:768000", "4:998400", "4:1171200"), option("input_boost_freq").choicesFor(path))
        assertEquals("4:998400", KernelValidation.target(path, "4:998400"))
        assertNull(KernelValidation.target(path, "0:2016000"))
    }

    @Test
    fun `walt takes one number for each core`() {
        policy(0, "0 1 2", "300000 1000000")
        policy(3, "3", "700000 3000000")
        val path = "$root/proc/sys/walt/input_boost/input_boost_freq"
        node("proc/sys/walt/input_boost/input_boost_freq", "0\t0\t0\t0")
        assertEquals(listOf("0 0 0 0", "1000000 1000000 1000000 0"), option("input_boost_freq").choicesFor(path))
    }

    @Test
    fun `pairs of cores are compared only where something was written`() {
        val actual = "0:0 1:0 4:998400 5:0"
        assertTrue(NodeValues.matches("4:998400", actual))
        assertFalse(NodeValues.matches("5:998400", actual))
        assertFalse(NodeValues.matches("0", actual))
        assertTrue(NodeValues.matches("0", "0:0 1:0"))
    }

    /** Прайм-ядро виробник вимикає сам, і тримати його ввімкненим дорого. */
    @Test
    fun `fast cores are kept in the biggest fast cluster, not in the prime one`() {
        policy(0, "0 1 2 3", "300000 1800000")
        policy(4, "4 5 6", "700000 2400000")
        policy(7, "7", "800000 2900000")
        for (core in listOf(0, 4, 7)) node("sys/devices/system/cpu/cpu$core/core_ctl/min_cpus", "1")
        val path = option("min_cpus").paths(root).single()
        assertEquals("$root/sys/devices/system/cpu/cpu4/core_ctl/min_cpus", path)
        assertEquals(listOf("0", "1", "2", "3"), option("min_cpus").choicesFor(path))
    }

    @Test
    fun `quick speed-up is set for every cluster, or once where the kernel keeps one value`() {
        olive()
        for (id in listOf(0, 4)) node("sys/devices/system/cpu/cpufreq/policy$id/walt/hispeed_load", "90")
        assertEquals(2, option("hispeed_load").paths(root).size)
        RootManager.clearNodeCaches()
        File(tmp.root, "sys/devices/system/cpu/cpufreq").listFiles()!!.forEach { File(it, "walt").deleteRecursively() }
        node("sys/devices/system/cpu/cpufreq/schedutil/hispeed_load", "90")
        assertEquals(listOf("$root/sys/devices/system/cpu/cpufreq/schedutil/hispeed_load"), option("hispeed_load").paths(root))
    }

    @Test
    fun `fast and efficient cores can keep their frequency for a different time`() {
        olive()
        fun on(node: String, value: String = "5000 20000") = valueFor("/sys/devices/system/cpu/cpufreq/$node/down_rate_limit_us", value) { cpuPolicies(root) }
        assertEquals(listOf("20000", "5000", "5000", "500"), listOf(on("policy0/schedutil"), on("policy4/schedutil"), on("schedutil"), on("policy0/schedutil", "500")))
    }

    @Test
    fun `restricted apps get only existing cores`() {
        node("sys/devices/system/cpu/present", "0-7")
        node("sys/devices/system/cpu/online", "0-7")
        val path = "$root/dev/cpuset/restricted/cpus"
        assertEquals("4-7", KernelValidation.target(path, "4-7"))
        assertNull(KernelValidation.target(path, "4-9"))
    }
}
