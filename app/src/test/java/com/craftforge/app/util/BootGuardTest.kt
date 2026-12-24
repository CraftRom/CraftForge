package com.craftforge.app.util

import android.content.Context
import androidx.core.content.edit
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
class BootGuardTest {

    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("guard", Context.MODE_PRIVATE)
    private val guard = BootGuard(prefs)

    @Before
    fun setUp() = prefs.edit(commit = true) { clear().putBoolean(BootGuard.KEY_RUN_ON_BOOT, true) }

    @Test
    fun `stable boots never disable auto apply`() {
        repeat(5) {
            assertTrue(guard.onBoot())
            guard.markStable()
        }
        assertTrue(prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false))
    }

    @Test
    fun `two unstable boots in a row disable auto apply`() {
        assertTrue(guard.onBoot())
        assertTrue(guard.onBoot())
        assertFalse(guard.onBoot())
        assertFalse(prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, true))
    }

    @Test
    fun `several broadcasts about one boot count once`() {
        repeat(3) { assertTrue(guard.onBoot(boot = 7)) }
        repeat(3) { assertTrue(guard.onBoot(boot = 8)) }
        assertFalse(guard.onBoot(boot = 9))
    }

    @Test
    fun `boots without root do not count but late tweaks are still guarded`() {
        repeat(5) {
            assertTrue(guard.onBoot())
            assertTrue(guard.isPending)
            guard.disarm()
            assertEquals(0, prefs.getInt(BootGuard.KEY_UNSTABLE_BOOTS, -1))
        }
        repeat(2) {
            assertTrue(guard.onBoot())
            guard.disarm()
            guard.arm()
        }
        assertFalse(guard.onBoot())
    }

    @Test
    fun `re-enabling starts with a clean counter`() {
        repeat(3) { guard.onBoot() }
        prefs.edit(commit = true) { putBoolean(BootGuard.KEY_RUN_ON_BOOT, true) }
        assertTrue(guard.onBoot())
    }

    @Test
    fun `restart of the service while waiting for root keeps the protection`() {
        repeat(2) {
            assertTrue(guard.onBoot())
            guard.disarm()
            // Нова служба читає той самий стан і знову може не дочекатися root.
            val restarted = BootGuard(prefs)
            assertTrue(restarted.isPending)
            restarted.disarm()
            restarted.arm()
            restarted.arm()
        }
        assertFalse(guard.onBoot())
        guard.markStable()
        assertFalse(guard.isPending)
    }
}
