package com.craftforge.app.util

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** @param isMore null — різниця не більша за звичайний розкид ночей. */
data class NightTrend(val recent: Double, val earlier: Double, val isMore: Boolean?)

data class NightProfile(val profile: String, val perHour: Double, val nights: Int)

/** Чому ніч гірша за звичайну; [SLEEP] — телефон спав помітно менше, ніж зазвичай. */
enum class NightExcess { SLEEP, UNKNOWN }

/**
 * Підсумок ночей. Висновки робимо лише там, де ночей досить: дві випадкові ночі завжди різняться.
 *
 * @param average витрата за годину: усе витрачене на весь час, тож коротка ніч важить менше.
 * @param perNight скільки відсотків у середньому йде за ніч.
 * @param sleepPercent частка часу уві сні; null — цих даних немає.
 * @param profiles порожньо, якщо порівняти нічого.
 */
class NightStats private constructor(
    val average: Double, val perNight: Double, val best: Night, val worst: Night, val sleepPercent: Int?,
    val trend: NightTrend?, val profiles: List<NightProfile>, private val usual: Double?, private val usualSleep: Double?
) {
    /** @return null, якщо ніч звичайна або ночей замало, щоб знати, яка звичайна. */
    fun excess(night: Night): NightExcess? {
        if (usual == null || night.perHour - usual <= maxOf(usual * MIN_EXCESS, night.error + MIN_EXCESS_PER_HOUR)) return null
        val sleep = night.sleepShare
        return if (sleep != null && usualSleep != null && usualSleep - sleep >= MIN_SLEEP_LOSS) NightExcess.SLEEP else NightExcess.UNKNOWN
    }

    companion object {
        private const val MIN_TREND_NIGHTS = 3
        private const val MIN_PROFILE_NIGHTS = 2
        private const val MIN_USUAL_NIGHTS = 4
        private const val MIN_EXCESS = 0.5
        private const val MIN_EXCESS_PER_HOUR = 0.2
        private const val MIN_SLEEP_LOSS = 0.15

        /** @return null, якщо ночей немає. */
        fun of(nights: List<Night>): NightStats? {
            if (nights.isEmpty()) return null
            val slept = nights.filter { it.sleepMs != null }
            val isEnough = nights.size >= MIN_USUAL_NIGHTS
            return NightStats(
                average = average(nights), perNight = nights.sumOf { it.spent } / nights.size,
                best = nights.minBy { it.perHour }, worst = nights.maxBy { it.perHour },
                sleepPercent = if (slept.isEmpty()) null else (slept.sumOf { it.sleepMs ?: 0 } * 100 / slept.sumOf { it.timeMs }).toInt(),
                trend = trend(nights), profiles = profiles(nights),
                usual = if (isEnough) median(nights.map { it.perHour }) else null,
                usualSleep = if (isEnough && slept.isNotEmpty()) median(slept.mapNotNull { it.sleepShare }) else null
            )
        }

        private fun average(nights: List<Night>) = nights.sumOf { it.spent } * 3_600_000 / nights.sumOf { it.timeMs }

        private fun median(values: List<Double>): Double = values.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

        private fun trend(nights: List<Night>): NightTrend? {
            val weekAgo = nights.maxOf { it.to } - BatteryHistory.WEEK_MS
            val (recent, earlier) = nights.partition { it.to > weekAgo }
            if (minOf(recent.size, earlier.size) < MIN_TREND_NIGHTS) return null
            val (now, before) = average(recent) to average(earlier)
            val noise = 2 * hypot(uncertainty(recent), uncertainty(earlier))
            return NightTrend(now, before, (now > before).takeIf { abs(now - before) > noise })
        }

        /** Похибка середнього: розкид самих ночей, але не менше за крок вимірювання. */
        private fun uncertainty(nights: List<Night>): Double {
            val mean = nights.sumOf { it.perHour } / nights.size
            val spread = sqrt(nights.sumOf { (it.perHour - mean) * (it.perHour - mean) } / (nights.size - 1))
            return maxOf(spread, nights.maxOf { it.error }) / sqrt(nights.size.toDouble())
        }

        private fun profiles(nights: List<Night>): List<NightProfile> =
            nights.filter { it.profile != null }.groupBy { it.profile.orEmpty() }.filterValues { it.size >= MIN_PROFILE_NIGHTS }
                .map { (profile, own) -> NightProfile(profile, average(own), own.size) }
                .sortedBy { it.perHour }.takeIf { it.size > 1 }.orEmpty()
    }
}
