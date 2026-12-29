package com.craftforge.app.ui.intro

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ActivityScenario
import com.craftforge.app.MainActivity
import com.craftforge.app.util.RootManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LaunchTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val icon = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    private val shade = Intent(app, MainActivity::class.java)

    @Before
    fun setUp() {
        RootManager.resetForTests(emptyList())
        compose.mainClock.autoAdvance = false
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun scenes(): Int {
        compose.mainClock.advanceTimeByFrame()
        return compose.onAllNodesWithTag(INTRO_TAG).fetchSemanticsNodes().size
    }

    @Test
    fun `every launch from the icon has the whole scene`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        repeat(2) { launch -> ActivityScenario.launch<MainActivity>(icon).use { assertEquals("$launch", 1, scenes()) } }
    }

    @Test
    fun `a rotation does not repeat the scene`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ActivityScenario.launch<MainActivity>(icon).use {
            assertEquals(1, scenes())
            it.recreate()
            assertEquals(0, scenes())
        }
    }

    @Test
    fun `notifications and widgets open the app without the scene`() {
        for (intent in listOf(shade, MainActivity.batteryHistoryIntent(app))) {
            ActivityScenario.launch<MainActivity>(intent).use { assertEquals(0, scenes()) }
        }
    }

    @Test
    fun `return from recents is a launch too`() {
        assertNotNull(Launch().intro(Intent(shade).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertNull(Launch().intro(shade))
    }

    @Test
    fun `a notification that restores the app after the process died ends the scene`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val saved = Bundle()
        Robolectric.buildActivity(MainActivity::class.java, icon).setup().saveInstanceState(saved).pause().stop().destroy()
        val restored = Robolectric.buildActivity(MainActivity::class.java, icon).create(saved).start().restoreInstanceState(saved)
        restored.newIntent(MainActivity.batteryHistoryIntent(app)).resume().visible()
        assertEquals(0, scenes())
        restored.pause().stop().destroy()
    }

    @Test
    fun `a rotation during the scene does not cancel the permission request`() {
        ActivityScenario.launch<MainActivity>(icon).use { scenario ->
            assertEquals(1, scenes())
            scenario.recreate()
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { assertNotNull(shadowOf(it).lastRequestedPermission) }
        }
    }

    @Test
    fun `the permission request waits for the end of the scene`() {
        ActivityScenario.launch<MainActivity>(icon).use { scenario ->
            var isAsked = false
            fun check() = scenario.onActivity { isAsked = shadowOf(it).lastRequestedPermission != null }
            assertEquals(1, scenes())
            check()
            assertFalse(isAsked)
            compose.mainClock.advanceTimeBy(INTRO_MS + 2_000L)
            shadowOf(Looper.getMainLooper()).idle()
            check()
            assertTrue(isAsked)
        }
    }
}
