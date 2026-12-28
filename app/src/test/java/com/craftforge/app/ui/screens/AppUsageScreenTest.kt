package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.AppUse
import com.craftforge.app.util.Traffic
import com.craftforge.app.util.UsageReport
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-w360dp-h1500dp")
class AppUsageScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val hour = 3_600_000L
    private val report = UsageReport(
        null, 3 * hour, 42,
        listOf(
            AppUse("Гра", listOf("x.game"), 2 * hour, 5, hour, 12.34, Traffic(1_000, 0)),
            AppUse("Пошта", listOf("x.mail"), 0, 0, null, null, Traffic(9_000_000, 8_000_000)),
            AppUse(null, emptyList(), 0, 0, null, null, Traffic(5_000, 5_000))
        ),
        hasTraffic = true
    )

    @Test
    fun `each order shows only the apps it has data for`() {
        var shown by mutableStateOf(report)
        compose.setContent { DeviceTheme { AppUsageList(shown) } }
        compose.onNode(hasText("Розблокувань") and hasText("42")).assertExists()
        compose.onNodeWithText("2 год 0 хв · ≈12,3% за годину", substring = true).assertExists()
        compose.onNodeWithText("Пошта").assertDoesNotExist()

        compose.onNodeWithText("Трафік у фоні").performClick()
        compose.onNodeWithText("Гра").assertDoesNotExist()
        compose.onNodeWithText("Пошта").assertExists()
        compose.onNodeWithText("Система Android").assertExists()

        shown = report.copy(hasTraffic = false)
        compose.waitForIdle()
        compose.onNodeWithText("Трафік у фоні").assertDoesNotExist()
        compose.onNodeWithText("Гра").assertExists()
    }

    @Test
    fun `an app opens its details`() {
        compose.setContent { DeviceTheme { AppUsageList(report) } }
        compose.onNodeWithText("Гра").performClick()
        compose.onNodeWithText("x.game").assertExists()
        compose.onNode(hasText("Розряд телефона") and hasText("≈12,3% за годину")).assertExists()
        compose.onNode(hasText("Відкрито разів") and hasText("5")).assertExists()
        compose.onNodeWithText("Про застосунок").assertExists()
    }
}
