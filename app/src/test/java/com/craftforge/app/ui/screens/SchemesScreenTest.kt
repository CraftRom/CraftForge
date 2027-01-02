package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.CpuPolicy
import com.craftforge.app.util.DeviceTraits
import com.craftforge.app.util.SchemeChange
import com.craftforge.app.util.SchemeGoal
import com.craftforge.app.util.SchemeKind
import com.craftforge.app.util.SchemePlan
import com.craftforge.app.util.Schemes
import com.craftforge.app.util.ZramTraits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class SchemesScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val traits = DeviceTraits(
        2_896_112, "4.19.325-olive", "eMMC", ZramTraits("zstd", listOf("lz4", "zstd"), 1610612736, dedup = false, secondary = ""), true,
        listOf(CpuPolicy(4, listOf(4, 5, 6, 7), 1_459_200, emptyList()), CpuPolicy(0, listOf(0, 1, 2, 3), 2_016_000, emptyList())), parkedCores = 2, boostFormat = "0:0"
    )

    private val changed = SchemePlan(
        listOf(
            SchemeChange("saved_zram_comp", "zstd", "lz4"), SchemeChange("saved_zram_size", "1073741824", "1610612736"),
            SchemeChange("cluster_0_max_khz", "1305600", null), SchemeChange("saved_mglru", "0x0000", "y"),
            SchemeChange("saved_probe_input_boost_freq", "0:0 4:0", "4:998400")
        ),
        mapOf("saved_zram_comp" to "lz4"), setOf("saved_zram_comp")
    )

    @Test
    fun `scheme shows what changes and waits for the button`() {
        var goal by mutableStateOf(SchemeGoal.BALANCED)
        var applied = 0
        var reverted = 0
        compose.setContent {
            DeviceTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SchemePhoneCard(traits, infoCardStyles())
                    SchemeCard(SchemeKind.MEMORY, goal, changed, traits, isBusy = false, canRevert = true, styles = infoCardStyles(), onGoal = { goal = it }, onApply = { applied++ }, onRevert = { reverted++ })
                }
            }
        }
        compose.onNodeWithText("3 ГБ RAM\nLinux 4.19.325\neMMC\nZRAM zstd · 1,5 ГБ\nCPU 4 + 4").assertIsDisplayed()
        for (text in listOf("Зараз zstd → lz4", "Зараз 1 ГБ → 1,5 ГБ", "Максимальна частота · CPU 0-3", "Зараз вимкнено → увімкнено")) compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        assertEquals(0, applied)
        compose.onNodeWithText("Більше програм").performScrollTo().performClick().assertIsSelected()
        assertEquals(SchemeGoal.LONG, goal)
        compose.onNodeWithText("Застосувати цю схему").performScrollTo().performClick()
        compose.onNodeWithText("Повернути ці налаштування до початкових").performScrollTo().performClick()
        assertEquals(1 to 1, applied to reverted)
    }

    @Test
    fun `matching scheme offers nothing to apply`() {
        compose.setContent {
            DeviceTheme {
                SchemeCard(SchemeKind.CPU, SchemeGoal.BALANCED, SchemePlan(emptyList(), emptyMap(), emptySet()), traits, isBusy = false, canRevert = false, styles = infoCardStyles(), onGoal = {}, onApply = {}, onRevert = {})
            }
        }
        compose.onNodeWithText("Змінювати нічого").assertIsDisplayed()
        compose.onNodeWithText("Застосувати цю схему").assertDoesNotExist()
    }

    @Test
    fun `every parameter of the schemes has a name`() {
        for (goal in SchemeGoal.entries) {
            val keys = Schemes.memory(traits, goal).keys + Schemes.cpu(traits, goal).keys
            assertTrue("${keys.filterNot(::isDescribed)}", keys.all(::isDescribed))
        }
    }
}
