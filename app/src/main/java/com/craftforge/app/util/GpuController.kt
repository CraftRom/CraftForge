package com.craftforge.app.util

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Вузли керування GPU. У кожного виробника вони свої; шляхи й формат звірено з кодом драйверів:
 * kgsl (Qualcomm), mali pixel (Google Tensor), mali exynos (Samsung), ged (MediaTek).
 */
data class GpuDevice(
    val driver: String,
    val path: String,
    val governorPath: String? = null,
    val governorsPath: String? = null,
    val frequenciesPaths: List<String>,
    val minPath: String? = null,
    val maxPath: String,
    /** null — визначити за порядком величин у таблиці. */
    val unitsPerMhz: Long? = null,
    /** Межа задається не частотою, а номером рядка таблиці, де 0 — найвища частота. */
    val limitIsIndex: Boolean = false,
    val adrenoBoostPath: String? = null,
    val adrenoIdlerPath: String? = null,
    val idleTimerPath: String? = null,
    /** Коли Mali вимикає свої ядра: спільний драйвер ARM є на Tensor, Exynos і MediaTek. */
    val powerPolicyPath: String? = null,
    val loadPath: String? = null,
    val clockPath: String? = null
)

data class GpuState(
    val device: GpuDevice,
    val governor: String?,
    val governors: List<String>,
    val frequencies: List<Long>,
    val unitsPerMhz: Long,
    val minFreq: Long,
    val maxFreq: Long,
    val adrenoBoost: String?,
    val adrenoIdler: Boolean?,
    val idleTimerMs: String?,
    val powerPolicy: String? = null,
    val powerPolicies: List<String> = emptyList()
)

data class GpuLoad(val mhz: Int?, val percent: Int?)

class GpuController internal constructor(private val root: String) {

    fun detect(): GpuDevice? = kgsl() ?: (pixel() ?: exynos() ?: mediatek() ?: devfreq())
        ?.copy(powerPolicyPath = "$root/sys/class/misc/mali0/device/power_policy")

    private fun kgsl(): GpuDevice? {
        val base = "$root/sys/class/kgsl/kgsl-3d0"
        if (!RootManager.nodeExists("$base/devfreq/governor")) return kgslWithoutDevfreq(base)
        return devfreqDevice("Adreno", "$base/devfreq").copy(
            adrenoBoostPath = "$base/devfreq/adrenoboost",
            adrenoIdlerPath = "$root/sys/module/adreno_idler/parameters/adreno_idler_active",
            idleTimerPath = "$base/idle_timer",
            loadPath = "$base/gpu_busy_percentage",
            clockPath = "$base/gpuclk"
        )
    }

    /**
     * На Adreno 8xx частоту вибирає прошивка самого GPU, тож governor-а немає, а devfreq порожній.
     * Межі лишаються у файлах kgsl у цілих МГц.
     */
    private fun kgslWithoutDevfreq(base: String): GpuDevice? {
        if (!RootManager.nodeExists("$base/max_clock_mhz") || !RootManager.nodeExists("$base/freq_table_mhz")) return null
        return GpuDevice(
            driver = "Adreno (GMU)",
            path = base,
            frequenciesPaths = listOf("$base/freq_table_mhz"),
            minPath = "$base/min_clock_mhz",
            maxPath = "$base/max_clock_mhz",
            unitsPerMhz = 1L,
            idleTimerPath = "$base/idle_timer",
            loadPath = "$base/gpu_busy_percentage",
            clockPath = "$base/clock_mhz"
        )
    }

    private fun pixel(): GpuDevice? {
        val base = "$root/sys/class/misc/mali0/device"
        if (!RootManager.nodeExists("$base/scaling_max_freq")) return null
        return GpuDevice(
            driver = "Mali (Tensor)",
            path = base,
            governorPath = "$base/governor",
            governorsPath = "$base/available_governors",
            frequenciesPaths = listOf("$base/available_frequencies"),
            minPath = "$base/scaling_min_freq",
            maxPath = "$base/scaling_max_freq",
            unitsPerMhz = 1_000L,
            loadPath = "$base/utilization",
            clockPath = "$base/cur_freq"
        )
    }

    /** Mali тут рахує в МГц, а Xclipse (Exynos 2200 і новіші) — у кГц, хоча файли ті самі. */
    private fun exynos(): GpuDevice? {
        val base = "$root/sys/kernel/gpu"
        if (!RootManager.nodeExists("$base/gpu_max_clock")) return null
        val table = "$base/gpu_freq_table"
        return GpuDevice(
            driver = "Exynos",
            path = base,
            governorPath = "$base/gpu_governor",
            governorsPath = "$base/gpu_available_governor",
            frequenciesPaths = listOf(table),
            minPath = "$base/gpu_min_clock",
            maxPath = "$base/gpu_max_clock",
            unitsPerMhz = if ((parseFrequencies(RootManager.readNode(table).orEmpty(), false).maxOrNull() ?: 0L) >= MIN_KHZ) 1_000L else 1L,
            loadPath = "$base/gpu_busy",
            clockPath = "$base/gpu_clock"
        )
    }

    /** Нижньої межі драйвер ged не має: `custom_boost_gpu_freq` лише тимчасово підсилює GPU. */
    private fun mediatek(): GpuDevice? {
        val base = "$root/sys/kernel/ged/hal"
        if (!RootManager.nodeExists("$base/custom_upbound_gpu_freq")) return null
        return GpuDevice(
            driver = "MediaTek GED",
            path = base,
            // На чипах із двома шинами живлення частоту задає таблиця STACK, а не GPU.
            frequenciesPaths = listOf(
                "$root/proc/gpufreqv2/stack_working_opp_table",
                "$root/proc/gpufreqv2/gpu_working_opp_table",
                "$root/proc/gpufreq/gpufreq_opp_dump"
            ),
            maxPath = "$base/custom_upbound_gpu_freq",
            unitsPerMhz = 1_000L,
            limitIsIndex = true,
            loadPath = "$base/gpu_utilization",
            clockPath = if (RootManager.nodeExists("$base/current_freqency")) "$base/current_freqency" else "$base/current_frequency"
        )
    }

    private fun devfreq(): GpuDevice? {
        val folder = "$root/sys/class/devfreq"
        val name = RootManager.execRoot("ls ${RootManager.shellQuote(folder)}").out
            .lineSequence()
            .map { it.trim() }
            .firstOrNull(::isGpuCoreDevice)
            ?: return null
        return devfreqDevice("devfreq", "$folder/$name")
    }

    private fun devfreqDevice(driver: String, base: String) = GpuDevice(
        driver = driver,
        path = base,
        governorPath = "$base/governor",
        governorsPath = "$base/available_governors",
        frequenciesPaths = listOf("$base/available_frequencies"),
        minPath = "$base/min_freq",
        maxPath = "$base/max_freq",
        clockPath = "$base/cur_freq"
    )

    private fun oppTable(device: GpuDevice): Map<Int, Long> {
        for (path in device.frequenciesPaths) {
            val raw = RootManager.readNode(path)?.takeIf { it.isNotBlank() } ?: continue
            // Непридатну таблицю STACK не можна заміняти індексами іншої шини.
            return MediaTekOpp.parse(raw)
        }
        return emptyMap()
    }

    private fun oppIndex(device: GpuDevice, frequency: Long): Int? =
        oppTable(device).entries.firstOrNull { it.value == frequency }?.key

    private fun frequencyTable(device: GpuDevice): List<Long> = device.frequenciesPaths.firstNotNullOfOrNull { path ->
        parseFrequencies(RootManager.readNode(path).orEmpty(), false).takeIf { it.isNotEmpty() }
    }.orEmpty()

    private fun optional(path: String?): String? = path?.let { RootManager.readNode(it) }

    suspend fun read(): GpuState? = withContext(Dispatchers.IO) {
        val device = detect() ?: return@withContext null
        val opp = if (device.limitIsIndex) oppTable(device) else null
        val table = opp?.values?.toList() ?: frequencyTable(device)
        val governor = optional(device.governorPath)
        if (governor == null && table.isEmpty()) return@withContext null
        val limit = RootManager.readNode(device.maxPath)
        val policy = optional(device.powerPolicyPath)?.takeIf { it.isNotBlank() }

        GpuState(
            device = device,
            governor = governor,
            governors = NodeValues.options(optional(device.governorsPath).orEmpty()),
            frequencies = table.distinct().sorted(),
            unitsPerMhz = device.unitsPerMhz ?: FrequencyLimits.devfreqUnitsPerMhz(table),
            minFreq = device.minPath?.let(::readLong) ?: 0L,
            // Поки межі ніхто не ставив, Xclipse показує найбільше 32-бітне число замість частоти.
            maxFreq = if (opp != null) limit?.toIntOrNull()?.let(opp::get) ?: 0L
                else (limit?.toLongOrNull() ?: 0L).let { max -> table.maxOrNull()?.takeIf { max == NO_LIMIT } ?: max },
            adrenoBoost = optional(device.adrenoBoostPath),
            adrenoIdler = NodeValues.toBooleanOrNull(optional(device.adrenoIdlerPath)),
            idleTimerMs = optional(device.idleTimerPath),
            powerPolicy = policy?.let(NodeValues::selected),
            powerPolicies = NodeValues.options(policy.orEmpty())
        )
    }

    /** Поточна частота й завантаження; що драйвер не повідомляє, те null. */
    fun readLoad(device: GpuDevice): GpuLoad {
        val values = RootManager.readNodes(listOfNotNull(device.loadPath, device.clockPath))
        fun numbers(path: String?) = NUMBER.findAll(values[path].orEmpty()).mapNotNull { it.value.toLongOrNull() }.toList()
        // MediaTek повертає «номер частота» або лише частоту в кГц.
        val clocks = numbers(device.clockPath)
        val clock = if (device.limitIsIndex) {
            clocks.getOrNull(1) ?: clocks.singleOrNull()?.takeIf { it >= 1000 }
        } else {
            clocks.firstOrNull()
        }
        val units = device.unitsPerMhz ?: FrequencyLimits.devfreqUnitsPerMhz(listOfNotNull(clock))
        return GpuLoad(
            mhz = clock?.takeIf { it > 0 }?.let { (it / units).toInt() },
            percent = numbers(device.loadPath).firstOrNull()?.toInt()?.takeIf { it in 0..100 }
        )
    }

    /** @param ownMin межа, яку вибрав користувач; див. [FrequencyLimits.plan]. */
    suspend fun setFrequencies(
        device: GpuDevice, newMin: Long? = null, newMax: Long? = null, ownMin: Long? = null, ownMax: Long? = null
    ): List<RootManager.CmdResult> =
        withContext(Dispatchers.IO) {
            if (newMin == null && newMax == null) return@withContext emptyList()
            if (device.limitIsIndex && newMin != null) return@withContext listOf(RootManager.CmdResult(-1, "", "minimum_unsupported"))
            if (device.limitIsIndex) return@withContext listOfNotNull(newMax?.let { setMaxByIndex(device, it) })
            fun unavailable(path: String?) = listOf(RootManager.CmdResult(-1, "", "node_unreadable", used = path))
            val minPath = device.minPath ?: return@withContext unavailable(null)
            val table = frequencyTable(device)
            if (!KernelValidation.frequencies(table, newMin, newMax)) {
                return@withContext listOf(RootManager.CmdResult(-1, "", "unknown_frequency", used = device.maxPath))
            }
            // devfreq допускає 0 як відсутність обмеження. Помилка читання — інший стан.
            val currentMin = readLong(minPath) ?: return@withContext unavailable(minPath)
            val currentMax = readLong(device.maxPath) ?: return@withContext unavailable(device.maxPath)
            val writes = FrequencyLimits.plan(
                currentMin, currentMax, newMin, newMax,
                ownMin = ownMin ?: table.minOrNull() ?: currentMin,
                ownMax = ownMax ?: table.maxOrNull() ?: currentMax
            )
            RootManager.writeFrequencyPlan(writes, minPath, device.maxPath, table, currentMin, currentMax)
        }

    private fun setMaxByIndex(device: GpuDevice, frequency: Long): RootManager.CmdResult {
        val table = oppTable(device)
        val index = table.entries.firstOrNull { it.value == frequency }?.key
            ?: return RootManager.CmdResult(-1, "", if (table.isEmpty()) "node_unreadable" else "unknown_frequency", used = device.maxPath)
        return RootManager.writeNode(device.maxPath, index.toString())
    }

    private class Saved(val governor: String?, val min: Long?, val max: Long?, val nodes: List<Pair<String, String>>)

    private fun saved(prefs: SharedPreferences, state: GpuState): Saved {
        fun value(key: String) = prefs.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }
        // Раніше зберігалися округлені до МГц значення; повертаємо їх до точних із таблиці ядра.
        fun frequency(key: String): Long? = value(key)?.toLongOrNull()?.let { saved ->
            FrequencyLimits.fromLabel(FrequencyLimits.label(saved, state.unitsPerMhz), state.frequencies, state.unitsPerMhz) ?: saved
        }

        val device = state.device
        return Saved(
            governor = value(KEY_GOVERNOR).takeIf { device.governorPath != null },
            min = frequency(KEY_MIN).takeIf { device.minPath != null },
            max = frequency(KEY_MAX),
            nodes = listOf(
                device.adrenoBoostPath to value(KEY_BOOST),
                device.adrenoIdlerPath to value(KEY_IDLER),
                device.idleTimerPath to value(KEY_IDLE_TIMER),
                device.powerPolicyPath to value(KEY_POWER_POLICY)
            ).mapNotNull { (path, saved) -> if (path != null && saved != null) path to saved else null }
        )
    }

    /** Повертає результати лише тих записів, для яких є збережене значення. */
    suspend fun applySaved(
        prefs: SharedPreferences, onRejected: (String) -> Unit = {}
    ): List<RootManager.CmdResult> = withContext(Dispatchers.IO) {
        if (KEYS.none(prefs::contains)) return@withContext emptyList()
        // Вибір є, а GPU не знайдено: мовчати не можна, інакше служба звітувала б про повний успіх.
        val state = read() ?: return@withContext listOf(RootManager.CmdResult(-1, "", "node_missing", used = "gpu"))
        val saved = saved(prefs, state)
        buildList {
            saved.governor?.let {
                val path = state.device.governorPath!!
                val result = if (it in state.governors) RootManager.writeNode(path, it)
                    else RootManager.CmdResult(-1, "", if (state.governors.isEmpty()) "node_unreadable" else "governor_unavailable", used = path)
                add(result)
                if (result.isRejected) onRejected(KEY_GOVERNOR)
            }
            val plan = setFrequencies(state.device, newMin = saved.min, newMax = saved.max)
            addAll(plan)
            if (plan.any { it.isRejected }) {
                onRejected(KEY_MIN)
                onRejected(KEY_MAX)
            }
            saved.nodes.forEach { (path, value) ->
                // Невідому назву політики драйвер відхилив би й сам, але вже з записом у журнал ядра.
                val isUnknown = path == state.device.powerPolicyPath && state.powerPolicy != null && value !in state.powerPolicies
                val result = if (isUnknown) RootManager.CmdResult(-1, "", "EINVAL", used = path) else RootManager.writeNode(path, value)
                add(result)
                if (result.isRejected) onRejected(when (path) {
                    state.device.adrenoBoostPath -> KEY_BOOST
                    state.device.adrenoIdlerPath -> KEY_IDLER
                    state.device.powerPolicyPath -> KEY_POWER_POLICY
                    else -> KEY_IDLE_TIMER
                })
            }
        }
    }

    /** Вузли, за якими стежить служба. */
    suspend fun savedTargets(prefs: SharedPreferences): List<NodeTarget> = withContext(Dispatchers.IO) {
        if (KEYS.none(prefs::contains)) return@withContext emptyList()
        val state = read() ?: return@withContext emptyList()
        val saved = saved(prefs, state)
        val max = if (state.device.limitIsIndex) {
            saved.max?.let { oppIndex(state.device, it) }
        } else {
            saved.max
        }
        listOf(
            state.device.governorPath to saved.governor,
            state.device.minPath to saved.min,
            state.device.maxPath to max
        ).plus(saved.nodes).mapNotNull { (path, value) ->
            if (path != null && value != null) NodeTarget(TweakGroup.GPU, path, value.toString()) else null
        }
    }

    private fun readLong(path: String): Long? = RootManager.readNode(path, forceRefresh = true)?.toLongOrNull()

    companion object {
        val default = GpuController(root = "")

        const val KEY_GOVERNOR = "saved_gpu_governor"
        const val KEY_MIN = "saved_gpu_min_freq"
        const val KEY_MAX = "saved_gpu_max_freq"
        const val KEY_BOOST = "saved_adrenoboost"
        const val KEY_IDLER = "saved_adreno_idler"
        const val KEY_IDLE_TIMER = "saved_gpu_idle_timer"
        const val KEY_POWER_POLICY = "saved_gpu_power_policy"
        private val KEYS = listOf(KEY_GOVERNOR, KEY_MIN, KEY_MAX, KEY_BOOST, KEY_IDLER, KEY_IDLE_TIMER, KEY_POWER_POLICY)

        /** Жоден GPU не працює на 10 ГГц, тож більше число — це кГц. */
        private const val MIN_KHZ = 10_000L
        private const val NO_LIMIT = Int.MAX_VALUE.toLong()

        private val NUMBER = Regex("\\d+")
        private val GPU_NAME = Regex("gpu|mali|kgsl|pvr", RegexOption.IGNORE_CASE)
        private val NOT_GPU_CORE = Regex("bw|bus|ddr|llcc|l3|memlat|cci", RegexOption.IGNORE_CASE)

        /**
         * Серед devfreq-пристроїв є шини пам'яті GPU (`soc:qcom,gpubw`, `kgsl-busmon`): їхні
         * governor-и та частоти не мають стосунку до самого GPU.
         */
        fun isGpuCoreDevice(name: String): Boolean =
            GPU_NAME.containsMatchIn(name) && !NOT_GPU_CORE.containsMatchIn(name)

        /** Рядок таблиці MediaTek: `[00] freq: 950000, volt: ...` або `[00] freq = 836000, vgpu = ...`. */
        fun parseFrequencies(raw: String, isOppTable: Boolean): List<Long> =
            if (isOppTable) {
                MediaTekOpp.parse(raw).values.toList()
            } else {
                NodeValues.options(raw).mapNotNull { it.toLongOrNull()?.takeIf { hz -> hz > 0 } }
            }
    }
}
