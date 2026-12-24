package com.craftforge.app.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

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
        assertEquals("readback_mismatch", RootManager.writeNode("/dev/null", "60").err)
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
}
