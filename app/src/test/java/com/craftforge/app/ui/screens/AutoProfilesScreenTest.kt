package com.craftforge.app.ui.screens

import android.app.AppOpsManager
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.AutoRules
import com.craftforge.app.util.TweakProfiles
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class AutoProfilesScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @After
    fun tearDown() = AutoProfiles.get(compose.activity).setRules(AutoRules())

    private fun choose(row: String, value: String) {
        compose.onNode(hasText(row) and hasClickAction()).performScrollTo().performClick()
        compose.onNode(hasText(value) and hasAnyAncestor(isPopup())).performClick()
    }

    @Test
    fun `conditions and apps get their profiles`() {
        val auto = AutoProfiles.get(compose.activity)
        shadowOf(compose.activity.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), compose.activity.packageName, AppOpsManager.MODE_DEFAULT)
        auto.setRules(AutoRules(apps = mapOf("x.gone" to TweakProfiles.STOCK)))
        compose.setContent { DeviceTheme { AutoProfilesScreen(isRooted = true, onBack = {}) } }

        choose("Низький заряд", "Економний")
        choose("Поріг низького заряду", "30%")
        choose("Гаряча батарея", "Економний")
        choose("Поріг гарячої батареї", "45°C")
        choose("Не встановлено", "Прибрати")
        assertEquals(AutoRules(lowBattery = TweakProfiles.ECONOMY, lowLevel = 30, hot = TweakProfiles.ECONOMY, hotLevel = 45), auto.rules.value)
        compose.onNodeWithText("За 30% і менше, без заряджання.").assertExists()
        compose.onNodeWithText("Від 45°C, доки не охолоне до 41°C.").assertExists()
        compose.onNodeWithText("Потрібен доступ до статистики").assertExists()
    }
}
