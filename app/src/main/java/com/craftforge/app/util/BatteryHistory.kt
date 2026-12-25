package com.craftforge.app.util

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/**
 * Стан від цієї миті й до наступного запису.
 *
 * @param isStart служба щойно запустилася: що було до цього, невідомо.
 * @param chargeMah заряд за лічильником батареї; точніший за відсотки, але є не всюди.
 */
data class BatterySample(
    val timeMs: Long,
    val percent: Int,
    val isCharging: Boolean,
    val isScreenOn: Boolean,
    val profile: String,
    val chargeMah: Int? = null,
    val isStart: Boolean = false
)

/** @param perHour відсотків за годину; null — даних замало, щоб число щось означало. */
data class Drain(val timeMs: Long, val perHour: Double?)

data class ProfileDrain(val profile: String, val screenOn: Drain, val screenOff: Drain)

/** Журнал батареї у файлі: один рядок на зміну. Викликати поза головним потоком. */
class BatteryHistory internal constructor(private val file: File) {

    @Synchronized
    fun add(sample: BatterySample) {
        if (file.length() > MAX_BYTES) {
            // Довгі назви профілів роблять рядки довшими, тож міряємо байтами: інакше файл лишався б завеликим
            // і переписувався з кожним записом.
            var left = MAX_BYTES / 2
            val recent = list(sample.timeMs - KEEP_MS).map(::format).takeLastWhile { line ->
                left -= line.toByteArray().size
                left >= 0
            }
            file.replaceText(recent.joinToString(""))
        }
        RandomAccessFile(file, "rw").use { output ->
            val end = output.length()
            if (end > 0) output.seek(end - 1)
            // Після перерваного запису наступний вимір має починатися з нового рядка.
            val interrupted = end > 0 && output.read() != '\n'.code
            if (interrupted) output.write('\n'.code)
            output.write(format(if (interrupted) sample.copy(isStart = true) else sample).toByteArray())
        }
    }

    @Synchronized
    fun list(sinceMs: Long): List<BatterySample> {
        if (!file.exists()) return emptyList()
        // Годинник могли перевести, тому далі порядок має бути за часом.
        return file.useLines { lines -> lines.mapNotNull(::parse).filter { it.timeMs >= sinceMs }.toList() }.sortedBy { it.timeMs }
    }

    val isStarted: Boolean get() = file.length() > 0

    @Synchronized
    fun clear() { file.delete() }

    /** Назва профілю остання: у ній може бути й роздільник. */
    private fun format(it: BatterySample) = listOf(
        it.timeMs, it.percent, if (it.isCharging) 1 else 0, if (it.isScreenOn) 1 else 0, if (it.isStart) 1 else 0, it.chargeMah ?: "", it.profile.replace('\n', ' ').replace('\r', ' ')
    ).joinToString(",", postfix = "\n")

    private fun parse(line: String): BatterySample? {
        val parts = line.split(",", limit = 7)
        if (parts.size < 7 || (2..4).any { parts[it] != "0" && parts[it] != "1" }) return null
        return BatterySample(
            timeMs = parts[0].toLongOrNull() ?: return null,
            percent = parts[1].toIntOrNull()?.takeIf { it in 0..100 } ?: return null,
            isCharging = parts[2] == "1",
            isScreenOn = parts[3] == "1",
            isStart = parts[4] == "1",
            chargeMah = parts[5].toIntOrNull()?.takeIf { it in 1..50_000 },
            profile = parts[6]
        )
    }

    companion object {
        const val DAY_MS = 86_400_000L
        const val KEEP_MS = 7 * DAY_MS
        internal const val MAX_BYTES = 1_000_000L
        private const val MIN_TIME_MS = 30 * 60_000L

        @Volatile
        private var instance: BatteryHistory? = null

        /** Один екземпляр: служба пише, поки екран читає. */
        fun get(context: Context): BatteryHistory = instance ?: synchronized(this) {
            instance ?: BatteryHistory(File(context.applicationContext.filesDir, "battery-history.csv")).also { instance = it }
        }

        /** Лічильник має бути в мкА·год, але дехто віддає мА·год: такі значення надто грубі, щоб рахувати за ними. */
        fun chargeMah(counter: Long, percent: Int): Int? {
            if (counter <= 0 || percent !in 1..100) return null
            val mah = counter / 1_000
            return mah.takeIf { it * 100 / percent in 500L..50_000L }?.toInt()
        }

        /** Витрата без заряджання окремо для кожного профілю, з увімкненим і вимкненим екраном. */
        fun drain(samples: List<BatterySample>): List<ProfileDrain> {
            val fullMah = samples.filter { it.percent >= 20 }.mapNotNull { sample -> sample.chargeMah?.takeIf { it > 0 }?.let { it * 100.0 / sample.percent } }
                .sorted().let { it.getOrNull(it.size / 2) }

            class Sum(var timeMs: Long = 0, var percent: Double = 0.0)
            val sums = linkedMapOf<Pair<String, Boolean>, Sum>()
            samples.zipWithNext { from, to ->
                if (to.isStart || from.isCharging) return@zipWithNext
                val spent = if (fullMah != null && from.chargeMah != null && to.chargeMah != null) {
                    (from.chargeMah - to.chargeMah) * 100 / fullMah
                } else {
                    (from.percent - to.percent).toDouble()
                }
                sums.getOrPut(from.profile to from.isScreenOn) { Sum() }.apply {
                    timeMs += to.timeMs - from.timeMs
                    percent += spent
                }
            }
            fun drain(profile: String, screenOn: Boolean): Drain {
                val sum = sums[profile to screenOn] ?: return Drain(0, null)
                val perHour = (sum.percent * 3_600_000 / sum.timeMs).coerceAtLeast(0.0)
                return Drain(sum.timeMs, perHour.takeIf { sum.timeMs >= MIN_TIME_MS })
            }
            return sums.keys.map { it.first }.distinct()
                .map { ProfileDrain(it, drain(it, true), drain(it, false)) }
                .sortedByDescending { it.screenOn.timeMs + it.screenOff.timeMs }
        }
    }
}
