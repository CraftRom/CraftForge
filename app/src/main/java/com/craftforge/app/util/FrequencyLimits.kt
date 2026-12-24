package com.craftforge.app.util

/** Один запис межі частоти: у `*_max_freq` або у `*_min_freq`. */
data class FreqWrite(val isMax: Boolean, val value: Long)

/** Чиста логіка меж частот, спільна для cpufreq (кГц) та devfreq (Гц). */
object FrequencyLimits {

    /**
     * Порядок записів, за якого ядро на жодному кроці не бачить min > max (такий запис воно
     * відхиляє). Якщо запитана лише одна межа й вона перетинає іншу, інша підтягується.
     * Якщо запитані обидві й вони суперечать одна одній, перемагає max: це безпечніше для нагріву.
     *
     * @param ownMin межа, яку вибрав користувач, або край таблиці. Прочитану межу міг на мить підняти
     * дотик чи знизити нагрів: якби ми записали її, тимчасове значення лишилося б назавжди.
     */
    fun plan(
        currentMin: Long, currentMax: Long, newMin: Long?, newMax: Long?,
        ownMin: Long = currentMin, ownMax: Long = currentMax
    ): List<FreqWrite> {
        if (newMin == null && newMax == null) return emptyList()
        val targetMax = newMax ?: if (newMin != null && newMin > currentMax) maxOf(ownMax, newMin) else currentMax
        val targetMin = minOf(newMin ?: if (currentMin > targetMax) ownMin else currentMin, targetMax)

        val writeMax = FreqWrite(isMax = true, value = targetMax)
            // currentMax == 0 означає «не вдалося прочитати»: не обмежуємо max наосліп.
            .takeIf { newMax != null || (currentMax > 0L && targetMax != currentMax) }
        val writeMin = FreqWrite(isMax = false, value = targetMin)
            .takeIf { newMin != null || targetMin != currentMin }

        return if (targetMax >= currentMin) listOfNotNull(writeMax, writeMin) else listOfNotNull(writeMin, writeMax)
    }

    /** Чи пояснюється прочитане [actual] тим, що систему зараз обмежено сильніше, ніж просить [write]. */
    fun isHeldBySystem(write: FreqWrite, actual: Long, otherLimit: Long): Boolean = when {
        actual <= 0L -> false
        write.isMax -> actual < write.value
        else -> actual > write.value || (otherLimit > 0L && actual >= otherLimit)
    }

    fun label(value: Long, unitsPerMhz: Long): String = "${value / unitsPerMhz} MHz"

    /**
     * Повертає точне значення з таблиці ядра. Підпис у МГц округлений вниз, тож зворотне
     * множення (1804 МГц -> 1804000 замість 1804800) обмежило б кластер на сходинку нижче.
     */
    fun fromLabel(label: String, available: List<Long>, unitsPerMhz: Long): Long? =
        available.firstOrNull { label(it, unitsPerMhz) == label }

    /** devfreq зазвичай у Гц, але деякі драйвери Mali віддають кГц. */
    fun devfreqUnitsPerMhz(available: List<Long>): Long =
        if ((available.maxOrNull() ?: 0L) in 1L until 50_000_000L) 1_000L else 1_000_000L
}
