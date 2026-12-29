package com.craftforge.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val FADE_IN_MS = 220
private const val FADE_OUT_MS = 90
private const val BAR_MS = 500

/**
 * М'яка заміна вмісту, наприклад обрисів завантаження на дані. Попереднє зникає раніше, ніж з'являється
 * нове: два написи водночас рябили б.
 *
 * @param key зміна даних із тим самим ключем не анімується, інакше блимало б кожне оновлення.
 */
@Composable
fun <T> FadeSwitch(state: T, key: (T) -> Any?, modifier: Modifier = Modifier, content: @Composable ColumnScope.(T) -> Unit) {
    AnimatedContent(
        state, modifier, label = "content", contentKey = key,
        transitionSpec = { ContentTransform(fadeIn(tween(FADE_IN_MS, FADE_OUT_MS)), fadeOut(tween(FADE_OUT_MS)), sizeTransform = null) }
    ) { shown -> Column { content(shown) } }
}

/** Смуга для порівняння рядків: після зміни порядку чи періоду плавно міняє довжину. */
@Composable
fun ShareBar(share: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    val shown = animateFloatAsState(share.coerceIn(0.01f, 1f), tween(BAR_MS, easing = FastOutSlowInEasing), label = "share")
    Canvas(modifier.fillMaxWidth().height(height)) {
        drawRoundRect(color, size = Size(size.width * shown.value, size.height), cornerRadius = CornerRadius(size.height / 2))
    }
}

/** Поступ приходить ривками, а смуга має рухатися рівно. */
@Composable
fun SmoothProgress(progress: Float, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(progress, tween(FADE_IN_MS), label = "progress")
    LinearProgressIndicator({ shown }, modifier)
}
