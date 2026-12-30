package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

/** Процес може зникнути між будь-якими двома записами на диск. Перевіряємо кожне таке місце. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InterruptedSwitchTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class Killed : Error()

    /** Дає виконати [left] записів, а далі «завершує процес». */
    private class Life(var left: Int = Int.MAX_VALUE) {
        fun step() { if (left-- <= 0) throw Killed() }
    }

    private class MortalPrefs(private val real: SharedPreferences, private val life: Life) : SharedPreferences by real {
        override fun edit(): SharedPreferences.Editor = Editor(real.edit())

        private inner class Editor(private val real: SharedPreferences.Editor) : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = apply { real.putString(key, value) }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { real.putStringSet(key, values) }
            override fun putInt(key: String, value: Int) = apply { real.putInt(key, value) }
            override fun putLong(key: String, value: Long) = apply { real.putLong(key, value) }
            override fun putFloat(key: String, value: Float) = apply { real.putFloat(key, value) }
            override fun putBoolean(key: String, value: Boolean) = apply { real.putBoolean(key, value) }
            override fun remove(key: String) = apply { real.remove(key) }
            override fun clear() = apply { real.clear() }
            override fun commit(): Boolean { life.step(); return real.commit() }
            /** Відкладений запис до диска не доходить. */
            override fun apply() = life.step()
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private fun file(name: String): SharedPreferences = app.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val tweaks = file("cut-tweaks")
    private val rules = file("cut-auto")
    private val journal = file("cut-trial")
    private val stock = file("cut-stock")

    private val own = mapOf("saved_test_a" to "own", "saved_test_b" to "own")
    private val night = mapOf("saved_test_a" to "night", "saved_test_c" to "night")
    private val game = mapOf("saved_test_a" to "game", "saved_test_d" to "game")
    private val manual = mapOf("saved_test_a" to "manual")
    private val atNight = AutoChoice(AutoTrigger.SCREEN_OFF, "night")
    private val inGame = AutoChoice(AutoTrigger.APP, "game")

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() {
        TweakTrial.default = null
        TweakApplier.bootCount = { 0 }
        StockValues.default = null
        ZramManager.default = ZramManager.system()
        RootManager.beforeWrite = null
        RootManager.onChange = null
        RootManager.resetForTests(emptyList())
    }

    /** @param check отримує вибір користувача після перезапуску застосунку та після перезавантаження. */
    private fun atEveryStep(action: suspend (SharedPreferences, AutoProfiles) -> Unit, check: (String, Map<String, String>) -> Unit) {
        var steps = 0
        while (true) {
            listOf(tweaks, rules).forEach { it.edit(commit = true) { clear() } }
            TweakPrefs.replaceSaved(tweaks, own)
            runBlocking { TweakApplier.switchAuto(tweaks, AutoProfiles(rules) { 1 }, atNight, night) }

            val life = Life(steps)
            val isKilled = runCatching {
                runBlocking { action(MortalPrefs(tweaks, life), AutoProfiles(MortalPrefs(rules, life)) { 1 }) }
            }.exceptionOrNull()?.also { if (generateSequence(it) { e -> e.cause }.none { e -> e is Killed }) throw it } != null

            check("restart after $steps writes", AutoProfiles(rules) { 1 }.base(tweaks))
            AutoProfiles(rules) { 2 }.recover(tweaks)
            check("reboot after $steps writes", TweakPrefs.saved(tweaks))
            if (!isKilled) break
            steps++
        }
        assertTrue(steps > 1)
    }

    @Test
    fun `one automatic profile never leaks into the own choice through another`() =
        atEveryStep({ prefs, auto -> TweakApplier.switchAuto(prefs, auto, inGame, game) }) { step, base -> assertEquals(step, own, base) }

    @Test
    fun `leaving an automatic profile always ends with the own choice`() =
        atEveryStep({ prefs, auto -> TweakApplier.switchAuto(prefs, auto, null, emptyMap()) }) { step, base -> assertEquals(step, own, base) }

    @Test
    fun `a profile chosen by hand is saved whole or not at all`() =
        atEveryStep({ prefs, auto -> TweakApplier.switchTo(prefs, manual, auto) }) { step, base -> assertTrue("$step: $base", base == own || base == manual) }

    @Test
    fun `an unconfirmed change does not survive an interrupted switch`() {
        val root = tmp.newFolder("fs")
        val node = File(root, "proc/sys/kernel/sched_test").apply { parentFile!!.mkdirs() }
        var steps = 0
        while (true) {
            listOf(tweaks, journal).forEach { it.edit(commit = true) { clear() } }
            TweakPrefs.replaceSaved(tweaks, own)
            node.writeText("1")
            val life = Life()
            fun trial(tweaks: SharedPreferences, store: SharedPreferences) = TweakTrial(
                tweaks, store, File(root, "token"), { 1 }, { emptyMap() }, { 60_000 },
                CoroutineScope(Dispatchers.IO + Job().apply { cancel() }), root.path
            )
            val current = trial(MortalPrefs(tweaks, life), MortalPrefs(journal, life))
            TweakTrial.default = current
            RootManager.onChange = current::record
            runBlocking {
                TweakQueue.run {
                    current.guard {
                        assertTrue(RootManager.writeNode(node.path, "2").ok)
                        tweaks.edit(commit = true) { putString("saved_test_a", "risky") }
                    }
                }
            }
            assertTrue(current.isActive)

            life.left = steps
            val isKilled = runCatching { runBlocking { TweakApplier.switchTo(MortalPrefs(tweaks, life), manual) } }.isFailure
            trial(tweaks, journal).recover()
            val saved = TweakPrefs.saved(tweaks)
            assertTrue("after $steps writes: $saved", saved == own || saved == manual)
            if (!isKilled) break
            steps++
        }
        assertTrue(steps > 1)
    }

    /** Плитка мусить обійти всі профілі, навіть якщо ядро прийняло лише частину твіків або жодного. */
    @Test
    fun `a partly refused profile is still recognised`() = runBlocking {
        ZramManager.default = ZramManager(
            ReadOnlyZram(
                mapOf(
                    ZramManager.SWAPS_PATH to "Filename Type Size Used Priority\n/dev/block/zram0 partition 4194300 1000 -2\n",
                    ZramManager.COMP_PATH to "[lz4] lzo", ZramManager.DISKSIZE_PATH to "4294967296"
                )
            )
        )
        tweaks.edit(commit = true) { clear() }
        rules.edit(commit = true) { clear() }
        val refused = mapOf("saved_zram_comp" to "zstd")
        val all = listOf(
            TweakProfile("stock", emptyMap()), TweakProfile("whole", refused), TweakProfile("copy", refused),
            TweakProfile("part", refused + ("saved_test_a" to "1")), TweakProfile("last", manual)
        )
        val auto = AutoProfiles(rules) { 1 }
        val seen = List(4) {
            val next = TweakProfiles.next(all, auto.base(tweaks))!!
            TweakApplier.switchTo(tweaks, next.tweaks, auto)
            assertTrue("saved_zram_comp" !in TweakPrefs.saved(tweaks))
            next.name
        }
        assertEquals(listOf("whole", "part", "last", "stock"), seen)

        // Автоматичний профіль на час своєї дії вибору не змінює.
        val part = all[3].tweaks
        TweakApplier.switchTo(tweaks, part, auto)
        TweakApplier.switchAuto(tweaks, auto, atNight, night)
        assertEquals(part, auto.base(tweaks))
        TweakApplier.switchAuto(tweaks, auto, null, emptyMap())
        TweakApplier.applySaved(tweaks)
        assertEquals(part, auto.base(tweaks))

        // А власна зміна робить набір незбереженим: плитка його не зачепить.
        tweaks.edit(commit = true) { putString("saved_test_b", "own") }
        assertEquals(mapOf("saved_test_a" to "1", "saved_test_b" to "own"), auto.base(tweaks))
        assertEquals(null, TweakProfiles.next(all, auto.base(tweaks)))
    }

    @Test
    fun `the original value is on disk before the node changes`() {
        RootManager.beforeWrite = StockValues(MortalPrefs(stock, Life()), { "boot" })::remember
        val node = tmp.newFile("node").apply { writeText("1") }
        assertTrue(RootManager.writeNode(node.path, "2").ok)
        // Процес зник, а новий змінює той самий вузол знову.
        val next = StockValues(stock, { "boot" })
        RootManager.beforeWrite = next::remember
        assertTrue(RootManager.writeNode(node.path, "3").ok)
        runBlocking { next.restore() }
        assertEquals("1", node.readText().trim())
    }

    /** @param nodes вузли, які можна прочитати; записів модель не приймає. */
    private class ReadOnlyZram(private val nodes: Map<String, String>) : ZramBackend {
        override fun exists(path: String) = path in nodes || path == "/dev/block/zram0"
        override fun read(path: String) = nodes[path]
        override fun write(path: String, value: String) = error("nothing may be written")
        override fun exec(cmd: String, timeoutSec: Long) = error("nothing may be run")
    }

    @Test
    fun `only an algorithm the kernel does not know is dropped from the choice`() {
        val header = "Filename Type Size Used Priority\n"
        val swap = mapOf(ZramManager.SWAPS_PATH to header + "/dev/block/zram0 partition 4194300 1000 -2")
        val known = swap + mapOf(ZramManager.COMP_PATH to "[lz4] zstd", ZramManager.DISKSIZE_PATH to "4294967296")
        val busy = known + (ZramManager.MEMINFO_PATH to "MemAvailable: 1000 kB")
        fun choiceAfter(nodes: Map<String, String>): Map<String, String> {
            ZramManager.default = ZramManager(ReadOnlyZram(nodes))
            tweaks.edit(commit = true) { clear().putString("saved_zram_comp", "zstd") }
            assertEquals(1, runBlocking { TweakApplier.applySaved(tweaks) }.failed)
            return TweakPrefs.saved(tweaks)
        }
        val chosen = mapOf("saved_zram_comp" to "zstd")
        assertEquals("no swap", chosen, choiceAfter(mapOf(ZramManager.SWAPS_PATH to header)))
        assertEquals("busy", chosen, choiceAfter(busy))
        assertEquals("unreadable", chosen, choiceAfter(swap))
        val unknown = known + (ZramManager.COMP_PATH to "[lz4] lzo")
        assertEquals("unknown algorithm", emptyMap<String, String>(), choiceAfter(unknown))
        RootManager.resetForTests(emptyList())
        assertEquals("no root", chosen, choiceAfter(unknown))
    }

    @Test
    fun `a refusal right after boot is final only at the last check`() = runBlocking {
        val header = "Filename Type Size Used Priority\n"
        val on = mapOf(
            ZramManager.SWAPS_PATH to header + "/dev/block/zram0 partition 4194300 1000 -2",
            ZramManager.COMP_PATH to "lz4 [zstd]", ZramManager.DISKSIZE_PATH to "4294967296"
        )
        fun kernel(nodes: Map<String, String>) { ZramManager.default = ZramManager(ReadOnlyZram(nodes)) }
        val chosen = mapOf("saved_zram_comp" to "zstd")
        TweakPrefs.replaceSaved(tweaks, chosen)

        // Виробник ще не ввімкнув підкачку.
        kernel(mapOf(ZramManager.SWAPS_PATH to header))
        assertEquals(1, TweakApplier.applySaved(tweaks, isLast = false).failed)
        // Модуль стиснення ще не завантажено.
        kernel(on + (ZramManager.COMP_PATH to "[lz4] lzo"))
        assertEquals(1, TweakApplier.recheck(tweaks, isLast = false)?.failed)
        assertEquals(chosen, TweakPrefs.saved(tweaks))
        kernel(on)
        assertEquals(TweakApplier.Summary(applied = 1, failed = 0), TweakApplier.recheck(tweaks, isLast = false))

        kernel(on + (ZramManager.COMP_PATH to "[lz4] lzo"))
        TweakApplier.recheck(tweaks, isLast = true)
        assertTrue(TweakPrefs.saved(tweaks).isEmpty())
    }

    @Test
    fun `a rebuild that really failed is not repeated`() = runBlocking {
        val nodes = mapOf(
            ZramManager.SWAPS_PATH to "Filename Type Size Used Priority\n/dev/block/zram0 partition 4194300 1000 -2",
            ZramManager.COMP_PATH to "[lz4] zstd", ZramManager.DISKSIZE_PATH to "4294967296", ZramManager.MEMINFO_PATH to "MemAvailable: 2000000 kB"
        )
        ZramManager.default = ZramManager(object : ZramBackend by ReadOnlyZram(nodes) {
            override fun swapOff(device: String, timeoutSec: Long) = RootManager.CmdResult(1, "", "swapoff: I/O error")
        })
        TweakPrefs.replaceSaved(tweaks, mapOf("saved_zram_comp" to "zstd"))
        assertEquals(1, TweakApplier.applySaved(tweaks, isLast = false).failed)
        assertTrue(TweakPrefs.saved(tweaks).isEmpty())
    }

    @Test
    fun `other tweaks do not wait for zram`() = runBlocking {
        val steps = mutableListOf<TweakApplier.Step>()
        ZramManager.default = ZramManager(ReadOnlyZram(emptyMap()))
        TweakPrefs.replaceSaved(tweaks, mapOf("saved_zram_comp" to "zstd"))
        TweakApplier.applySaved(tweaks, onStep = { steps += it })
        assertEquals(TweakApplier.Step.entries.toList(), steps)
        assertTrue(steps.indexOf(TweakApplier.Step.NODES) < steps.indexOf(TweakApplier.Step.ZRAM))
    }

    /** Обидва вузли змінено, а процес зник, повернувши лише другий. */
    private fun interrupt(kind: suspend () -> Unit): Pair<File, File> {
        listOf(tweaks, rules, stock).forEach { it.edit(commit = true) { clear() } }
        TweakPrefs.replaceSaved(tweaks, own)
        TweakApplier.bootCount = { 1 }
        val first = tmp.newFile().apply { writeText("stock") }
        val second = tmp.newFile().apply { writeText("stock") }
        val values = StockValues(stock, { "boot" })
        StockValues.default = values
        RootManager.beforeWrite = values::remember
        listOf(first, second).forEach { assertTrue(RootManager.writeNode(it.path, "changed").ok) }
        RootManager.beforeWrite = { path, _ -> if (path == first.path) throw Killed() }
        assertTrue(runCatching { runBlocking { kind() } }.isFailure)
        assertEquals(listOf("changed", "stock"), listOf(first, second).map { it.readText().trim() })
        RootManager.beforeWrite = values::remember
        return first to second
    }

    @Test
    fun `an interrupted reset is finished on the next start, but only once`() {
        val (node) = interrupt { TweakApplier.switchTo(tweaks, emptyMap()) }
        TweakApplier.recover(tweaks, AutoProfiles(rules) { 1 })
        runBlocking { TweakApplier.finishSwitch(tweaks) }
        assertEquals("stock", node.readText().trim())
        assertTrue(TweakPrefs.saved(tweaks).isEmpty())
        assertEquals(null, runBlocking { TweakApplier.finishSwitch(tweaks) })
    }

    @Test
    fun `an interrupted automatic switch returns the own choice and lets the conditions decide again`() {
        val (node) = interrupt { TweakApplier.switchAuto(tweaks, AutoProfiles(rules) { 1 }, atNight, night) }
        val auto = AutoProfiles(rules) { 1 }
        assertEquals(atNight, auto.active.value?.choice)
        TweakApplier.recover(tweaks, auto)
        assertEquals(null, auto.active.value)
        assertEquals(own, TweakPrefs.saved(tweaks))
        // Служба могла дістатися черги першою.
        runBlocking { TweakApplier.applySaved(tweaks) }
        assertEquals("stock", node.readText().trim())
        assertEquals(null, runBlocking { TweakApplier.finishSwitch(tweaks) })
    }

    @Test
    fun `without root the unfinished switch waits, after a reboot it is forgotten`() {
        val (node) = interrupt { TweakApplier.switchTo(tweaks, emptyMap()) }
        RootManager.resetForTests(emptyList())
        assertEquals(null, runBlocking { TweakApplier.finishSwitch(tweaks) })
        assertEquals("changed", node.readText().trim())
        TweakApplier.bootCount = { 2 }
        TweakApplier.recover(tweaks, AutoProfiles(rules) { 2 })
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        assertEquals(null, runBlocking { TweakApplier.finishSwitch(tweaks) })
        assertEquals("changed", node.readText().trim())
    }
}
