package com.craftforge.app.ui.theme

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PressIndicationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var clicks = 0
    private var compositions = 0

    private val width get() = compose.onNodeWithTag("content", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.width
    private val row get() = compose.onNodeWithTag("row")

    private fun show(enabled: Boolean = true) {
        compose.setContent {
            DeviceTheme {
                Box(Modifier.testTag("row").clickable(enabled) { clicks++ }) {
                    SideEffect { compositions++ }
                    Box(Modifier.testTag("content").size(200.dp, 60.dp))
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    @Test
    fun `a row shrinks while pressed and comes back`() {
        show()
        val full = width
        val before = compositions
        row.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(0.97f, width / full, 0.002f)
        row.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(1f, width / full, 0.001f)
        assertEquals(1, clicks)
        assertEquals("only the ready layer is scaled", before, compositions)
    }

    @Test
    fun `a quick tap is visible too`() {
        show()
        val full = width
        row.performTouchInput { click() }
        val smallest = (1..20).minOf { compose.mainClock.advanceTimeBy(16); width / full }
        assertTrue("$smallest", smallest < 0.975f)
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(1f, width / full, 0.001f)
        assertEquals(1, clicks)
    }

    @Test
    fun `a disabled row does not react`() {
        show(enabled = false)
        val full = width
        row.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(full, width, 0f)
        assertEquals(0, clicks)
    }
}
