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
                n=${'$'}(readlink -f "${'$'}R${'$'}d"); n=${'$'}{n##*/}; i=0
                while [ ${'$'}i -lt 8 ]; do
                  s=${'$'}(ls "${'$'}R/sys/block/${'$'}n/slaves" 2>/dev/null | head -n 1); [ -n "${'$'}s" ] || break
                  echo "layer ${'$'}n"; n=${'$'}s; i=${'$'}((i+1))
                done
                p=${'$'}(readlink -f "${'$'}R/sys/class/block/${'$'}n")
                [ -f "${'$'}p/partition" ] && { p=${'$'}{p%/*}; n=${'$'}{p##*/}; }
                [ -d "${'$'}R/sys/block/${'$'}n/queue" ] && echo "disk ${'$'}n"
                """.trimIndent()
            ).out.lines()

            val disk = found.firstOrNull { it.startsWith("disk ") }?.removePrefix("disk ")
            if (disk != null) return DataDisk(disk, found.filter { it.startsWith("layer ") }.map { it.removePrefix("layer ") })
            return FALLBACK.firstOrNull { RootManager.nodeExists("$root/sys/block/$it/queue/scheduler") }?.let { DataDisk(it, emptyList()) }
        }

        private val FALLBACK = listOf("sda", "mmcblk0", "nvme0n1")
    }
}
