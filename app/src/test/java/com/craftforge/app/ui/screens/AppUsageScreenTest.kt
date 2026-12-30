package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AppControls
import com.craftforge.app.util.AppOptimizer
import com.craftforge.app.util.AppUse
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.Traffic
import com.craftforge.app.util.UsageReport
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-w360dp-h1500dp")
class AppUsageScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val hour = 3_600_000L
    private val report = UsageReport(
        null,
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
        compose.onNodeWithText("Розблокувань").assertDoesNotExist()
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
        compose.onNodeWithText("Розряд приблизний", substring = true).assertExists()
        compose.onNode(hasText("Відкрито разів") and hasText("5")).assertExists()
        compose.onNodeWithText("Про застосунок").assertExists()
    }

    @Test
    fun `an app is stopped only after a confirmation`() {
        val commands = java.util.concurrent.CopyOnWriteArrayList<String>()
        val controls = AppControls(RuntimeEnvironment.getApplication()) { command ->
            commands += command
            RootManager.CmdResult(0, if ("get-standby-bucket" in command) "10" else "", "")
        }
        compose.setContent { DeviceTheme { AppUsageList(report, controls = controls) } }
        compose.onNodeWithText("Гра").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Зупинити примусово").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Рідкісний").assertExists()
        // Про дані прошивка не відповіла, тож і кнопки немає.
        compose.onNodeWithText("мобільні дані у фоні", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Зупинити примусово").performScrollTo().performClick()
        assertTrue(commands.none { "force-stop" in it })
        compose.onNodeWithText("Зупинити").performClick()
        compose.waitUntil(5_000) { commands.any { "force-stop" in it && "x.game" in it } }
    }

    @Test
    fun `a game offers only the modes the firmware allows`() {
        val commands = java.util.concurrent.CopyOnWriteArrayList<String>()
        val controls = AppControls(RuntimeEnvironment.getApplication()) { command ->
            commands += command
            RootManager.CmdResult(0, if ("list-modes" in command) "x.game current mode: standard, available game modes: [standard,battery,custom]" else "", "")
        }
        compose.setContent { DeviceTheme { AppUsageList(report, controls = controls) } }
        compose.onNodeWithText("Гра").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Режим гри").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Економія").assertExists()
        compose.onNodeWithText("Продуктивність").assertDoesNotExist()
        compose.onNodeWithText("70%").performScrollTo().performClick()
        compose.waitUntil(5_000) { commands.any { "game set" in it && "0.70" in it && "x.game" in it } }
    }

    @Test
    fun `optimization explains itself first and a stopped one is not called finished`() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val commands = java.util.concurrent.CopyOnWriteArrayList<String>()
        val optimizer = AppOptimizer { commands += it; gate.await(); RootManager.CmdResult(0, "Success", "") }
        compose.setContent { DeviceTheme { Column { OptimizeRow(listOf("x.game", "x.mail"), infoCardStyles(), optimizer) } } }
        compose.onNodeWithText("Оптимізувати потрібні застосунки").performClick()
        compose.onNodeWithText("облікові записи", substring = true).assertExists()
        assertTrue(commands.isEmpty())
        compose.onNodeWithText("Почати").performClick()
        compose.waitUntil(5_000) { commands.isNotEmpty() }
        compose.onNodeWithText("Зупинити оптимізацію").performClick()
        gate.countDown()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Зупинено. Готово: 1 із 2.").fetchSemanticsNodes().isNotEmpty() }
    }
}
