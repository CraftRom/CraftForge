package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.Night
import com.craftforge.app.util.TweakProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-w393dp-h3000dp-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NightsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val hour = 3_600_000L
    private val end = 1_798_600_000_000L

    private fun night(day: Int, perHour: Double, sleep: Double = 0.8, profile: String? = TweakProfiles.STOCK) = (end - day * BatteryHistory.DAY_MS).let { to ->
        Night(to - 8 * hour, to, 82, 82 - (perHour * 8).toInt(), perHour, 0.12, (sleep * 8 * hour).toLong(), 0, profile)
    }

    private fun show(nights: List<Night>) = compose.setContent { DeviceTheme { Box(Modifier.background(MaterialTheme.colorScheme.background)) { NightsList(nights) } } }

    @Test
    fun `the page has the summary, changes, profiles and every night`() {
        val nights = listOf(
            night(0, 0.5), night(1, 0.6, profile = TweakProfiles.ECONOMY), night(2, 0.4, profile = TweakProfiles.ECONOMY), night(4, 0.7),
            night(8, 1.2), night(9, 1.4), night(10, 3.1, sleep = 0.3), night(12, 1.3)
        )
        show(nights)
        for (text in listOf("Підсумок", "Витрата за ночами", "Витрата зменшилася", "Порівняння профілів")) compose.onNodeWithText(text, substring = true).assertExists()
        compose.onNodeWithText("Більше, ніж зазвичай: телефон менше спав").assertExists()
        System.getenv("WIDGET_SHOTS")?.let { dir ->
            File(dir, "nights.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        // Перелік можна впорядкувати за витратою.
        fun top(rate: String) = compose.onNode(hasText(rate) and hasText("± 0,1%")).getUnclippedBoundsInRoot().top
        assertTrue(top("0,5%/год") < top("3,1%/год"))
        compose.onNodeWithText("Найбільша витрата").performClick()
        assertTrue(top("3,1%/год") < top("0,5%/год"))
    }

    @Test
    fun `one night has no comparison and none has an explanation`() {
        var nights by mutableStateOf(listOf(night(0, 0.5)))
        compose.setContent { DeviceTheme { NightsList(nights) } }
        compose.onNodeWithText("Підсумок").assertExists()
        for (text in listOf("Найгірша", "Витрата за ночами", "Найбільша витрата", "Порівняння профілів")) compose.onNodeWithText(text).assertDoesNotExist()
        compose.onNodeWithText("Always-on Display", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Як порівнювати ночі").performClick()
        compose.onNodeWithText("Always-on Display", substring = true).assertExists()
        nights = emptyList()
        compose.waitForIdle()
        compose.onNodeWithText("Ночей ще немає").assertExists()
    }

    @Test
    fun `the scale ends on a round number`() {
        assertEquals(listOf(0.5, 0.5, 1.0, 2.0, 5.0, 10.0), listOf(0.0, 0.4, 0.9, 1.2, 4.6, 7.0).map(::niceTop))
    }
}
