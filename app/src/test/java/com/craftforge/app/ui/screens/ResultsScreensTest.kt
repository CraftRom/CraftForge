package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.Measurement
import com.craftforge.app.util.Metric
import com.craftforge.app.util.Reading
import com.craftforge.app.util.TweakProfiles
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class ResultsScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `newest measurement is compared with the previous one`() {
        fun item(time: Long, value: Double, heat: Float) =
            Measurement(time, TweakProfiles.CUSTOM, 3, heat, false, mapOf(Metric.CPU_ALL to Reading(value, 0.0)))
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { ComparisonCards(listOf(item(2_000, 120.0, 40f), item(1_000, 100.0, 30f))) } } }
        compose.onNodeWithText("Краще (+20%)", substring = true).assertExists()
        compose.onNodeWithText("на 10°C", substring = true).assertExists()
    }

    @Test
    fun `empty history offers to start the service`() {
        compose.setContent { DeviceTheme { BatteryHistoryScreen(onBack = {}) } }
        compose.onNodeWithText("Історія не записується").assertIsDisplayed()
        compose.waitUntil(20_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Даних ще немає")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Даних ще немає").performScrollTo().assertIsDisplayed()
    }
}
