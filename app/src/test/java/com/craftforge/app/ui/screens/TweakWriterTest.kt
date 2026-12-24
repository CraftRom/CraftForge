package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TweakWriterTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `value is saved even when the screen is closed during the write`() {
        val finish = CompletableDeferred<Unit>()
        var visible by mutableStateOf(true)
        lateinit var writer: TweakWriter
        compose.setContent { if (visible) writer = rememberTweakWriter() }

        compose.runOnUiThread {
            writer.run("Swappiness", "saved_swappiness", "60", onFailure = {}) {
                finish.await()
                listOf(RootManager.CmdResult(0, "60", ""))
            }
        }
        visible = false
        compose.waitForIdle()
        finish.complete(Unit)

        val prefs = TweakPrefs.open(compose.activity)
        compose.waitUntil(5_000) { compose.waitForIdle(); prefs.contains("saved_swappiness") }
        assertEquals("60", prefs.getString("saved_swappiness", null))
    }
}
