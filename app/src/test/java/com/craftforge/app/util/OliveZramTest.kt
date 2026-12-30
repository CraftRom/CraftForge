package com.craftforge.app.util

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Redmi 8 (olive), ядро 4.19: значення зі справжнього звіту. */
class OliveZramTest {
    private val sys = "/sys/block/zram0"
    private inner class Olive(var used: Long = 602216, val available: Long = 845296) : ZramBackend {
        var algorithm = "lz4"; var size = 1610612736L; var on = true; var priority = 32758
        val log = mutableListOf<String>()
        override fun exists(path: String) = path in setOf("/dev/block/zram0", "$sys/mem_limit", "$sys/max_comp_streams")
        override fun read(path: String): String? = when (path) {
            "$sys/comp_algorithm" -> listOf("lzo", "lz4", "zstd").joinToString(" ") { if (it == algorithm) "[$it]" else it } + " "
            "$sys/disksize" -> "$size"
            "$sys/max_comp_streams" -> "8"
            "/sys/devices/system/cpu/online" -> "0-7"
            "$sys/mm_stat" -> "606363648 183897667 193220608        0 204914688    10646    25200     6319        0        0"
            "/proc/meminfo" -> "MemTotal:        2896112 kB\nMemFree:          152620 kB\nMemAvailable:     $available kB"
            "/proc/swaps" -> "Filename\t\t\t\tType\t\tSize\tUsed\tPriority\n" + if (on) "/dev/block/zram0                        partition\t1572860\t$used\t$priority" else ""
            else -> null
        }
        override fun write(path: String, value: String): RootManager.CmdResult {
            log += "$path=$value"
            when (path) { "$sys/reset" -> size = 0; "$sys/comp_algorithm" -> algorithm = value; "$sys/disksize" -> size = value.toLong() }
            return RootManager.CmdResult(0, "", "")
        }
        override fun exec(cmd: String, timeoutSec: Long): RootManager.CmdResult {
            log += cmd
            if (cmd.startsWith("swapoff")) on = false
            if (cmd.startsWith("swapon")) { on = true; used = 0 }
            return RootManager.CmdResult(0, "", "")
        }
    }

    private fun change(kernel: Olive, reasons: MutableList<String> = mutableListOf()) =
        runBlocking { ZramManager(kernel, onRefused = { reasons += it }).applyCompressionAlgorithm("zstd") }

    @Test
    fun `algorithm changes and keeps the size and the priority`() {
        val kernel = Olive()
        assertTrue(change(kernel).ok)
        assertEquals("zstd", kernel.algorithm)
        assertEquals(1610612736L, kernel.size)
        assertEquals("swapon -p 32758 '/dev/block/zram0'", kernel.log.last())
    }

    /** На телефоні з 3 ГБ саме цих мегабайтів і бракує. */
    @Test
    fun `memory of the compressed copies is counted as half free`() {
        assertTrue(change(Olive(used = 602_216, available = 602_216)).ok)
        val reasons = mutableListOf<String>()
        val kernel = Olive(used = 602_216, available = 560_000)
        assertEquals(ZramManager.REASON_LOW_MEMORY, change(kernel, reasons).err)
        assertTrue(kernel.log.isEmpty())
        assertEquals(listOf("zstd refused: not_enough_free_memory (swap used 602216 kB, pool 188692 kB, available 560000 kB)"), reasons)
    }
}
