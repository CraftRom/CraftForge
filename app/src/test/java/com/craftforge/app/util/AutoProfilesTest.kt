package com.craftforge.app.util

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import androidx.core.content.edit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class AutoProfilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = RuntimeEnvironment.getApplication()
    private fun file(name: String): SharedPreferences = app.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val tweaks = file("auto-tweaks")
    private val profiles = TweakProfiles(file("auto-profiles"), "alpha")
    private var boot = 1
    private val auto = AutoProfiles(file("auto")) { boot }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val idle = DeviceState(isScreenOn = true, isCharging = false, batteryPercent = 80)
    private val states = MutableStateFlow(idle)
    private val trial = MutableStateFlow(false)
    private val game = TweakProfiles.refOf("Гра")
    private val night = TweakProfiles.refOf("Ніч")

    @Before
    fun setUp() {
        grantReceiverPermission()
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        profiles.save(TweakProfile("Гра", mapOf("saved_test_a" to "9", "saved_zram_comp" to "zstd")))
        profiles.save(TweakProfile("Ніч", mapOf("saved_test_a" to "1", "saved_test_b" to "1")))
        tweaks.edit { putString("saved_test_a", "5"); putString("saved_zram_comp", "lz4") }
    }

    @After
    fun tearDown() {
        // Почате перемикання не переривається; без очікування воно позбавило б root уже наступний тест.
        runBlocking { withTimeout(20_000) { scope.coroutineContext.job.cancelAndJoin() } }
        RootManager.resetForTests(emptyList())
    }

    private fun startEngine() = scope.launch { AutoEngine(tweaks, auto, profiles, states, trial, settleMs = 50).run() }
    private fun saved() = TweakPrefs.saved(tweaks)
    private val own = mapOf("saved_test_a" to "5", "saved_zram_comp" to "lz4")

    private fun await(message: String, condition: () -> Boolean) = runBlocking {
        runCatching { withTimeout(20_000) { while (!condition()) delay(20) } }.onFailure { throw AssertionError("$message: ${saved()}") }
    }

    @Test
    fun `most important condition wins and deleted profiles are skipped`() {
        val rules = AutoRules(true, screenOff = "off", lowBattery = "low", charging = "power", lowLevel = 20, apps = mapOf("x.game" to "game"))
        fun pick(state: DeviceState, exists: (String) -> Boolean = { true }) = rules.choose(state, exists = exists)?.profile
        assertNull(pick(idle))
        assertEquals("low", pick(idle.copy(batteryPercent = 20)))
        assertEquals("power", pick(idle.copy(batteryPercent = 20, isCharging = true)))
        assertEquals("game", pick(idle.copy(batteryPercent = 5, app = "x.game")))
        assertEquals("off", pick(idle.copy(isScreenOn = false, app = "x.game")))
        assertEquals("low", pick(idle.copy(batteryPercent = 5, app = "x.game")) { it != "game" })
        assertNull(pick(idle.copy(batteryPercent = null)))
        assertNull(rules.copy(enabled = false).choose(idle.copy(isCharging = true)))
    }

    @Test
    fun `a sleeping screen ignores the last app even without a usable screen rule`() {
        val rules = AutoRules(true, screenOff = "deleted", lowBattery = "low", apps = mapOf("x.game" to "game"))
        val asleep = idle.copy(isScreenOn = false, app = "x.game")
        assertNull(rules.copy(screenOff = null).choose(asleep))
        assertEquals("low", rules.choose(asleep.copy(batteryPercent = 5)) { it != "deleted" }?.profile)
    }

    @Test
    fun `battery stays hot until it really cools down`() {
        val heat = HeatLatch()
        fun update(value: Float?, level: Int? = 42) = heat.update(value, level)
        assertEquals(listOf(false, true, true, true, false, false), listOf(41.9f, 42f, 38.1f, null, 38f, 41f).map { update(it) })
        assertTrue(update(43f))
        // Нову межу порівнюємо з поточною температурою, а не з попереднім станом.
        assertFalse(update(43f, 45))
        assertTrue(update(45f, 45))
        assertFalse(update(45f, null))
        assertTrue("restarted service", HeatLatch(isHot = true).update(40f, 42))
    }

    @Test
    fun `hot battery outranks everything else`() {
        val rules = AutoRules(true, screenOff = "off", apps = mapOf("x.game" to "game"), hot = "cool")
        assertEquals(AutoChoice(AutoTrigger.HOT, "cool"), rules.choose(idle.copy(app = "x.game"), isHot = true))
        assertEquals("cool", rules.choose(idle.copy(isScreenOn = false), isHot = true)?.profile)
        assertEquals("game", rules.choose(idle.copy(app = "x.game"), isHot = true) { it != "cool" }?.profile)
    }

    @Test
    fun `time of day crosses midnight and yields only to more specific conditions`() {
        val rules = AutoRules(true, lowBattery = "low", charging = "power", time = "night")
        fun at(hour: Int, minute: Int = 0, rules_: AutoRules = rules) = rules_.choose(idle.copy(isCharging = true, minute = hour * 60 + minute))?.profile
        assertEquals(listOf("power", "night", "night", "night", "power"), listOf(at(22, 59), at(23), at(0), at(6, 59), at(7)))
        val day = rules.copy(timeFrom = 9 * 60, timeTo = 18 * 60)
        assertEquals(listOf("power", "night", "power"), listOf(at(8, 59, day), at(9, 0, day), at(18, 0, day)))
        assertEquals("night", at(12, 0, rules.copy(timeFrom = 0, timeTo = 0)))
        assertEquals("low", rules.choose(idle.copy(batteryPercent = 5, minute = 0))?.profile)
        assertNull(rules.choose(idle))
    }

    @Test
    fun `clock is read only when a rule needs it`() = runBlocking {
        fun state() = runBlocking { withTimeout(10_000) { DeviceStateWatcher(app, auto.rules).states().first() } }
        auto.setRules(AutoRules(true, charging = game))
        assertNull(state().minute)
        auto.setRules(AutoRules(true, time = night))
        assertTrue(state().minute in 0 until 24 * 60)
    }

    private fun comparison(measure: suspend () -> Unit = {}): Pair<ProfileComparison, List<String?>> {
        val seen = mutableListOf<String?>()
        return ProfileComparison(tweaks, auto, profiles, {
            seen += saved()["saved_test_a"]
            measure()
            Measurement(seen.size * 1_000L, auto.active.value?.choice?.profile.orEmpty(), 0, null, false, mapOf(Metric.CPU_ALL to Reading(100.0 + seen.size, 0.0)))
        }, settleMs = 1) to seen
    }

    @Test
    fun `comparison measures both profiles in a mirrored order and brings the own tweaks back`() = runBlocking {
        val (comparison, seen) = comparison { assertEquals("lz4", saved()["saved_zram_comp"]) }
        val result = comparison.run(game, night)!!
        assertEquals(listOf("9", "1", "1", "9"), seen)
        // 101 і 104 проти 102 і 103: рівномірне нагрівання переваги не дає.
        assertEquals(listOf(102.5, 102.5), listOf(result.first, result.second).map { it.readings.getValue(Metric.CPU_ALL).value })
        assertEquals(listOf(game, night), listOf(result.first.profile, result.second.profile))
        assertEquals(own, saved())
        assertNull(auto.active.value)
        assertFalse(auto.isComparing.value)
        assertEquals("own tweaks are a profile too", listOf("5", "1", "1", "5"), comparison().let { (own, seen) -> own.run(TweakProfiles.CUSTOM, night); seen })
    }

    @Test
    fun `stopped comparison brings the own tweaks back`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val job = scope.launch { comparison { started.complete(Unit); delay(60_000) }.first.run(night, game) }
        withTimeout(20_000) { started.await() }
        assertEquals("1", saved()["saved_test_b"])
        job.cancelAndJoin()
        assertEquals(own, saved())
        assertFalse(auto.isComparing.value)
    }

    @Test
    fun `conditions wait for the comparison and the own choice made meanwhile stays`() = runBlocking {
        auto.setRules(AutoRules(true, charging = game))
        startEngine()
        val chosen = mapOf("saved_test_a" to "3")
        val (comparison, seen) = comparison {
            states.value = idle.copy(isCharging = true)
            delay(300)
            assertEquals(AutoTrigger.COMPARISON, auto.active.value?.choice?.trigger)
        }
        assertNotNull(comparison.run(night, TweakProfiles.STOCK))
        assertEquals(4, seen.size)
        await("condition not applied") { auto.active.value?.choice == AutoChoice(AutoTrigger.CHARGING, game) }

        assertNull(comparison { TweakApplier.switchTo(tweaks, chosen, auto) }.first.run(night, game))
        assertEquals(chosen, saved())
    }

    @Test
    fun `hot profile ends only after cooling down`() {
        auto.setRules(AutoRules(true, hot = night))
        startEngine()
        states.value = idle.copy(temperatureC = 42.5f)
        await("not switched") { saved()["saved_test_b"] == "1" && auto.active.value != null }
        states.value = idle.copy(temperatureC = 40f)
        Thread.sleep(400)
        assertEquals("1", saved()["saved_test_b"])
        states.value = idle.copy(temperatureC = 37f)
        await("not returned") { saved() == own && auto.active.value == null }
    }

    @Test
    fun `rules survive a restart`() {
        val rules = AutoRules(true, screenOff = night, lowLevel = 30, apps = mapOf("x.game" to game), hot = night, hotLevel = 45, time = night, timeFrom = 30, timeTo = 90)
        auto.setRules(rules)
        assertEquals(rules, AutoProfiles(file("auto")) { boot }.rules.value)
    }

    @Test
    fun `own tweaks return with the changes made meanwhile and zram stays`() {
        auto.setRules(AutoRules(true, charging = game))
        startEngine()
        states.value = idle.copy(isCharging = true)
        await("not switched") { saved() == mapOf("saved_test_a" to "9", "saved_zram_comp" to "lz4") }

        tweaks.edit { putString("saved_test_c", "7") }
        assertEquals(own + ("saved_test_c" to "7"), auto.base(tweaks))
        states.value = idle
        await("not returned") { saved() == own + ("saved_test_c" to "7") && auto.active.value == null }
    }

    @Test
    fun `changing from one condition to another keeps the own tweaks`() {
        auto.setRules(AutoRules(true, charging = game, screenOff = night))
        startEngine()
        states.value = idle.copy(isCharging = true)
        await("no game") { saved()["saved_test_a"] == "9" }
        states.value = idle.copy(isCharging = true, isScreenOn = false)
        await("no night") { saved()["saved_test_b"] == "1" }
        assertEquals(own, auto.base(tweaks))
        auto.setRules(auto.rules.value.copy(enabled = false))
        await("not returned") { saved() == own }
    }

    @Test
    fun `manual choice holds until the condition changes`() {
        auto.setRules(AutoRules(true, charging = game))
        startEngine()
        states.value = idle.copy(isCharging = true)
        await("not switched") { auto.active.value != null && saved()["saved_test_a"] == "9" }

        val chosen = mapOf("saved_test_a" to "3")
        runBlocking { TweakApplier.switchTo(tweaks, chosen, auto) }
        states.value = idle.copy(isCharging = true, batteryPercent = 81)
        Thread.sleep(400)
        assertEquals(chosen, saved())

        states.value = idle
        await("still held") { auto.wanted == null }
        Thread.sleep(400)
        states.value = idle.copy(isCharging = true)
        await("not switched again") { saved()["saved_test_a"] == "9" }
        assertEquals(chosen, auto.base(tweaks))
    }

    @Test
    fun `nothing is switched while a change waits for the answer`() {
        auto.setRules(AutoRules(true, charging = game))
        trial.value = true
        startEngine()
        states.value = idle.copy(isCharging = true)
        Thread.sleep(400)
        assertEquals(own, saved())
        trial.value = false
        await("not switched") { saved()["saved_test_a"] == "9" }
    }

    @Test
    fun `switch is retried until root answers`() {
        RootManager.resetForTests(emptyList())
        auto.setRules(AutoRules(true, charging = game))
        states.value = idle.copy(isCharging = true)
        scope.launch { AutoEngine(tweaks, auto, profiles, states, trial, settleMs = 20, retryMs = 50).run() }
        Thread.sleep(400)
        assertEquals(own, saved())
        RootManager.resetForTests(listOf(createFakeSu(tmp.newFolder())))
        await("not retried") { saved()["saved_test_a"] == "9" }
    }

    @Test
    fun `processor is kept awake only while switching`() {
        val calls = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        auto.setRules(AutoRules(true, screenOff = night))
        scope.launch { AutoEngine(tweaks, auto, profiles, states, trial, keepAwake = { calls += it }, settleMs = 50).run() }
        Thread.sleep(300)
        assertTrue(calls.isEmpty())
        states.value = idle.copy(isScreenOn = false)
        await("not switched") { saved()["saved_test_b"] == "1" && calls.size == 2 }
        states.value = idle.copy(isScreenOn = false, batteryPercent = 79)
        Thread.sleep(300)
        assertEquals(listOf(true, false), calls)
    }

    @Test
    fun `manual choice does not outlive the service`() {
        auto.setRules(AutoRules(true, charging = game))
        states.value = idle.copy(isCharging = true)
        val first = startEngine()
        await("not switched") { auto.active.value != null }
        runBlocking { TweakApplier.switchTo(tweaks, own, auto) }
        first.cancel()
        auto.forget()
        startEngine()
        await("not switched again") { saved()["saved_test_a"] == "9" }
    }

    @Test
    fun `reboot starts from the own tweaks, app restart does not`() {
        runBlocking { TweakApplier.switchAuto(tweaks, auto, AutoChoice(AutoTrigger.CHARGING, night), profiles.resolve(night)!!) }
        assertEquals("1", saved()["saved_test_b"])
        AutoProfiles(file("auto")) { boot }.apply { recover(tweaks); assertNotNull(active.value) }
        assertEquals("1", saved()["saved_test_b"])

        boot = 2
        AutoProfiles(file("auto")) { boot }.apply { recover(tweaks); assertNull(active.value) }
        assertEquals(own, saved())
    }

    @Test
    fun `repeated reboots right after a switch turn automation off`() {
        auto.setRules(AutoRules(true, charging = night))
        val choice = AutoChoice(AutoTrigger.CHARGING, night)
        fun switchAndReboot(isStable: Boolean): Boolean {
            val current = AutoProfiles(file("auto")) { boot }
            runBlocking { TweakApplier.switchAuto(tweaks, current, choice, profiles.resolve(night)!!) }
            if (isStable) current.markStable()
            boot++
            return AutoProfiles(file("auto")) { boot }.recover(tweaks)
        }
        assertEquals(false, switchAndReboot(isStable = false))
        assertEquals(false, switchAndReboot(isStable = true))
        assertEquals(false, switchAndReboot(isStable = false))
        assertTrue(AutoProfiles(file("auto")) { boot }.rules.value.enabled)
        assertTrue(switchAndReboot(isStable = false))
        assertEquals(AutoRules(false, charging = night), AutoProfiles(file("auto")) { boot }.rules.value)
        assertEquals(own, saved())
    }

    @Test
    fun `battery, charger and screen are watched`() = runBlocking {
        val battery = Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_LEVEL, 30).putExtra(BatteryManager.EXTRA_SCALE, 200).putExtra(BatteryManager.EXTRA_PLUGGED, 1)
            .putExtra(BatteryManager.EXTRA_TEMPERATURE, 415)
        // Останній стан батареї система віддає одразу під час реєстрації приймача.
        var registrations = 0
        var releases = 0
        val context = object : ContextWrapper(app) {
            override fun unregisterReceiver(receiver: BroadcastReceiver) {
                releases++
                super.unregisterReceiver(receiver)
            }
            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter, permission: String?, scheduler: Handler?, flags: Int): Intent {
                registrations++
                super.registerReceiver(receiver, filter, permission, scheduler, flags)
                return battery
            }
            // До Android 13 той самий виклик іде без прапорців.
            @SuppressLint("UnspecifiedRegisterReceiverFlag")
            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter, permission: String?, scheduler: Handler?): Intent {
                registrations++
                super.registerReceiver(receiver, filter, permission, scheduler)
                return battery
            }
        }
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        suspend fun state(rules: AutoRules): DeviceState {
            auto.setRules(rules)
            return withTimeout(10_000) { DeviceStateWatcher(context, auto.rules).states().first() }
        }
        val screenOnly = DeviceState(isScreenOn = false, isCharging = false, batteryPercent = null)
        assertEquals("no rule needs the battery", screenOnly, state(AutoRules(true, screenOff = night)))
        assertEquals("rules are off", screenOnly, state(AutoRules(false, hot = night)))
        assertNull(state(AutoRules(true, lowBattery = night)).temperatureC)
        registrations = 0
        releases = 0
        val state = state(AutoRules(true, hot = night))
        assertEquals(DeviceState(isScreenOn = false, isCharging = true, batteryPercent = 15, temperatureC = 41.5f), state)
        assertEquals(1, registrations)
        assertEquals(1, releases)
        assertNull("history would grow", withTimeout(10_000) { DeviceStateWatcher(context, auto.rules).powerStates().first() }.temperatureC)
    }

    @Test
    fun `battery is listened to only while a rule depends on it`() = runBlocking {
        fun listeners(action: String) = shadowOf(app).registeredReceivers.count { it.intentFilter.hasAction(action) }
        suspend fun await(battery: Int, screen: Int) = withTimeout(10_000) {
            while (listeners(Intent.ACTION_BATTERY_CHANGED) != battery || listeners(Intent.ACTION_SCREEN_OFF) != screen) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
        val batteryBefore = listeners(Intent.ACTION_BATTERY_CHANGED)
        val screenBefore = listeners(Intent.ACTION_SCREEN_OFF)
        auto.setRules(AutoRules(true, screenOff = night))
        val seen = MutableStateFlow<DeviceState?>(null)
        val job = scope.launch { DeviceStateWatcher(app, auto.rules).states().collect { seen.value = it } }
        await(batteryBefore, screenBefore + 1)
        auto.setRules(AutoRules(true, screenOff = night, charging = game))
        await(batteryBefore + 1, screenBefore + 1)
        app.sendBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_PLUGGED, 1))
        shadowOf(Looper.getMainLooper()).idle()
        withTimeout(10_000) { seen.first { it?.isCharging == true } }
        auto.setRules(AutoRules(false, screenOff = night, charging = game))
        await(batteryBefore, screenBefore)
        job.cancelAndJoin()
    }

    @Test
    fun `app on screen is known only with the usage access`() {
        val now = System.currentTimeMillis()
        val usage = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        fun event(name: String, time: Long, type: Int, activity: String = "Main") =
            usage.addEvent(EventBuilder.buildEvent().setPackage(name).setClass(activity).setTimeStamp(time).setEventType(type).build())
        event("x.game", now - 60_000, UsageEvents.Event.ACTIVITY_RESUMED)
        event("x.other", now - 50_000, UsageEvents.Event.ACTIVITY_PAUSED)
        fun access(mode: Int) = shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, mode)
        access(AppOpsManager.MODE_DEFAULT)
        assertNull(ForegroundApp(app).current(now))
        assertSame("one poll serves every listener", ForegroundApp.watch(app), ForegroundApp.watch(app))

        access(AppOpsManager.MODE_ALLOWED)
        assertTrue(ForegroundApp.hasAccess(app))
        val foreground = ForegroundApp(app)
        assertEquals("x.game", foreground.current(now))
        event("x.home", now + 1_000, UsageEvents.Event.ACTIVITY_RESUMED)
        assertEquals("x.home", foreground.current(now + 2_000))
        assertEquals("x.home", foreground.current(now + 60_000))
        event("x.home", now + 61_000, UsageEvents.Event.ACTIVITY_PAUSED)
        assertNull(foreground.current(now + 62_000))
        event("x.game", now + 63_000, UsageEvents.Event.ACTIVITY_RESUMED)
        assertEquals("x.game", foreground.current(now + 64_000))
        event("x.game", now + 65_000, UsageEvents.Event.ACTIVITY_RESUMED, "Play")
        event("x.game", now + 66_000, UsageEvents.Event.ACTIVITY_PAUSED)
        assertEquals("x.game", foreground.current(now + 67_000))
        assertNull(foreground.current(now - 120_000))
        assertEquals("x.game", foreground.current(now + 68_000))
        access(AppOpsManager.MODE_DEFAULT)
        assertNull(foreground.current(now + 69_000))
        access(AppOpsManager.MODE_ALLOWED)
        assertNull(foreground.current(now + 7_200_000))
    }

    @Test
    fun `profile chosen while the automatic one waited in the queue stays`() = runBlocking {
        val choice = AutoChoice(AutoTrigger.CHARGING, game)
        auto.wanted = choice
        val chosen = mapOf("saved_test_a" to "3")
        TweakApplier.switchTo(tweaks, chosen, auto)
        assertNull(TweakApplier.switchAuto(tweaks, auto, choice, mapOf("saved_test_a" to "9")))
        assertEquals(chosen, saved())
        assertNull(auto.active.value)
    }

    @Test
    fun `stopping the service returns a profile that was still waiting in the queue`() = runBlocking {
        val queue = CompletableDeferred<Unit>()
        val own = saved()
        val busy = launch { TweakQueue.run { queue.await() } }
        yield()
        val switching = launch(start = CoroutineStart.UNDISPATCHED) {
            TweakApplier.switchAuto(tweaks, auto, AutoChoice(AutoTrigger.CHARGING, game), mapOf("saved_test_a" to "9"))
        }
        val release = launch(start = CoroutineStart.UNDISPATCHED) { auto.release(tweaks, trial) { false } }
        queue.complete(Unit)
        withTimeout(20_000) { joinAll(busy, switching, release) }
        assertNull(auto.active.value)
        assertEquals(own, saved())
    }

    @Test
    fun `service started again keeps the automatic profile`() = runBlocking {
        val choice = AutoChoice(AutoTrigger.CHARGING, game)
        TweakApplier.switchAuto(tweaks, auto, choice, mapOf("saved_test_a" to "9"))
        trial.value = true
        val isWatched = AtomicBoolean()
        val release = launch { auto.release(tweaks, trial, isWatched::get) }
        delay(100)
        isWatched.set(true)
        trial.value = false
        withTimeout(20_000) { release.join() }
        assertEquals(choice, auto.active.value?.choice)
        assertEquals("9", saved()["saved_test_a"])
    }

    @Test
    fun `without root the manager is not asked again and again`() {
        val asked = tmp.newFile("asked")
        val su = java.io.File(tmp.newFolder(), "su").apply { writeText("#!/bin/bash\necho x >> '${asked.path}'\nexit 1\n"); setExecutable(true) }
        RootManager.resetForTests(listOf(su.path))
        RootManager.hasRoot()
        auto.setRules(AutoRules(true, charging = game))
        states.value = idle.copy(isCharging = true)
        scope.launch { AutoEngine(tweaks, auto, profiles, states, trial, settleMs = 20, retryMs = 50).run() }
        // Довше за паузу після відмови, яку витримує сам RootManager.
        Thread.sleep(6_500)
        assertEquals(1, asked.readLines().size)
    }

    @Test
    fun `profile edited while it works is applied again`() {
        auto.setRules(AutoRules(true, charging = game))
        states.value = idle.copy(isCharging = true)
        startEngine()
        await("not switched") { saved()["saved_test_a"] == "9" }
        profiles.save(TweakProfile("Гра", mapOf("saved_test_a" to "8")))
        await("not updated") { saved()["saved_test_a"] == "8" }
        states.value = idle
        await("not returned") { saved() == own }
    }
}
