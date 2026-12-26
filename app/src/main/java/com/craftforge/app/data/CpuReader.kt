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

    @Volatile
    private var cachedCpuRuntimeSnapshot: CpuRuntimeSnapshot? = null
    @Volatile
    private var cachedCpuRuntimeSnapshotAtMs: Long = 0L

    private val cpuInfo by lazy { runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("") }
    fun instructions() = HardwareFacts.instructions(cpuInfo)

    /** Моделі ядер: `4× Cortex-A510 + 3× Cortex-A715 + 1× Cortex-X3`. */
    fun coreNames(): String =
        runCatching { DeviceFacts.cpuCores(cpuInfo) }.getOrNull().orUnknown()

    /** Датчиків багато, і найгарячіший з них визначає, коли ядро почне знижувати частоту. */
    internal fun getCpuTemperature(): Float? {
        val direct = temperatureZones.map { it to readFirstLine(it) }
        val hidden = direct.filter { it.second == null }.map { it.first }
        val viaRoot = if (isRooted && hidden.isNotEmpty()) RootManager.readNodes(hidden).values else emptyList()
        return (direct.mapNotNull { it.second } + viaRoot).mapNotNull(DeviceFacts::celsius).maxOrNull()
    }

    private fun discoverTemperatureZones(): List<String> {
        val direct = File("/sys/class/thermal").listFiles().orEmpty()
            .filter { it.name.startsWith("thermal_zone") }
            .map { ThermalZone("${it.path}/temp", readFirstLine("${it.path}/type").orEmpty(), readFirstLine("${it.path}/temp")) }
        DeviceFacts.cpuThermalZones(direct).takeIf { it.isNotEmpty() }?.let { found -> return found.map { it.path } }
        if (!isRooted) return emptyList()

        // Без root SELinux зазвичай ховає датчики від застосунків.
        val zones = RootManager.execRoot(
            "for z in /sys/class/thermal/thermal_zone*; do " +
                "echo \"\$z/temp|\$(cat \$z/type 2>/dev/null)|\$(cat \$z/temp 2>/dev/null)\"; done"
        ).out.lineSequence().map { it.split('|') }.filter { it.size == 3 }
            .map { (path, type, temp) -> ThermalZone(path, type, temp) }
            .toList()
        return DeviceFacts.cpuThermalZones(zones).map { it.path }
    }

    private fun getCpuGovernor(): String? =
        readFirstNode(listOf("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor"), isRooted)

    /** Індекс у списку — це номер ядра; для вимкненого ядра 0, щоб графіки сусідів не зсувалися. */
    private fun getCpuFrequencies(): List<Int> = frequencies(cpuCurrentFreqPaths)

    fun snapshot(maxAgeMs: Long = 1_500L): CpuRuntimeSnapshot {
        val now = SystemClock.elapsedRealtime()
        cachedCpuRuntimeSnapshot?.let { if (now - cachedCpuRuntimeSnapshotAtMs <= maxAgeMs) return it }

        return CpuRuntimeSnapshot(
            frequencies = getCpuFrequencies(),
            governor = getCpuGovernor(),
            temperatureC = getCpuTemperature(),
            thermalStatus = getThermalStatus()
        ).also {
            cachedCpuRuntimeSnapshot = it
            cachedCpuRuntimeSnapshotAtMs = now
        }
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

    fun maxFrequencies(): List<Int> = frequencies(cpuFreqPaths("cpuinfo_max_freq"))
}
