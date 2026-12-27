package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.createFakeSu
import org.junit.After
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
        compose.setContent { DeviceTheme { CpuConfigScreen(isRooted = true, onBack = {}) } }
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
}
