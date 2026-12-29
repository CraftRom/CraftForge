package com.craftforge.app.ui.theme

import android.graphics.drawable.AnimatedVectorDrawable
import android.os.Looper
import android.util.TypedValue
import android.window.SplashScreen
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.ui.graphics.toArgb
import com.craftforge.app.R
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SplashTest {

    private val app = RuntimeEnvironment.getApplication()

    private fun background(appearance: Appearance): Int {
        val value = TypedValue()
        ContextThemeWrapper(app, appearance.splashTheme()).theme.resolveAttribute(android.R.attr.windowSplashScreenBackground, value, true)
        return value.data
    }

    @Test
    @Config(qualifiers = "night")
    fun `splash has the background chosen in the app`() {
        assertEquals(app.getColor(R.color.window_background), background(Appearance()))
        assertEquals(0xFF000000.toInt(), background(Appearance(wallpaperColors = true, blackBackground = true)))
        assertEquals(app.getColor(android.R.color.system_neutral1_900), background(Appearance(wallpaperColors = true)))
        assertEquals(app.getColor(android.R.color.system_neutral1_900), Appearance(wallpaperColors = true).splashBackground(app).toArgb())
    }

    @Test
    @Config(qualifiers = "notnight")
    fun `black background does not darken the light splash`() =
        assertEquals(app.getColor(R.color.window_background), background(Appearance(blackBackground = true)))

    @Test
    fun `every splash has the animated logo`() {
        for (appearance in listOf(Appearance(), Appearance(blackBackground = true), Appearance(wallpaperColors = true))) {
            val value = TypedValue()
            val theme = ContextThemeWrapper(app, appearance.splashTheme()).theme
            theme.resolveAttribute(android.R.attr.windowSplashScreenAnimatedIcon, value, true)
            assertTrue(app.getDrawable(value.resourceId) is AnimatedVectorDrawable)
            theme.resolveAttribute(android.R.attr.windowSplashScreenBehavior, value, true)
            assertEquals("also when opened from the shade", SplashScreen.SPLASH_SCREEN_STYLE_ICON, value.data)
        }
    }

    @Test
    fun `splash waits only for the rest of its animation`() {
        val start = Instant.ofEpochMilli(1_000)
        val length = Duration.ofMillis(500)
        assertEquals(300, splashWait(start, length, start.plusMillis(200)))
        assertEquals("a slow phone does not wait", 0, splashWait(start, length, start.plusSeconds(3)))
        assertEquals("nor is a strange answer trusted", 500, splashWait(start, Duration.ofSeconds(60), start))
        assertEquals(0, splashWait(null, null, start))
    }

    @Test
    fun `splash is removed even without a logo`() {
        for (icon in listOf(View(app), null)) {
            var isRemoved = false
            hideSplash(View(app), icon, waitMs = 100) { isRemoved = true }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertTrue(isRemoved)
        }
    }
}
