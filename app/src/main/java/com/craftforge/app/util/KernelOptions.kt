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
    val probeWrite: Boolean = false
) {
    val allPaths = listOf(path) + otherPaths

    val leaf = path.substringAfterLast('/')
    val key = "saved_probe_" + (if (group == "Tasks") path.removePrefix("/dev/cpuctl/").removePrefix("/dev/stune/").replace('/', '_') else leaf).replace('.', '_')
    val readOnly get() = choices.isEmpty()

    fun canWrite(path: String, forceRefresh: Boolean = false) =
        RootManager.nodeWritable(path, forceRefresh) && (!probeWrite || RootManager.nodeAcceptsWrites(path))

    fun choicesFor(path: String) = choices.map { it.toString() }.filter { KernelValidation.target(path, it) != null }

    fun paths(root: String): List<String> = when {
        path.startsWith("queue/") -> DataDisk.detect(root)?.devicesFor(leaf).orEmpty().map { "$root/sys/block/$it/$path" }
        path.startsWith("zram/") -> listOfNotNull(ZramManager.sysPath(root)?.let { "$it/$leaf" })
        else -> allPaths.map { root + it }.let { all -> listOf(all.firstOrNull { RootManager.nodeExists(it) } ?: all.first()) }
    }
}

internal fun compressionSummary(raw: String): String? {
    val fields = NodeValues.options(raw).take(3).map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    if (fields.size != 3) return null
    val ratio = if (fields[1] == 0L) "—" else String.format(Locale.getDefault(), "%.2f×", fields[0].toDouble() / fields[1])
    return "$ratio · ${fields[2] / 1048576} MiB"
}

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
    // Від 5.9.
    KernelOption("Io", "/proc/sys/vm/compaction_proactiveness", R.string.probe_compaction, R.string.probe_compaction_help,
        listOf(0L, 10L, 20L, 40L)),
    KernelOption("Io", "queue/nomerges", R.string.probe_nomerges, R.string.probe_nomerges_help,
        listOf(0L, 1L, 2L)),
    KernelOption("Io", "queue/rq_affinity", R.string.probe_rq_affinity, R.string.probe_rq_affinity_help,
        listOf(0L, 1L, 2L)),
    KernelOption("Io", "zram/mem_limit", R.string.probe_mem_limit, R.string.probe_mem_limit_help,
        listOf(0L, 536870912L, 1073741824L, 2147483648L, 4294967296L)),
    KernelOption("Io", "zram/mm_stat", R.string.probe_mm_stat, R.string.probe_mm_stat_help,
        listOf()),
    // Від 5.13 параметр лежить у debugfs, якщо його змонтовано.
    KernelOption("Cpu", "/proc/sys/kernel/sched_migration_cost_ns", R.string.probe_sched_migration_cost_ns, R.string.probe_sched_migration_cost_ns_help,
        listOf(100000L, 250000L, 500000L, 1000000L), otherPaths = listOf("/sys/kernel/debug/sched/migration_cost_ns")),
    // Від 5.9: без цієї межі кожна RT-задача просить найвищу частоту.
    KernelOption("Cpu", "/proc/sys/kernel/sched_util_clamp_min_rt_default", R.string.probe_rt_min, R.string.probe_rt_min_help,
        listOf(0L, 128L, 256L, 512L, 1024L)),
    // Android 5.10+ і деякі збірки 4.19: 1, 2 або 4 — це 32, 16 або 8 мс. Інші числа ядро відхиляє.
    KernelOption("Cpu", "/proc/sys/kernel/sched_pelt_multiplier", R.string.probe_pelt, R.string.probe_pelt_help,
        listOf(1L, 2L, 4L), probeWrite = true),
    // Snapdragon: до 4.14 параметр модуля, від 4.19 — окремий каталог, від 5.10 — WALT.
    KernelOption("Cpu", "/sys/module/cpu_boost/parameters/input_boost_ms", R.string.probe_input_boost, R.string.probe_input_boost_help,
        listOf(0L, 40L, 80L, 120L, 200L), otherPaths = listOf(
            "/sys/devices/system/cpu/cpu_boost/input_boost_ms", "/proc/sys/walt/input_boost/input_boost_ms"
        )),
    KernelOption("Tasks", "/dev/cpuctl/dex2oat/cpu.uclamp.min", R.string.probe_dex_min, R.string.probe_dex_min_help,
        listOf(0L, 5L, 10L, 15L)),
    KernelOption("Tasks", "/dev/cpuctl/foreground/cpu.uclamp.max", R.string.probe_cpu_uclamp_max, R.string.probe_cpu_uclamp_max_help,
        listOf(60L, 75L, 90L, 100L)),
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
        listOf(212992L, 524288L, 1048576L, 2097152L, 4194304L))
)
