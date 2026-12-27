package com.craftforge.app.ui.screens

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.components.TrialBanner
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.Feature
import com.craftforge.app.util.FeatureGroup
import com.craftforge.app.util.Support
import com.craftforge.app.util.TweakTrial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class TrialUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `narrow window keeps both actions below the question at large font size`() {
        val pending = TweakTrial.Pending("compact", SystemClock.elapsedRealtime(), 15_000)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                DeviceTheme {
                    Box(Modifier.width(320.dp)) { TrialBanner(pending, {}, {}) }
                }
            }
        }
        val question = compose.onNodeWithText("Залишити зміни?").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        for (action in listOf("Залишити", "Скасувати")) {
            val bounds = compose.onNodeWithText(action).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.top >= question.bottom)
        }
    }

    @Test
    fun `banner passes the answer`() {
        val answers = mutableListOf<String>()
        // Відлік уже скінчився, тож тест не чекає на його оновлення.
        val pending = TweakTrial.Pending("1", SystemClock.elapsedRealtime(), 15_000)
        compose.setContent { DeviceTheme { TrialBanner(pending, { answers += "keep" }, { answers += "revert" }) } }
        compose.onNodeWithText("Залишити зміни?").assertIsDisplayed()
        compose.onNodeWithText("Залишити").performClick()
        compose.onNodeWithText("Скасувати").performClick()
        assertEquals(listOf("keep", "revert"), answers)
    }

    @Test
    fun `support page explains what is missing`() {
        val group = FeatureGroup(
            R.string.tweaks_cpu_config,
            listOf(
                Feature(R.string.cpu_governor, Support.AVAILABLE, "/sys/x"),
                Feature(R.string.cpu_eas, Support.MISSING, null),
                Feature(R.string.cpu_hispeed, Support.MISSING, null, needsGovernor = true)
            )
        )
        compose.setContent { DeviceTheme { SupportList(listOf(group)) } }
        compose.onNodeWithText("1 із 3").assertExists()
        compose.onNodeWithText("У цьому ядрі такого параметра немає.").assertExists()
        compose.onNodeWithText("/sys/x").assertExists()
        compose.onNodeWithContentDescription("Підтримується").assertExists()
    }

    @Test
    fun `crash log opens and can be cleared`() {
        CrashLog.open(compose.activity).add("java.lang.IllegalStateException: boom")
        compose.setContent { DeviceTheme { DiagnosticsCard(infoCardStyles()) } }
        val row = hasText("Журнал збоїв")
        compose.waitUntil(10_000) { compose.waitForIdle(); compose.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(row).performClick()
        compose.onNodeWithText("java.lang.IllegalStateException: boom").assertExists()
        compose.onNodeWithText("Очистити").performClick()
        compose.waitUntil(10_000) { compose.waitForIdle(); CrashLog.open(compose.activity).list().isEmpty() }
        compose.onNode(row).assertDoesNotExist()
    }
}
