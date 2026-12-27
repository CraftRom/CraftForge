package com.craftforge.app.data

import androidx.compose.runtime.Immutable

/** Останні [CAPACITY] вимірів. [tick] зростає з кожним новим, навіть якщо значення не змінилося. */
@Immutable
data class LiveSeries(val points: List<Float> = emptyList(), val tick: Int = 0) {
    val hasMotion: Boolean get() = points.size > 1 && (points.size < CAPACITY || points.any { it != points.first() })
    val last: Float? get() = points.lastOrNull()

    /** Значення, якого не вдалося прочитати, пропускаємо. */
    fun next(value: Float?): LiveSeries =
        if (value == null) this else LiveSeries((points + value).takeLast(CAPACITY), tick + 1)

    companion object {
        const val CAPACITY = 60
    }
}

/** @param frequency історія частот у МГц. */
@Immutable
data class CoreLoad(val mhz: Int, val maxMhz: Int, val frequency: LiveSeries)

/** Те, що змінюється періодично й показується графіками та шкалами. */
@Immutable
data class LiveStats(
    val ramUsedMb: Long = 0,
    val ramTotalMb: Long = 0,
    val ram: LiveSeries = LiveSeries(),
    val storageFreeBytes: Long = 0,
    val storageTotalBytes: Long = 0,
    val batteryPercent: Int? = null,
    val batteryStatus: String = "",
    val isCharging: Boolean = false,
    val batteryTemperature: LiveSeries = LiveSeries(),
    val batteryPower: LiveSeries = LiveSeries(),
    val cpuTemperature: LiveSeries = LiveSeries(),
    val cpuSensor: String? = null,
    val cores: List<CoreLoad> = emptyList(),
    val gpuLoad: LiveSeries = LiveSeries(),
    val gpuMhz: Int? = null
) {
    val ramPercent: Int get() = share(ramUsedMb, ramTotalMb)
    val storagePercent: Int get() = share(storageTotalBytes - storageFreeBytes, storageTotalBytes)

    internal fun nextSummary(
        usedMb: Long, totalMb: Long, storage: Pair<Long, Long>,
        percent: Int?, charging: Boolean, batteryC: Float?, cpuC: Float?
    ): LiveStats = copy(
        ramUsedMb = usedMb,
        ramTotalMb = totalMb,
        ram = ram.next(if (totalMb > 0) usedMb * 100f / totalMb else null),
        storageTotalBytes = storage.first,
        storageFreeBytes = storage.second,
        batteryPercent = percent,
        isCharging = charging,
        batteryTemperature = batteryTemperature.next(batteryC),
        cpuTemperature = if (cpuC == null) LiveSeries() else cpuTemperature.next(cpuC)
    )

    /**
     * @param storage усього й вільно, у байтах.
     * @param coreMaxMhz найвища частота кожного ядра за cpuinfo_max_freq.
     */
    fun next(dynamic: DynamicDeviceInfo, storage: Pair<Long, Long>, coreMaxMhz: List<Int>): LiveStats {
        val totalMb = dynamic.ramUsedMb + dynamic.ramFreeMb
        val watts = if (dynamic.batteryVoltageMv > 0 && dynamic.batteryCurrentMa >= 0) {
            dynamic.batteryCurrentMa.toLong() * dynamic.batteryVoltageMv / 1_000_000f
        } else null
        return nextSummary(
            dynamic.ramUsedMb, totalMb, storage,
            dynamic.batteryPercent, dynamic.isCharging, dynamic.batteryTemperatureC, dynamic.cpuTemperatureC
        ).copy(
            batteryStatus = dynamic.batteryStatus,
            batteryPower = batteryPower.next(watts?.takeIf { it > 0f || batteryPower.points.isNotEmpty() }),
            cpuSensor = dynamic.cpuSensor,
            cores = dynamic.cpuFrequencies.mapIndexed { index, mhz ->
                val before = cores.getOrNull(index)
                val known = coreMaxMhz.takeIf { it.size == dynamic.cpuFrequencies.size }?.get(index) ?: 0
                val history = if (mhz > 0) (before?.frequency ?: LiveSeries()).next(mhz.toFloat()) else LiveSeries()
                CoreLoad(mhz, known, history)
            },
            gpuLoad = gpuLoad.next(dynamic.gpuLoad?.percent?.toFloat()),
            gpuMhz = dynamic.gpuLoad?.mhz
        )
    }

    private fun share(part: Long, total: Long): Int = if (total > 0) (part * 100 / total).toInt().coerceIn(0, 100) else 0
}
