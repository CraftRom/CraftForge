package com.craftforge.app

import android.os.Build
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Окремо від [ScreensTest]: правило з власною активністю двох одразу не витримує. */
@RunWith(AndroidJUnit4::class)
class LaunchTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun setUp() = allowNotifications()

    @Test
    fun appStartsAndShowsTheDevice() {
        ActivityScenario.launch(MainActivity::class.java).use {
            // Заголовок головного екрана; решта може бути нижче межі списку, і тоді її ще не створено.
            compose.waitUntil("home screen is empty", 60_000) { compose.onAllNodes(hasText(Build.MODEL, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
