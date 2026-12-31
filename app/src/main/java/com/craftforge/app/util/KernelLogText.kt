package com.craftforge.app.util

/**
 * Скорочує журнал ядра. Одна несправна служба може писати те саме сотні разів на секунду, і тоді в останні
 * кілобайти журналу не вміщується більше нічого: ні причини збою, ні самих застосунків.
 */
internal object KernelLogText {
    /** Рідші повтори лишаємо всі: вони можуть бути частиною дампу. */
    private const val REPEATS = 20
    private const val KEEP = 3
    private const val MAX_TEMPLATES = 8
    private const val MAX_CRASH_LINES = 5
    private const val SHOWN_CHARS = 240

    private val TIME = Regex("^(?:<\\d+>)?\\[ *(\\d+\\.\\d+)\\S* ?")
    private val GLUED = Regex("(?<=[^\\n])(?=\\[ *\\d+\\.\\d{6}\\] )")
    private val CONTROL = Regex("[\\p{Cntrl}&&[^\\n\\t]]")
    private val DIGITS = Regex("\\d+")
    private val CRASH = Regex("Kernel panic|Internal error|Unable to handle kernel|\\bOops\\b|kernel BUG|watchdog.*\\b(bark|bite)|Asynchronous SError", RegexOption.IGNORE_CASE)

    /** Звичайне вимкнення init і ядро завжди описують кількома повідомленнями, тож хоч одне вціліє. */
    private val RESTART = Regex("reboot: |sys\\.powerctl|Restarting system|Power down|\\bshutdown", RegexOption.IGNORE_CASE)

    fun isCrash(line: String) = CRASH.containsMatchIn(line)

    fun isRestart(line: String) = RESTART.containsMatchIn(line)

    /**
     * @param isDamaged журнал пережив перезапуск в оперативній пам'яті: у ньому бувають зіпсовані літери,
     * тож однакові повідомлення вже не збігаються точно.
     * @param isWhole журнал доходить до самого перезапуску, тож видно, чи був той звичайним.
     */
    fun compact(text: String, isDamaged: Boolean, isWhole: Boolean = false): String {
        val source = if (isDamaged) text.replace(CONTROL, "\uFFFD").replace(GLUED, "\n") else text
        val lines = source.trim('\n').lines()
        if (lines.all { it.isBlank() }) return ""

        val keys = keys(lines, isDamaged)
        val groups = lines.indices.groupBy { keys[it] }.filter { it.value.size > REPEATS && it.key.isNotBlank() }
        val body = StringBuilder()
        val skipped = groups.values.flatMapTo(HashSet()) { it.subList(KEEP, it.size - KEEP) }
        val notes = groups.values.associate { it[KEEP] to "    ... ${it.size - 2 * KEEP} more like the previous message, the last $KEEP are below" }
        lines.forEachIndexed { index, line ->
            notes[index]?.let { body.appendLine(it) }
            if (index !in skipped) body.appendLine(line)
        }
        return header(lines, groups, isDamaged, isWhole) + body.toString().trimEnd()
    }

    private fun header(lines: List<String>, groups: Map<String, List<Int>>, isDamaged: Boolean, isWhole: Boolean) = buildString {
        // У зіпсованому журналі цифри часу теж ненадійні.
        val times = if (isDamaged) emptyList() else lines.mapNotNull(::time)
        if (times.isNotEmpty()) appendLine("Covers ${times.first()} - ${times.last()} s after the start. Older messages are already overwritten or cut off.")
        if (isDamaged) {
            val signs = lines.filter(::isCrash)
            if (signs.isEmpty()) {
                appendLine("No signs of a kernel crash in the kept part.")
                if (isWhole && lines.none(::isRestart)) {
                    appendLine("No messages about a normal restart either: the log breaks off suddenly, as after a freeze or a forced restart.")
                }
            } else {
                appendLine("Signs of a kernel crash:")
                signs.take(MAX_CRASH_LINES).forEach { appendLine("  ${it.take(SHOWN_CHARS)}") }
            }
        }
        if (groups.isNotEmpty()) appendLine("Repeated messages, shortened below:")
        groups.entries.sortedByDescending { it.value.size }.forEach { (key, group) ->
            val span = if (isDamaged) 0.0 else (time(lines[group.last()]) ?: 0.0) - (time(lines[group.first()]) ?: 0.0)
            val rate = if (span >= 1) ", ${(group.size / span).toInt()} per second" else ""
            // Перший рядок буває обрізаним чи зіпсованим, тож показуємо цілий.
            val sample = lines[group.firstOrNull { template(lines[it], isDamaged) == key } ?: group.first()]
            appendLine("  ${group.size} times$rate: ${sample.replace(TIME, "").take(SHOWN_CHARS)}")
        }
        if (isNotEmpty()) appendLine()
    }

    private fun time(line: String): Double? = TIME.find(line)?.groupValues?.get(1)?.toDoubleOrNull()

    /** Повідомлення без часу й чисел: номери процесів і лічильники в повторах різні. */
    private fun keys(lines: List<String>, isDamaged: Boolean): List<String> {
        val exact = lines.map { template(it, isDamaged) }
        if (!isDamaged) return exact
        val templates = exact.groupingBy { it }.eachCount().filter { it.value > REPEATS && it.key.isNotBlank() }
            .entries.sortedByDescending { it.value }.take(MAX_TEMPLATES).map { it.key }
        return exact.map { key ->
            if (key in templates) key else templates.firstOrNull { isClose(key, it, limit = it.length / 12) } ?: key
        }
    }

    private fun template(line: String, isDamaged: Boolean) = line.substringAfterTime(isDamaged).replace(DIGITS, "#")

    private fun String.substringAfterTime(isDamaged: Boolean): String {
        val clean = replace(TIME, "")
        if (!isDamaged || clean.length != length) return clean
        // Дужка чи крапка в самому часі теж може бути зіпсована.
        val end = indexOf("] ")
        return if (end in 0..18) substring(end + 2) else this
    }

    /** Чи досить змінити щонайбільше [limit] літер, щоб з одного рядка вийшов інший. */
    internal fun isClose(a: String, b: String, limit: Int): Boolean {
        if (kotlin.math.abs(a.length - b.length) > limit) return false
        val far = limit + 1
        var previous = IntArray(b.length + 1) { minOf(it, far) }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1) { far }
            if (i <= limit) current[0] = i
            var best = current[0]
            for (j in maxOf(1, i - limit)..minOf(b.length, i + limit)) {
                val change = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(change, previous[j] + 1, current[j - 1] + 1).coerceAtMost(far)
                best = minOf(best, current[j])
            }
            if (best > limit) return false
            previous = current
        }
        return previous[b.length] <= limit
    }
}
