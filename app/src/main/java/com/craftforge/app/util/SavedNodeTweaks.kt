package com.craftforge.app.util

import android.content.SharedPreferences

/** Збережені твіки сховища, пам'яті та мережі: прості записи у вузли, без окремої логіки. */
class SavedNodeTweaks internal constructor(private val root: String) {

    /** Один результат на кожен збережений твік, щоб служба чесно показала, що не застосувалося. */
    fun apply(prefs: SharedPreferences, onRejected: (String) -> Unit = {}): List<RootManager.CmdResult> {
        return entries(prefs).map {
            val result = writeToNodes(it.name, it.paths, it.value)
            // Чи дозволить ядро цю межу, залежить від того, скільки ZRAM зайнято саме зараз.
            if (result.isRejected && !it.name.endsWith("/mem_limit")) onRejected(it.key)
            result
        }
    }

    /** Вузли, за якими стежить служба. */
    fun targets(prefs: SharedPreferences): List<NodeTarget> = entries(prefs).flatMap { entry ->
        // Груп пам'яті на новіших системах немає: рахувати їх серед тих, за якими стежимо, не можна.
        entry.paths.filterNot { "/dev/memcg/" in it && !RootManager.nodeExists(it) }.mapNotNull { path ->
            val value = if ("cpu.uclamp." in path) KernelValidation.target(path, entry.value) else entry.value
            value?.let { NodeTarget(TweakGroup.NODES, path, it) }
        }
    }

    private data class Entry(val key: String, val name: String, val paths: List<String>, val value: String)


    private fun entries(prefs: SharedPreferences): List<Entry> {
        fun saved(key: String) = prefs.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }

        var disk: DataDisk? = null
        val queue = QUEUE_TWEAKS.mapNotNull { (key, leaf) ->
            val value = saved(key) ?: return@mapNotNull null
            if (disk == null) disk = DataDisk.detect(root)
            Entry(key, leaf, disk?.devicesFor(leaf).orEmpty().map { "$root/sys/block/$it/queue/$leaf" }, value)
        }
        val nodes = NODE_TWEAKS.mapNotNull { (key, paths) ->
            saved(key)?.let { Entry(key, paths.first(), paths.map { path -> root + path }, it) }
        }
        val extra = kernelOptions.filterNot { it.readOnly }.mapNotNull { option ->
            saved(option.key)?.let { Entry(option.key, option.path, option.paths(root), it) }
        }
        val ratio = nodes.find { it.name.endsWith("/dirty_ratio") }?.value?.toIntOrNull()
        val background = nodes.find { it.name.endsWith("/dirty_background_ratio") }
        val ordered = if (ratio != null && background != null &&
            (RootManager.readNode(background.paths.first(), true)?.toIntOrNull() ?: 0) >= ratio
        ) nodes.sortedBy { it != background } else nodes
        return queue + ordered + extra
    }

    /** Планувальник перемикається раніше в цьому ж наборі, і разом із ним з'являються та зникають його вузли. */
    private fun writeToNodes(name: String, paths: List<String>, value: String): RootManager.CmdResult {
        val found = paths.filter { RootManager.nodeExists(it, forceRefresh = name.startsWith(IO_SCHEDULER_NODES)) }
        val existing = if (name.startsWith("/dev/cpuset/")) {
            listOfNotNull(found.firstOrNull { RootManager.nodeWritable(it, true) } ?: found.firstOrNull())
        } else found
        if (existing.isEmpty()) return failure(name, "node_missing")
        val results = RootManager.writeGroup(existing.map { it to value })
        return results.firstOrNull { !it.ok } ?: results.first()
    }

    private fun failure(node: String, reason: String) = RootManager.CmdResult(-1, "", reason, used = node)

    companion object {
        val default = SavedNodeTweaks(root = "")

        internal val nodeKeys: Set<String> get() = NODE_TWEAKS.map { it.first }.toSet()

        fun nodesOf(key: String): List<String> = NODE_TWEAKS.firstOrNull { it.first == key }?.second.orEmpty()

        private val QUEUE_TWEAKS = listOf(
            "saved_scheduler" to "scheduler",
            "saved_readahead" to DataDisk.READ_AHEAD,
            "saved_nr_requests" to "nr_requests",
            "saved_add_random" to "add_random",
            "saved_iostats" to "iostats"
        )

        private val NODE_TWEAKS = listOf(
            // Групи пам'яті cgroup v1 мають власне значення: нові застосунки успадковують його від `apps`, а не від загального.
            "saved_swappiness" to listOf("/proc/sys/vm/swappiness", "/dev/memcg/apps/memory.swappiness", "/dev/memcg/system/memory.swappiness"),
            "saved_page_cluster" to listOf("/proc/sys/vm/page-cluster"),
            "saved_vfs" to listOf("/proc/sys/vm/vfs_cache_pressure"),
            "saved_mglru" to listOf("/sys/kernel/mm/lru_gen/enabled"),
            "saved_watermark_scale" to listOf("/proc/sys/vm/watermark_scale_factor"),
            "saved_dirty_ratio" to listOf("/proc/sys/vm/dirty_ratio"),
            "saved_dirty_bg_ratio" to listOf("/proc/sys/vm/dirty_background_ratio"),
            "saved_dirty_expire" to listOf("/proc/sys/vm/dirty_expire_centisecs"),
            "saved_dirty_writeback" to listOf("/proc/sys/vm/dirty_writeback_centisecs"),
            "saved_uclamp_top_min" to listOf("/dev/cpuctl/top-app/cpu.uclamp.min"),
            "saved_uclamp_fg_min" to listOf("/dev/cpuctl/foreground/cpu.uclamp.min"),
            "saved_uclamp_bg_max" to listOf("/dev/cpuctl/background/cpu.uclamp.max"),
            "saved_cpuset_fg" to listOf("/dev/cpuset/foreground/cpus", "/dev/cpuset/foreground/cpuset.cpus"),
            "saved_cpuset_bg" to listOf("/dev/cpuset/background/cpus", "/dev/cpuset/background/cpuset.cpus"),
            "saved_cpuset_sysbg" to listOf("/dev/cpuset/system-background/cpus", "/dev/cpuset/system-background/cpuset.cpus"),
            "saved_cpuset_restricted" to listOf("/dev/cpuset/restricted/cpus", "/dev/cpuset/restricted/cpuset.cpus"),
            "saved_tcp" to listOf("/proc/sys/net/ipv4/tcp_congestion_control"),
            "saved_tcp_fastopen" to listOf("/proc/sys/net/ipv4/tcp_fastopen"),
            "saved_tcp_ecn" to listOf("/proc/sys/net/ipv4/tcp_ecn"),
            "saved_tcp_window" to listOf("/proc/sys/net/ipv4/tcp_window_scaling"),
            "saved_disable_ipv6" to listOf(
                "/proc/sys/net/ipv6/conf/all/disable_ipv6",
                "/proc/sys/net/ipv6/conf/default/disable_ipv6"
            )
        )
    }
}
