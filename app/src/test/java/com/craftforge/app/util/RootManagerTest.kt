package com.craftforge.app.util

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RootManagerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var launches: File

    private fun fakeSu(prelude: String = ""): String =
        createFakeSu(tmp.root, "echo x >> '${launches.path}'\n$prelude")

    @Before
    fun setUp() {
        launches = tmp.newFile("launches")
        RootManager.resetForTests(listOf(fakeSu()))
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    @Test
    fun `commands share one shell process`() {
        repeat(20) { assertEquals("$it", RootManager.execRoot("echo $it").out) }
        assertEquals("one probe plus one session", 2, launches.readLines().size)
    }

    @Test
    fun `exit codes and stderr are reported and do not kill the session`() {
        assertEquals(7, RootManager.execRoot("echo oops >&2; exit 7").code)
        assertEquals("oops", RootManager.execRoot("echo oops >&2; exit 7").err)
        assertFalse(RootManager.execRoot("echo 'unterminated").ok)
        assertEquals("alive", RootManager.execRoot("cat; echo alive").out)
        assertEquals(2, launches.readLines().size)
    }

    @Test
    fun `timed out command is reported and the next one gets a fresh shell`() {
        assertEquals("timeout", RootManager.execRoot("sleep 20", timeoutSec = 1).err)
        assertEquals("ok", RootManager.execRoot("echo ok").out)
    }

    @Test
    fun `output larger than the pipe buffer does not deadlock`() {
        val cmd = "head -c 300000 /dev/zero | tr '\\0' a"
        assertEquals(300_000, RootManager.execRootIsolated(cmd, timeoutSec = 10).out.length)
        assertEquals(300_000, RootManager.execRoot(cmd, timeoutSec = 10).out.length)
    }

    @Test
    fun `falls back to one-shot su when sessions are not supported`() {
        RootManager.resetForTests(listOf(fakeSu("[ \$# -eq 0 ] && exit 1")))
        assertEquals("hi", RootManager.execRoot("echo hi").out)
    }

    @Test
    fun `one stalled session does not give up on sessions`() {
        val stalled = java.io.File(tmp.root, "stalled")
        RootManager.resetForTests(listOf(fakeSu("[ \$# -eq 0 ] && [ ! -e '$stalled' ] && touch '$stalled' && exec sleep 30")))
        assertEquals("hi", RootManager.execRoot("echo hi").out)
        assertTrue(stalled.exists())
        assertEquals("shell", RootManager.execRoot("echo hi").used)
    }

    @Test
    fun `root that returns is given a session again`() {
        val su = File(tmp.root, "changing-su")
        File(fakeSu("[ \$# -eq 0 ] && exit 1")).copyTo(su).setExecutable(true)
        RootManager.resetForTests(listOf(su.path))
        assertFalse(RootManager.execRoot("echo hi").used == "shell")

        su.delete()
        assertFalse(RootManager.execRoot("echo hi").ok)
        File(fakeSu()).copyTo(su).setExecutable(true)
        assertTrue(RootManager.hasRoot(retryNow = true))
        assertEquals("shell", RootManager.execRoot("echo hi").used)
    }

    @Test
    fun `missing root is not remembered as missing nodes`() {
        val path = "/proc/self/does-not-exist"
        RootManager.resetForTests(listOf("/nonexistent/su"))
        assertFalse(RootManager.hasRoot())
        assertFalse(RootManager.nodeExists(path))
        assertEquals("no_su", RootManager.execRoot("echo").err)
    }

    @Test
    fun `write is verified against the node`() {
        val node = tmp.newFile("node").apply { writeText("10\n") }
        assertTrue(RootManager.writeNode(node.path, "60").ok)
        assertEquals("60", node.readText())
        assertEquals("noop_same_value", RootManager.writeNode(node.path, "60").err)
        assertEquals("node_unreadable", RootManager.writeNode("/dev/null", "60").err)
        val empty = tmp.newFile("empty")
        assertEquals("node_unreadable", RootManager.writeNode(empty.path, "60").err)
        assertEquals("", empty.readText())
        // A readable driver may silently clamp an otherwise successful write.
        RootManager.resetForTests(listOf(fakeSu("printf() { if [ \"\$2\" = 80 ]; then builtin printf 70; else builtin printf \"\$@\"; fi; }; export -f printf")))
        val clamped = RootManager.writeNode(node.path, "80")
        assertEquals("readback_mismatch", clamped.err)
        assertEquals("70", clamped.out)
        assertEquals("node_missing", RootManager.writeNode("/nope", "1").err)
    }

    @Test
    fun `cached reads expire`() {
        val node = tmp.newFile("node").apply { writeText("a") }
        assertEquals("a", RootManager.readNode(node.path))
        node.writeText("b")
        assertEquals("b", RootManager.readNode(node.path, forceRefresh = true))
        node.writeText("c")
        Thread.sleep(1_600)
        assertEquals("c", RootManager.readNode(node.path))
        assertNull(RootManager.readNode("/nope"))
    }

    @Test
    fun refusedGuardPreparationNeverRunsTheChild() {
        val marker = File(tmp.root, "unexpected")
        val result = RootManager.execDetached("touch ${RootManager.shellQuote(marker.path)}", prepare = "false", root = tmp.root.path)
        assertFalse(result.ok)
        assertFalse(marker.exists())
    }

    @Test
    fun stalledShellInputHasADeadline() {
        val shell = RootShell(listOf("sleep", "6"))
        try {
            assertEquals("timeout", shell.exec("x".repeat(2_000_000), 1).err)
        } finally {
            shell.close()
        }
    }

    private fun node(value: String) = tmp.newFile().apply { writeText(value) }

    @Test
    fun `read only node is not writable even for root`() {
        val node = node("1").apply { setReadOnly() }
        assertFalse(RootManager.nodeWritable(node.path))
        node.setWritable(true)
        assertTrue(RootManager.nodeWritable(node.path, forceRefresh = true))
        assertFalse(RootManager.nodeWritable("/nope"))
    }

    @Test
    fun `a rejected node restores the whole group`() {
        val first = node("mq-deadline [none] bfq")
        val second = node("1")
        val results = RootManager.writeGroup(listOf(second.path to "0", first.path to "x", "/dev/null" to "1"))
        assertFalse(results.last().ok)
        assertEquals("1", second.readText())
        assertEquals("none", first.readText())
    }

    @Test
    fun `frequency held lower by the system is accepted and an ignored write is not`() {
        val min = node("300000")
        // Ядро приймає запис, але показує нижчу межу від теплового захисту.
        assertTrue(RootManager.writeFrequency(FreqWrite(isMax = true, 2_800_000), min.path, node("2800000").path, emptyList()).ok)
        assertTrue(FrequencyLimits.isHeldBySystem(FreqWrite(isMax = true, 2_800_000), 2_400_000, 300_000))
        assertFalse(FrequencyLimits.isHeldBySystem(FreqWrite(isMax = true, 1_000_000), 2_400_000, 300_000))
        assertTrue(FrequencyLimits.isHeldBySystem(FreqWrite(isMax = false, 1_800_000), 1_500_000, 1_500_000))
        assertFalse(FrequencyLimits.isHeldBySystem(FreqWrite(isMax = false, 1_800_000), 300_000, 2_800_000))
    }

    @Test
    fun `root can be granted after a refusal without waiting`() {
        val granted = fakeSu()
        val su = File(tmp.root, "late-su")
        RootManager.resetForTests(listOf(su.path))
        assertNull(RootManager.rootState)
        assertFalse(RootManager.hasRoot())
        assertEquals(false, RootManager.rootState)
        File(granted).copyTo(su).setExecutable(true)
        assertFalse(RootManager.hasRoot())
        assertTrue(RootManager.hasRoot(retryNow = true))
        assertEquals(true, RootManager.rootState)
    }

    @Test
    fun `revoked root is noticed and can be granted again`() {
        val denied = File(tmp.root, "denied")
        val su = fakeSu("[ -e '${denied.path}' ] && { echo denied >&2; exit 1; }")
        RootManager.resetForTests(listOf(su))
        assertTrue(RootManager.hasRoot())
        assertEquals("ok", RootManager.execRoot("echo ok").out)

        denied.createNewFile()
        // Сесія, відкрита раніше, закінчується, а нової менеджер уже не дає.
        assertEquals("timeout", RootManager.execRoot("sleep 20", timeoutSec = 1).err)
        assertEquals("no_su", RootManager.execRoot("echo ok").err)
        assertEquals(false, RootManager.rootState)

        denied.delete()
        assertTrue(RootManager.hasRoot(retryNow = true))
        assertEquals("ok", RootManager.execRoot("echo ok").out)
    }

    @Test
    fun `su hidden after a revocation means no root`() {
        val su = fakeSu("[ \$# -eq 0 ] && exit 1")
        RootManager.resetForTests(listOf(su))
        assertEquals("ok", RootManager.execRoot("echo ok").out)
        File(su).delete()
        assertFalse(RootManager.execRoot("echo ok").ok)
        assertEquals(false, RootManager.rootState)
    }

    @Test
    fun `boost level is reset before another one`() {
        val log = File(tmp.root, "log")
        RootManager.resetForTests(listOf(createFakeSu(tmp.newFolder(), "printf() { [ \"\$#\" = 2 ] && echo \"\$2\" >> '${log.path}'; builtin printf \"\$@\"; }; export -f printf")))
        val boost = File(tmp.root, "sched_boost").apply { writeText("1") }
        assertTrue(RootManager.writeNode(boost.path, "3").ok)
        assertTrue(RootManager.writeNode(boost.path, "0").ok)
        assertEquals("0", boost.readText())
        assertEquals(listOf("0", "3", "0"), log.readLines().filterNot { it.startsWith("__") })
    }

    @Test
    fun `rejected second frequency restores the first and reports failure`() {
        val min = node("1200")
        val max = node("1800")
        // Імітуємо відмову драйвера без stderr зі збереженням старої межі.
        RootManager.resetForTests(listOf(fakeSu("printf() { if [ \"\$2\" = 900 ]; then builtin printf 1800; return 1; fi; builtin printf \"\$@\"; }; export -f printf")))
        val writes = FrequencyLimits.plan(1200, 1800, 300, 900)
        val results = RootManager.writeFrequencyPlan(writes, min.path, max.path, listOf(300, 900, 1200, 1800), 1200, 1800)
        assertFalse(results.last().ok)
        assertEquals("1200", min.readText())
        assertEquals("1800", max.readText())
    }

    @Test
    fun `a failed first frequency cannot be mistaken for a thermal cap`() {
        val min = node("300")
        val max = node("900")
        RootManager.resetForTests(listOf(fakeSu("printf() { if [ \"\$2\" = 1800 ]; then builtin printf 900; return 1; fi; builtin printf \"\$@\"; }; export -f printf")))
        val results = RootManager.writeFrequencyPlan(FrequencyLimits.plan(300, 900, 1200, 1800),
            min.path, max.path, listOf(300, 900, 1200, 1800), 300, 900)
        assertFalse(results.single().ok)
        assertEquals("300", min.readText())
        assertEquals("900", max.readText())
    }
}
