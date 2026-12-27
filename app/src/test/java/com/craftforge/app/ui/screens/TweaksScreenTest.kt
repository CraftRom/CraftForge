package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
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
@Config(sdk = [35], qualifiers = "uk")
class TweaksScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun text(id: Int) = compose.activity.getString(id)

    @Test
    fun `saved tweaks are cleared only after confirmation`() {
        val prefs = TweakPrefs.open(compose.activity)
        prefs.edit { putString("saved_swappiness", "60") }
        compose.setContent { DeviceTheme { MainTweaksMenu(isRooted = true, onNavigate = {}, onBack = {}) } }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text(R.string.tweaks_reset)))
        compose.onNodeWithText("Скинути збережені твіки").performClick()
        compose.onNodeWithText("Скинути збережені твіки?").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        assertEquals(1, TweakPrefs.savedCount(prefs))

        compose.onNodeWithText("Скинути збережені твіки").performClick()
        compose.onNode(hasText(text(R.string.tweaks_reset_action)) and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(10_000) { compose.waitForIdle(); TweakPrefs.savedCount(prefs) == 0 }
        assertEquals(0, TweakPrefs.savedCount(prefs))
    }
}
