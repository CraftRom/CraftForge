package com.craftforge.app.util

import androidx.annotation.StringRes
import com.craftforge.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Support { AVAILABLE, READ_ONLY, MISSING, UNVERIFIED, PROTECTED }

/** @param node вузол, за яким це визначено; у відсутнього твіка — null. */
data class Feature(@param:StringRes val title: Int, val support: Support, val node: String?, val needsGovernor: Boolean = false)

data class FeatureGroup(@param:StringRes val title: Int, val features: List<Feature>)

/** Пояснює, чому на цьому телефоні немає певного твіка: вузла не існує чи він лише для читання. */
class FeatureSupport internal constructor(private val root: String) {

    suspend fun check(): List<FeatureGroup> = withContext(Dispatchers.IO) { listOf(cpu(), tasks(), gpu(), storage(), network()) }

    private fun feature(@StringRes title: Int, vararg paths: String?): Feature = feature(title, paths.toList())

    /** Працює перший доступний для запису вузол, так само як у самих твіках. */
    private fun feature(@StringRes title: Int, paths: List<String?>, needsGovernor: Boolean = false): Feature {
        val nodes = paths.filterNotNull()
        nodes.firstOrNull { RootManager.nodeWritable(it) }?.let { return Feature(title, Support.AVAILABLE, shown(it)) }
        nodes.firstOrNull { RootManager.nodeExists(it) }?.let { return Feature(title, Support.READ_ONLY, shown(it)) }
        return Feature(title, Support.MISSING, null, needsGovernor)
    }

    private fun shown(path: String) = path.removePrefix(root)

    private suspend fun cpu(): FeatureGroup {
        val clusters = CpuTopology.detectCpuClusters()
        val tweaks = CPU_TITLES.map { (tweak, title) ->
            if (tweak == CpuTweak.THERMAL) {
                val path = tweak.nodes.map { root + it }.firstOrNull { RootManager.readNode(it) != null }
                return@map if (path == null) Feature(title, Support.MISSING, null)
                    else Feature(title, Support.READ_ONLY, shown(path))
            }
            if (tweak.dependsOnGovernor) return@map feature(title, tweak.activePaths(clusters, root), needsGovernor = true)
            feature(title, tweak.usableNodes(root).map { root + it }).let {
                // Від 6.7 цей вузол порожній і нічого не приймає, поки якийсь кластер працює не на schedutil.
                val isEmpty = tweak == CpuTweak.EAS && it.support == Support.AVAILABLE && RootManager.readNode(root + it.node) == null
                if (isEmpty) it.copy(support = Support.UNVERIFIED) else it
            }
        }
        return FeatureGroup(
            R.string.tweaks_cpu_config,
            listOf(
                feature(R.string.cpu_governor, clusters.map { it.govPath }),
                feature(R.string.common_max_frequency, clusters.map { it.maxFreqPath }),
                feature(R.string.support_core_switch, clusters.flatMap { it.cores }.map { it.onlinePath })
            ) + tweaks + extra("Cpu")
        )
    }

    private fun extra(group: String) = kernelOptions.filter { it.group == group && !it.isRepair }.map { option ->
        val paths = option.paths(root)
        val path = paths.firstOrNull { RootManager.nodeExists(it) } ?: return@map feature(option.title, paths)
        val raw = RootManager.readNode(path)
        val status = when {
            option.readOnly -> if (raw?.let(::compressionSummary) != null) Support.AVAILABLE else Support.UNVERIFIED
            !option.canWrite(path) -> Support.READ_ONLY
            raw == null || option.choicesFor(path).isEmpty() -> Support.UNVERIFIED
            else -> Support.AVAILABLE
        }
        Feature(option.title, status, shown(path))
    }

    private fun tasks() = FeatureGroup(R.string.tasks_title, TASK_TITLES.map { (key, title) -> saved(key, title) } +
        // schedtune є лише на старих ядрах; на новіших його замінив uclamp, тож «немає» тут нічого не пояснює.
        extra("Tasks").filterNot { it.support == Support.MISSING && it.title in STUNE_TITLES })

    private fun gpu(): FeatureGroup {
        val device = GpuController(root).detect()
        return FeatureGroup(
            R.string.tweaks_gpu_config,
            listOf(
                feature(R.string.gpu_governor, device?.governorPath),
                feature(R.string.common_max_frequency, device?.maxPath),
                feature(R.string.common_min_frequency, device?.minPath),
                feature(R.string.gpu_boost, device?.adrenoBoostPath),
                feature(R.string.gpu_idler, device?.adrenoIdlerPath),
                feature(R.string.gpu_idle_timer, device?.idleTimerPath),
                feature(R.string.gpu_power_policy, device?.powerPolicyPath)
            )
        )
    }

    private fun storage(): FeatureGroup {
        val disk = DataDisk.detect(root)
        fun queue(@StringRes title: Int, leaf: String) =
            feature(title, disk?.devicesFor(leaf).orEmpty().map { "$root/sys/block/$it/queue/$leaf" })
        return FeatureGroup(
            R.string.io_screen_title,
            listOf(
                queue(R.string.io_scheduler_title, "scheduler"),
                queue(R.string.io_readahead_title, DataDisk.READ_AHEAD),
                queue(R.string.io_queue_depth_title, "nr_requests"),
                queue(R.string.io_add_random_title, "add_random"),
                queue(R.string.io_iostats_title, "iostats"),
            ) + ZramManager.sysPath(root).let { sys ->
                val isProtected = sys != null && !ZramManager.canRebuild(sys)
                listOf(R.string.io_zram_title to "comp_algorithm", R.string.io_zram_size_title to "disksize", R.string.io_zram_recomp_title to "recomp_algorithm").map { (title, leaf) ->
                    if (isProtected) Feature(title, Support.PROTECTED, shown(sys)) else feature(title, sys?.let { "$it/$leaf" })
                }
            } + STORAGE_TITLES.map { (key, title) -> saved(key, title) } +
                // У кожного планувальника свої параметри, тож «немає» тут означає лише, що вибрано інший.
                extra("Io").filterNot { it.support == Support.MISSING && it.title in IO_SCHEDULER_TITLES }
        )
    }

    private fun network() = FeatureGroup(R.string.tweaks_net_config, NETWORK_TITLES.map { (key, title) -> saved(key, title) } + extra("Net"))

    private fun saved(key: String, @StringRes title: Int) = feature(title, SavedNodeTweaks.nodesOf(key).map { root + it })

    companion object {
        val default = FeatureSupport(root = "")

        internal val CPU_TITLES = mapOf(
            CpuTweak.EAS to R.string.cpu_eas,
            CpuTweak.SCHED_BOOST to R.string.cpu_sched_boost,
            CpuTweak.UP_MIGRATE to R.string.cpu_migrate,
            CpuTweak.EARLY_UP_MIGRATE to R.string.cpu_early_migrate,
            CpuTweak.GROUP_UP_MIGRATE to R.string.cpu_group_migrate,
            CpuTweak.INIT_TASK_UTIL to R.string.cpu_init_util,
            CpuTweak.AUTOGROUP to R.string.cpu_autogroup,
            CpuTweak.CAPACITY_MARGIN to R.string.cpu_capacity_margin,
            CpuTweak.SHARED_RATE_LIMIT to R.string.cpu_shared_rate,
            CpuTweak.DOWN_RATE_LIMIT to R.string.probe_down_rate,
            CpuTweak.UP_RATE_LIMIT to R.string.cpu_schedutil_rate,
            CpuTweak.INTERACTIVE_HISPEED to R.string.cpu_hispeed,
            CpuTweak.TOUCH_BOOST to R.string.cpu_touchboost,
            CpuTweak.THERMAL to R.string.cpu_thermal
        )

        internal val TASK_TITLES = linkedMapOf(
            "saved_uclamp_top_min" to R.string.tasks_top_min,
            "saved_uclamp_fg_min" to R.string.tasks_fg_min,
            "saved_uclamp_bg_max" to R.string.tasks_bg_max,
            "saved_cpuset_fg" to R.string.tasks_fg_cpus,
            "saved_cpuset_bg" to R.string.tasks_bg_cpus,
            "saved_cpuset_sysbg" to R.string.tasks_sysbg_cpus,
            "saved_cpuset_restricted" to R.string.tasks_restricted_cpus
        )

        internal val STUNE_TITLES = kernelOptions.filter { it.path.startsWith("/dev/stune/") }.map { it.title }.toSet()

        internal val IO_SCHEDULER_TITLES = kernelOptions.filter { it.path.startsWith(IO_SCHEDULER_NODES) }.map { it.title }.toSet()

        internal val STORAGE_TITLES = mapOf(
            "saved_swappiness" to R.string.io_zram_swappiness_title,
            "saved_page_cluster" to R.string.io_page_cluster_title,
            "saved_vfs" to R.string.io_vfs_title,
            "saved_mglru" to R.string.io_mglru_title,
            "saved_watermark_scale" to R.string.io_watermark_title,
            "saved_dirty_ratio" to R.string.io_dirty_ratio_title,
            "saved_dirty_bg_ratio" to R.string.io_dirty_bg_ratio_title,
            "saved_dirty_expire" to R.string.io_dirty_expire_title,
            "saved_dirty_writeback" to R.string.io_dirty_writeback_title
        )

        internal val NETWORK_TITLES = mapOf(
            "saved_tcp" to R.string.net_tcp,
            "saved_tcp_fastopen" to R.string.net_tfo,
            "saved_tcp_ecn" to R.string.net_ecn,
            "saved_tcp_window" to R.string.net_window,
            "saved_disable_ipv6" to R.string.net_ipv6_off
        )
    }
}
