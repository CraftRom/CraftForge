package com.craftforge.app.ui.intro

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath

internal const val LOGO_VIEWPORT = 108f
private const val CENTER = LOGO_VIEWPORT / 2
private val CHIN = Offset(CENTER, 78f)
private val HELMET_PIVOT = Offset(CENTER, 56f)

/** Нижній край правої брови: точка на ньому й нахил. Ліва брова віддзеркалена. */
private const val BROW_X = 59.2f
private const val BROW_Y = 62.8f
private const val BROW_SLOPE = -0.442f

/** Відстані країв зіниці від середини емблеми. */
private const val PUPIL_INNER = 5f
private const val PUPIL_OUTER = 9.7f

/** Зіниця трохи заходить під брову, інакше між ними світився б шов завтовшки з піксель. */
private const val OVERLAP = 0.4f

/** На стільки повіка відходить від брови, коли око розплющене. */
private const val EYE_HEIGHT = 3.6f

/** Емблема, розібрана на частини, щоб рухати їх окремо. Контури ті самі, що й у значка програми. */
internal class LogoParts(contours: List<List<PathNode>>) {

    private val snout = path(contours[0] + contours[2] + contours[3]).apply { fillType = PathFillType.EvenOdd }
    private val face = path(contours[1])
    private val eyes = listOf(Eye(path(contours[4]), side = 1), Eye(path(contours[5]), side = -1))
    private val helmet = path(contours.drop(HELMET_FROM).flatten())

    private class Eye(val shape: Path, side: Int) {
        val slope = BROW_SLOPE * side
        val aboveBrow = halfPlane(side, isAbove = true)
        val belowBrow = halfPlane(side, isAbove = false)

        /** Лише саме око, без кінців брови: зсунуті разом із зіницею, вони стирчали б збоку. */
        val pupilLeft = CENTER + minOf(PUPIL_INNER * side, PUPIL_OUTER * side)
        val pupilRight = CENTER + maxOf(PUPIL_INNER * side, PUPIL_OUTER * side)

        private fun halfPlane(side: Int, isAbove: Boolean) = Path().apply {
            val x = CENTER + (BROW_X - CENTER) * side
            fun edge(at: Float) = BROW_Y + slope * (at - x) - if (isAbove) 0f else OVERLAP
            val far = if (isAbove) -LOGO_VIEWPORT else 2 * LOGO_VIEWPORT
            moveTo(0f, edge(0f)); lineTo(LOGO_VIEWPORT, edge(LOGO_VIEWPORT)); lineTo(LOGO_VIEWPORT, far); lineTo(0f, far); close()
        }
    }

    /** Малює в координатах [LOGO_VIEWPORT]. Очі — прорізи, тож вони мають колір тла. */
    fun draw(scope: DrawScope, pose: LogoPose, color: Color, background: Color) = with(scope) {
        withTransform({
            translate(pose.head * 1.1f, 0f)
            rotate(pose.head * 3f, CHIN)
            scale(1 + pose.squash * 0.02f, 1 - pose.squash * 0.035f, CHIN)
        }) {
            drawPath(face, color)
            // Що ближче частина до глядача, то далі вона зсувається: пласка емблема ніби повертає голову.
            translate(pose.eyesX * 0.6f + pose.head, pose.eyesY * 0.5f) { eyes.forEach { drawEye(it, pose, background) } }
            translate(pose.head * 1.3f, pose.eyesY * 0.4f) { drawPath(snout, color) }
            withTransform({
                translate(pose.helmet * 0.3f, 0f)
                rotate((pose.helmet - pose.head) * 5f, HELMET_PIVOT)
            }) { drawPath(helmet, color) }
        }
    }

    private fun DrawScope.drawEye(eye: Eye, pose: LogoPose, color: Color) {
        clipPath(eye.aboveBrow) { drawPath(eye.shape, color) }
        if (pose.lid >= 1f) return
        val open = EYE_HEIGHT * (1 - pose.lid)
        clipPath(eye.belowBrow) {
            translate(0f, open) {
                clipPath(eye.aboveBrow) {
                    // Зіниця ковзає вздовж брови, тож не відривається від неї.
                    translate(pose.eyesX, pose.eyesX * eye.slope - open) {
                        clipRect(left = eye.pupilLeft, right = eye.pupilRight) { drawPath(eye.shape, color) }
                    }
                }
            }
        }
    }

    companion object {
        const val COUNT = 11
        private const val HELMET_FROM = 6

        private fun path(nodes: List<PathNode>): Path = nodes.toPath()

        fun of(logo: ImageVector) = LogoParts(contours(logo))

        /** Кожен контур значка починається з абсолютного переходу в нову точку. */
        internal fun contours(logo: ImageVector): List<List<PathNode>> {
            val nodes = logo.root.filterIsInstance<VectorPath>().flatMap { it.pathData }
            val starts = nodes.indices.filter { nodes[it] is PathNode.MoveTo }
            return starts.mapIndexed { index, start -> nodes.subList(start, starts.getOrElse(index + 1) { nodes.size }) }
        }
    }
}
