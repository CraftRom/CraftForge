package com.craftforge.app.data

import androidx.compose.runtime.Immutable

/** Групи показників, які читаються окремо: опитуємо лише ті, що видно на екрані. */
enum class LivePart { MEMORY, BATTERY, CPU, DISPLAY, NETWORK }

/**
 * Останні [CAPACITY] вимірів. [tick] зростає з кожним новим, навіть якщо значення не змінилося.
 *
 * @param atMs час останнього виміру.
 */
@Immutable
data class LiveSeries(val points: List<Float> = emptyList(), val tick: Int = 0, val atMs: Long = 0) {
    val hasMotion: Boolean get() = points.size > 1 && (points.size < CAPACITY || points.any { it != points.first() })
    val last: Float? get() = points.lastOrNull()

    /**
     * Значення, якого не вдалося прочитати, пропускаємо; якщо датчик мовчить довго, старе вже не показуємо. Після довшої перерви починаємо графік знову: він
     * показує рівні проміжки, і старі точки поруч із новими виглядали б як безперервний запис.
     */
    fun next(value: Float?, nowMs: Long = atMs): LiveSeries = when {
        value == null -> if (nowMs - atMs > MAX_GAP_MS) LiveSeries(tick = tick) else this
        nowMs - atMs > MAX_GAP_MS -> LiveSeries(listOf(value), tick + 1, nowMs)
        else -> LiveSeries((points + value).takeLast(CAPACITY), tick + 1, nowMs)
    }

    companion object {
        const val CAPACITY = 60
        internal const val MAX_GAP_MS = 10_000L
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
        percent: Int?, charging: Boolean, batteryC: Float?, cpuC: Float?, nowMs: Long = 0
    ): LiveStats = nextMemory(usedMb, totalMb, storage, nowMs).nextBattery(percent, charging, batteryC, nowMs).nextCpuTemperature(cpuC, nowMs)

    private fun nextMemory(usedMb: Long, totalMb: Long, storage: Pair<Long, Long>, nowMs: Long) = copy(
        ramUsedMb = usedMb,
        ramTotalMb = totalMb,
        ram = ram.next(if (totalMb > 0) usedMb * 100f / totalMb else null, nowMs),
        storageTotalBytes = storage.first,
        storageFreeBytes = storage.second
    )

    private fun nextBattery(percent: Int?, charging: Boolean, celsius: Float?, nowMs: Long) = copy(
        batteryPercent = percent,
        isCharging = charging,
        batteryTemperature = batteryTemperature.next(celsius, nowMs)
    )

    private fun nextCpuTemperature(celsius: Float?, nowMs: Long) =
        copy(cpuTemperature = if (celsius == null) LiveSeries() else cpuTemperature.next(celsius, nowMs))

    /**
     * @param storage усього й вільно, у байтах.
     * @param coreMaxMhz найвища частота кожного ядра за cpuinfo_max_freq.
     * @param parts що справді виміряно; решта в [dynamic] лишилася від попередніх вимірів, тож на графіки не йде.
     */
    fun next(
        dynamic: DynamicDeviceInfo, storage: Pair<Long, Long>, coreMaxMhz: List<Int>,
        parts: Set<LivePart> = LivePart.entries.toSet(), nowMs: Long = 0
    ): LiveStats {
        var next = this
        if (LivePart.MEMORY in parts) next = next.nextMemory(dynamic.ramUsedMb, dynamic.ramUsedMb + dynamic.ramFreeMb, storage, nowMs)
        if (LivePart.BATTERY in parts) next = next.nextBattery(dynamic, nowMs)
        if (LivePart.CPU in parts) next = next.nextCpu(dynamic, coreMaxMhz, nowMs)
        return next
    }

    private fun nextBattery(dynamic: DynamicDeviceInfo, nowMs: Long): LiveStats {
        val watts = if (dynamic.batteryVoltageMv > 0 && dynamic.batteryCurrentMa >= 0) {
            dynamic.batteryCurrentMa.toLong() * dynamic.batteryVoltageMv / 1_000_000f
        } else null
        return nextBattery(dynamic.batteryPercent, dynamic.isCharging, dynamic.batteryTemperatureC, nowMs).copy(
            batteryStatus = dynamic.batteryStatus,
            batteryPower = batteryPower.next(watts?.takeIf { it > 0f || batteryPower.points.isNotEmpty() }, nowMs)
        )
    }

    private fun nextCpu(dynamic: DynamicDeviceInfo, coreMaxMhz: List<Int>, nowMs: Long): LiveStats =
        nextCpuTemperature(dynamic.cpuTemperatureC, nowMs).copy(
            cpuSensor = dynamic.cpuSensor,
            cores = dynamic.cpuFrequencies.mapIndexed { index, mhz ->
                val before = cores.getOrNull(index)
                val known = coreMaxMhz.takeIf { it.size == dynamic.cpuFrequencies.size }?.get(index) ?: 0
                val history = if (mhz > 0) (before?.frequency ?: LiveSeries()).next(mhz.toFloat(), nowMs) else LiveSeries()
                CoreLoad(mhz, known, history)
            },
            gpuLoad = gpuLoad.next(dynamic.gpuLoad?.percent?.toFloat(), nowMs),
            gpuMhz = dynamic.gpuLoad?.mhz
        )

    private fun share(part: Long, total: Long): Int = if (total > 0) (part * 100 / total).toInt().coerceIn(0, 100) else 0
}
