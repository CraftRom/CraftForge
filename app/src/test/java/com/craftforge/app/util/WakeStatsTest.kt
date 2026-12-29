package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WakeStatsTest {

    private val out = """
          Time on battery: 5h 3m 2s 100ms (99.9%) realtime, 1h 0m 0s 0ms (20%) uptime
          Time on battery screen off: 4h 0m 0s 0ms (80.0%) realtime, 1h 0m 0s 500ms (20.0%) uptime
          Kernel Wake lock wlan: rx: 10m 1s 200ms (55 times) realtime
          Kernel Wake lock tiny: 200ms (5 times) realtime
          Wakeup reason 100 qcom,smd-rpm:wifi: 2m 0s 0ms (33 times) realtime
          Wake lock u0a201 *job*/x.mail/.Sync: 5m 0s 0ms (10 times) max=1000 realtime
          Wake lock u0a201 mail: push: 1m 0s 0ms (2 times) max=1000 realtime
          Wake lock 1000 *alarm*: 30s 0ms (7 times) max=100 realtime
          Wake lock 1001 radio: 15s 0ms (3 times) realtime
            Wake lock *alarm*: 9h 3s 2ms partial (4 times) max=5 realtime
    """.trimIndent()

    private fun read(text: String) = WakeStats(RuntimeEnvironment.getApplication()) { RootManager.CmdResult(0, text, "") }.read()

    @Test
    fun `time is counted once and grouped by app`() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setPackagesForUid(10201, "x.mail")
        val report = read(out)!!
        assertEquals(4 * 3_600_000L, report.screenOffMs)
        assertEquals(3_600_500L, report.awakeMs)
        assertEquals(
            listOf(
                WakeSource("x.mail", "x.mail", 360_000, 12, listOf("*job*/x.mail/.Sync", "mail: push")),
                WakeSource(null, null, 45_000, 10, listOf("*alarm*", "radio"))
            ), report.apps
        )
        assertEquals(listOf(WakeSource("wlan: rx", null, 601_200, 55)), report.kernel)
        assertEquals(listOf("100 qcom,smd-rpm:wifi"), report.reasons.map { it.name })
    }

    @Test
    fun `no answer is not an empty report`() {
        assertNull(read(""))
        assertNull(read("Permission Denial"))
    }
}
