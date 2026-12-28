package com.craftforge.app.ui.intro

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing

/** Скільки триває сцена від нерухомого логотипа до готової назви. */
internal const val INTRO_MS = 2_100

internal const val APP_NAME = "CraftForge"

/** Момент появи кожної літери. Проміжки нерівні: однакові видають машину, а не людину за клавіатурою. */
private val KEY_PRESSES = intArrayOf(1_240, 1_295, 1_340, 1_385, 1_450, 1_530, 1_575, 1_625, 1_670, 1_725)
private const val CURSOR_FROM = 1_120
private const val CURSOR_TO = 1_930

/** Початки кліпань. Друге припадає на поворот голови: саме тоді люди й тварини кліпають найчастіше. */
private val BLINKS = intArrayOf(40, 660, 1_860)
private const val CLOSE_MS = 70
private const val SHUT_MS = 25
private const val OPEN_MS = 125

/** Тіло наздоганяє погляд, а шолом — голову: рух частин водночас виглядав би механічним. */
private const val HEAD_LAG = 60
private const val HELMET_LAG = 120

private class Key(val at: Int, val value: Float, val easing: Easing = FastOutSlowInEasing)

/** Погляд: ліворуч, праворуч, униз на перші літери, услід за ними й знову прямо. */
private val LOOK_X = arrayOf(
    Key(0, 0f), Key(180, 0f), Key(410, -1f), Key(580, -1f), Key(840, 1f), Key(1_000, 1f),
    Key(1_240, -0.7f), Key(1_740, 0.7f, LinearEasing), Key(1_950, 0f)
)
private val LOOK_Y = arrayOf(Key(0, 0f), Key(1_000, 0f), Key(1_240, 1f), Key(1_740, 1f), Key(1_950, 0f))

/** Легкий присід перед поворотом голови та після останньої літери. */
private val SQUASH = arrayOf(
    Key(0, 0f), Key(100, 0f), Key(240, 1f), Key(440, -0.4f), Key(560, 0f), Key(600, 0f), Key(730, 0.8f), Key(900, -0.4f), Key(1_020, 0f),
    Key(1_730, 0f), Key(1_850, 1f), Key(2_020, -0.3f), Key(2_095, 0f)
)

private fun Array<Key>.at(time: Int): Float {
    val next = indexOfFirst { it.at > time }
    if (next < 0) return last().value
    if (next == 0) return first().value
    val from = this[next - 1]
    val to = this[next]
    return from.value + (to.value - from.value) * to.easing.transform((time - from.at).toFloat() / (to.at - from.at))
}

/**
 * Поза логотипа в певну мить. На початку й у кінці він нерухомий: там він збігається із системною заставкою.
 *
 * @param eyesX погляд від -1 (ліворуч) до 1 (праворуч); [eyesY] — від 0 (прямо) до 1 (вниз).
 * @param lid 0 — око розплющене, 1 — заплющене.
 */
internal data class LogoPose(
    val eyesX: Float, val eyesY: Float, val lid: Float, val head: Float, val helmet: Float, val squash: Float
) {
    companion object {
        fun at(time: Int) = LogoPose(
            eyesX = LOOK_X.at(time), eyesY = LOOK_Y.at(time), lid = BLINKS.maxOf { blink(time - it) },
            head = LOOK_X.at(time - HEAD_LAG), helmet = LOOK_X.at(time - HELMET_LAG), squash = SQUASH.at(time)
        )

        /** Повіка опускається швидше, ніж піднімається. */
        private fun blink(time: Int): Float = when {
            time <= 0 || time >= CLOSE_MS + SHUT_MS + OPEN_MS -> 0f
            time < CLOSE_MS -> FastOutSlowInEasing.transform(time.toFloat() / CLOSE_MS)
            time <= CLOSE_MS + SHUT_MS -> 1f
            else -> 1 - FastOutSlowInEasing.transform((time - CLOSE_MS - SHUT_MS).toFloat() / OPEN_MS)
        }

        fun lettersAt(time: Int): Int = KEY_PRESSES.count { it <= time }

        fun isCursorShown(time: Int): Boolean = time in CURSOR_FROM..CURSOR_TO
    }
}
