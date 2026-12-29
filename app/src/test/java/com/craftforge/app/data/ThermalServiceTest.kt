package com.craftforge.app.data

import com.craftforge.app.util.RootManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalServiceTest {

    private val report = """
        Thermal Status: 0
        Cached temperatures:
        	Temperature{mValue=99.0, mType=0, mName=OLD, mStatus=0}
        HAL Ready: true
        Current temperatures from HAL:
        	Temperature{mValue=41.5, mType=0, mName=CPU0, mStatus=0}
        	Temperature{mValue=47.25, mType=0, mName=CPU7, mStatus=0}
        	Temperature{mValue=NaN, mType=1, mName=GPU, mStatus=0}
        	Temperature{mValue=33.0, mType=3, mName=skin, mStatus=0}
        Current cooling devices from HAL:
        	CoolingDevice{mValue=0, mType=2, mName=cpu}
        Temperature static thresholds from HAL:
        	TemperatureThreshold{mType=0, mName=CPU0, mHotThrottlingThresholds=[NaN, 95.0]}
    """.trimIndent()

    private var now = 0L
    private var calls = 0
    private var answer = RootManager.CmdResult(0, report, "")
    private val service = ThermalService({ true }, { now }) { calls++; answer }

    @Test
    fun `current readings are preferred to stored ones`() {
        assertEquals(ServiceTemperature(0, "CPU7", 47.25f), service.hottest(ThermalService.CPU))
        assertNull(service.hottest(ThermalService.GPU))
        assertEquals(33f, service.hottest(ThermalService.SKIN)!!.celsius)
        assertEquals("OLD", ThermalService.parse(report.substringBefore("Current temperatures")).single().name)
    }

    @Test
    fun `the service is asked rarely and not at all when it has nothing`() {
        repeat(5) { service.read() }
        assertEquals(1, calls)
        now += 3_000
        answer = RootManager.CmdResult(-1, "", "no_shizuku")
        assertTrue(service.read().isEmpty())
        now += 3_000
        answer = RootManager.CmdResult(0, "HAL Ready: false", "")
        repeat(3) { service.read(); now += 3_000 }
        assertEquals("a failure is retried, silence is not", 3, calls)
        assertTrue(ThermalService({ false }, { now }) { error("no access") }.read().isEmpty())
    }
}
