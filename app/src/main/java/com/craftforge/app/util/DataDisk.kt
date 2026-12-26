package com.craftforge.app.util

/**
 * Накопичувач, на якому лежить /data. Назва залежить від пристрою: на UFS розділи розкладено по кількох
 * LUN (sda, sdc, ...), а поверх них працюють шари dm від шифрування.
 *
 * @param layers шари device-mapper між файловою системою та диском.
 */
data class DataDisk(val name: String, val layers: List<String>) {

    val type: String
        get() = when {
            name.startsWith("sd") -> "UFS"
            name.startsWith("mmcblk") -> "eMMC"
            name.startsWith("nvme") -> "NVMe"
            else -> "—"
        }

    /**
     * Пристрої, чергу яких треба змінити. Упереджене читання ядро бере від верхнього шару, на якому
     * змонтовано файлову систему, решту параметрів — від самого диска.
     */
    fun devicesFor(leaf: String): List<String> = if (leaf == READ_AHEAD) listOf(name) + layers else listOf(name)

    companion object {
        const val READ_AHEAD = "read_ahead_kb"

        fun detect(root: String = ""): DataDisk? {
            val base = RootManager.shellQuote(root)
            val found = RootManager.execRoot(
                """
                R=$base; d=
                while read -r dev dir rest; do case "${'$'}dir ${'$'}dev" in "/data /dev/"*) d=${'$'}dev; break;; esac; done < "${'$'}R/proc/mounts"
                [ -n "${'$'}d" ] || d=/dev/block/by-name/userdata
                [ -e "${'$'}R${'$'}d" ] || exit 1
                n=${'$'}(readlink -f "${'$'}R${'$'}d") || exit 1
                n=${'$'}{n##*/}; i=0
                while [ ${'$'}i -lt 8 ]; do
                  case "${'$'}n" in dm-*) ;; *) break;; esac
                  set -- "${'$'}R/sys/block/${'$'}n/slaves/"*
                  [ "${'$'}#" -eq 1 ] && [ -e "${'$'}1" ] || exit 1
                  echo "layer ${'$'}n"; n=${'$'}{1##*/}; i=${'$'}((i+1))
                done
                p=${'$'}(readlink -f "${'$'}R/sys/class/block/${'$'}n")
                [ -f "${'$'}p/partition" ] && { p=${'$'}{p%/*}; n=${'$'}{p##*/}; }
                [ -d "${'$'}R/sys/block/${'$'}n/queue" ] && echo "disk ${'$'}n"
                """.trimIndent()
            )
            if (!found.ok) return null
            val lines = found.out.lines()
            val disk = lines.singleOrNull { it.startsWith("disk ") }?.removePrefix("disk ") ?: return null
            val layers = lines.filter { it.startsWith("layer ") }.map { it.removePrefix("layer ") }
            if (!PHYSICAL.matches(disk) || layers.any { !MAPPER.matches(it) } || layers.distinct() != layers) return null
            return DataDisk(disk, layers)
        }

        private val PHYSICAL = Regex("sd[a-z]+|mmcblk[0-9]+|nvme[0-9]+n[0-9]+")
        private val MAPPER = Regex("dm-[0-9]+")

        /** A cached UI path or Stock snapshot can outlive a device-mapper mapping. */
        fun ownsQueue(path: String): Boolean {
            val root = path.substringBeforeLast("/sys/block/")
            val disk = detect(root) ?: return false
            val leaf = path.substringAfterLast('/')
            return disk.devicesFor(leaf).any { path == "$root/sys/block/$it/queue/$leaf" }
        }
    }
}
