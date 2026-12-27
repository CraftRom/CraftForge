package com.craftforge.app.ui.theme

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.craftforge.app.ui.screens.AppearanceScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class AppearanceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `choice is kept and the mode is passed to the system`() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("appearance-test", Context.MODE_PRIVATE)
        val applied = mutableListOf<ThemeMode>()
        val store = AppearanceStore(prefs) { applied += it }
        assertEquals(Appearance(), store.state.value)
        store.set(Appearance(ThemeMode.DARK, wallpaperColors = true))
        store.set(Appearance(ThemeMode.DARK, wallpaperColors = true, blackBackground = true))
        assertEquals(listOf(ThemeMode.DARK), applied)
        assertEquals(Appearance(ThemeMode.DARK, true, true), AppearanceStore(prefs) { applied += it }.state.value)
        assertEquals(2, applied.size)
    }

    @Test
    fun `screen changes one setting at a time`() {
        var appearance by mutableStateOf(Appearance())
        compose.setContent { DeviceTheme(appearance) { AppearanceScreen(appearance, { appearance = it }, {}) } }
        compose.onNodeWithText("Темна").performClick()
        compose.onNodeWithText("Чорний фон").performClick()
        compose.onNode(hasText("Зі шпалер") and isSelectable()).performClick()
        assertEquals(Appearance(ThemeMode.DARK, true, true), appearance)
    }

    @Test
    fun `cards stay visible in every palette`() {
        var appearance by mutableStateOf(Appearance())
        var dark by mutableStateOf(true)
        lateinit var colors: ColorScheme
        var card = Color.Unspecified
        compose.setContent {
            DeviceTheme(appearance, dark) {
                colors = MaterialTheme.colorScheme
                card = infoCardStyles().cardBackgroundColor
            }
        }
        for (isDark in listOf(true, false)) for (wallpaper in listOf(true, false)) for (black in listOf(true, false)) {
            appearance = Appearance(wallpaperColors = wallpaper, blackBackground = black)
            dark = isDark
            compose.waitForIdle()
            assertNotEquals("$appearance dark=$isDark", colors.background, card)
            assertEquals(isDark && black, colors.background == Color.Black)
            val contrast = (maxOf(colors.onSurfaceVariant.luminance(), card.luminance()) + 0.05f) / (minOf(colors.onSurfaceVariant.luminance(), card.luminance()) + 0.05f)
            assertTrue("$appearance dark=$isDark contrast=$contrast", contrast >= 4.5f)
        }
    }
}
