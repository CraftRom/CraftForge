package com.craftforge.app.ui.intro

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.asin

internal const val LOGO_VIEWPORT = 108f
private const val CENTER = LOGO_VIEWPORT / 2
private val CHIN = Offset(CENTER, 78f)
private val HELMET_PIVOT = Offset(CENTER, 56f)
private val SNOUT_CENTER = Offset(CENTER, 72.95f)

// Контури пише tools/logo.py, той самий, що малює значок і заставку. Парні частини — для правого боку.
private const val FACE = "M38.3,58.1L69.7,58.1C70.4,60.9 71.66,63 71.66,66.1C71.66,72.9 64.5,78.7 54,78.7C43.5,78.7 36.34,72.9 36.34,66.1C36.34,63 37.6,60.9 38.3,58.1Z"
private const val SNOUT = "M47.4,72.95A6.6,5.6,0,1,1,60.6,72.95A6.6,5.6,0,1,1,47.4,72.95Z"
private const val NOSTRIL = "M55.3,72.72A1.2,2.58,0,1,1,57.7,72.72A1.2,2.58,0,1,1,55.3,72.72Z"
private const val BROW = "M58.07,63.08L64.69,60.69A0.56,0.56,0,1,0,64.28,59.65L57.81,62.45A0.34,0.34,0,1,0,58.07,63.08Z"
private const val BAND = "M36.9,52.4L51.3,52.4L51.6,36.6A2.4,2.25,0,0,1,56.4,36.6L56.7,52.4L71.1,52.4A1,1.5,0,0,1,72.1,53.9L72.1,54.95A1,1.5,0,0,1,71.1,56.45L36.9,56.45A1,1.5,0,0,1,35.9,54.95L35.9,53.9A1,1.5,0,0,1,36.9,52.4Z"
private const val DOME = "M58,36.58C61.96,37.38 68.27,41.7 70,50.72L58.38,50.72Z"
private const val HORN = "M71.5,49.45C73.9,48.3 79.02,43.9 79.02,37C79.02,34.1 77.9,31.4 75.95,29.35C76.64,37.48 71.77,40.36 68,41.64C69.7,44.23 70.9,46.6 71.5,49.45Z"

/** Проріз навколо п'ятака. */
private val RING = Rect(CENTER - 8.31f, 73.45f - 8.03f, CENTER + 8.31f, 73.45f + 8.03f)
private val HORN_PIVOT = Offset(CENTER + 16f, 46f)

/** Точка на брові, з якої виглядає зіниця, і нахил брови в градусах. */
private val PUPIL_AT = Offset(61.12f, 61.5f)
private const val BROW_ANGLE = -21.65f
private const val PUPIL_DROP = 0.95f
private const val PUPIL_RADIUS = 2.15f

/** Емблема, розібрана на частини, щоб рухати їх окремо. Складені разом, вони дають сам значок програми. */
internal class LogoParts {
    private val face = path(FACE)
    private val snout = path(SNOUT)
    private val nostril = path(NOSTRIL)
    private val brow = path(BROW)
    private val band = path(BAND)
    private val dome = path(DOME)
    private val horn = path(HORN)

    /** Частина кола під бровою, у координатах уздовж неї. Без обрізання: воно лишало б на краях сходинки. */
    private val pupil = Path().apply {
        val edge = Math.toDegrees(asin(PUPIL_DROP / PUPIL_RADIUS).toDouble()).toFloat()
        arcTo(Rect(Offset(0f, PUPIL_DROP), PUPIL_RADIUS), -edge, 180 + 2 * edge, forceMoveTo = true)
        close()
    }

    /** Малює в координатах [LOGO_VIEWPORT]. Очі, ніздрі й обідок — прорізи, тож вони мають колір тла. */
    fun draw(scope: DrawScope, pose: LogoPose, color: Color, background: Color) = with(scope) {
        withTransform({
            translate(pose.head * 1.1f, 0f)
            rotate(pose.head * 3f, CHIN)
            scale(1 + pose.squash * 0.02f, 1 - pose.squash * 0.035f, CHIN)
        }) {
            drawPath(face, color)
            // Що ближче частина до глядача, то далі вона зсувається: пласка емблема ніби повертає голову.
            translate(pose.eyesX * 0.5f + pose.head * 0.8f, pose.eyesY * 0.45f) { bothSides { side -> eye(pose, side, background) } }
            // Обідок іде слідом за п'ятаком: інакше з одного боку він зник би зовсім.
            translate(pose.head * 0.85f, pose.eyesY * 0.25f) { drawOval(background, RING.topLeft, RING.size) }
            translate(pose.head * 1.25f, pose.eyesY * 0.4f) { drawPath(snout, color) }
            val sniff = 1 + 0.14f * pose.squash
            withTransform({
                translate(pose.head * 1.5f, pose.eyesY * 0.5f)
                scale(sniff, sniff, SNOUT_CENTER)
            }) { bothSides { drawPath(nostril, background) } }

            val lag = pose.helmet - pose.head
            withTransform({
                translate(pose.helmet * 0.3f, 0f)
                // Більший кут притиснув би край шолома до голови.
                rotate(lag * 3f, HELMET_PIVOT)
            }) {
                drawPath(band, color)
                bothSides { side ->
                    drawPath(dome, color)
                    rotate(lag * 2.5f * side, HORN_PIVOT) { drawPath(horn, color) }
                }
            }
        }
    }

    /** @param side 1 — правий бік, -1 — лівий: він віддзеркалений, тож рух уздовж осі x треба перевернути. */
    private fun DrawScope.eye(pose: LogoPose, side: Int, color: Color) {
        // Брова опускається разом із повікою й підводиться, коли погляд іде вгору.
        translate(0f, pose.lid * 0.3f + pose.eyesY.coerceAtMost(0f) * 0.3f) { drawPath(brow, color) }
        if (pose.lid >= 1f) return
        withTransform({
            translate(PUPIL_AT.x, PUPIL_AT.y + pose.lid * 0.3f)
            rotate(BROW_ANGLE, Offset.Zero)
            translate(pose.eyesX * side * 1.15f, 0f)
            scale(1f, 1 - pose.lid, Offset.Zero)
        }) { drawPath(pupil, color) }
    }

    private inline fun DrawScope.bothSides(draw: DrawScope.(side: Int) -> Unit) {
        draw(1)
        withTransform({ scale(-1f, 1f, Offset(CENTER, 0f)) }) { draw(-1) }
    }

    private fun path(data: String): Path = PathParser().parsePathString(data).toPath()
}
