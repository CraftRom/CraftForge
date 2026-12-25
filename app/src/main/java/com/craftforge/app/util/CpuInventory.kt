package com.craftforge.app.util

/** present охоплює й вимкнені ядра, тоді як availableProcessors залежить від cpuset процесу. */
internal object CpuInventory {
    private const val PRESENT = "/sys/devices/system/cpu/present"
    private val cpuRange = Regex("""(\d{1,3})(?:-(\d{1,3}))?""")

    fun present(read: (String) -> String?): List<Int> {
        val raw = read(PRESENT)?.trim() ?: return emptyList()
        val ids = sortedSetOf<Int>()
        for (part in raw.split(',')) {
            val match = cpuRange.matchEntire(part.trim()) ?: return emptyList()
            val start = match.groupValues[1].toInt()
            val end = match.groupValues[2].toIntOrNull() ?: start
            if (end !in start..255) return emptyList()
            ids.addAll(start..end)
        }
        return ids.toList()
    }

    /** Один запит root лише для недоступних значень. Нуль зберігає місце вимкненого ядра. */
    fun frequencies(
        paths: Map<Int, String>,
        read: (String) -> String?,
        readHidden: ((List<String>) -> Map<String, String>)?
    ): List<Int> {
        fun mhz(raw: String?) = raw?.trim()?.toIntOrNull()?.div(1000)?.takeIf { it > 0 }
        val result = MutableList((paths.keys.maxOrNull() ?: -1) + 1) { 0 }
        val missing = mutableListOf<String>()
        for ((id, path) in paths) {
            val value = mhz(read(path))
            if (value == null) missing.add(path) else result[id] = value
        }
        if (missing.isNotEmpty() && readHidden != null) {
            val hidden = readHidden(missing)
            for ((id, path) in paths) {
                if (result[id] == 0) result[id] = mhz(hidden[path]) ?: 0
            }
        }
        return result.takeIf { values -> values.any { it > 0 } }.orEmpty()
    }
}
