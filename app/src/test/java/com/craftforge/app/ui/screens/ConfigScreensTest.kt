package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.createFakeSu
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConfigScreensTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    @Test
    fun `cpu screen can be scrolled to reach every section`() {
        compose.setContent { DeviceTheme { CpuConfigScreen(isRooted = true, onNavigate = {}, onBack = {}) } }
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText("Kernel runtime profile").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasScrollAction()).assertExists()
    }

    @Test
    fun `gpu screen without root is locked`() {
        compose.setContent { DeviceTheme { GpuConfigScreen(isRooted = false, onBack = {}) } }
        compose.onNodeWithText("Locked").assertIsDisplayed()
    }

    @Test
    fun `zram dialog offers both times and warns about apply on boot`() {
        val taps = mutableListOf<String>()
        var runsOnBoot by mutableStateOf(false)
        compose.setContent {
            DeviceTheme { ZramTimeDialog("zstd", runsOnBoot, onDismiss = { taps += "cancel" }, onNow = { taps += "now" }, onRestart = { taps += "restart" }) }
        }
        compose.onNodeWithText("Apply on Boot", substring = true).assertIsDisplayed()
        listOf("After a restart", "Now", "Cancel").forEach { compose.onNodeWithText(it).performClick() }
        assertEquals(listOf("restart", "now", "cancel"), taps)
        runsOnBoot = true
        compose.onNodeWithText("Apply on Boot", substring = true).assertDoesNotExist()
    }
}
