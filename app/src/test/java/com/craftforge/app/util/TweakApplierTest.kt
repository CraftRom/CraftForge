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
}
