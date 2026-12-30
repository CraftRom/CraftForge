package com.craftforge.app.util

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Стан від цієї миті й до наступного запису.
 *
 * @param isStart служба щойно запустилася: що було до цього, невідомо.
 * @param chargeMah заряд за лічильником батареї; точніший за відсотки, але є не всюди.
 * @param sleepMs скільки процесор спав від завантаження телефона.
 */
data class BatterySample(
    val timeMs: Long,
    val percent: Int,
    val isCharging: Boolean,
    val isScreenOn: Boolean,
    val profile: String,
    val chargeMah: Int? = null,
    val isStart: Boolean = false,
    val sleepMs: Long? = null
)

/**
 * @param perHour відсотків за годину; null — даних замало, щоб число щось означало.
 * @param error на скільки [perHour] може відрізнятися від справжнього лише через округлення заряду.
 */
data class Drain(val timeMs: Long, val perHour: Double?, val error: Double = 0.0)

data class ProfileDrain(val profile: String, val screenOn: Drain, val screenOff: Drain)

/**
 * Скільки проміжку справді записано.
 *
 * @param missingMs час без записів, зокрема й до першого з них.
 * @param breaks перерви після першого запису; коротші за хвилину не рахуємо.
 */
data class Coverage(val recordedMs: Long, val chargingMs: Long, val missingMs: Long, val breaks: Int, val longestBreakMs: Long)

/** @param perHour на скільки більше, ніж в основного профілю, відсотків за годину; null — різниця не більша за похибку. */
data class DrainDifference(val perHour: Double?)

/** Різниця з основним профілем за однакового стану екрана; null — для порівняння замало даних. */
data class ProfileDifference(val profile: String, val screenOn: DrainDifference?, val screenOff: DrainDifference?)

data class Comparison(val base: String, val others: List<ProfileDifference>)

/**
 * Найдовший відрізок між 21:00 і 10:00 без заряджання й з вимкненим екраном.
 *
 * @param error на скільки [perHour] може відрізнятися від справжнього лише через округлення заряду.
 * @param sleepMs скільки з цього часу процесор спав; null — невідомо.
 * @param screenOnMs короткі вмикання екрана, наприклад від сповіщень.
 * @param profile null — за ніч профіль змінювався.
 */
data class Night(
    val from: Long, val to: Long, val startPercent: Int, val endPercent: Int, val perHour: Double, val error: Double, val sleepMs: Long?, val screenOnMs: Long, val profile: String?
) {
    val timeMs: Long get() = to - from
    val spent: Double get() = perHour * timeMs / 3_600_000
    val sleepShare: Double? get() = sleepMs?.let { it.toDouble() / timeMs }
}

/**
 * Стан, що триває досі.
 *
 * @param timeMs скільки він уже триває.
 * @param pendingMs час після останнього запису. Скільки витрачено за нього, ще не відомо, тож у [Drain] його немає.
 */
data class CurrentState(val isCharging: Boolean, val isScreenOn: Boolean, val timeMs: Long, val pendingMs: Long)

/**
 * Один розрахунок для екрана й віджетів.
 *
 * @param samples точки графіка: на межі проміжку та в поточну мить їх додано, якщо стан тоді відомий.
 * @param drain витрата лише за завершені проміжки між записами.
 */
data class BatteryPeriod(
    val samples: List<BatterySample>, val drain: List<ProfileDrain>, val from: Long, val to: Long, val current: CurrentState? = null,
    val coverage: Coverage = Coverage(0, 0, 0, 0, 0), val nights: List<Night> = emptyList()
)

/** Журнал батареї у файлі: один рядок на зміну. Викликати поза головним потоком. */
class BatteryHistory internal constructor(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {

    private var prunedAt: Long? = null

    /**
     * Уже прочитані записи: віджети й екран часто питають про той самий файл. Новий запис дописуємо й сюди, інакше
     * кожен відсоток заряду змушував би перечитувати весь місяць.
     *
     * @param until коли прочитати знову, щоб у пам'яті не накопичувалося зайвого.
     */
    private class Loaded(val since: Long, val until: Long, val samples: List<BatterySample>)

    private var loaded: Loaded? = null

    /**
     * Видаляє записи, старші за [KEEP_MS]. Окремого таймера немає: файл чистимо, коли до нього звертаються,
     * і не частіше ніж раз на [PRUNE_MS], щоб не переписувати його з кожним записом.
     */
    private fun prune() {
        val now = clock()
        if (prunedAt?.let { now - it in 0 until PRUNE_MS } == true) return
        if (file.length() > 0) {
            val oldest = now - KEEP_MS
            val text = file.readText()
            val lines = text.substringBeforeLast('\n', "").lines().filter { it.isNotEmpty() }
            val left = lines.filter { line -> parse(line)?.let { it.timeMs >= oldest } == true }
            // Обірваний рядок позначає перерву в записі, тож лишаємо його для наступного вимірювання.
            val tail = if (left.isEmpty()) "" else text.substringAfterLast('\n')
            if (left.size < lines.size) {
                loaded = null
                file.replaceText(left.joinToString("") { "$it\n" } + tail)
            }
        }
        prunedAt = now
    }

    @Synchronized
    fun add(sample: BatterySample) {
        // Невдалий запис має лишити читання з файла.
        val known = loaded.also { loaded = null }
        val isPruned = prunedAt
        runCatching { prune() }
        var isSame = isPruned == prunedAt
        if (file.length() > MAX_BYTES) {
            isSame = false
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
            val line = format(if (interrupted) sample.copy(isStart = true) else sample)
            output.write(line.toByteArray())
            val written = parse(line.trimEnd('\n'))
            // Після переведення годинника назад порядок записів уже інший.
            if (isSame && known != null && written != null && known.samples.lastOrNull()?.let { it.timeMs <= written.timeMs } != false) {
                loaded = Loaded(known.since, known.until, known.samples + written)
            }
        }
    }

    @Synchronized
    fun list(sinceMs: Long): List<BatterySample> {
        if (!file.exists()) return emptyList()
        // Без вільного місця файл не переписати, але прочитати його можна.
        runCatching { prune() }
        // Годинник могли перевести назад, тому далі порядок має бути за часом. Сусідні за часом записи, які
        // зроблено не один за одним, проміжку між собою не описують.
        val sorted = file.useLines { lines -> lines.mapNotNull(::parse).toList() }.withIndex().sortedBy { it.value.timeMs }
        return sorted.mapIndexed { at, (index, sample) ->
            if (at > 0 && sorted[at - 1].index != index - 1) sample.copy(isStart = true) else sample
        }.filter { it.timeMs >= sinceMs }
    }

    /** @param isRecording останній записаний стан триває досі. */
    @Synchronized
    fun period(periodMs: Long, isRecording: Boolean): BatteryPeriod {
        val now = clock()
        val since = now - periodMs
        runCatching { prune() }
        val samples = loaded?.takeIf { it.since <= since && now < it.until }?.samples ?: list(0).let { all ->
            // Запис перед межею теж потрібен: він описує початок проміжку.
            all.drop((all.indexOfLast { it.timeMs < since }).coerceAtLeast(0)).also { loaded = Loaded(since, now + DAY_MS, it) }
        }
        return period(samples, since, now, isRecording)
    }

    val isStarted: Boolean get() = file.length() > 0

    @Synchronized
    fun clear() {
        loaded = null
        file.delete()
    }

    /** Назва профілю остання: у ній може бути й роздільник. Час сну дописано до заряду, щоб старі записи лишалися читабельними. */
    private fun format(it: BatterySample) = listOf(
        it.timeMs, it.percent, if (it.isCharging) 1 else 0, if (it.isScreenOn) 1 else 0, if (it.isStart) 1 else 0, listOfNotNull(it.chargeMah ?: "", it.sleepMs).joinToString(";"), it.profile.replace('\n', ' ').replace('\r', ' ')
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
            chargeMah = parts[5].substringBefore(';').toIntOrNull()?.takeIf { it in 1..50_000 },
            profile = parts[6],
            sleepMs = parts[5].substringAfter(';', "").toLongOrNull()?.takeIf { it >= 0 }
        )
    }

    companion object {
        const val DAY_MS = 86_400_000L
        const val WEEK_MS = 7 * DAY_MS

        /** Висновки про ночі потребують більше, ніж тиждень. */
        const val KEEP_MS = 30 * DAY_MS
        internal const val MAX_BYTES = 1_000_000L
        private const val MIN_TIME_MS = 30 * 60_000L

        /** Для порівняння треба більше, ніж для самого числа: коротка гра чи дзвінок змінюють витрату сильніше за профіль. */
        internal const val MIN_COMPARE_MS = 2 * 3_600_000L
        private const val MIN_BREAK_MS = 60_000L

        internal const val MIN_NIGHT_MS = 4 * 3_600_000L
        private const val MIN_NIGHT_OVERLAP_MS = 2 * 3_600_000L
        private const val DEEP_NIGHT_END_HOUR = 6

        /** Телефон, що просто лежить удень, про ніч нічого не каже, тож беремо лише ці години. */
        private const val NIGHT_START_HOUR = 21
        private const val NIGHT_END_HOUR = 10

        /** Хто заглядає в телефон частіше, той ще не спить або вже прокинувся. */
        private const val MIN_QUIET_MS = 3_600_000L
        private const val MAX_GLANCE_MS = 5 * 60_000L
        internal const val PRUNE_MS = 3_600_000L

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

        internal fun period(all: List<BatterySample>, since: Long, now: Long, isRecording: Boolean, zone: ZoneId = ZoneId.systemDefault()): BatteryPeriod {
            val known = all.filter { it.timeMs <= now }
            val inside = known.filter { it.timeMs >= since }
            val last = known.lastOrNull()?.takeIf { isRecording }
            val end = last?.copy(timeMs = now, isStart = false)
            // Запис перед межею описує й початок проміжку: без нього зник би, наприклад, увесь нічний простій.
            val before = known.lastOrNull { it.timeMs < since }
            val after = inside.firstOrNull() ?: end
            val edge = if (before == null || after == null || after.isStart || after.timeMs == since) null else {
                val share = (since - before.timeMs).toDouble() / (after.timeMs - before.timeMs)
                before.copy(timeMs = since, percent = (before.percent + (after.percent - before.percent) * share).roundToInt(), chargeMah = null, isStart = true)
            }
            val samples = listOfNotNull(edge) + inside + listOfNotNull(end)
            val current = last?.let {
                var index = known.lastIndex
                while (index > 0 && !known[index].isStart && known[index - 1].isCharging == it.isCharging && known[index - 1].isScreenOn == it.isScreenOn) index--
                CurrentState(it.isCharging, it.isScreenOn, now - known[index].timeMs, now - it.timeMs)
            }
            val from = maxOf(since, samples.firstOrNull()?.timeMs ?: since).coerceAtMost(now - 1)
            return BatteryPeriod(samples, drain(known, since), from, now, current, coverage(known, since, now, isRecording), nights(known, since, zone))
        }

        /** Ночі, що вмістилися в проміжок цілком; найновіші спершу. */
        private fun nights(known: List<BatterySample>, since: Long, zone: ZoneId): List<Night> {
            val runs = mutableListOf<List<BatterySample>>()
            var start = -1
            var lit = -1
            fun close(end: Int) {
                // Екран, увімкнений наприкінці, — це вже ранок.
                val last = if (lit >= 0) lit else end
                if (start in 0 until last) runs += known.subList(start, last + 1)
                start = -1
                lit = -1
            }
            for (i in 0 until known.lastIndex) {
                val (from, to) = known[i] to known[i + 1]
                when {
                    to.isStart || from.isCharging -> close(i)
                    !from.isScreenOn -> {
                        lit = -1
                        if (start < 0) start = i
                    }
                    start >= 0 -> {
                        if (lit < 0) lit = i
                        if (to.timeMs - known[lit].timeMs > MAX_GLANCE_MS) close(i)
                    }
                }
            }
            close(known.lastIndex)

            val fullMah = fullMah(known)
            return runs.flatMap { run -> nightsOf(run, zone) }
                .filter { (_, run) -> run.first().timeMs >= since }
                .groupBy({ it.first }, { it.second }).toSortedMap(reverseOrder()).values
                .map { sameNight -> night(sameNight.maxBy { it.last().timeMs - it.first().timeMs }, fullMah) }
        }

        /** Частини відрізка, які припадають на ніч кожного дня: телефон може лежати й кілька діб. */
        private fun nightsOf(run: List<BatterySample>, zone: ZoneId): List<Pair<LocalDate, List<BatterySample>>> {
            fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            fun LocalDate.at(hour: Int) = atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
            return generateSequence(day(run.first().timeMs)) { it.plusDays(1) }.takeWhile { it <= day(run.last().timeMs) }.mapNotNull { day ->
                val part = quiet(cut(run, day.minusDays(1).at(NIGHT_START_HOUR), day.at(NIGHT_END_HOUR)))
                if (part.size < 2) return@mapNotNull null
                val (from, to) = part.first().timeMs to part.last().timeMs
                val deep = minOf(to, day.at(DEEP_NIGHT_END_HOUR)) - maxOf(from, day.at(0))
                if (to - from >= MIN_NIGHT_MS && deep >= MIN_NIGHT_OVERLAP_MS) day to part else null
            }.toList()
        }

        /** Відрізок лише між [from] і [to]; значення на межах рахуємо за сусідніми записами. */
        private fun cut(run: List<BatterySample>, from: Long, to: Long): List<BatterySample> {
            fun at(time: Long): BatterySample? {
                val index = run.indexOfLast { it.timeMs <= time }
                val left = run.getOrNull(index) ?: return null
                val right = run.getOrNull(index + 1) ?: return null
                if (left.timeMs == time) return left
                val share = (time - left.timeMs).toDouble() / (right.timeMs - left.timeMs)
                fun between(a: Long, b: Long) = a + ((b - a) * share).roundToLong()
                return left.copy(
                    timeMs = time, percent = between(left.percent.toLong(), right.percent.toLong()).toInt(),
                    chargeMah = if (left.chargeMah != null && right.chargeMah != null) between(left.chargeMah.toLong(), right.chargeMah.toLong()).toInt() else null,
                    sleepMs = if (left.sleepMs != null && right.sleepMs != null) between(left.sleepMs, right.sleepMs) else null
                )
            }
            val inside = run.filter { it.timeMs in from..to }
            return listOfNotNull(at(from)?.takeIf { it.timeMs != inside.firstOrNull()?.timeMs }) + inside +
                listOfNotNull(at(to)?.takeIf { it.timeMs != inside.lastOrNull()?.timeMs })
        }

        /** Без вечора й ранку, коли екран вмикали раз у раз. Погляд посеред ночі лишається. */
        private fun quiet(part: List<BatterySample>): List<BatterySample> {
            var run = part
            while (run.size > 1) {
                val lit = run.dropLast(1).indexOfFirst { it.isScreenOn }
                if (lit < 0 || run[lit].timeMs - run.first().timeMs >= MIN_QUIET_MS) break
                run = run.drop(lit).dropWhile { it.isScreenOn }
            }
            while (run.size > 1) {
                val lit = run.dropLast(1).indexOfLast { it.isScreenOn }
                if (lit < 0 || run.last().timeMs - run[lit + 1].timeMs >= MIN_QUIET_MS) break
                // Кінець — мить, коли екран увімкнули, тобто перший запис цього погляду.
                run = run.take(run.take(lit).indexOfLast { !it.isScreenOn } + 2)
            }
            return run
        }

        private fun night(run: List<BatterySample>, fullMah: Double?): Night {
            val (first, last) = run.first() to run.last()
            val timeMs = last.timeMs - first.timeMs
            val hours = timeMs / 3_600_000.0
            val (spent, step) = spent(first, last, fullMah)
            val states = run.dropLast(1)
            return Night(
                first.timeMs, last.timeMs, first.percent, last.percent, (spent / hours).coerceAtLeast(0.0), step / hours,
                sleepMs = if (first.sleepMs != null && last.sleepMs != null) (last.sleepMs - first.sleepMs).takeIf { it in 0..timeMs } else null,
                screenOnMs = run.zipWithNext().filter { it.first.isScreenOn }.sumOf { (from, to) -> to.timeMs - from.timeMs },
                profile = first.profile.takeIf { name -> states.all { it.profile == name } }
            )
        }

        internal fun fullMah(samples: List<BatterySample>): Double? =
            samples.filter { it.percent >= 20 }.mapNotNull { sample -> sample.chargeMah?.takeIf { it > 0 }?.let { it * 100.0 / sample.percent } }
                .sorted().let { it.getOrNull(it.size / 2) }

        /** Витрачені відсотки та крок виміру: 1 мА·год за лічильником або цілий відсоток. */
        internal fun spent(from: BatterySample, to: BatterySample, fullMah: Double?): Pair<Double, Double> =
            if (fullMah != null && from.chargeMah != null && to.chargeMah != null) (from.chargeMah - to.chargeMah) * 100 / fullMah to 100 / fullMah
            else (from.percent - to.percent).toDouble() to 1.0

        private fun coverage(known: List<BatterySample>, since: Long, now: Long, isRecording: Boolean): Coverage {
            var recorded = 0L
            var charging = 0L
            val breaks = mutableListOf<Long>()
            fun count(from: BatterySample, end: Long, isKnown: Boolean) {
                val timeMs = end - maxOf(from.timeMs, since)
                when {
                    timeMs <= 0 -> Unit
                    !isKnown -> if (timeMs >= MIN_BREAK_MS) breaks += timeMs
                    else -> {
                        recorded += timeMs
                        if (from.isCharging) charging += timeMs
                    }
                }
            }
            known.zipWithNext { from, to -> count(from, to.timeMs, !to.isStart) }
            known.lastOrNull()?.let { count(it, now, isRecording) }
            return Coverage(recorded, charging, now - since - recorded, breaks.size, breaks.maxOrNull() ?: 0)
        }

        /**
         * Порівнює витрату лише за однакового стану екрана й лише там, де обидва профілі працювали досить довго.
         * Основний профіль — заводський, а якщо з ним порівняти нічого — той, що працював найдовше.
         *
         * @return null, якщо порівняти нічого.
         */
        fun compare(drain: List<ProfileDrain>): Comparison? {
            fun difference(base: Drain, other: Drain): DrainDifference? {
                if (base.perHour == null || other.perHour == null || minOf(base.timeMs, other.timeMs) < MIN_COMPARE_MS) return null
                val more = other.perHour - base.perHour
                return DrainDifference(more.takeIf { abs(it) > hypot(base.error, other.error) })
            }
            return drain.sortedByDescending { it.profile == TweakProfiles.STOCK }.firstNotNullOfOrNull { base ->
                drain.filter { it !== base }
                    .map { ProfileDifference(it.profile, difference(base.screenOn, it.screenOn), difference(base.screenOff, it.screenOff)) }
                    .filter { it.screenOn != null || it.screenOff != null }
                    .takeIf { it.isNotEmpty() }?.let { Comparison(base.profile, it) }
            }
        }

        /**
         * Витрата без заряджання окремо для кожного профілю, з увімкненим і вимкненим екраном.
         *
         * @param since проміжок, який почався раніше, враховуємо лише в тій частці, що після цього часу.
         */
        fun drain(samples: List<BatterySample>, since: Long = Long.MIN_VALUE): List<ProfileDrain> {
            val fullMah = fullMah(samples)

            /** @param rounding сума квадратів похибок. Вона є лише на краях безперервного відрізка: усередині округлення взаємно зникає. */
            class Sum(var timeMs: Long = 0, var percent: Double = 0.0, var rounding: Double = 0.0)
            val sums = linkedMapOf<Pair<String, Boolean>, Sum>()
            var run: Any? = null
            samples.zipWithNext { from, to ->
                if (to.isStart || from.isCharging) run = null
                if (to.isStart || from.isCharging || to.timeMs <= since) return@zipWithNext
                val timeMs = to.timeMs - maxOf(from.timeMs, since)
                val share = if (from.timeMs < since) timeMs.toDouble() / (to.timeMs - from.timeMs) else 1.0
                val (spent, step) = spent(from, to, fullMah)
                val key = Triple(from.profile, from.isScreenOn, step)
                sums.getOrPut(from.profile to from.isScreenOn) { Sum() }.apply {
                    this.timeMs += timeMs
                    percent += spent * share
                    if (key != run) rounding += step * step
                }
                run = key
            }
            fun drain(profile: String, screenOn: Boolean): Drain {
                val sum = sums[profile to screenOn] ?: return Drain(0, null)
                val perHour = (sum.percent * 3_600_000 / sum.timeMs).coerceAtLeast(0.0)
                return Drain(sum.timeMs, perHour.takeIf { sum.timeMs >= MIN_TIME_MS }, sqrt(sum.rounding) * 3_600_000 / sum.timeMs)
            }
            return sums.keys.map { it.first }.distinct()
                .map { ProfileDrain(it, drain(it, true), drain(it, false)) }
                .sortedByDescending { it.screenOn.timeMs + it.screenOff.timeMs }
        }
    }
}
