package com.craftforge.app.ui.intro

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.AppColors
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.logoBounds
import kotlin.math.abs
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h480dp-mdpi")
class IntroTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the scene starts and ends with the still logo`() {
        val still = LogoPose(0f, 0f, 0f, 0f, 0f, 0f)
        assertEquals(still, LogoPose.at(0))
        assertEquals(still, LogoPose.at(INTRO_MS))
    }

    @Test
    fun `movement has no jumps`() {
        fun LogoPose.parts() = listOf(eyesX, eyesY, lid, head, helmet, squash)
        val poses = (0..INTRO_MS step 8).map { LogoPose.at(it).parts() }
        fun step(part: Int) = poses.zipWithNext { a, b -> abs(a[part] - b[part]) }.max()
        for (part in listOf(0, 1, 3, 4, 5)) assertTrue("$part: ${step(part)}", step(part) < 0.18f)
        assertTrue("an eyelid is quick, but still seen moving: ${step(2)}", step(2) < 0.35f)
        assertTrue("looks left", poses.minOf { it[0] } == -1f)
        assertTrue("and right", poses.maxOf { it[0] } == 1f)
        assertTrue("and blinks", poses.any { it[2] == 1f })
    }

    /** Інакше перехід до очікування чи з нього було б видно. */
    @Test
    fun `waiting starts and ends in the pose of the scene`() {
        val pose = LogoPose.at(LOOP_AT)
        assertEquals(LogoPose(1f, 0f, 0f, 1f, 1f, 0f), pose)
        LogoClip.Loops.forEachIndexed { index, clip ->
            assertEquals("$index", pose, clip.at(0))
            assertEquals("$index", pose, clip.at(clip.duration))
            val parts = (0..clip.duration step 8).map { clip.at(it).run { listOf(eyesX, eyesY, head, helmet, squash) } }
            val step = parts.zipWithNext { a, b -> a.indices.maxOf { abs(a[it] - b[it]) } }
            assertTrue("$index: ${step.max()}", step.max() < 0.18f)
            // Рух починається й завмирає плавно, а не рвучко.
            assertTrue("$index", step.first() < 0.01f && step.last() < 0.01f)
        }
    }

    @Test
    fun `the name is typed letter by letter`() {
        val letters = (0..INTRO_MS).map(LogoPose::lettersAt)
        assertEquals((0..APP_NAME.length).toList(), letters.distinct())
        assertFalse("nothing is typed any more", LogoPose.isCursorShown(INTRO_MS))
    }

    @Test
    fun `the parts put together are the icon itself`() {
        compose.setContent {
            val parts = LogoParts()
            Box(Modifier.background(Color.Black)) {
                Spacer(Modifier.testTag("logo").size(216.dp).drawBehind {
                    scale(size.width / LOGO_VIEWPORT, Offset.Zero) { parts.draw(this, LogoPose.at(0), Color.White, Color.Black) }
                })
            }
        }
        val drawn = compose.onNodeWithTag("logo").captureToImage().asAndroidBitmap()
        val icon = Bitmap.createBitmap(216, 216, Bitmap.Config.ARGB_8888)
        compose.activity.getDrawable(R.drawable.ic_launcher_foreground)!!.apply { setBounds(0, 0, 216, 216) }.draw(Canvas(icon).apply { drawColor(android.graphics.Color.BLACK) })
        var different = 0
        for (x in 0 until 216) for (y in 0 until 216) {
            if (abs((drawn.getPixel(x, y) and 0xff) - (icon.getPixel(x, y) and 0xff)) > 128) different++
        }
        assertTrue("$different", different < 20)
    }

    private val side = 432

    private fun draw(parts: LogoParts, pose: LogoPose): IntArray {
        val image = ImageBitmap(side, side)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(image), Size(side.toFloat(), side.toFloat())) {
            drawRect(Color.Black)
            scale(side / LOGO_VIEWPORT, Offset.Zero) { parts.draw(this, pose, Color.White, Color.Black) }
        }
        return IntArray(side * side).also { image.asAndroidBitmap().getPixels(it, 0, side, 0, 0, side, side) }
    }

    /** Скільки окремих плям одного кольору; дрібні краї згладжування не рахуємо. */
    private fun pieces(pixels: IntArray): Int {
        val left = BooleanArray(pixels.size) { pixels[it] and 0xff > 64 }
        var count = 0
        for (start in left.indices) {
            if (!left[start]) continue
            val queue = ArrayDeque(listOf(start))
            left[start] = false
            var area = 0
            while (queue.isNotEmpty()) {
                val at = queue.removeLast()
                area++
                for (next in intArrayOf(at - 1, at + 1, at - side, at + side)) if (next in left.indices && left[next]) {
                    left[next] = false
                    queue += next
                }
            }
            if (area > 20) count++
        }
        return count
    }

    /** Шолом, його чотири чверті з рогами, голова й п'ятак: злиплі частини виглядали б як ґандж. */
    @Test
    fun `parts never stick together or fall apart while moving`() {
        val parts = LogoParts()
        for (clip in listOf(LogoClip.Scene) + LogoClip.Loops) for (time in 0..clip.duration step 10) {
            assertEquals("$time of ${clip.duration}", 7, pieces(draw(parts, clip.at(time))))
        }
    }

    private fun show(state: IntroState, splashColor: Color? = null) {
        compose.mainClock.autoAdvance = false
        compose.setContent { DeviceTheme { if (splashColor == null) IntroOverlay(state) else IntroOverlay(state, splashColor) } }
        compose.mainClock.advanceTimeByFrame()
    }

    @Test
    fun `the scene waits for the splash and then leaves the app alone`() {
        val state = IntroState()
        state.place(Rect(Offset(160f, 200f), 100f))
        show(state)
        compose.mainClock.advanceTimeBy(500)
        state.start()
        compose.mainClock.advanceTimeBy(INTRO_MS - 100L)
        assertFalse(state.isOver)
        compose.mainClock.advanceTimeBy(600)
        assertTrue(state.isOver)
        compose.onNodeWithTag(INTRO_TAG).assertDoesNotExist()
    }

    @Test
    fun `the scene waits for the work and goes on without a skipped part`() {
        val work = Job()
        val state = IntroState().apply { waitFor(work); start() }
        show(state)
        compose.mainClock.advanceTimeBy(INTRO_MS + 1_000L)
        assertFalse("still reading", state.isOver)
        work.complete()
        // Рух, що триває, дограє до кінця, і лише тоді з'являється назва.
        compose.mainClock.advanceTimeBy(LogoClip.Loops.maxOf { it.duration } + INTRO_MS - LOOP_AT + 700L)
        assertTrue(state.isOver)
    }

    @Test
    fun `endless work does not hold the app`() {
        val state = IntroState().apply { waitFor(Job()); start() }
        show(state)
        compose.mainClock.advanceTimeBy(INTRO_MS + LOOP_MAX_MS - 500L)
        assertFalse(state.isOver)
        compose.mainClock.advanceTimeBy(3_000)
        assertTrue(state.isOver)
    }

    @Test
    fun `a touch skips the waiting too`() {
        val state = IntroState().apply { waitFor(Job()); start() }
        show(state)
        compose.mainClock.advanceTimeBy(INTRO_MS + 400L)
        compose.onNodeWithTag(INTRO_TAG).performTouchInput { click() }
        compose.mainClock.advanceTimeBy(600)
        assertTrue(state.isOver)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun `the background moves smoothly from the splash to the app`() {
        val state = IntroState()
        show(state, Color.Red)
        fun corner() = Color(compose.onNodeWithTag(INTRO_TAG).captureToImage().asAndroidBitmap().getPixel(2, 2))
        assertEquals("the same as in the splash", Color.Red, corner())
        state.start()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(AppColors.BackgroundLight, corner())
    }

    @Test
    fun `without a splash the scene starts by itself`() {
        val state = IntroState()
        show(state)
        compose.mainClock.advanceTimeBy(INTRO_MS + 1_500L)
        assertTrue(state.isOver)
    }

    @Test
    fun `a touch skips the rest`() {
        val state = IntroState()
        show(state)
        state.start()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag(INTRO_TAG).performTouchInput { click() }
        compose.mainClock.advanceTimeBy(600)
        assertTrue(state.isOver)
    }

    @Test
    fun `the logo takes the place it had in the splash`() {
        assertEquals("only the middle of the icon is visible", Rect(Offset(540f, 1000f), 432f), logoBounds(252, 712, 576, 576, 3f))
        assertEquals("the whole icon", Rect(Offset(540f, 1000f), 432f), logoBounds(108, 568, 864, 864, 3f))
        assertNull(logoBounds(0, 0, 0, 0, 3f))
    }
}
