package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.AutoTrigger
import com.craftforge.app.util.ModeRules
import com.craftforge.app.util.SystemMode
import com.craftforge.app.util.WakeReport
import com.craftforge.app.util.WakeSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-w360dp-h1500dp")
class SystemModesScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a condition is chosen before switching on`() {
        var rules by mutableStateOf(ModeRules())
        compose.setContent { DeviceTheme { Column { SystemModesCards(rules) { rules = it } } } }
        compose.onNode(isToggleable()).assertIsNotEnabled()
        compose.onNodeWithText("Поріг", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Енергозбереження").performClick()
        compose.onNodeWithText("Заряджання").assertDoesNotExist()
        compose.onNodeWithText("Низький заряд").performClick()
        compose.onNode(isToggleable()).performClick()
        assertEquals(ModeRules(true, mapOf(SystemMode.POWER_SAVE to AutoTrigger.LOW_BATTERY)), rules)
    }

    @Test
    fun `wake report names the system and shows seconds`() {
        val report = WakeReport(4 * 3_600_000L, 3_600_000L, listOf(WakeSource(null, null, 45_000, 7, listOf("*alarm*"))), emptyList(), emptyList())
        compose.setContent { DeviceTheme { Column(Modifier.verticalScroll(rememberScrollState())) { WakeCards(report) } } }
        compose.onNode(hasText("1 год 0 хв · 25%", substring = true)).assertExists()
        compose.onNodeWithText("Система Android", substring = true).assertExists()
        compose.onNodeWithText("45 с · разів: 7", substring = true).assertExists()
    }
}
