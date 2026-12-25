package com.craftforge.app.util

/** Номери OPP задає драйвер. Пропущений або переставлений рядок не змінює номерів сусідів. */
internal object MediaTekOpp {
    private val row = Regex("""\[\s*(\d+)\s*]\s*freq\s*[:=]\s*(\d+)\b""", RegexOption.IGNORE_CASE)

    fun parse(raw: String): Map<Int, Long> {
        val table = linkedMapOf<Int, Long>()
        for (match in row.findAll(raw)) {
            val index = match.groupValues[1].toIntOrNull() ?: continue
            val frequency = match.groupValues[2].toLongOrNull()?.takeIf { it > 0 } ?: continue
            if (table.put(index, frequency) != null) return emptyMap()
        }
        return table
    }
}
