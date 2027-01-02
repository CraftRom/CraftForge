package com.craftforge.app.util

/**
 * @param isLocked розмір і алгоритм не чіпаємо: ними керує система, або на диск уже виписано частину даних.
 * @param isHardware стискає окрема мікросхема: програмні алгоритми лише навантажили б процесор.
 * @param dedup null, якщо ядро так не вміє; [secondary] — так само.
 */
data class ZramTraits(
    val algorithm: String,
    val algorithms: List<String>,
    val sizeBytes: Long,
    val dedup: Boolean? = null,
    val secondary: String? = null,
    val isLocked: Boolean = false,
    val isHardware: Boolean = false
)

/**
 * Те, від чого залежать схеми налаштувань. Версія ядра лише підказує: що воно вміє насправді, видно з вузлів.
 *
 * @param disk `UFS`, `eMMC` або `NVMe`; null, якщо накопичувач не визначено.
 * @param clusters від найощаднішого.
 * @param hasExtraFree виробник уже тримає додатковий запас пам'яті понад звичайні межі.
 * @param parkedCores скільки швидких ядер типово не паркується; null, якщо ядро паркувати не вміє.
 * @param boostFormat що показує вузол частоти прискорення від дотику.
 */
data class DeviceTraits(
    val ramKb: Long,
    val kernel: String? = null,
    val disk: String? = null,
    val zram: ZramTraits? = null,
    val onlyZram: Boolean = false,
    val clusters: List<CpuPolicy> = emptyList(),
    val hasExtraFree: Boolean = false,
    val parkedCores: Int? = null,
    val boostFormat: String? = null
) {
    /** Скільки пам'яті пишуть на коробці: ядро показує менше, бо частину забирає собі. */
    val ramGb: Int get() = RAM_TIERS.firstOrNull { ramKb <= it * KB_PER_GB } ?: RAM_TIERS.last()

    companion object {
        private val RAM_TIERS = listOf(2, 3, 4, 6, 8, 12, 16)
        private const val KB_PER_GB = 1_048_576L

        /** @return null, якщо не вдалося прочитати навіть обсяг пам'яті. Викликати поза головним потоком. */
        fun detect(
            root: String = "", kernel: String? = System.getProperty("os.version"),
            isManaged: () -> Boolean = Mmd::isManaging, original: (String) -> String? = { StockValues.default?.original(it) }
        ): DeviceTraits? {
            fun read(path: String) = RootManager.readNode(root + path, forceRefresh = true)?.trim()
            val ram = read("/proc/meminfo")?.lineSequence()?.firstOrNull { it.startsWith("MemTotal:") }
                ?.let(NodeValues::options)?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            val clusters = cpuPolicies(root)
            val parking = kernelOptions.first { it.path == CORE_CTL_MIN }.paths(root).firstOrNull()
            return DeviceTraits(
                ramKb = ram,
                kernel = kernel,
                disk = DataDisk.detect(root)?.type?.takeIf { it != "—" },
                zram = zram(root, isManaged),
                onlyZram = onlyZram(root),
                clusters = clusters,
                hasExtraFree = (read("/proc/sys/vm/extra_free_kbytes")?.toLongOrNull() ?: 0) > 0,
                parkedCores = parking?.let { original(it) ?: RootManager.readNode(it, forceRefresh = true) }?.trim()?.toIntOrNull(),
                boostFormat = kernelOptions.first { it.leaf == "input_boost_freq" }.paths(root).firstOrNull()?.let { RootManager.readNode(it, forceRefresh = true) }
            )
        }

        private fun zram(root: String, isManaged: () -> Boolean): ZramTraits? {
            val sys = ZramManager.sysPath(root) ?: return null
            fun read(leaf: String) = if (RootManager.nodeExists("$sys/$leaf")) RootManager.readNode("$sys/$leaf", forceRefresh = true)?.trim() else null
            val raw = read("comp_algorithm") ?: return null
            val algorithm = ZramManager.parseCurrentAlgorithm(raw)
            val backing = read("backing_dev")
            return ZramTraits(
                algorithm = algorithm,
                algorithms = NodeValues.options(raw),
                sizeBytes = read("disksize")?.toLongOrNull()?.takeIf { it > 0 } ?: return null,
                dedup = NodeValues.toBooleanOrNull(read("use_dedup")).takeIf { RootManager.nodeWritable("$sys/use_dedup") },
                secondary = ZramManager.readSecondary(sys),
                isLocked = (backing != null && backing != "none") || !ZramManager.canRebuild(sys) || isManaged(),
                isHardware = algorithm in HARDWARE
            )
        }

        /** Google Tensor стискає окремим блоком Emerald Hill. */
        private val HARDWARE = setOf("lz77eh")
        private val ZRAM_DEVICE = Regex("/dev/(block/)?zram[0-9]+")

        internal fun onlyZram(root: String): Boolean {
            val swaps = RootManager.readNode("$root/proc/swaps", forceRefresh = true) ?: return false
            val rows = swaps.lineSequence().drop(1).filter { it.isNotBlank() }.toList()
            return rows.isNotEmpty() && rows.all { row ->
                val fields = NodeValues.options(row)
                fields.size >= 5 && fields[1] == "partition" && fields[0].matches(ZRAM_DEVICE) &&
                    (fields[2].toLongOrNull() ?: 0) > 0
            }
        }
    }
}
