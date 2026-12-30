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

    @Test
    fun `an algorithm for the next start changes nothing now`() = runBlocking {
        val before = TweakApplier.bootCount
        try {
            TweakApplier.bootCount = { 0 }
            assertFalse("the restart could not be noticed", TweakApplier.scheduleZram(prefs, ZramChoice("zstd")))
            assertTrue(TweakPrefs.saved(prefs).isEmpty())
            TweakApplier.bootCount = { 7 }
            assertTrue(TweakApplier.scheduleZram(prefs, ZramChoice("zstd")))
            assertEquals(ZramChoice("zstd"), TweakApplier.scheduledZram(prefs))
            assertEquals(mapOf("saved_zram_comp" to "zstd"), TweakPrefs.saved(prefs))
            assertTrue(prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false))
            // Теперішнє завантаження вже оброблено, наступне ще ні.
            assertFalse(BootGuard(prefs).isMissed(7))
            assertTrue(BootGuard(prefs).isMissed(8))
            assertEquals(TweakApplier.Summary(applied = 0, failed = 0), TweakApplier.applySaved(prefs))
            TweakApplier.bootCount = { 8 }
            assertEquals(null, TweakApplier.scheduledZram(prefs))
        } finally {
            TweakApplier.bootCount = before
        }
    }

    @Test
    fun `zram waits until the system has set it up`() = runBlocking {
        val manager = ZramManager.default
        var reads = 0
        try {
            ZramManager.default = ZramManager(object : ZramBackend {
                override fun exists(path: String) = false
                override fun read(path: String): String? { reads++; return null }
                override fun write(path: String, value: String) = error("nothing may be written")
                override fun exec(cmd: String, timeoutSec: Long) = error("nothing may be run")
            })
            TweakPrefs.replaceSaved(prefs, mapOf("saved_zram_comp" to "zstd"))
            Mmd.isSettingUp = { true }
            TweakApplier.applySaved(prefs, isLast = false)
            assertEquals(0, reads)
            TweakApplier.applySaved(prefs, isLast = true)
            assertTrue("a silent daemon does not block it forever", reads > 0)
            reads = 0
            Mmd.isSettingUp = { false }
            TweakApplier.applySaved(prefs, isLast = false)
            assertTrue(reads > 0)
        } finally {
            Mmd.isSettingUp = Mmd::readIsSettingUp
            ZramManager.default = manager
        }
    }

    @Test
    fun `memory daemon is awaited only when it sets zram up`() {
        fun check(vararg props: Pair<String, String>) = Mmd.isSettingUp { props.toMap()[it].orEmpty() }
        assertFalse(check())
        assertTrue(check("init.svc.mmd_setup" to "running"))
        assertTrue(check("mmd.zram.enabled" to "1", "mmd.enabled_aconfig" to "1"))
        assertFalse(check("mmd.zram.enabled" to "1", "mmd.enabled_aconfig" to "0"))
        assertFalse(check("mmd.zram.enabled" to "false"))
        assertTrue(check("mmd.zram.enabled" to "true"))
        assertFalse(check("mmd.zram.enabled" to "true", "mmd.enabled_aconfig" to "false"))
        assertFalse(check("mmd.zram.enabled" to "true", "mmd.enabled_aconfig" to "true", "init.svc.mmd" to "running"))
    }

    @Test
    fun `algorithm and size waiting for a restart are applied together`() = runBlocking {
        val before = TweakApplier.bootCount
        try {
            TweakApplier.bootCount = { 7 }
            TweakApplier.scheduleZram(prefs, ZramChoice(sizeBytes = 2L shl 30))
            TweakApplier.scheduleZram(prefs, ZramChoice("zstd"))
            assertEquals(ZramChoice("zstd", 2L shl 30), TweakApplier.scheduledZram(prefs))
            var asked: ZramChoice? = null
            TweakApplier.setZram(prefs, "lz4", change = { choice, _ -> asked = choice; done })
            assertEquals(ZramChoice("lz4", 2L shl 30), asked)
            assertEquals(null, TweakApplier.scheduledZram(prefs))
            assertEquals(mapOf("saved_zram_comp" to "lz4", "saved_zram_size" to "${2L shl 30}"), TweakPrefs.saved(prefs))
        } finally {
            TweakApplier.bootCount = before
        }
    }

    @Test
    @Config(sdk = [31, 35, 37])
    fun detectsBackportedSetupFromLiveProperties() {
        val key = "init.svc.mmd_setup"
        try {
            org.robolectric.shadows.ShadowSystemProperties.override(key, "running")
            assertTrue(Mmd.readIsSettingUp())
            org.robolectric.shadows.ShadowSystemProperties.override(key, "stopped")
            assertFalse(Mmd.readIsSettingUp())
        } finally {
            org.robolectric.shadows.ShadowSystemProperties.override(key, "")
        }
    }
}
