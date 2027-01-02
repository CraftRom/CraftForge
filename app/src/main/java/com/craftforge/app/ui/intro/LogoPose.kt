package com.craftforge.app.ui.intro

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing

/** Скільки триває сцена від нерухомого логотипа до готової назви. */
internal const val INTRO_MS = 2_100

/**
 * Тут логотип дивиться праворуч і завмирає. Якщо застосунок ще читає дані, саме звідси починаються й сюди
 * повертаються [LogoClip.Loops], а далі сцена йде, ніби паузи не було.
 */
internal const val LOOP_AT = 1_020

internal const val APP_NAME = "CraftForge"

/** Момент появи кожної літери. Проміжки нерівні: однакові видають машину, а не людину за клавіатурою. */
private val KEY_PRESSES = intArrayOf(1_240, 1_295, 1_340, 1_385, 1_450, 1_530, 1_575, 1_625, 1_670, 1_725)
private const val CURSOR_FROM = 1_120
private const val CURSOR_TO = 1_930

/** Кліпання припадають на поворот голови: саме тоді люди й тварини кліпають найчастіше. */
private const val CLOSE_MS = 70
private const val SHUT_MS = 25
private const val OPEN_MS = 125

/** Тіло наздоганяє погляд, а шолом — голову: рух частин водночас виглядав би механічним. */
private const val HEAD_LAG = 60
private const val HELMET_LAG = 120

private class Key(val at: Int, val value: Float, val easing: Easing = FastOutSlowInEasing)

/**
 * Відрізок руху логотипа.
 *
 * @param lookX погляд від -1 (ліворуч) до 1 (праворуч); [lookY] — від -1 (вгору) до 1 (вниз).
 * @param blinks початки кліпань.
 */
internal class LogoClip private constructor(
    val duration: Int, private val lookX: Array<Key>, private val lookY: Array<Key>, private val squash: Array<Key>, private val blinks: IntArray
) {
    fun at(time: Int) = LogoPose(
        eyesX = lookX.at(time), eyesY = lookY.at(time), lid = blinks.maxOf { blink(time - it) },
        head = lookX.at(time - HEAD_LAG), helmet = lookX.at(time - HELMET_LAG), squash = squash.at(time)
    )

    companion object {
        /** Погляд: ліворуч, праворуч, униз на перші літери, услід за ними й знову прямо. Присід — перед поворотом голови та після останньої літери. */
        val Scene = LogoClip(
            INTRO_MS,
            lookX = arrayOf(
                Key(0, 0f), Key(180, 0f), Key(410, -1f), Key(580, -1f), Key(840, 1f), Key(LOOP_AT, 1f),
                Key(1_240, -0.7f), Key(1_740, 0.7f, LinearEasing), Key(1_950, 0f)
            ),
            lookY = arrayOf(Key(0, 0f), Key(LOOP_AT, 0f), Key(1_240, 1f), Key(1_740, 1f), Key(1_950, 0f)),
            squash = arrayOf(
                Key(0, 0f), Key(100, 0f), Key(240, 1f), Key(440, -0.4f), Key(560, 0f), Key(600, 0f), Key(730, 0.8f), Key(900, -0.4f), Key(LOOP_AT, 0f),
                Key(1_730, 0f), Key(1_850, 1f), Key(2_020, -0.3f), Key(2_095, 0f)
            ),
            blinks = intArrayOf(40, 660, 1_860)
        )

        /** Двічі кліпає на місці: найменший рух, тож коротке очікування ледь помітне. */
        private val Blink = LogoClip(
            700, arrayOf(Key(0, 1f)), arrayOf(Key(0, 0f)),
            squash = arrayOf(Key(0, 0f), Key(40, 0f), Key(170, 0.6f), Key(330, -0.2f), Key(450, 0.4f), Key(640, 0f)), blinks = intArrayOf(60, 330)
        )

        /** Ще раз озирається: ліворуч і назад. */
        private val LookAround = LogoClip(
            1_300, lookX = arrayOf(Key(0, 1f), Key(100, 1f), Key(380, -1f), Key(760, -1f), Key(1_040, 1f)), lookY = arrayOf(Key(0, 0f)),
            squash = arrayOf(
                Key(0, 0f), Key(40, 0f), Key(180, 0.8f), Key(370, -0.4f), Key(490, 0f), Key(700, 0f), Key(840, 0.8f), Key(1_030, -0.4f), Key(1_150, 0f)
            ),
            blinks = intArrayOf(160, 820)
        )

        /** Зиркає туди, де зараз з'явиться назва. */
        private val LookDown = LogoClip(
            1_060, lookX = arrayOf(Key(0, 1f), Key(80, 1f), Key(320, 0.1f), Key(620, 0.1f), Key(860, 1f)),
            lookY = arrayOf(Key(0, 0f), Key(80, 0f), Key(320, 1f), Key(620, 1f), Key(860, 0f)),
            squash = arrayOf(Key(0, 0f), Key(60, 0f), Key(260, 0.6f), Key(620, 0.6f), Key(900, 0f)), blinks = intArrayOf(640)
        )

        /** Замислюється: погляд угору. */
        private val LookUp = LogoClip(
            1_300, lookX = arrayOf(Key(0, 1f), Key(80, 1f), Key(360, -0.3f), Key(840, -0.3f), Key(1_100, 1f)),
            lookY = arrayOf(Key(0, 0f), Key(80, 0f), Key(360, -1f), Key(840, -1f), Key(1_100, 0f)),
            squash = arrayOf(Key(0, 0f), Key(60, 0f), Key(360, -0.5f), Key(840, -0.5f), Key(1_100, 0f)), blinks = intArrayOf(520, 880)
        )

        /** Після повного кола рухи повторюються, але сусідні завжди різні. */
        val Loops = listOf(Blink, LookAround, LookDown, LookUp)
    }
}

private fun Array<Key>.at(time: Int): Float {
    val next = indexOfFirst { it.at > time }
    if (next < 0) return last().value
    if (next == 0) return first().value
    val from = this[next - 1]
    val to = this[next]
    return from.value + (to.value - from.value) * to.easing.transform((time - from.at).toFloat() / (to.at - from.at))
}

/** Повіка опускається швидше, ніж піднімається. */
private fun blink(time: Int): Float = when {
    time <= 0 || time >= CLOSE_MS + SHUT_MS + OPEN_MS -> 0f
    time < CLOSE_MS -> FastOutSlowInEasing.transform(time.toFloat() / CLOSE_MS)
    time <= CLOSE_MS + SHUT_MS -> 1f
    else -> 1 - FastOutSlowInEasing.transform((time - CLOSE_MS - SHUT_MS).toFloat() / OPEN_MS)
}

/**
 * Поза логотипа в певну мить. На початку й у кінці він нерухомий: там він збігається із системною заставкою.
 *
 * @param eyesX погляд від -1 (ліворуч) до 1 (праворуч); [eyesY] — від -1 (вгору) до 1 (вниз).
 * @param lid 0 — око розплющене, 1 — заплющене.
 */
internal data class LogoPose(
    val eyesX: Float, val eyesY: Float, val lid: Float, val head: Float, val helmet: Float, val squash: Float
) {
    companion object {
        fun at(time: Int) = LogoClip.Scene.at(time)

        fun lettersAt(time: Int): Int = KEY_PRESSES.count { it <= time }

        fun isCursorShown(time: Int): Boolean = time in CURSOR_FROM..CURSOR_TO
    }
}
