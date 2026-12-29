package com.craftforge.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.util.BatterySample
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.floor

private const val REVEAL_MS = 700

/**
 * Рівень заряду за часом. Лінія переривається там, де служба не працювала: домальовувати невідоме не
 * можна. Смужка внизу — коли було ввімкнено екран.
 */
@Composable
fun BatteryChart(samples: List<BatterySample>, from: Long, to: Long, styles: InfoCardStyles) {
    val drainColor = styles.accentColor
    val chargeColor = MaterialTheme.colorScheme.tertiary
    val grid = styles.titleTextColor.copy(alpha = 0.08f)
    val cursorColor = styles.mutedTextColor
    val isLong = to - from > 2 * 86_400_000L
    val time = remember(isLong) { SimpleDateFormat(if (isLong) "dd.MM" else "HH:mm", Locale.getDefault()) }
    val exact = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }
    var touched by remember(samples) { mutableStateOf<BatterySample?>(null) }
    // Лінія проявляється зліва направо, коли відкрито екран або вибрано інший період, а не з кожним записом.
    val reveal = remember(time) { Animatable(0f) }
    LaunchedEffect(reveal) { reveal.animateTo(1f, tween(REVEAL_MS, easing = FastOutSlowInEasing)) }
    val last = samples.last()
    val description = "${stringResource(R.string.battery_level)}, ${last.percent}%"

    Column(Modifier.padding(16.dp)) {
        Text(
            touched?.let { "${exact.format(Date(it.timeMs))} · ${it.percent}%" } ?: "${last.percent}%",
            color = styles.titleTextColor,
            style = MaterialTheme.typography.headlineSmall
        )
        Text(stringResource(R.string.battery_touch), color = styles.mutedTextColor, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.padding(top = 12.dp)) {
            Canvas(
                Modifier
                    .weight(1f)
                    .height(160.dp)
                    .clearAndSetSemantics { contentDescription = description }
                    .pointerInput(samples, from, to) {
                        fun pick(x: Float) {
                            val at = from + ((to - from) * (x / size.width).coerceIn(0f, 1f)).toLong()
                            touched = samples.lastOrNull { it.timeMs <= at } ?: samples.first()
                        }
                        // Горизонтальний рух читає графік, вертикальний лишається прокруткою екрана.
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            pick(down.position.x)
                            horizontalDrag(down.id) { change -> pick(change.position.x); change.consume() }
                        }
                    }
            ) {
                val band = 6.dp.toPx()
                val plot = size.height - band * 2
                fun x(timeMs: Long) = size.width * (timeMs - from).toFloat() / (to - from)
                fun y(percent: Int) = plot * (1 - percent / 100f)
                for (level in listOf(0, 50, 100)) drawLine(grid, Offset(0f, y(level)), Offset(size.width, y(level)), 1.dp.toPx())

                clipRect(right = size.width * reveal.value) { samples.forEachIndexed { index, sample ->
                    val next = samples.getOrNull(index + 1)
                    val end = when {
                        next == null -> return@forEachIndexed
                        next.isStart -> return@forEachIndexed
                        else -> next
                    }
                    drawLine(
                        if (sample.isCharging) chargeColor else drainColor,
                        Offset(x(sample.timeMs), y(sample.percent)), Offset(x(end.timeMs), y(end.percent)), 2.dp.toPx(), StrokeCap.Round
                    )
                    if (sample.isScreenOn) {
                        // Цілі пікселі: інакше між сусідніми відрізками видно шви.
                        val left = floor(x(sample.timeMs))
                        drawRect(cursorColor, Offset(left, size.height - band), Size((floor(x(end.timeMs)) - left).coerceAtLeast(1f), band))
                    }
                } }
                touched?.let {
                    drawLine(cursorColor, Offset(x(it.timeMs), 0f), Offset(x(it.timeMs), plot), 1.dp.toPx())
                    drawCircle(styles.cardBackgroundColor, 6.dp.toPx(), Offset(x(it.timeMs), y(it.percent)))
                    drawCircle(drainColor, 4.dp.toPx(), Offset(x(it.timeMs), y(it.percent)))
                }
            }
            Column(Modifier.height(148.dp).padding(start = 8.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                listOf("100%", "50%", "0%").forEach { Text(it, color = styles.mutedTextColor, style = MaterialTheme.typography.labelSmall) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, end = 36.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(from, (from + to) / 2, to).forEach { Text(time.format(Date(it)), color = styles.mutedTextColor, style = MaterialTheme.typography.labelSmall) }
        }
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend(drainColor, stringResource(R.string.battery_on_battery), styles)
            Legend(chargeColor, stringResource(R.string.battery_charging), styles)
            Legend(cursorColor, stringResource(R.string.battery_screen_on), styles)
        }
    }
}

@Composable
private fun Legend(color: Color, text: String, styles: InfoCardStyles) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(text, color = styles.mutedTextColor, style = MaterialTheme.typography.bodySmall)
    }
}
