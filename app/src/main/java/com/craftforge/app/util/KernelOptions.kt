package com.craftforge.app.util

import androidx.annotation.StringRes
import com.craftforge.app.R
import java.util.Locale

internal data class KernelOption(
    val group: String,
    val path: String,
    @param:StringRes val title: Int,
    @param:StringRes val help: Int,
    val choices: List<Long>,
    /** Той самий параметр на ядрах інших версій. */
    val otherPaths: List<String> = emptyList(),
    /** Деякі ядра показують вузол доступним для запису, але завжди відмовляють. */
    val probeWrite: Boolean = false,
    /** Для вузлів, які приймають слова, а не числа. */
    val words: List<String> = emptyList(),
    /** Для назв, з яких ключ вийшов би неоднозначним: `enable`, `enabled`. */
    private val keyName: String? = null,
    /** Сусідній вузол із частотами в кГц, які підтримує саме це залізо: сталого переліку для них немає. */
    val table: String? = null,
    /** Значення, які можна порахувати лише на самому пристрої. */
    val choicesOf: ((path: String) -> List<String>)? = null,
    /** Не вибір, а лише виправлення: його пропонують поради. */
    val isRepair: Boolean = false
) {
    val allPaths = listOf(path) + otherPaths

    /** `*` у шляху — номер ядра, з якого починається кластер. */
    private val clusterNodes = allPaths.filter { '*' in it }.map { Regex(".*" + it.split('*').joinToString("\\d+", transform = Regex::escape)) }

    fun covers(node: String) = clusterNodes.any { it.matches(node) } || (allPaths.any(node::endsWith) || (path.startsWith("zram/") && node.endsWith("/$leaf")))

    val leaf = path.substringAfterLast('/')
    val key = "saved_probe_" + (keyName ?: if (group == "Tasks") path.removePrefix("/dev/cpuctl/").removePrefix("/dev/stune/").replace('/', '_') else leaf).replace('.', '_')
    val values = choices.map { it.toString() } + words
    val readOnly get() = values.isEmpty() && table == null && choicesOf == null

    fun canWrite(path: String, forceRefresh: Boolean = false) =
        RootManager.nodeWritable(path, forceRefresh) && (!probeWrite || RootManager.nodeAcceptsWrites(path))

    /** Одне слово на вибір — це не вибір: наприклад, у ядрі є лише один governor простою. */
    fun choicesFor(path: String) = (choicesOf?.invoke(path) ?: if (table == null) values else NodeValues.options(RootManager.readNode(path.substringBeforeLast('/') + "/$table").orEmpty()))
        .filter { KernelValidation.target(path, it) != null }
        .let { if (words.isNotEmpty() && it.size < 2) emptyList() else it }

    /** Прочитане з вузла у вигляді одного з [values]. */
    fun shown(raw: String): String = when {
        words.isNotEmpty() -> NodeValues.selected(raw)
        raw.trim() == "Y" -> "1"
        raw.trim() == "N" -> "0"
        else -> raw
    }

    /** Напис для вибору: частоти показуємо в МГц, решту — як у вузлі. */
    fun label(value: String): String = if (leaf == "input_boost_freq") InputBoost.frequencyOf(value)?.let { FrequencyLimits.label(it, KHZ_PER_MHZ) } ?: value else
        if (table == null) value else value.toLongOrNull()?.let { FrequencyLimits.label(it, KHZ_PER_MHZ) } ?: value

    fun paths(root: String): List<String> = when {
        path.startsWith("queue/") -> DataDisk.detect(root)?.devicesFor(leaf).orEmpty().map { "$root/sys/block/$it/$path" }
        path == CORE_CTL -> RootManager.execRoot("ls -d ${RootManager.shellQuote("$root/sys/devices/system/cpu")}/cpu[0-9]*/$path").out
            .lines().filter { it.endsWith("/$path") }
        path == CORE_CTL_MIN -> parkedCluster(root)?.let { "$root/sys/devices/system/cpu/cpu${it.cores.first()}/$path" }?.takeIf { RootManager.nodeExists(it) }.let(::listOfNotNull)
        clusterNodes.isNotEmpty() -> allPaths.firstNotNullOfOrNull { pattern ->
            RootManager.execRoot("ls -d ${RootManager.shellQuote(root)}$pattern").out.lines().filter(::covers).ifEmpty { null }
        }.orEmpty()
        path == WRITE_BOOSTER -> listOfNotNull(DataDisk.detect(root)?.ufsHost(root)?.let { "$it/$path" })
        path.startsWith("zram/") -> listOfNotNull(ZramManager.sysPath(root)?.let { "$it/$leaf" })
        else -> allPaths.map { root + it }.let { all -> listOf(all.firstOrNull { RootManager.nodeExists(it) } ?: all.first()) }
    }
}

private const val KHZ_PER_MHZ = 1_000L

internal fun compressionSummary(raw: String): String? {
    val fields = NodeValues.options(raw).take(3).map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    if (fields.size != 3) return null
    val ratio = if (fields[1] == 0L) "—" else String.format(Locale.getDefault(), "%.2f×", fields[0].toDouble() / fields[1])
    return "$ratio · ${fields[2] / 1048576} MiB"
}

/** Параметри самого планувальника: ядро створює їх разом із ним і забуває, коли вибрано інший. */
internal const val IO_SCHEDULER_NODES = "queue/iosched/"

/** Лежить у першому ядрі кожного кластера, яким керує core_ctl. */
internal const val CORE_CTL = "core_ctl/enable"
internal const val CORE_CTL_MIN = "core_ctl/min_cpus"

/** Кластер, ядра якого варто паркувати чи тримати ввімкненими: найшвидший із кількох ядер. Одиноке прайм-ядро виробник вимикає сам. */
internal fun parkedCluster(root: String): CpuPolicy? = cpuPolicies(root).drop(1).lastOrNull { it.cores.size > 1 }

internal const val BUS_DCVS = "/sys/devices/system/cpu/bus_dcvs"
internal const val WRITE_BOOSTER = "wb_on"
internal const val IDLE_GOVERNOR = "/sys/devices/system/cpu/cpuidle/current_governor"

internal val kernelOptions = listOf(
    KernelOption("Io", "/proc/sys/vm/min_free_kbytes", R.string.probe_min_free_kbytes, R.string.probe_min_free_kbytes_help,
        listOf(32768L, 65536L, 98304L, 131072L)),
    KernelOption("Io", "/proc/sys/vm/extra_free_kbytes", R.string.probe_extra_free_kbytes, R.string.probe_extra_free_kbytes_help,
        listOf(0L, 8192L, 16384L, 32768L)),
    KernelOption("Io", "/sys/kernel/mm/lru_gen/min_ttl_ms", R.string.probe_min_ttl_ms, R.string.probe_min_ttl_ms_help,
        listOf(0L, 100L, 250L, 500L)),
    // Від 5.0.
    KernelOption("Io", "/proc/sys/vm/watermark_boost_factor", R.string.probe_watermark_boost, R.string.probe_watermark_boost_help,
        listOf(0L, 5000L, 15000L)),
    // Snapdragon 4.9–4.19: пам'ять завершеного застосунку повертається одразу, а не коли до нього дійде черга.
    KernelOption("Io", "/proc/sys/vm/reap_mem_on_sigkill", R.string.probe_reap, R.string.probe_reap_help,
        listOf(0L, 1L)),
    // Snapdragon 4.9–4.19: під тиском пам'яті витісняє сторінки фонових застосунків у ZRAM.
    KernelOption("Io", "/sys/module/process_reclaim/parameters/enable_process_reclaim", R.string.probe_ppr, R.string.probe_ppr_help,
        listOf(0L, 1L)),
    KernelOption("Io", "/proc/sys/vm/stat_interval", R.string.probe_stat_interval, R.string.probe_stat_interval_help,
        listOf(1L, 5L, 10L)),
    // Від 5.9.
    KernelOption("Io", "/proc/sys/vm/compaction_proactiveness", R.string.probe_compaction, R.string.probe_compaction_help,
        listOf(0L, 10L, 20L, 40L)),
    // DAMON_RECLAIM: у ядрах Android від 5.10. Сам вимикається, поки вільної пам'яті досить.
    KernelOption("Io", "/sys/module/damon_reclaim/parameters/enabled", R.string.probe_damon, R.string.probe_damon_help,
        listOf(0L, 1L), keyName = "damon_reclaim"),
    KernelOption("Io", "/sys/kernel/mm/transparent_hugepage/enabled", R.string.probe_thp, R.string.probe_thp_help,
        listOf(), words = listOf("never", "madvise", "always"), keyName = "transparent_hugepage"),
    // В основному ядрі від 5.12, в Android — від 5.10. Якщо буфером керує масштабування частоти UFS, ядро відхиляє запис.
    KernelOption("Io", WRITE_BOOSTER, R.string.probe_wb, R.string.probe_wb_help,
        listOf(0L, 1L), probeWrite = true),
    KernelOption("Io", "queue/nomerges", R.string.probe_nomerges, R.string.probe_nomerges_help,
        listOf(0L, 1L, 2L)),
    KernelOption("Io", "queue/rq_affinity", R.string.probe_rq_affinity, R.string.probe_rq_affinity_help,
        listOf(0L, 1L, 2L)),
    // Від 4.10. Якщо обмеження запису немає в ядрі чи його не ввімкнено, вузол є, але не читається.
    KernelOption("Io", "queue/wbt_lat_usec", R.string.probe_wbt, R.string.probe_wbt_help,
        listOf(0L, 1000L, 2000L, 5000L, 10000L)),
    KernelOption("Io", "zram/mem_limit", R.string.probe_mem_limit, R.string.probe_mem_limit_help,
        listOf(0L, 536870912L, 1073741824L, 2147483648L, 4294967296L)),
    KernelOption("Io", "zram/mm_stat", R.string.probe_mm_stat, R.string.probe_mm_stat_help,
        listOf()),
    // Час у мілісекундах ядро округлює до свого такту, тож пропонуємо лише значення, які не змінюються за будь-якого.
    KernelOption("Io", "${IO_SCHEDULER_NODES}read_expire", R.string.probe_read_expire, R.string.probe_read_expire_help,
        listOf(100L, 200L, 500L, 1000L)),
    KernelOption("Io", "${IO_SCHEDULER_NODES}low_latency", R.string.probe_low_latency, R.string.probe_low_latency_help,
        listOf(0L, 1L)),
    KernelOption("Io", "${IO_SCHEDULER_NODES}slice_idle", R.string.probe_slice_idle, R.string.probe_slice_idle_help,
        listOf(0L, 2L, 4L, 8L)),
    KernelOption("Io", "${IO_SCHEDULER_NODES}read_lat_nsec", R.string.probe_read_lat, R.string.probe_read_lat_help,
        listOf(1000000L, 2000000L, 4000000L, 8000000L)),
    // Snapdragon від 5.10. Це нижня межа; верхньої не пропонуємо: пам'ять ділять між собою екран, камера й модем.
    KernelOption("Cpu", "$BUS_DCVS/DDR/boost_freq", R.string.probe_ddr, R.string.probe_ddr_help,
        listOf(), keyName = "ddr_boost_freq", table = "available_frequencies"),
    KernelOption("Cpu", "$BUS_DCVS/LLCC/boost_freq", R.string.probe_llcc, R.string.probe_llcc_help,
        listOf(), keyName = "llcc_boost_freq", table = "available_frequencies"),
    // Від 5.13 параметр лежить у debugfs, якщо його змонтовано.
    KernelOption("Cpu", "/proc/sys/kernel/sched_migration_cost_ns", R.string.probe_sched_migration_cost_ns, R.string.probe_sched_migration_cost_ns_help,
        listOf(100000L, 250000L, 500000L, 1000000L), otherPaths = listOf("/sys/kernel/debug/sched/migration_cost_ns")),
    // Від 5.9: без цієї межі кожна RT-задача просить найвищу частоту.
    KernelOption("Cpu", "/proc/sys/kernel/sched_util_clamp_min_rt_default", R.string.probe_rt_min, R.string.probe_rt_min_help,
        listOf(0L, 128L, 256L, 512L, 1024L)),
    // Android 5.10+ і деякі збірки 4.19: 1, 2 або 4 — це 32, 16 або 8 мс. Інші числа ядро відхиляє.
    KernelOption("Cpu", "/proc/sys/kernel/sched_pelt_multiplier", R.string.probe_pelt, R.string.probe_pelt_help,
        listOf(1L, 2L, 4L), probeWrite = true),
    // У 5.4 перемикач потребує параметра завантаження, у 5.10 вже ні; TEO з'явився в 5.1.
    KernelOption("Cpu", IDLE_GOVERNOR, R.string.probe_idle, R.string.probe_idle_help,
        listOf(), words = listOf("menu", "teo"), keyName = "cpuidle_governor"),
    KernelOption("Cpu", CORE_CTL, R.string.probe_core_ctl, R.string.probe_core_ctl_help,
        listOf(0L, 1L), keyName = "core_ctl_enable"),
    // Snapdragon: до 4.14 параметр модуля, від 4.19 — окремий каталог, від 5.10 — WALT.
    KernelOption("Cpu", "/sys/module/cpu_boost/parameters/input_boost_ms", R.string.probe_input_boost, R.string.probe_input_boost_help,
        listOf(0L, 40L, 80L, 120L, 200L), otherPaths = listOf(
            "/sys/devices/system/cpu/cpu_boost/input_boost_ms", "/proc/sys/walt/input_boost/input_boost_ms"
        )),
    KernelOption("Cpu", "/sys/module/cpu_boost/parameters/input_boost_freq", R.string.probe_input_boost_freq, R.string.probe_input_boost_freq_help,
        listOf(), otherPaths = listOf("/sys/devices/system/cpu/cpu_boost/input_boost_freq", "/proc/sys/walt/input_boost/input_boost_freq"), choicesOf = InputBoost::choices),
    // Snapdragon: від цього навантаження governor одразу піднімає частоту до проміжної.
    KernelOption("Cpu", "/sys/devices/system/cpu/cpufreq/policy*/schedutil/hispeed_load", R.string.probe_hispeed_load, R.string.probe_hispeed_load_help,
        listOf(80L, 85L, 90L, 95L), otherPaths = listOf(
            "/sys/devices/system/cpu/cpufreq/policy*/walt/hispeed_load", "/sys/devices/system/cpu/cpufreq/schedutil/hispeed_load"
        )),
    KernelOption("Cpu", CORE_CTL_MIN, R.string.probe_core_min, R.string.probe_core_min_help, listOf(), keyName = "core_ctl_min_cpus",
        choicesOf = { path -> parkedCluster(path.substringBefore("/sys/"))?.let { big -> (0..big.cores.size).map { "$it" } }.orEmpty() }),
    KernelOption("Cpu", "/proc/sys/kernel/sched_walt_rotate_big_tasks", R.string.probe_rotate, R.string.probe_rotate_help,
        listOf(0L, 1L), otherPaths = listOf("/proc/sys/walt/sched_walt_rotate_big_tasks")),
    KernelOption("Cpu", "/proc/sys/kernel/sched_schedstats", R.string.probe_schedstats, R.string.probe_schedstats_help,
        listOf(0L, 1L)),
    // Деякі прошивки після налагодження лишають процесору заборону на сон.
    KernelOption("Cpu", "/sys/module/lpm_levels/parameters/sleep_disabled", R.string.advice_sleep_title, R.string.advice_sleep,
        listOf(0L), otherPaths = listOf("/sys/module/qcom_lpm/parameters/sleep_disabled"), keyName = "lpm_sleep_disabled", isRepair = true),
    // Exynos: governor шукає частоту з найменшими витратами, не нижчу за потрібну, а частка в тисячних каже, наскільки до неї піднятися.
    KernelOption("Cpu", "/sys/kernel/ems/ego/coregroup*/ratio", R.string.probe_ego_ratio, R.string.probe_ego_ratio_help,
        listOf(0L, 250L, 500L, 750L, 1000L), keyName = "ego_ratio"),
    KernelOption("Cpu", "/sys/kernel/ems/energy_step/coregroup*/no_work_press_ratio", R.string.probe_esg_idle, R.string.probe_esg_idle_help,
        listOf(25L, 50L, 75L, 100L), keyName = "esg_no_work_press_ratio"),
    KernelOption("Tasks", "/dev/cpuctl/dex2oat/cpu.uclamp.min", R.string.probe_dex_min, R.string.probe_dex_min_help,
        listOf(0L, 5L, 10L, 15L)),
    KernelOption("Tasks", "/dev/cpuctl/dex2oat/cpu.uclamp.max", R.string.probe_dex_max, R.string.probe_dex_max_help,
        listOf(40L, 60L, 80L, 100L)),
    KernelOption("Tasks", "/dev/cpuctl/foreground/cpu.uclamp.max", R.string.probe_cpu_uclamp_max, R.string.probe_cpu_uclamp_max_help,
        listOf(60L, 75L, 90L, 100L)),
    KernelOption("Tasks", "/dev/cpuctl/top-app/cpu.uclamp.max", R.string.probe_top_max, R.string.probe_top_max_help,
        listOf(60L, 75L, 90L, 100L)),
    KernelOption("Tasks", "/dev/cpuctl/system-background/cpu.uclamp.max", R.string.probe_sysbg_max, R.string.probe_sysbg_max_help,
        listOf(30L, 50L, 75L, 100L)),
    // Ядра 4.9–4.19 замість uclamp мають schedtune: це надбавка до навантаження задачі, а не межа частоти.
    KernelOption("Tasks", "/dev/stune/top-app/schedtune.boost", R.string.probe_stune_top, R.string.probe_stune_top_help,
        listOf(0L, 5L, 10L, 20L, 30L, 50L)),
    KernelOption("Tasks", "/dev/stune/foreground/schedtune.boost", R.string.probe_stune_fg, R.string.probe_stune_fg_help,
        listOf(0L, 5L, 10L, 20L)),
    KernelOption("Tasks", "/dev/stune/top-app/schedtune.prefer_idle", R.string.probe_stune_idle, R.string.probe_stune_idle_help,
        // Ядра Android 5.4–6.x мають той самий перемикач під іншою назвою.
        listOf(0L, 1L), otherPaths = listOf("/dev/cpuctl/top-app/cpu.uclamp.latency_sensitive")),
    KernelOption("Net", "/proc/sys/net/core/rmem_max", R.string.probe_rmem_max, R.string.probe_rmem_max_help,
        listOf(212992L, 524288L, 1048576L, 2097152L, 4194304L)),
    KernelOption("Net", "/proc/sys/net/core/wmem_max", R.string.probe_wmem_max, R.string.probe_wmem_max_help,
        listOf(212992L, 524288L, 1048576L, 2097152L, 4194304L)),
    KernelOption("Net", "/proc/sys/net/ipv4/tcp_slow_start_after_idle", R.string.probe_slow_start, R.string.probe_slow_start_help,
        listOf(0L, 1L))
)

internal val IO_SCHEDULER_KEYS = kernelOptions.filter { it.path.startsWith(IO_SCHEDULER_NODES) }.map { it.key }.toSet()
