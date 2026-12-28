package com.craftforge.app.ui.navigation

import androidx.activity.BackEventCompat
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

private const val DURATION_MS = 300
private const val FADE_OUT_MS = 90
private const val BACK_SCALE = 0.9f

/** Швидкий початок і довге м'яке гальмування з Material 3. */
private val Decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/**
 * Переходи між екранами. Попередній екран зникає раніше, ніж з'являється наступний: два напівпрозорі
 * екрани водночас і рябили б текстом, і вдвічі більше навантажували б графіку. Зсув сталий, бо частка
 * ширини на планшеті була б ривком через пів екрана. Об'єкти створюємо один раз на всю навігацію.
 */
internal class ScreenTransitions(shiftPx: Int) {

    val enterForward = enter(from = shiftPx)
    val exitForward = exit(to = -shiftPx)
    val enterBack = enter(from = -shiftPx)
    val exitBack = exit(to = shiftPx)

    /** Екран під тим, що його відсувають пальцем, непрозорий із самого початку. */
    val enterGesture: EnterTransition = slideInHorizontally(tween(DURATION_MS, easing = LinearEasing)) { -shiftPx }

    private val exitGestureRight = followFinger(shiftPx)
    private val exitGestureLeft = followFinger(-shiftPx)

    /** Екран іде за пальцем від того краю, з якого почався жест, і зникає лише в другій половині шляху. */
    fun exitGesture(swipeEdge: Int): ExitTransition = if (swipeEdge == BackEventCompat.EDGE_RIGHT) exitGestureLeft else exitGestureRight

    private fun enter(from: Int): EnterTransition =
        slideInHorizontally(tween(DURATION_MS, easing = Decelerate)) { from } +
            fadeIn(tween(DURATION_MS - FADE_OUT_MS, delayMillis = FADE_OUT_MS, easing = LinearEasing))

    private fun exit(to: Int): ExitTransition =
        slideOutHorizontally(tween(DURATION_MS, easing = Decelerate)) { to } + fadeOut(tween(FADE_OUT_MS, easing = LinearEasing))

    private fun followFinger(to: Int): ExitTransition {
        val half = DURATION_MS / 2
        return scaleOut(tween(DURATION_MS, easing = LinearEasing), targetScale = BACK_SCALE) +
            slideOutHorizontally(tween(DURATION_MS, easing = LinearEasing)) { to } +
            fadeOut(tween(half, delayMillis = half, easing = LinearEasing))
    }
}
