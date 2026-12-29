package com.craftforge.app.util

import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppUsageStatsTest {

    private val app: Context = RuntimeEnvironment.getApplication()
    private val minute = 60_000L
    private val hour = 60 * minute

    /** Проміжок у тестах починається о 0-й хвилині й закінчується о 24-й годині. */
    private val now = BatteryHistory.DAY_MS

    private fun on(name: String, at: Long, screen: String = "Main") = UseEvent(at, Event.ACTIVITY_RESUMED, name, screen)
    private fun off(name: String, at: Long, screen: String = "Main") = UseEvent(at, Event.ACTIVITY_PAUSED, name, screen)
    private fun device(type: Int, at: Long) = UseEvent(at, type)

    private fun stats(events: List<UseEvent>?, traffic: Map<Int, Traffic>? = emptyMap(), samples: List<BatterySample> = emptyList()) =
        AppUsageStats(app, { _, _ -> events }, { _, _ -> traffic }, { samples }, { now })

    private fun install(uid: Int, vararg names: String) = shadowOf(app.packageManager).run {
        names.forEach { name ->
            installPackage(PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply {
                    packageName = name
                    this.uid = uid
                    this.name = name
                    nonLocalizedLabel = name.substringAfterLast('.')
                    flags = ApplicationInfo.FLAG_INSTALLED
                }
            })
        }
        setPackagesForUid(uid, *names)
    }

    @Test
    fun `moving between screens of an app is one session`() {
        val events = listOf(on("a", 0), off("a", minute), on("a", minute + 500, "Second"), off("a", 5 * minute, "Second"), on("a", 20 * minute), off("a", 21 * minute))
        assertEquals(listOf(Session("a", 0, 5 * minute), Session("a", 20 * minute, 21 * minute)), AppUsageStats.sessions(events, 0, now))
    }

    @Test
    fun `split screen counts for both apps`() {
        val events = listOf(on("a", 0), on("b", minute), off("a", 3 * minute), off("b", 4 * minute))
        assertEquals(listOf(Session("a", 0, 3 * minute), Session("b", minute, 4 * minute)), AppUsageStats.sessions(events, 0, now))
    }

    @Test
    fun `sessions are cut at the edges, by the screen and by a sudden power loss`() {
        val events = listOf(
            on("a", -hour), off("a", hour), on("b", 2 * hour), device(Event.SCREEN_NON_INTERACTIVE, 3 * hour), off("b", 5 * hour),
            on("c", 6 * hour), device(Event.KEYGUARD_HIDDEN, 7 * hour), device(Event.DEVICE_STARTUP, 10 * hour), on("d", 23 * hour)
        )
        assertEquals(
            listOf(Session("a", 0, hour), Session("b", 2 * hour, 3 * hour), Session("c", 6 * hour, 7 * hour), Session("d", 23 * hour, now)),
            AppUsageStats.sessions(events, 0, now)
        )
    }

    @Test
    fun `screen time starts at the edge and skips the time off`() {
        val events = listOf(
            device(Event.SCREEN_INTERACTIVE, -hour), device(Event.SCREEN_NON_INTERACTIVE, hour),
            device(Event.SCREEN_INTERACTIVE, 2 * hour), device(Event.KEYGUARD_HIDDEN, 3 * hour), device(Event.DEVICE_STARTUP, 9 * hour),
            device(Event.SCREEN_INTERACTIVE, 23 * hour)
        )
        assertEquals(3 * hour, AppUsageStats.screenMs(events, 0, now))
    }

    @Test
    fun `drain is shared by the time on the screen and only on battery`() {
        fun sample(at: Long, percent: Int, charging: Boolean = false, screen: Boolean = true, start: Boolean = false) =
            BatterySample(at, percent, charging, screen, TweakProfiles.STOCK, isStart = start)
        val samples = listOf(
            sample(0, 100), sample(hour, 90), sample(2 * hour, 86, screen = false), sample(3 * hour, 85, charging = true),
            sample(4 * hour, 100, start = true), sample(5 * hour, 98)
        )
        val spent = AppUsageStats.drainByApp(samples, listOf(Session("a", 0, hour + hour / 2), Session("b", hour + hour / 2, 5 * hour)))
        assertEquals(AppUsageStats.Spent(hour + hour / 2, 12.0), spent["a"]!!.let { it.copy(percent = Math.round(it.percent * 100) / 100.0) })
        assertEquals(AppUsageStats.Spent(hour + hour / 2, 4.0), spent["b"]!!.let { it.copy(percent = Math.round(it.percent * 100) / 100.0) })
    }

    @Test
    fun `traffic of a number without apps is skipped`() {
        shadowOf(app.packageManager).setPackagesForUid(10333)
        val report = stats(emptyList(), mapOf(10333 to Traffic(5, 5))).report(BatteryHistory.DAY_MS)!!
        assertEquals(emptyList<AppUse>(), report.apps)
    }

    @Test
    fun `apps with a common number are one row and the system has no name`() {
        install(10201, "x.game")
        install(10202, "x.sync", "x.core")
        val stats = stats(
            listOf(on("x.game", hour), off("x.game", 3 * hour), on("x.gone", 4 * hour), off("x.gone", 5 * hour), device(Event.KEYGUARD_HIDDEN, 6 * hour)),
            mapOf(10201 to Traffic(100, 10), 10202 to Traffic(500, 500), 1000 to Traffic(7, 7), 0 to Traffic(3, 3), -4 to Traffic(9, 9), 1010201 to Traffic(9, 9), 10999 to Traffic(9, 9)),
            listOf(BatterySample(hour, 90, false, true, TweakProfiles.STOCK), BatterySample(3 * hour, 80, false, true, TweakProfiles.STOCK))
        )
        val report = stats.report(BatteryHistory.DAY_MS)!!
        val byName = report.apps.associateBy { it.name }
        assertEquals(setOf("game", "core", "x.gone", null), byName.keys)
        byName.getValue("game").let {
            assertEquals(2 * hour, it.screenMs)
            assertEquals(1, it.opens)
            assertEquals(5.0, it.drainPerHour!!, 0.01)
            assertEquals(Traffic(100, 10), it.traffic)
        }
        assertEquals(listOf("x.core", "x.sync"), byName.getValue("core").packages)
        assertNull(byName.getValue("x.gone").drainPerHour)
        assertEquals(Traffic(10, 10), byName.getValue(null).traffic)
        assertEquals(ScreenUse(null, 0, 1), stats.screen(BatteryHistory.DAY_MS))
        assertEquals("an hour without events is normal", null, report.since)
    }

    @Test
    fun `missing answers are told from empty ones`() {
        assertNull(stats(null).report(BatteryHistory.DAY_MS))
        assertNull(stats(null).screen(BatteryHistory.DAY_MS))
        assertFalse(stats(emptyList(), traffic = null).report(BatteryHistory.DAY_MS)!!.hasTraffic)
        assertEquals("the system no longer has older events", 5 * hour, stats(listOf(on("a", 5 * hour))).report(BatteryHistory.DAY_MS)!!.since)
        assertEquals("no data", stats(null).describe())
        assertEquals("0 events since -, apps with traffic no data", stats(emptyList(), traffic = null).describe())
    }

    @Test
    fun `events are read from the system only with the access`() {
        val time = System.currentTimeMillis()
        val usage = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        fun event(type: Int, at: Long) = usage.addEvent(EventBuilder.buildEvent().setPackage("x.game").setClass("Main").setTimeStamp(at).setEventType(type).build())
        event(Event.ACTIVITY_RESUMED, time - hour)
        event(Event.KEYGUARD_SHOWN, time - hour / 2)
        event(Event.ACTIVITY_PAUSED, time - minute)
        fun access(mode: Int) = shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, mode)
        access(AppOpsManager.MODE_DEFAULT)
        assertNull(AppUsageStats.open(app).report(BatteryHistory.DAY_MS))
        access(AppOpsManager.MODE_ALLOWED)
        val report = AppUsageStats.open(app).report(BatteryHistory.DAY_MS)!!
        assertEquals(59 * minute, report.apps.single { it.key == "x.game" }.screenMs)
        assertTrue(AppUsageStats.open(app).describe().startsWith("2 events since"))
        access(AppOpsManager.MODE_DEFAULT)
    }
}
