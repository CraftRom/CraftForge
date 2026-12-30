package com.craftforge.app.util

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
class RefreshRatesTest {

    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("rates", Context.MODE_PRIVATE)
    private val system = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile
    private var hasAccess = true

    /** Команда `settings` так, як її бачить shell. */
    private fun exec(command: String): RootManager.CmdResult {
        if (!hasAccess) return RootManager.CmdResult(-1, "", "no_shizuku")
        val out = command.split("; ").mapNotNull { part ->
            val words = part.split(' ')
            val key = "${words[2]} ${words[3]}"
            when (words[1]) {
                "get" -> system[key] ?: "null"
                "put" -> null.also { system[key] = words[4].trim('\'') }
                else -> null.also { system.remove(key) }
            }
        }
        return RootManager.CmdResult(0, out.joinToString("\n"), "")
    }

    private fun rates(isXiaomi: Boolean = true) = RefreshRates(prefs, { isXiaomi }, ::exec)

    @Test
    fun `only known keys are changed and come back even after a restart`() {
        system["secure user_refresh_rate"] = "120"
        assertTrue(rates().set(60))
        assertTrue(rates().set(90))
        assertEquals(mapOf("secure user_refresh_rate" to "90"), system.toMap())
        assertTrue(rates().restore())
        assertEquals(mapOf("secure user_refresh_rate" to "120"), system.toMap())
        assertFalse(rates().isChanged)
    }

    @Test
    fun `keys that did not exist are deleted again`() {
        assertTrue(rates(isXiaomi = false).set(60))
        assertEquals(setOf("system peak_refresh_rate", "system min_refresh_rate"), system.keys.toSet())
        assertTrue(rates(isXiaomi = false).restore())
        assertTrue(system.isEmpty())
    }

    @Test
    fun `choice made by the user in the meantime stays`() {
        system["secure miui_refresh_rate"] = "120"
        rates().set(60)
        system["secure miui_refresh_rate"] = "144"
        assertTrue(rates().restore())
        assertEquals("144", system["secure miui_refresh_rate"])
    }

    @Test
    fun `original returns even if the next rate was rejected`() {
        system["secure miui_refresh_rate"] = "120"
        assertTrue(rates().set(60))
        val rejecting = RefreshRates(prefs, { true }) { if (" put " in it) RootManager.CmdResult(1, "", "rejected") else exec(it) }
        assertFalse(rejecting.set(90))
        assertTrue(rates().restore())
        assertEquals("120", system["secure miui_refresh_rate"])
    }

    @Test
    fun `rate used earlier but chosen by the user now stays`() {
        system["secure miui_refresh_rate"] = "120"
        rates().set(60)
        rates().set(90)
        system["secure miui_refresh_rate"] = "60"
        assertTrue(rates().restore())
        assertEquals("60", system["secure miui_refresh_rate"])
    }

    @Test
    fun `without access nothing is remembered and the original is not lost`() {
        hasAccess = false
        assertFalse(rates().set(60))
        assertFalse(rates().isChanged)
        hasAccess = true
        system["secure miui_refresh_rate"] = "120"
        rates().set(60)
        hasAccess = false
        assertFalse(rates().restore())
        hasAccess = true
        assertTrue(rates().restore())
        assertEquals("120", system["secure miui_refresh_rate"])
    }

    @Test
    fun `probe tells whether the screen obeys and cleans up`() = runBlocking {
        system["secure miui_refresh_rate"] = "120"
        val rates = rates()
        assertTrue(rates.probe(listOf(60, 90, 120), { system.getValue("secure miui_refresh_rate").toInt() }, waitMs = 400))
        assertFalse(rates.probe(listOf(60, 90, 120), { 120 }, waitMs = 400))
        assertFalse(rates.probe(listOf(60), { 60 }, waitMs = 400))
        assertEquals("120", system["secure miui_refresh_rate"])
        assertFalse(rates.isChanged)
    }

    @Test
    fun `rate follows the app and access that appears later`() {
        system["secure miui_refresh_rate"] = "120"
        val rates = rates()
        rates.setRules(RateRules(true, mapOf("x.reader" to 60)))
        assertEquals(rates.rules.value, rates().rules.value)
        val app = MutableStateFlow<String?>(null)
        val access = MutableStateFlow(false)
        fun await(value: String) {
            val deadline = System.nanoTime() + 10_000_000_000
            while (system["secure miui_refresh_rate"] != value && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(value, system["secure miui_refresh_rate"])
        }
        hasAccess = false
        val scope = CoroutineScope(Dispatchers.IO)
        try {
            scope.launch { RateEngine(app, access, rates).run() }
            app.value = "x.reader"
            Thread.sleep(200)
            assertEquals("120", system["secure miui_refresh_rate"])
            hasAccess = true
            access.value = true
            await("60")
            app.value = "x.other"
            await("120")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `rate is set once access appears without a signal`() = runBlocking {
        system["secure miui_refresh_rate"] = "120"
        val rates = rates().apply { setRules(RateRules(true, mapOf("x.reader" to 60))) }
        val isSet = CompletableDeferred<Unit>()
        hasAccess = false
        val engine = launch(Dispatchers.IO) {
            com.craftforge.app.service.RateEngine(rates, MutableStateFlow("x.reader"), MutableStateFlow(0), settleMs = 10, retryMs = 20) { _, ok ->
                if (ok) isSet.complete(Unit) else hasAccess = true
            }.run()
        }
        try {
            withTimeout(10_000) { isSet.await() }
        } finally {
            engine.cancel()
        }
        assertEquals("60", system["secure miui_refresh_rate"])
    }

    private fun RateEngine(app: MutableStateFlow<String?>, access: MutableStateFlow<Boolean>, rates: RefreshRates) =
        com.craftforge.app.service.RateEngine(rates, app, access, settleMs = 20)
}
