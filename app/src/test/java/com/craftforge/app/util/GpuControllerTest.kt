package com.craftforge.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuControllerTest {

    @Test
    fun `gpu cores are recognised`() {
        listOf("5000000.qcom,kgsl-3d0", "13000000.mali", "1c500000.mali", "gpufreq", "kgsl-3d0")
            .forEach { assertTrue(it, GpuController.isGpuCoreDevice(it)) }
    }

    @Test
    fun `gpu memory buses are not treated as gpu cores`() {
        listOf("soc:qcom,gpubw", "soc:qcom,kgsl-busmon", "kgsl-ddr-qos", "soc:qcom,cpu-llcc-ddr-bw", "1d84000.ufshc")
            .forEach { assertFalse(it, GpuController.isGpuCoreDevice(it)) }
    }
}
