package com.craftforge.app.ui.screens

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToNode
import com.craftforge.app.data.CoreLoad
import com.craftforge.app.data.DeviceInfoItem
import com.craftforge.app.data.DeviceInfoSection
import com.craftforge.app.data.LiveSeries
import com.craftforge.app.data.LiveStats
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class DeviceInfoScreenTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(tab: InfoTab, sections: List<DeviceInfoSection>, live: LiveStats = LiveStats()) =
        rule.setContent { DeviceTheme { InfoPage(tab, sections, live) } }

    @Test
    fun `chart is read out as one phrase and follows new samples`() {
        var live by mutableStateOf(LiveStats(batteryStatus = "Заряджається", batteryPower = LiveSeries(listOf(5f), 1)))
        rule.setContent { DeviceTheme { InfoPage(InfoTab.BATTERY, emptyList(), live) } }
        rule.onNodeWithContentDescription("Потужність батареї, 5", substring = true).assertIsDisplayed()
        live = live.copy(batteryPower = live.batteryPower.next(18f))
        rule.onNodeWithContentDescription("Потужність батареї, 18", substring = true).assertIsDisplayed()
    }

    @Test
    fun `missing sensors leave no empty charts`() {
        show(InfoTab.CPU_GPU, listOf(DeviceInfoSection("Процесор", listOf(DeviceInfoItem("Ядра", "8")))))
        rule.onNodeWithText("Процесор").assertIsDisplayed()
        rule.onNodeWithText("Температура", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Частота ядер").assertDoesNotExist()
    }

    @Test
    fun `unreadable frequency does not imply offline`() {
        show(InfoTab.CPU_GPU, emptyList(), LiveStats(cores = listOf(CoreLoad(0, 3200, LiveSeries(listOf(0f, 0f), 2)))))
        rule.onNodeWithContentDescription("CPU 0, Недоступно, макс. 3200 MHz").assertIsDisplayed()
    }

    @Test
    fun `long list is collapsed until asked`() {
        show(InfoTab.CONNECTIVITY, listOf(DeviceInfoSection("Датчики", List(30) { DeviceInfoItem("Датчик $it", "x") })))
        rule.onNodeWithText("Датчик 20").assertDoesNotExist()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Датчики"))
        rule.onNodeWithText("Показати всі (30)").performClick()
        rule.onNodeWithText("Датчик 20").assertExists()
    }

    @Test
    fun `long press copies the value`() {
        show(InfoTab.SYSTEM, listOf(DeviceInfoSection("Збірка", listOf(DeviceInfoItem("Мова", "українська")))))
        rule.onNodeWithText("Мова").performTouchInput { longClick() }
        rule.waitForIdle()
        val clip = rule.activity.getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals("українська", clip?.getItemAt(0)?.text)
    }

    @Test
    fun `loading is announced`() {
        show(InfoTab.SYSTEM, emptyList())
        rule.onNode(hasContentDescription("Завантаження", substring = true)).assertExists()
    }

    @Test
    fun `the screen asks only for the readings of the open tab`() {
        val viewModel = DeviceDetailViewModel(rule.activity)
        rule.setContent { DeviceTheme { DeviceDetailScreen(viewModel, onBack = {}) } }
        rule.waitUntil(10_000) { viewModel.visibleParts == InfoTab.OVERVIEW.parts }
        rule.onNodeWithText("Система").performClick()
        rule.waitUntil(10_000) { viewModel.visibleParts.isEmpty() }
    }
}
