package com.craftforge.app.util

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Redmi 8 (olive), ядро 4.19: значення зі справжнього звіту. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35, 37])
class OliveZramTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sys = "/sys/block/zram0"
    private open inner class Olive(var used: Long = 602216, var available: Long = 845296) : ZramBackend {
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
        runBlocking { ZramManager(kernel, swapOffPollMs = 1, onLog = { reasons += it }).applyCompressionAlgorithm("zstd") }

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

    private val gib = 1L shl 30

    @Test
    fun `size changes and keeps the algorithm`() {
        val changed = mutableListOf<Pair<String, String>>()
        val kernel = Olive()
        assertTrue(runBlocking { ZramManager(kernel) { path, before -> changed += path to before }.apply(ZramChoice(sizeBytes = 2 * gib)) }.ok)
        assertEquals("lz4", kernel.algorithm)
        assertEquals(2 * gib, kernel.size)
        assertEquals(listOf("$sys/disksize" to "1610612736"), changed)
    }

    @Test
    fun `a size that cannot work touches nothing`() {
        fun refuse(bytes: Long): String {
            val kernel = Olive()
            val result = runBlocking { ZramManager(kernel).apply(ZramChoice(sizeBytes = bytes)) }
            assertTrue(kernel.log.isEmpty())
            return result.err
        }
        assertEquals("smaller than what it holds", ZramManager.REASON_SIZE_IN_USE, refuse(gib / 2))
        assertTrue(ZramManager.isSwapTooFull(ZramManager.REASON_SIZE_IN_USE))
        assertEquals("from a phone with more memory", "invalid_disksize", refuse(16 * gib))
        assertEquals("invalid_disksize", refuse(0))
        assertEquals("invalid_disksize", refuse(4096))
    }

    @Test
    fun `offered sizes fit the phone and include the present one`() {
        fun offered(totalKb: Long, vararg known: Long?) = ZramManager.sizeOptions(totalKb, *known).map { it.toDouble() / gib }
        assertEquals(listOf(0.5, 1.0, 1.5, 2.0, 3.0, 4.0), offered(2896112, 1610612736, null))
        assertEquals(listOf(0.5, 1.0, 1.25, 1.5, 2.0, 3.0, 4.0, 6.0, 8.0), offered(7628936, 5 * gib / 4))
    }

    /** Окремі swapoff для алгоритму й розміру тривали б удвічі довше. */
    @Test
    fun `saved pair is applied and undone in one rebuild each`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val prefs = TweakPrefs.open(app)
        val kernel = Olive()
        val rebuilds = { kernel.log.count { it.startsWith("swapoff") } }
        val manager = ZramManager.default
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        try {
            lateinit var stock: StockValues
            ZramManager.default = ZramManager(kernel) { path, before -> stock.remember(path, before) }
            stock = StockValues(app.getSharedPreferences("olive", 0), { "boot" })
            StockValues.default = stock
            val pair = mapOf("saved_zram_comp" to "zstd", "saved_zram_size" to "${2 * gib}")
            assertEquals(TweakApplier.Summary(applied = 2, failed = 0, isZramRebuilt = true), TweakApplier.switchTo(prefs, pair))
            assertEquals("zstd" to 2 * gib, kernel.algorithm to kernel.size)
            assertEquals(1, rebuilds())

            // У новому наборі розміру немає, тож повертається заводський.
            TweakApplier.switchTo(prefs, mapOf("saved_zram_comp" to "lzo"))
            assertEquals("lzo" to 1610612736L, kernel.algorithm to kernel.size)
            assertEquals(2, rebuilds())

            // Невідомий ядру алгоритм не скасовує розміру.
            assertEquals(TweakApplier.Summary(applied = 1, failed = 1, isZramRebuilt = true), TweakApplier.switchTo(prefs, pair + ("saved_zram_comp" to "lz4hc")))
            assertEquals("lz4" to 2 * gib, kernel.algorithm to kernel.size)
            assertEquals(mapOf("saved_zram_size" to "${2 * gib}"), TweakPrefs.saved(prefs))

            // Профіль із новішого телефона: повторного стиснення це ядро не вміє, але решта застосовується.
            assertEquals(2, TweakApplier.switchTo(prefs, pair + ("saved_zram_recomp" to "zstd")).applied)
            assertEquals("zstd" to 2 * gib, kernel.algorithm to kernel.size)
            assertEquals(pair, TweakPrefs.saved(prefs))
            assertEquals(4, rebuilds())

            TweakApplier.switchTo(prefs, emptyMap())
            assertEquals("lz4" to 1610612736L, kernel.algorithm to kernel.size)
            assertEquals(5, rebuilds())
        } finally {
            StockValues.default = null
            ZramManager.default = manager
            RootManager.resetForTests(emptyList())
        }
    }

    /** Кешовані застосунки закриваємо лише тоді, коли без цього довелося б відмовити. */
    @Test
    fun `cached apps are closed only when memory is short`() {
        var closed = 0
        fun kernel(available: Long) = object : Olive(available = available) {
            override fun closeCached() { closed++; used = 300_000; this.available += 250_000 }
        }
        assertTrue(change(kernel(845_296)).ok)
        assertEquals(0, closed)
        assertTrue(change(kernel(400_000)).ok)
        assertEquals(1, closed)
        assertEquals(ZramManager.REASON_LOW_MEMORY, change(kernel(20_000)).err)
    }

    @Test
    fun `pages are read back before swapoff and the time is logged`() {
        val log = mutableListOf<String>()
        val kernel = object : Olive() {
            override fun readBack(timeoutSec: Long) { this.log += "read back"; used = 12_000 }
        }
        assertTrue(change(kernel, log).ok)
        assertEquals(listOf("read back", "swapoff '/dev/block/zram0'"), kernel.log.take(2))
        assertTrue("$log", log.single().startsWith("zstd, 1610612736 bytes: swap 602216 -> 12000 kB in "))
        // Майже порожній ZRAM швидше звільнить сам swapoff.
        assertTrue(change(object : Olive(used = 5_000) { override fun readBack(timeoutSec: Long) = throw AssertionError() }).ok)
    }

    @Test
    fun `progress follows the data that is left`() {
        val shown = mutableListOf<Int>()
        val kernel = object : Olive() {
            override fun readBack(timeoutSec: Long) { used = 301_108; Thread.sleep(1_200) }
        }
        runBlocking { ZramManager(kernel).apply(ZramChoice("zstd")) { _, percent -> shown += percent } }
        assertTrue("$shown", 46 in shown)
        assertEquals(shown.sorted(), shown)
    }
}
