package com.craftforge.app.data

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.craftforge.app.R
import com.craftforge.app.util.CpuInventory
import com.craftforge.app.util.RootManager
import java.io.File

class CpuReader(context: Context, private val isRooted: Boolean) : InfoReader(context) {

    private val cpuIds by lazy {
        CpuInventory.present { readFirstNode(listOf(it), isRooted) }
            .ifEmpty { (0 until Runtime.getRuntime().availableProcessors()).toList() }
    }
    val coreCount: Int get() = cpuIds.size
    private val cpuCurrentFreqPaths by lazy { cpuFreqPaths("scaling_cur_freq") }
    private val temperatureZones by lazy { discoverTemperatureZones() }

    private val thermalService = ThermalService()

    private var previousTicks: CpuTicks? = null
    private var previousSampleMs = 0L
    private val statReadable by lazy { readFirstLine("/proc/stat") != null }

    private val cpuInfo by lazy { runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("") }
    fun instructions() = HardwareFacts.instructions(cpuInfo)

    /** Моделі ядер: `4× Cortex-A510 + 3× Cortex-A715 + 1× Cortex-X3`. */
    fun coreNames(): String =
        runCatching { DeviceFacts.cpuCores(cpuInfo) }.getOrNull().orUnknown()

    /** Датчиків багато, і найгарячіший з них визначає, коли ядро почне знижувати частоту. */
    internal fun getCpuTemperature(): Float? = hottestCpu()?.second

    private fun hottestCpu(): Pair<String, Float>? =
        hottestZone() ?: thermalService.hottest(ThermalService.CPU)?.let { it.name to it.celsius }

    private fun hottestZone(): Pair<String, Float>? {
        val direct = temperatureZones.associateWith { readFirstLine(it.path) }
        val hidden = direct.filterValues { it == null }.keys.map { it.path }
        val viaRoot = if (isRooted && hidden.isNotEmpty()) RootManager.readNodes(hidden) else emptyMap()
        return direct.mapNotNull { (zone, raw) ->
            DeviceFacts.celsius(raw ?: viaRoot[zone.path])?.let { zone.type to it }
        }.maxByOrNull { it.second }
    }

    private fun discoverTemperatureZones(): List<ThermalZone> {
        val direct = File("/sys/class/thermal").listFiles().orEmpty()
            .filter { it.name.startsWith("thermal_zone") }
            .map { ThermalZone("${it.path}/temp", readFirstLine("${it.path}/type").orEmpty(), readFirstLine("${it.path}/temp")) }
        DeviceFacts.cpuThermalZones(direct).takeIf { it.isNotEmpty() }?.let { found -> return found }
        if (!isRooted) return emptyList()

        // Без root SELinux зазвичай ховає датчики від застосунків.
        val zones = RootManager.execRoot(
            "for z in /sys/class/thermal/thermal_zone*; do " +
                "echo \"\$z/temp|\$(cat \$z/type 2>/dev/null)|\$(cat \$z/temp 2>/dev/null)\"; done"
        ).out.lineSequence().map { it.split('|') }.filter { it.size == 3 }
            .map { (path, type, temp) -> ThermalZone(path, type, temp) }
            .toList()
        return DeviceFacts.cpuThermalZones(zones)
    }

    private fun getCpuGovernor(): String? =
        readFirstNode(listOf("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor"), isRooted)

    private var cached: CpuRuntimeSnapshot? = null

    fun snapshot(maxAgeMs: Long = 0): CpuRuntimeSnapshot {
        val now = SystemClock.elapsedRealtime()
        cached?.let { if (now - previousSampleMs < maxAgeMs) return it }
        val ticks = if (statReadable) CpuTicks.parse(readFirstLine("/proc/stat")) else null
        // Discard the baseline after a pause or when returning from another screen.
        val usage = if (now - previousSampleMs in 1..6_000L) ticks?.usageSince(previousTicks) else null
        previousTicks = ticks
        previousSampleMs = now
        val hottest = hottestCpu()
        return CpuRuntimeSnapshot(
            frequencies = frequencies(cpuCurrentFreqPaths),
            governor = getCpuGovernor(),
            temperatureC = hottest?.second,
            thermalStatus = getThermalStatus(),
            sensor = hottest?.first,
            usagePercent = usage,
            isUsagePending = usage == null && ticks != null,
            gpuTemperatureC = thermalService.hottest(ThermalService.GPU)?.celsius,
            skinTemperatureC = thermalService.hottest(ThermalService.SKIN)?.celsius
        ).also { cached = it }
    }

    private fun getThermalStatus(): String {
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        return when (powerManager.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> str(R.string.value_thermal_none)
            PowerManager.THERMAL_STATUS_LIGHT -> str(R.string.value_thermal_light)
            PowerManager.THERMAL_STATUS_MODERATE -> str(R.string.value_thermal_moderate)
            PowerManager.THERMAL_STATUS_SEVERE -> str(R.string.value_thermal_severe)
            PowerManager.THERMAL_STATUS_CRITICAL -> str(R.string.value_thermal_critical)
            PowerManager.THERMAL_STATUS_EMERGENCY -> str(R.string.value_thermal_emergency)
            PowerManager.THERMAL_STATUS_SHUTDOWN -> str(R.string.value_thermal_shutdown)
            else -> unknown
        }
    }

    private fun cpuFreqPaths(nodeName: String) =
        cpuIds.associateWith { "/sys/devices/system/cpu/cpu$it/cpufreq/$nodeName" }

    private fun frequencies(paths: Map<Int, String>) =
        CpuInventory.frequencies(paths, ::readFirstLine, if (isRooted) RootManager::readNodes else null)

    fun sharedFrequencyGroups(): String? = sharedPolicies(cpuIds) { id ->
        readFirstLine("/sys/devices/system/cpu/cpu$id/cpufreq/related_cpus")
    }

    fun maxFrequencies(): List<Int> = frequencies(cpuFreqPaths("cpuinfo_max_freq"))
}
