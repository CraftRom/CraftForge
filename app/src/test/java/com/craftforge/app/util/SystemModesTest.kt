package com.craftforge.app.util

import android.content.Context
import com.craftforge.app.service.ModeEngine
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SystemModesTest {

    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("modes", Context.MODE_PRIVATE)
    private val system = ConcurrentHashMap(mapOf("night" to "auto", "global window_animation_scale" to "0.5"))

    @Volatile
    private var hasAccess = true

    private fun exec(command: String): RootManager.CmdResult {
        if (!hasAccess) return RootManager.CmdResult(-1, "", "no_shizuku")
        val out = command.split("; ").mapNotNull { part ->
            val words = part.split(' ')
            if ("uimode" in part) {
                words.getOrNull(3)?.let { system["night"] = it }
                return@mapNotNull "Night mode: ${system["night"]}"
            }
            val key = "${words[2]} ${words[3]}"
            when (words[1]) {
                "get" -> system[key] ?: "null"
                "put" -> null.also { system[key] = words[4].trim('\'') }
                else -> null.also { system.remove(key) }
            }
        }
        return RootManager.CmdResult(0, out.joinToString("\n"), "")
    }

    private fun modes() = SystemModes(prefs, ::exec)
    private fun state(screen: Boolean = true, charging: Boolean = false, percent: Int = 80) = DeviceState(screen, charging, percent)

    @Test
    fun `battery matters only to the rules that depend on it`() {
        fun needs(mode: SystemMode, trigger: AutoTrigger, enabled: Boolean = true) = ModeRules(enabled, mapOf(mode to trigger)).needsBattery
        assertFalse(needs(SystemMode.DARK_THEME, AutoTrigger.SCREEN_OFF))
        assertTrue(needs(SystemMode.DARK_THEME, AutoTrigger.LOW_BATTERY))
        assertTrue(needs(SystemMode.NO_ANIMATIONS, AutoTrigger.CHARGING))
        assertTrue("a cable turns battery saver off", needs(SystemMode.POWER_SAVE, AutoTrigger.SCREEN_OFF))
        assertFalse(needs(SystemMode.POWER_SAVE, AutoTrigger.LOW_BATTERY, enabled = false))
    }

    @Test
    fun `every mode follows its own condition`() {
        val rules = ModeRules(true, mapOf(SystemMode.POWER_SAVE to AutoTrigger.SCREEN_OFF, SystemMode.DARK_THEME to AutoTrigger.LOW_BATTERY, SystemMode.NO_ANIMATIONS to AutoTrigger.CHARGING))
        assertTrue(rules.wanted(state()).isEmpty())
        assertEquals(setOf(SystemMode.POWER_SAVE, SystemMode.DARK_THEME), rules.wanted(state(screen = false, percent = 20)))
        assertEquals("Android has no battery saver while charging", setOf(SystemMode.NO_ANIMATIONS), rules.wanted(state(screen = false, charging = true, percent = 5)))
        assertTrue(rules.copy(enabled = false).wanted(state(screen = false)).isEmpty())
        assertEquals(rules, ModeRules.fromJson(rules.toJson()))
    }

    @Test
    fun `what was before returns even after a restart`() {
        val before = system.toMap()
        SystemMode.entries.forEach { assertTrue(modes().turnOn(it)) }
        assertEquals("yes", system["night"])
        assertEquals("0", system["global animator_duration_scale"])
        assertTrue(modes().isAnyChanged)
        assertTrue(modes().restoreAll())
        assertEquals(before, system.toMap())
        assertFalse(modes().isAnyChanged)
    }

    @Test
    fun `choices of the user stay`() {
        system["global low_power"] = "1"
        assertTrue(modes().turnOn(SystemMode.POWER_SAVE))
        assertTrue(modes().restoreAll())
        assertEquals("it was on before us", "1", system["global low_power"])

        modes().turnOn(SystemMode.DARK_THEME)
        system["night"] = "no"
        assertTrue(modes().restoreAll())
        assertEquals("no", system["night"])
    }

    @Test
    fun `schedule returns whatever this Android calls it`() = listOf("custom", "custom_schedule", "custom_bedtime").forEach { name ->
        system["night"] = name
        assertTrue(name, modes().turnOn(SystemMode.DARK_THEME))
        assertTrue(modes().restoreAll())
        assertEquals(name, system["night"])
    }

    @Test
    fun `without access nothing is remembered and the original is not lost`() {
        hasAccess = false
        assertFalse(modes().turnOn(SystemMode.DARK_THEME))
        assertFalse(modes().isAnyChanged)
        hasAccess = true
        modes().turnOn(SystemMode.DARK_THEME)
        hasAccess = false
        assertFalse(modes().restoreAll())
        hasAccess = true
        assertTrue(modes().restoreAll())
        assertEquals("auto", system["night"])
    }

    /** Root-менеджер після завантаження відповідає не одразу, а сигналу про це немає. */
    @Test
    fun `engine tries again without any signal but not forever`() {
        val modes = modes().apply { setRules(ModeRules(true, mapOf(SystemMode.POWER_SAVE to AutoTrigger.SCREEN_OFF))) }
        val results = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        hasAccess = false
        fun run(onResult: () -> Unit) = runBlocking {
            results.clear()
            val engine = launch(Dispatchers.IO) {
                ModeEngine(modes, MutableStateFlow(state(screen = false)), MutableStateFlow(0), settleMs = 10, retryMs = 20) { _, ok ->
                    results += ok
                    onResult()
                }.run()
            }
            delay(1_000)
            engine.cancel()
        }
        run { }
        assertEquals(List(5) { false }, results)
        run { hasAccess = true }
        assertEquals(listOf(false, true), results)
        assertEquals("1", system["global low_power"])
    }

    @Test
    fun `engine switches with the state and retries when access appears`() {
        val modes = modes().apply { setRules(ModeRules(true, mapOf(SystemMode.POWER_SAVE to AutoTrigger.SCREEN_OFF))) }
        val states = MutableStateFlow(state(screen = false))
        val access = MutableStateFlow(false)
        fun await(value: String?) {
            val deadline = System.nanoTime() + 10_000_000_000
            while (system["global low_power"] != value && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(value, system["global low_power"])
        }
        hasAccess = false
        val scope = CoroutineScope(Dispatchers.IO)
        try {
            scope.launch { ModeEngine(modes, states, access, settleMs = 10).run() }
            Thread.sleep(100)
            hasAccess = true
            access.value = true
            await("1")
            states.value = state()
            await(null)
        } finally {
            scope.cancel()
        }
    }
}
