package com.craftforge.app.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry

private typealias Scope = AnimatedContentTransitionScope<NavBackStackEntry>

private const val DURATION_MS = 300
private const val FADE_OUT_MS = 90
private const val SHIFT = 10
private const val BACK_SCALE = 0.92f

/** Рух показує напрямок: углиб розділу — ліворуч, а між розділами нижньої панелі — лише зміна змісту. */
private val Scope.isTabSwitch: Boolean
    get() = initialState.destination.parent?.route != targetState.destination.parent?.route

private fun fadeInLate() = fadeIn(tween(DURATION_MS - FADE_OUT_MS, delayMillis = FADE_OUT_MS))

fun Scope.enterForward(): EnterTransition =
    if (isTabSwitch) fadeInLate() + scaleIn(tween(DURATION_MS - FADE_OUT_MS, FADE_OUT_MS), initialScale = 0.97f)
    else slideInHorizontally(tween(DURATION_MS, easing = FastOutSlowInEasing)) { it / SHIFT } + fadeInLate()

fun Scope.exitForward(): ExitTransition =
    if (isTabSwitch) fadeOut(tween(FADE_OUT_MS))
    else slideOutHorizontally(tween(DURATION_MS, easing = FastOutSlowInEasing)) { -it / SHIFT } + fadeOut(tween(FADE_OUT_MS))

/** Ці самі переходи йдуть за пальцем під час жесту «Назад», тож екран зменшується, відкриваючи попередній. */
fun enterBack(): EnterTransition = fadeIn(tween(DURATION_MS)) + slideInHorizontally(tween(DURATION_MS)) { -it / SHIFT }

fun exitBack(): ExitTransition = fadeOut(tween(DURATION_MS)) + scaleOut(tween(DURATION_MS), targetScale = BACK_SCALE)
