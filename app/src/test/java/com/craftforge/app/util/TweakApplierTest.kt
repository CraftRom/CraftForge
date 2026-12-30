package com.craftforge.app.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TweakApplierTest {

    private val prefs = TweakPrefs.open(RuntimeEnvironment.getApplication())
    private val done = RootManager.CmdResult(0, "", "")

    @Before
    fun setUp() = RootManager.resetForTests(emptyList())

    @Test
    fun `profile chosen during a zram rebuild is not mixed with it`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val zram = async(Dispatchers.IO) {
            TweakApplier.setZram(prefs, "lz4", change = { _, _ -> started.complete(Unit); finish.await(); done })
        }
        started.await()
        val profile = mapOf("saved_swappiness" to "60")
        val switch = async(Dispatchers.IO) { TweakApplier.switchTo(prefs, profile) }
        Thread.sleep(200)
        assertFalse(switch.isCompleted)
        finish.complete(Unit)
        zram.await()
        switch.await()
        assertEquals(profile, TweakPrefs.saved(prefs))
    }

    @Test
    fun `only an accepted algorithm is saved`() = runBlocking {
        TweakApplier.setZram(prefs, "zstd", change = { _, _ -> done.copy(code = -1) })
        assertTrue(TweakPrefs.saved(prefs).isEmpty())
        TweakApplier.setZram(prefs, "zstd", change = { _, _ -> done })
        assertEquals(mapOf("saved_zram_comp" to "zstd"), TweakPrefs.saved(prefs))
    }

    @Test
    fun `an algorithm refused because of a full swap waits for the restart`() = runBlocking {
        val before = TweakApplier.bootCount
        val manager = ZramManager.default
        try {
            var boot = 7
            TweakApplier.bootCount = { boot }
            val full = done.copy(code = -1, err = "swapoff_timeout")
            TweakApplier.setZram(prefs, "zstd", change = { _, _ -> full })
            assertTrue("nobody would apply it later", TweakPrefs.saved(prefs).isEmpty())

            prefs.edit().putBoolean(BootGuard.KEY_RUN_ON_BOOT, true).commit()
            TweakApplier.setZram(prefs, "zstd", change = { _, _ -> done.copy(code = -1, err = "comp_algorithm_restore_failed") })
            assertTrue(TweakPrefs.saved(prefs).isEmpty())
            TweakApplier.setZram(prefs, "zstd", change = { _, _ -> full })
            val chosen = mapOf("saved_zram_comp" to "zstd")
            assertEquals(chosen, TweakPrefs.saved(prefs))
            assertTrue(TweakApplier.isZramDeferred(prefs))

            // Служба могла перезапуститися: повторна спроба лише знову навантажила б телефон і стерла вибір.
            var reads = 0
            ZramManager.default = ZramManager(object : ZramBackend {
                override fun exists(path: String) = false
                override fun read(path: String): String? { reads++; return null }
                override fun write(path: String, value: String) = error("nothing may be written")
                override fun exec(cmd: String, timeoutSec: Long) = error("nothing may be run")
            })
            TweakApplier.applySaved(prefs)
            assertEquals(0, reads)
            boot = 8
            TweakApplier.applySaved(prefs)
            assertTrue("applied after the restart", reads > 0)
            assertEquals(chosen, TweakPrefs.saved(prefs))

            boot = 7
            TweakApplier.setZram(prefs, "lz4", change = { _, _ -> done })
            assertFalse(TweakApplier.isZramDeferred(prefs))
        } finally {
            TweakApplier.bootCount = before
            ZramManager.default = manager
        }
    }
}
