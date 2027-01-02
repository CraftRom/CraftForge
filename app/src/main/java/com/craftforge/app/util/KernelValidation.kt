package com.craftforge.app.util

internal object KernelValidation {
    private val ranges = mapOf(
        "swappiness" to 0..200, "memory.swappiness" to 0..200, "page-cluster" to 0..5, "vfs_cache_pressure" to 0..500,
        "watermark_scale_factor" to 1..200, "dirty_ratio" to 1..50, "dirty_background_ratio" to 1..30,
        "dirty_expire_centisecs" to 100..30000, "dirty_writeback_centisecs" to 10..6000,
        "read_ahead_kb" to 0..8192, "nr_requests" to 4..4096, "add_random" to 0..1, "iostats" to 0..1,
        "tcp_ecn" to 0..2, "tcp_window_scaling" to 0..1, "disable_ipv6" to 0..1
    )

    /**
     * До 5.8 ядро приймає swappiness лише до 100. Деякі виробники підняли межу й на старших ядрах; тоді
     * поточне значення зазвичай уже більше за 100.
     */
    fun maxSwappiness(release: String?, current: Int?): Int {
        val isOld = NodeValues.kernelBefore(release, 5, 8) == true
        return if (isOld && (current ?: 0) <= 100) 100 else 200
    }

    /** One shared interactive target must be valid on every active policy. */
    fun commonFrequencies(tables: List<List<Long>>): List<Long> =
        tables.firstOrNull().orEmpty().distinct().filter { hz -> hz > 0 && tables.all { hz in it } }

    fun frequencies(table: List<Long>, min: Long?, max: Long?): Boolean =
        listOfNotNull(min, max).all { it > 0 && (table.isEmpty() || it in table) } &&
            (min == null || max == null || min <= max)

    fun share(raw: String?, scale: Int): Double? =
        if (raw == "max") scale.toDouble() else raw?.toDoubleOrNull()?.takeIf { it in 0.0..scale.toDouble() }

    /** Convert a UI percentage to the vendor scale only with explicit evidence. */
    fun scale(path: String): Int {
        val high = RootManager.readNode(path.substringBeforeLast('.') + ".max", true)?.toIntOrNull()
        return if (high != null && high in 101..1024) 1024 else 100
    }

    fun target(path: String, value: String, read: (String) -> String? = { RootManager.readNode(it, true) }): String? {
        val leaf = path.substringAfterLast('/')
        val dir = path.substringBeforeLast('/')
        val n = value.toIntOrNull()
        ranges[leaf]?.let { if (n == null || n !in it) return null }
        val option = kernelOptions.firstOrNull { it.covers(path) }
        fun tokens(file: String) = NodeValues.options(read(file).orEmpty())
        if (option != null && value !in (option.choicesOf?.invoke(path) ?: option.table?.let { tokens("$dir/$it") } ?: option.values)) return null
        when (leaf) {
            "scheduler", "power_policy" -> if (value !in tokens(path)) return null
            "tcp_congestion_control" -> if (value !in tokens("$dir/tcp_available_congestion_control")) return null
            "tcp_fastopen" -> {
                val old = read(path)?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
                if (n == null || n !in 0..3) return null
                return ((old and 3.inv()) or n).toString()
            }
            "enabled" -> when {
                path.endsWith("/lru_gen/enabled") -> if (value !in listOf("y", "n", "0", "1")) return null
                path.endsWith("/transparent_hugepage/enabled") -> if (value !in tokens(path)) return null
            }
            // Governor виробника (`qcom-cpu-lpm`) знає про сон цілих кластерів, тож його не замінюємо.
            "current_governor" -> if (read(path) !in option?.values.orEmpty() || value !in tokens("$dir/available_governors")) return null
            "dirty_ratio", "dirty_background_ratio" -> {
                val bg = leaf == "dirty_background_ratio"
                val other = if (bg) "dirty_ratio" else "dirty_background_ratio"
                val peer = read("$dir/$other")?.toIntOrNull() ?: return null
                if (peer <= 0 || n == null || (if (bg) n >= peer else n <= peer)) return null
                if (read(path)?.toIntOrNull() == 0) return null // preserve byte mode
            }
            "min_free_kbytes", "extra_free_kbytes" -> {
                val total = read(dir.removeSuffix("/sys/vm") + "/meminfo")?.lineSequence()
                    ?.firstOrNull { it.startsWith("MemTotal:") }?.let(NodeValues::options)?.getOrNull(1)?.toLongOrNull() ?: return null
                val reserve = value.toLong()
                if (leaf == "min_free_kbytes" && reserve !in total / 256..total / 32) return null
                if (leaf == "extra_free_kbytes" && reserve > total / 128) return null
            }
            "mem_limit" -> {
                val root = dir.substringBeforeLast("/sys/block/")
                if (ZramManager.active(read("$root/proc/swaps"))?.name != dir.substringAfterLast('/')) return null
                // До появи mm_stat у 4.1 драйвер показував витрати пам'яті окремим вузлом.
                val stats = read("$dir/mm_stat")
                val pool = if (stats == null) read("$dir/mem_used_total")?.trim() else NodeValues.options(stats).getOrNull(2)
                val used = pool?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
                val size = read("$dir/disksize")?.toLongOrNull() ?: return null
                val cap = value.toLong()
                if (cap != 0L && (cap - 67108864 < used || cap !in size / 2..size)) return null
            }
            "cpu.uclamp.min", "cpu.uclamp.max" -> {
                if (dir.substringAfterLast('/') !in listOf("foreground", "top-app", "background", "system-background", "dex2oat")) return null
                val min = leaf.endsWith(".min")
                val high = read("$dir/cpu.uclamp.max")
                val scale = if ((high?.toIntOrNull() ?: 0) in 101..1024) 1024 else 100
                val peer = share(if (min) high else read("$dir/cpu.uclamp.min"), scale) ?: return null
                if (n == null || n !in 0..100) return null
                val raw = (n * scale + 50) / 100
                if (if (min) raw > peer else raw < peer) return null
                return raw.toString()
            }
            "cpus", "cpuset.cpus" -> {
                if (dir.substringAfterLast('/') !in listOf("foreground", "background", "system-background", "restricted")) return null
                val cpu = dir.substringBeforeLast("/dev/cpuset/") + "/sys/devices/system/cpu"
                val ids = NodeValues.parseCpuList(value)
                val present = read("$cpu/present")?.let(NodeValues::parseCpuList)
                val online = NodeValues.parseCpuList(read("$cpu/online").orEmpty())
                if (ids.isEmpty() || !(present ?: online).containsAll(ids) || ids.none { it in online }) return null
                return NodeValues.formatCpuList(ids)
            }
        }
        return value
    }
}
