package com.craftforge.app.util

/**
 * Чиста (без Android та root) логіка роботи зі значеннями sysfs/procfs.
 *
 * Ядро рідко повертає рівно те, що в нього записали: scheduler показує весь список з
 * вибраним у дужках, bool-параметри модулів — `Y`/`N`, а MGLRU — hex-маску.
 */
object NodeValues {

    /** `tcp_fastopen` — набір бітів: перші два вмикають клієнта й сервер, решту система може додати сама. */
    fun isFastOpen(raw: String?): Boolean = raw?.trim()?.toIntOrNull()?.and(3) == 3

    private val WHITESPACE = Regex("\\s+")
    private val BRACKETED = Regex("\\[([^\\]]+)]")
    private val CORE_PAIRS = Regex("\\d+:\\d+(?: \\d+:\\d+)*")
    private val TRUE_VALUES = setOf("1", "y", "yes", "on", "true", "enabled")
    private val FALSE_VALUES = setOf("0", "n", "no", "off", "false", "disabled")

    private val KERNEL_RELEASE = Regex("""^(\d+)\.(\d+)""")

    /** Для евристик, яких не можна перевірити через sysfs. Невідома версія не дає відповіді. */
    fun kernelBefore(release: String?, major: Int, minor: Int): Boolean? {
        val (a, b) = KERNEL_RELEASE.find(release.orEmpty())?.destructured ?: return null
        val first = a.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val second = b.toIntOrNull() ?: return null
        return first < major || (first == major && second < minor)
    }

    private val DIGITS_LINE = Regex("(?m)^\\s*(\\d+)\\s*$")

    /**
     * На Dimensity 9400 після межі GPU драйвер ged дописує рядок журналу: хто й коли її змінив. Лишаємо саму
     * межу: інакше перевірка запису не збіглася б, а у вузол повернули б разом із нею й журнал.
     */
    fun withoutJournal(path: String, raw: String): String =
        if (path.endsWith("/custom_upbound_gpu_freq")) DIGITS_LINE.find(raw)?.groupValues?.get(1) ?: raw else raw

    fun normalize(value: String): String = value.trim().replace(WHITESPACE, " ")

    /** `"mq-deadline [none] bfq"` -> `"none"`; рядок без дужок повертається як є. */
    fun selected(raw: String): String =
        BRACKETED.find(raw)?.groupValues?.get(1)?.trim() ?: normalize(raw)

    /** `"mq-deadline [none] bfq"` -> `[mq-deadline, none, bfq]`. */
    fun options(raw: String): List<String> =
        raw.replace("[", " ").replace("]", " ").split(WHITESPACE).filter { it.isNotBlank() }

    /** `null`, якщо значення не схоже на булеве. */
    fun toBooleanOrNull(raw: String?): Boolean? {
        val clean = raw?.trim()?.lowercase() ?: return null
        parseHex(clean)?.let { return it and 1L != 0L }
        return when (clean) {
            in TRUE_VALUES -> true
            in FALSE_VALUES -> false
            else -> null
        }
    }

    private val BYTE_UNIT = Regex("""(\d+)\s*([kmgt]?)(?:i?b)?""", RegexOption.IGNORE_CASE)

    /** sysfs використовує двійкові множники K, M, G. Не допускаємо переповнення Long. */
    fun bytes(raw: String): Long? {
        val match = BYTE_UNIT.matchEntire(raw.trim()) ?: return null
        val value = match.groupValues[1].toLongOrNull() ?: return null
        val power = listOf("", "k", "m", "g", "t").indexOf(match.groupValues[2].lowercase())
        val factor = 1L shl (power * 10)
        return value.takeIf { it <= Long.MAX_VALUE / factor }?.times(factor)
    }

    /** Чи означає прочитане з вузла [readBack], що запис [written] справді застосовано. */
    fun matches(written: String, readBack: String?): Boolean {
        if (readBack == null) return false
        val target = normalize(written)
        val actual = normalize(readBack)
        if (target == actual) return true
        // `cpu_boost` показує всі ядра, а записують лише потрібні; одне число стосується всіх.
        if (CORE_PAIRS.matches(actual)) {
            val pairs = actual.split(' ')
            return if (CORE_PAIRS.matches(target)) pairs.containsAll(target.split(' ')) else pairs.all { it.substringAfter(':') == target }
        }
        if (BRACKETED.containsMatchIn(actual)) return selected(actual) == target
        if (target.any(Char::isLetter) || actual.any(Char::isLetter)) {
            bytes(target)?.let { expected -> if (bytes(actual) == expected) return true }
        }
        if (target.startsWith("0x") && actual.startsWith("0x")) return parseHex(target)?.let { it == parseHex(actual) } == true
        if ('.' in actual || actual == "max") sameShare(target, actual)?.let { return it }
        val targetBool = toBooleanOrNull(target) ?: return false
        return targetBool == toBooleanOrNull(actual)
    }

    /** uclamp показує частку з двома знаками, а повну — словом: `20` -> `20.00`, `100` -> `max`. */
    private fun sameShare(target: String, actual: String): Boolean? {
        fun share(text: String) = if (text == "max") 100.0 else text.toDoubleOrNull()
        return (share(target) ?: return null) == share(actual)
    }

    /** `[0, 1, 2, 3, 7]` -> `0-3,7`. */
    fun formatCpuList(cpus: Collection<Int>): String {
        val sorted = cpus.distinct().sorted()
        val starts = sorted.filter { it - 1 !in sorted }
        val ends = sorted.filter { it + 1 !in sorted }
        return starts.zip(ends).joinToString(",") { (first, last) -> if (first == last) "$first" else "$first-$last" }
    }

    /**
     * Знаходить підпис для сирого значення. Порівнюється ціле значення, а не префікс:
     * інакше swappiness `6` показувався б як `60 (Balanced)`.
     */
    fun findOption(raw: String, options: List<String>): String? {
        val clean = normalize(raw)
        if (clean.isEmpty()) return null
        return options.firstOrNull { it == clean || it.substringBefore(" (").trim() == clean }
    }

    /**
     * На SoC із трьома кластерами пороги планувальника мають по значенню на кожен перехід (`95 85`).
     * Одне вибране значення повторюємо стільки разів, скільки їх у вузлі.
     */
    fun broadcast(value: String, current: String?): String {
        val columns = normalize(current.orEmpty()).split(' ')
        return if (columns.size > 1 && columns.all { it.toLongOrNull() != null } && ' ' !in value.trim()) {
            columns.joinToString(" ") { value.trim() }
        } else {
            value
        }
    }

    /** Обернене до [broadcast]: `90 90` -> `90`, а різні значення лишаються як є. */
    fun collapse(raw: String): String = normalize(raw).split(' ').distinct().singleOrNull() ?: normalize(raw)

    fun leadingColumns(raw: String, count: Int): String = normalize(raw).split(' ').take(count).joinToString(" ")

    /** Чи дорівнюють перші [count] стовпчиків [actual] записаному; одне значення стосується їх усіх. */
    fun leadingColumnsMatch(written: String, actual: String, count: Int): Boolean =
        leadingColumns(broadcast(written, actual), count) == leadingColumns(actual, count)

    fun parseCpuList(raw: String): List<Int> {
        val ids = sortedSetOf<Int>()
        for (part in raw.trim().split(Regex("[,\\s]+"))) {
            val start = part.substringBefore('-').toIntOrNull() ?: return emptyList()
            val end = part.substringAfter('-').toIntOrNull() ?: return emptyList()
            // Як у CpuInventory: не розгортаємо пошкоджений діапазон у величезний список.
            if (start !in 0..255 || end !in start..255) return emptyList()
            ids.addAll(start..end)
        }
        return ids.toList()
    }

    private fun parseHex(value: String): Long? =
        if (value.startsWith("0x")) value.removePrefix("0x").toLongOrNull(16) else null
}
