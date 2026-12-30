package com.craftforge.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.craftforge.app.ui.screens.TweakPage
import com.craftforge.app.ui.screens.TweaksRoute
import com.craftforge.app.ui.theme.DeviceTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Екрани без root на справжньому Android: Robolectric не має ні системних служб, ні обмежень SELinux. */
@RunWith(AndroidJUnit4::class)
class ScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() = allowNotifications()

    @Test
    fun everyScreenOpens() {
        var route by mutableStateOf(TweaksRoute.MAIN)
        compose.setContent { DeviceTheme { key(route) { TweakPage(route, onNavigate = {}, onBack = {}) } } }
        TweaksRoute.entries.forEach { next ->
            compose.runOnUiThread { route = next }
            // Кнопка «Назад» є на кожному екрані, зокрема й там, де просять root.
            compose.waitUntil("$next is empty", 30_000) { compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
        }
    }

    @Test
    fun appStartsAndShowsItsSections() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val tweaks = compose.activity.getString(R.string.tweaks_title)
            compose.waitUntil("home screen is empty", 60_000) { compose.onAllNodes(hasText(tweaks)).fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
