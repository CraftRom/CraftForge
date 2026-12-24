package com.craftforge.app.util

import android.content.SharedPreferences

/** Збережені твіки сховища, пам'яті та мережі: прості записи у вузли, без окремої логіки. */
class SavedNodeTweaks internal constructor(private val root: String) {

    /** Один результат на кожен збережений твік, щоб служба чесно показала, що не застосувалося. */
    fun apply(prefs: SharedPreferences): List<RootManager.CmdResult> {
        fun saved(key: String) = prefs.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }

        val queue = QUEUE_TWEAKS.mapNotNull { (key, leaf) -> saved(key)?.let { writeToQueues(leaf, it) } }
        val nodes = NODE_TWEAKS.mapNotNull { (key, paths) -> saved(key)?.let { writeToNodes(paths, it) } }
        return queue + nodes
    }

    /**
     * Віртуальні пристрої (loop, zram, dm) часто не мають планувальника чи черги, тому їхні відмови
     * очікувані: твік застосовано, якщо його прийняв хоча б один пристрій.
     */
    private fun writeToQueues(leaf: String, value: String): RootManager.CmdResult {
        val result = RootManager.execRoot(
            "n=0; for p in ${RootManager.shellQuote("$root/sys/block")}/*/queue/$leaf; do " +
                "[ -w \"\$p\" ] && printf %s ${RootManager.shellQuote(value)} > \"\$p\" && n=\$((n+1)); " +
                "done 2>/dev/null; echo \$n",
            QUEUE_TIMEOUT_SEC
        )
        val accepted = result.out.toIntOrNull() ?: 0
        return if (result.ok && accepted > 0) result else failure(leaf, result.err.ifBlank { "rejected_by_all_devices" })
    }

    private fun writeToNodes(paths: List<String>, value: String): RootManager.CmdResult {
        val existing = paths.map { root + it }.filter { RootManager.nodeExists(it) }
        if (existing.isEmpty()) return failure(paths.first(), "node_missing")
        val results = RootManager.writeGroup(existing.map { it to value })
        return results.firstOrNull { !it.ok } ?: results.first()
    }

    private fun failure(node: String, reason: String) = RootManager.CmdResult(-1, "", reason, used = node)

    companion object {
        val default = SavedNodeTweaks(root = "")

        private const val QUEUE_TIMEOUT_SEC = 20L

        private val QUEUE_TWEAKS = listOf(
            "saved_scheduler" to "scheduler",
            "saved_readahead" to "read_ahead_kb",
            "saved_nr_requests" to "nr_requests",
            "saved_add_random" to "add_random",
            "saved_iostats" to "iostats"
        )

        private val NODE_TWEAKS = listOf(
            "saved_swappiness" to listOf("/proc/sys/vm/swappiness"),
            "saved_page_cluster" to listOf("/proc/sys/vm/page-cluster"),
            "saved_vfs" to listOf("/proc/sys/vm/vfs_cache_pressure"),
            "saved_mglru" to listOf("/sys/kernel/mm/lru_gen/enabled"),
            "saved_watermark_scale" to listOf("/proc/sys/vm/watermark_scale_factor"),
            "saved_dirty_ratio" to listOf("/proc/sys/vm/dirty_ratio"),
            "saved_dirty_bg_ratio" to listOf("/proc/sys/vm/dirty_background_ratio"),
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
