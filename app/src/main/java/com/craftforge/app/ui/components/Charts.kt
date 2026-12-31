package com.craftforge.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.craftforge.app.data.LiveSeries
import kotlin.math.ceil
import kotlin.math.floor

/** Трохи коротше за проміжок між вимірами, щоб рух не наздоганяв наступний. */
private const val SLIDE_MS = 1_000
private const val GAUGE_MS = 700

val PERCENT_RANGE = 0f..100f
private const val RANGE_STEP = 5f

/**
 * Шкала навколо самих значень — для температури та потужності. Межі кратні [RANGE_STEP], тож шкала не
 * сіпається з кожним виміром, а розмах не менший за два кроки, щоб дрібні коливання не виглядали стрибками.
 */
fun fittedRange(points: List<Float>, startAtZero: Boolean = false): ClosedFloatingPointRange<Float> {
    val low = if (startAtZero) 0f else floor((points.minOrNull() ?: 0f) / RANGE_STEP) * RANGE_STEP
    val high = ceil((points.maxOrNull() ?: 0f) / RANGE_STEP) * RANGE_STEP
    return low..maxOf(high, low + 2 * RANGE_STEP)
}

/** Час на графіку йде зліва направо в усіх мовах, тож віддзеркалені підписи стояли б не під своїми значеннями. */
@Composable
internal fun LeftToRight(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content)

@Composable
internal fun rememberSlide(tick: Int): State<Float> {
    val slide = remember(tick) { Animatable(0f) }
    LaunchedEffect(slide) { slide.animateTo(1f, tween(SLIDE_MS, easing = LinearEasing)) }
    return slide.asState()
}

/**
 * Графік, що плавно їде ліворуч із кожним новим виміром. Анімується лише малювання: ані перекомпонування,
 * ані нових контурів між вимірами немає.
 */
@Composable
fun LiveChart(
    series: LiveSeries,
    color: Color,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = PERCENT_RANGE,
    sharedSlide: State<Float>? = null
) {
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val low by animateFloatAsState(range.start, tween(GAUGE_MS), label = "low")
    val high by animateFloatAsState(range.endInclusive, tween(GAUGE_MS), label = "high")
    // A constant line has no visible motion. Avoid scheduling draws for it.
    val slide = if (series.hasMotion) sharedSlide ?: rememberSlide(series.tick) else null

    Spacer(
        modifier = modifier.fillMaxWidth().drawWithCache {
            val dotRadius = 3.dp.toPx()
            val halo = dotRadius * 2.4f
            val plotWidth = size.width - halo
            val top = halo
            val bottom = size.height - halo
            // Найстаріша точка — за лівим краєм: під час зсуву там не з'являється порожнє місце.
            val step = plotWidth / (LiveSeries.CAPACITY - 2)
            val span = (high - low).coerceAtLeast(0.001f)
            val points = series.points.mapIndexed { index, value ->
                val share = ((value - low) / span).coerceIn(0f, 1f)
                Offset(plotWidth - (series.points.lastIndex - index) * step, bottom - share * (bottom - top))
            }
            val line = smoothPath(points)
            val area = Path().apply {
                if (points.size > 1) {
                    addPath(line)
                    lineTo(points.last().x, bottom)
                    lineTo(points.first().x, bottom)
                    close()
                }
            }
            val fill = Brush.verticalGradient(listOf(color.copy(alpha = 0.32f), color.copy(alpha = 0f)), startY = top, endY = bottom)
            val lineStroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val gridStroke = 1.dp.toPx()

            onDrawBehind {
                for (part in 0..2) {
                    val y = top + (bottom - top) * part / 2f
                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), gridStroke)
                }
                val progress = slide?.value ?: 1f
                val last = points.lastOrNull() ?: return@onDrawBehind
                clipRect(right = plotWidth) {
                    translate(left = (1f - progress) * step) {
                        drawPath(area, fill)
                        drawPath(line, color, style = lineStroke)
                    }
                }
                val previous = points.getOrElse(points.lastIndex - 1) { last }
                val eased = progress * progress * (3f - 2f * progress)
                val dot = Offset(plotWidth, previous.y + (last.y - previous.y) * eased)
                drawCircle(color.copy(alpha = 0.25f), halo, dot)
                drawCircle(color, dotRadius, dot)
            }
        }
    )
}

/** Контрольні точки посередині відрізка: крива гладка й ніколи не виходить за межі самих значень. */
private fun smoothPath(points: List<Offset>) = Path().apply {
    points.forEachIndexed { index, point ->
        if (index == 0) {
            moveTo(point.x, point.y)
        } else {
            val previous = points[index - 1]
            val middle = (previous.x + point.x) / 2f
            cubicTo(middle, previous.y, middle, point.y, point.x, point.y)
        }
    }
}

/** Плавне значення, що при появі зростає від нуля. */
@Composable
private fun growing(value: Float): State<Float> {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    return animateFloatAsState(if (shown) value else 0f, tween(GAUGE_MS, easing = FastOutSlowInEasing), label = "gauge")
}

/** Кільцева шкала. Відсотки в центрі не анімуємо: TalkBack і око мають бачити справжнє число одразу. */
@Composable
fun RingGauge(percent: Int?, color: Color, modifier: Modifier = Modifier, size: Dp = 84.dp) {
    val sweep = growing((percent ?: 0) / 100f)
    val ringColor by animateColorAsState(color, tween(GAUGE_MS), label = "ring")
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val stroke = Stroke(8.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2
            val arc = Size(this.size.width - stroke.width, this.size.height - stroke.width)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = stroke)
            val angle = 360f * sweep.value.coerceIn(0f, 1f)
            if (angle > 0f) drawArc(ringColor, -90f, angle, false, Offset(inset, inset), arc, style = stroke)
        }
        Text(
            text = percent?.let { "$it%" } ?: "—",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** Горизонтальна шкала заповнення. */
@Composable
fun LevelBar(percent: Int, color: Color, modifier: Modifier = Modifier) {
    val level = growing(percent / 100f)
    val barColor by animateColorAsState(color, tween(GAUGE_MS), label = "bar")
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
    Canvas(modifier.fillMaxWidth().height(8.dp)) {
        val corner = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = corner)
        val width = size.width * level.value.coerceIn(0f, 1f)
        if (width > 0f) drawRoundRect(barColor, size = Size(width.coerceAtLeast(size.height), size.height), cornerRadius = corner)
    }
}
