package com.craftforge.app.util

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StockValuesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val prefs by lazy { RuntimeEnvironment.getApplication().getSharedPreferences("stock-test", Context.MODE_PRIVATE) }
    private var boot: String? = "boot-1"
    private fun open() = StockValues(prefs, { boot }).also { stock ->
        RootManager.beforeWrite = { path, current -> stock.remember(path, current) }
    }

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() {
        RootManager.beforeWrite = null
        RootManager.resetForTests(emptyList())
    }

    @Test
    fun boundsAreRestoredWithoutCrossing() {
        val min = node("scaling_min_freq", "900").path
        val max = node("scaling_max_freq", "1200").path
        val up = listOf(min to "1500", max to "2000")
        val down = listOf(max to "600", min to "300")
        assertEquals(up.reversed(), orderedRestore(up))
        assertEquals(down.reversed(), orderedRestore(down))
    }

    @Test
    fun `limits of adreno without devfreq are restored without crossing`() {
        val min = node("min_clock_mhz", "390").path
        val max = node("max_clock_mhz", "902").path
        val up = listOf(min to "1000", max to "1200")
        assertEquals(up.reversed(), orderedRestore(up))
    }

    private fun node(name: String, value: String) = File(tmp.root, name).apply { writeText(value) }
    private fun StockValues.restoreNow() = runBlocking { restore() }

    @Test
    fun `the first value is restored after several changes`() {
        val stock = open()
        val swappiness = node("swappiness", "60")
        val scheduler = node("scheduler", "mq-deadline [none] bfq")
        RootManager.writeNode(swappiness.path, "100")
        RootManager.writeNode(swappiness.path, "30")
        RootManager.writeNode(scheduler.path, "bfq")

        assertEquals(StockValues.Restored(2, 0), stock.restoreNow())
        assertEquals("60", swappiness.readText())
        assertEquals("none", scheduler.readText())
        assertEquals(StockValues.Restored(0, 0), stock.restoreNow())
    }

    @Test
    fun `values survive an app restart but not a reboot`() {
        open()
        val file = node("a", "1")
        RootManager.writeNode(file.path, "2")
        assertEquals(1, open().restoreNow().restored)
        assertEquals("1", file.readText())

        RootManager.writeNode(file.path, "3")
        boot = "boot-2"
        assertEquals(0, open().restoreNow().restored)
        assertEquals("3", file.readText())
    }

    @Test
    fun `frequency limits return to the edges of the table`() {
        val stock = open()
        val min = node("min", "900")
        // Нагрів тимчасово знизив межу: запам'ятати треба не її.
        val max = node("max", "1200")
        val table = listOf(300L, 900L, 1200L, 2400L)
        RootManager.writeFrequency(FreqWrite(isMax = true, value = 1200), min.path, max.path, table)
        RootManager.writeFrequency(FreqWrite(isMax = false, value = 1200), min.path, max.path, table)

        assertTrue(stock.restoreNow().failed == 0)
        assertEquals(listOf("300", "2400"), listOf(min.readText(), max.readText()))
    }

    @Test
    fun `limit held lower by the thermal protection is still restored`() {
        // Вузол, що відкидає запис так само, як це робить чинна теплова межа.
        RootManager.resetForTests(listOf(createFakeSu(tmp.root, "printf() { [ \"\$2\" = 2400 ] && builtin printf 1800 || builtin printf \"\$@\"; }; export -f printf")))
        val stock = open()
        val max = node("scaling_max_freq", "1000")
        stock.remember(max.path, "2400")
        assertEquals(StockValues.Restored(1, 0), stock.restoreNow())
        assertEquals("1800", max.readText())
    }

    @Test
    fun `adreno limit held lower by the thermal protection is still restored`() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.root, "printf() { [ \"\$2\" = 1200 ] && builtin printf 902 || builtin printf \"\$@\"; }; export -f printf")))
        val stock = open()
        val max = node("max_clock_mhz", "390")
        stock.remember(max.path, "1200")
        assertEquals(StockValues.Restored(1, 0), stock.restoreNow())
        assertEquals("902", max.readText())
    }

    @Test
    fun `unchanged and vanished nodes do not count as failures`() {
        val stock = open()
        RootManager.writeNode(node("same", "1").path, "1")
        val gone = node("gone", "1")
        RootManager.writeNode(gone.path, "2")
        gone.delete()
        assertEquals(StockValues.Restored(1, 0), stock.restoreNow())
    }

    @Test
    fun `boot id that was unavailable at first is read again`() {
        boot = null
        val stock = open()
        val file = node("late", "1")
        stock.remember(file.path, "9")
        boot = "boot-1"
        RootManager.writeNode(file.path, "2")
        assertEquals(1, stock.restoreNow().restored)
        assertEquals("1", file.readText())
    }
}
