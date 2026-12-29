package com.craftforge.app.ui.screens

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.Density
import com.craftforge.app.util.NetApp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-w400dp-h1500dp")
class NetBlocksScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `switch off means no internet`() {
        val calls = mutableListOf<Pair<String, Boolean>>()
        val apps = listOf(NetApp("x.game", "Game", true), NetApp("x.mail", "Mail", false))
        compose.setContent { DeviceTheme { NetBlocksList(apps, false, null, infoCardStyles()) { app, blocked -> calls += app.packageName to blocked } } }
        compose.onNodeWithText("Без інтернету").assertExists()
        compose.onNodeWithText("Mail").performClick()
        compose.onNodeWithText("Game").performClick()
        assertEquals(listOf("x.mail" to true, "x.game" to false), calls)
    }

    @Test
    fun `density set elsewhere is shown and factory means a reset`() {
        val chosen = mutableListOf<Int?>()
        var answer by mutableStateOf("")
        compose.setContent {
            DeviceTheme {
                Column { DensityCards(Density(440, 401), 1080, false) { chosen += it } }
                if (answer.isEmpty()) DensityDialog(SystemClock.elapsedRealtime() + 10_000, { answer = "revert" }) { answer = "keep" }
            }
        }
        compose.onNodeWithText("Скасувати").performClick()
        assertEquals("revert", answer)
        compose.onNode(isSelectable() and hasText("401 dpi", substring = true)).assertIsSelected()
        compose.onNodeWithText("Заводська").performClick()
        assertEquals(listOf<Int?>(null), chosen)
    }
}
