package com.craftforge.app.ui.screens

import android.content.Intent
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfile
import com.craftforge.app.util.TweakProfiles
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
class ProfilesScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun text(id: Int) = compose.activity.getString(id)
    private fun inDialog(id: Int) = compose.onNode(hasText(text(id)) and hasAnyAncestor(isDialog()))
    private fun show() = compose.setContent { DeviceTheme { ProfilesScreen(isRooted = true, onBack = {}) } }

    @Test
    fun `current tweaks are saved as a profile`() {
        TweakPrefs.open(compose.activity).edit { putString("saved_test_only", "5") }
        show()
        compose.onNodeWithText(text(R.string.profile_save_current)).performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput(" Нічний ")
        inDialog(R.string.profile_save).performClick()

        compose.onNodeWithText("Нічний").assertExists()
        assertEquals(listOf(TweakProfile("Нічний", mapOf("saved_test_only" to "5"))), TweakProfiles.open(compose.activity).list())
    }

    @Test
    fun `unsaved tweaks are replaced only after confirmation`() {
        val prefs = TweakPrefs.open(compose.activity)
        prefs.edit { putString("saved_test_only", "5") }
        TweakProfiles.open(compose.activity).save(TweakProfile("Нічний", mapOf("saved_test_only" to "7")))
        show()

        compose.onNodeWithText("Нічний").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.profile_replace_title)).assertIsDisplayed()
        assertEquals("5", prefs.getString("saved_test_only", null))
        inDialog(R.string.profile_apply).performClick()
        compose.waitUntil(20_000) { compose.waitForIdle(); prefs.getString("saved_test_only", null) == "7" }
    }

    @Test
    fun `tile service is declared for quick settings`() {
        val found = compose.activity.packageManager.queryIntentServices(
            Intent(TileService.ACTION_QS_TILE).setPackage(compose.activity.packageName), 0
        )
        assertEquals(List(2) { "android.permission.BIND_QUICK_SETTINGS_TILE" }, found.map { it.serviceInfo.permission })
    }
}
