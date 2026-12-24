package com.craftforge.app.util

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** GPU через devfreq: Adreno (kgsl) або будь-який інший драйвер, наприклад Mali. */
data class GpuDevice(val devfreqPath: String, val kgslPath: String?) {
    val isAdreno: Boolean get() = kgslPath != null
    val governorPath get() = "$devfreqPath/governor"
    val adrenoBoostPath get() = "$devfreqPath/adrenoboost"
    val idleTimerPath get() = "$kgslPath/idle_timer"
}

data class GpuState(
    val device: GpuDevice,
    val governor: String,
    val governors: List<String>,
    val frequencies: List<Long>,
    val unitsPerMhz: Long,
    val minFreq: Long,
    val maxFreq: Long,
    val adrenoBoost: String?,
    val adrenoIdler: Boolean?,
    val idleTimerMs: String?
)

object GpuController {
    const val ADRENO_IDLER_PATH = "/sys/module/adreno_idler/parameters/adreno_idler_active"

    private const val KGSL_PATH = "/sys/class/kgsl/kgsl-3d0"
    private const val DEVFREQ_ROOT = "/sys/class/devfreq"

    private val GPU_NAME = Regex("gpu|mali|kgsl|pvr", RegexOption.IGNORE_CASE)
    private val NOT_GPU_CORE = Regex("bw|bus|ddr|llcc|l3|memlat|cci", RegexOption.IGNORE_CASE)

    /**
     * Серед devfreq-пристроїв є шини пам'яті GPU (`soc:qcom,gpubw`, `kgsl-busmon`): їхні
     * governor-и та частоти не мають стосунку до самого GPU.
     */
    fun isGpuCoreDevice(name: String): Boolean =
        GPU_NAME.containsMatchIn(name) && !NOT_GPU_CORE.containsMatchIn(name)

    private fun detect(): GpuDevice? {
        if (RootManager.nodeExists("$KGSL_PATH/devfreq/governor")) {
            return GpuDevice("$KGSL_PATH/devfreq", KGSL_PATH)
        }
        val name = RootManager.execRoot("ls $DEVFREQ_ROOT").out
            .lineSequence()
            .map { it.trim() }
            .firstOrNull(::isGpuCoreDevice)
            ?: return null
        return GpuDevice("$DEVFREQ_ROOT/$name", kgslPath = null)
    }

    suspend fun read(): GpuState? = withContext(Dispatchers.IO) {
        val device = detect() ?: return@withContext null
        val base = device.devfreqPath
        val governor = RootManager.readNode(device.governorPath) ?: return@withContext null
        val frequencies = RootManager.readNode("$base/available_frequencies").orEmpty()
            .let(NodeValues::options)
            .mapNotNull { it.toLongOrNull() }
            .distinct()
            .sorted()

        GpuState(
            device = device,
            governor = governor,
            governors = NodeValues.options(RootManager.readNode("$base/available_governors").orEmpty()),
            frequencies = frequencies,
            unitsPerMhz = FrequencyLimits.devfreqUnitsPerMhz(frequencies),
            minFreq = readLong("$base/min_freq"),
            maxFreq = readLong("$base/max_freq"),
            adrenoBoost = if (device.isAdreno) RootManager.readNode(device.adrenoBoostPath) else null,
            adrenoIdler = if (device.isAdreno) NodeValues.toBooleanOrNull(RootManager.readNode(ADRENO_IDLER_PATH)) else null,
            idleTimerMs = if (device.isAdreno) RootManager.readNode(device.idleTimerPath) else null
        )
    }

    suspend fun setFrequencies(device: GpuDevice, newMin: Long? = null, newMax: Long? = null): List<RootManager.CmdResult> =
        withContext(Dispatchers.IO) {
            val minPath = "${device.devfreqPath}/min_freq"
            val maxPath = "${device.devfreqPath}/max_freq"
            RootManager.invalidateNodeCache(minPath)
            RootManager.invalidateNodeCache(maxPath)
            FrequencyLimits.plan(readLong(minPath), readLong(maxPath), newMin, newMax).map { write ->
                RootManager.writeNode(if (write.isMax) maxPath else minPath, write.value.toString())
            }
        }

    /** Повертає результати лише тих записів, для яких є збережене значення. */
    suspend fun applySaved(prefs: SharedPreferences): List<RootManager.CmdResult> = withContext(Dispatchers.IO) {
        fun saved(key: String) = prefs.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }

        val governor = saved("saved_gpu_governor")
        val boost = saved("saved_adrenoboost")
        val idler = saved("saved_adreno_idler")
        val idleTimer = saved("saved_gpu_idle_timer")
        val state = read()
        // Раніше зберігалися округлені до МГц значення; повертаємо їх до точних із таблиці ядра.
        fun savedFrequency(key: String): Long? = saved(key)?.toLongOrNull()?.let { value ->
            state ?: return@let null
            val label = FrequencyLimits.label(value, state.unitsPerMhz)
            FrequencyLimits.fromLabel(label, state.frequencies, state.unitsPerMhz) ?: value
        }

        state ?: return@withContext emptyList()
        buildList {
            governor?.let { add(RootManager.writeNode(state.device.governorPath, it)) }
            addAll(
                setFrequencies(
                    state.device,
                    newMin = savedFrequency("saved_gpu_min_freq"),
                    newMax = savedFrequency("saved_gpu_max_freq")
                )
            )
            if (state.device.isAdreno) {
                boost?.let { add(RootManager.writeNode(state.device.adrenoBoostPath, it)) }
                idler?.let { add(RootManager.writeNode(ADRENO_IDLER_PATH, it)) }
                idleTimer?.let { add(RootManager.writeNode(state.device.idleTimerPath, it)) }
            }
        }
    }

    private fun readLong(path: String): Long = RootManager.readNode(path)?.toLongOrNull() ?: 0L
}
