package com.craftforge.app.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZramManagerTest {

    /** Мінімальна модель zram0: алгоритм можна змінити лише після reset, swapon вимагає mkswap. */
    private class FakeKernel(
        var algorithm: String = "lz4",
        var diskSize: Long = 4_294_967_296,
        var swapOn: Boolean = true,
        val priority: Int = -2,
        val usedKb: Long = 1_000,
        val availableKb: Long = 2_000_000,
        val rejectAlgorithm: String? = null,
        val failSwapOff: Boolean = false,
        /** swapoff перевищив час, але завершився сам через стільки перевірок. */
        var lateSwapOff: Int = -1
    ) : ZramBackend {
        val commands = mutableListOf<String>()
        private var formatted = true
        private var backing = "/dev/block/loop5"

        override fun exists(path: String) = path == "/dev/block/zram0"

        override fun read(path: String): String? = when (path) {
            ZramManager.COMP_PATH -> listOf("lzo", "lz4", "zstd").joinToString(" ") { if (it == algorithm) "[$it]" else it }
            ZramManager.DISKSIZE_PATH -> "$diskSize"
            ZramManager.BACKING_DEV_PATH -> backing
            ZramManager.MEMINFO_PATH -> "MemTotal: 8000000 kB\nMemAvailable:    $availableKb kB"
            ZramManager.SWAPS_PATH -> {
                if (lateSwapOff > 0 && commands.isNotEmpty() && --lateSwapOff == 0) swapOn = false
                "Filename Type Size Used Priority\n" +
                if (swapOn) "/dev/block/zram0  partition\t4194300\t$usedKb\t$priority" else ""
            }
            else -> null
        }

        override fun write(path: String, value: String): RootManager.CmdResult {
            when (path) {
                ZramManager.RESET_PATH -> {
                    if (swapOn) return error("busy")
                    diskSize = 0; formatted = false; backing = "none"
                }
                ZramManager.COMP_PATH -> {
                    if (diskSize != 0L || value == rejectAlgorithm) return error("busy")
                    algorithm = value
                }
                ZramManager.BACKING_DEV_PATH -> if (diskSize != 0L) return error("busy") else backing = value
                ZramManager.DISKSIZE_PATH -> diskSize = value.toLong()
            }
            return RootManager.CmdResult(0, "", "")
        }

        override fun exec(cmd: String, timeoutSec: Long): RootManager.CmdResult {
            commands += cmd
            when {
                cmd.startsWith("swapoff") -> if (lateSwapOff >= 0) return error(RootManager.ERR_TIMEOUT) else if (failSwapOff) return error("cannot allocate memory") else swapOn = false
                cmd.startsWith("mkswap") -> formatted = true
                cmd.startsWith("swapon") -> {
                    if (!formatted || "-p -" in cmd) return error("invalid argument")
                    swapOn = true
                }
            }
            return RootManager.CmdResult(0, "", "")
        }

        fun assertIntact(expectedAlgorithm: String) {
            assertEquals(expectedAlgorithm, algorithm)
            assertEquals(4_294_967_296, diskSize)
            assertEquals("/dev/block/loop5", backing)
            assertTrue("swap must be on", swapOn)
        }

        private fun error(reason: String) = RootManager.CmdResult(1, "", reason)
    }

    private fun apply(kernel: FakeKernel, algorithm: String) =
        runBlocking { ZramManager(kernel, swapOffPollMs = 1).applyCompressionAlgorithm(algorithm) }

    @Test
    fun `switches algorithm and restores size, backing device and swap`() {
        val kernel = FakeKernel()
        assertTrue(apply(kernel, "zstd").ok)
        kernel.assertIntact("zstd")
        assertEquals("swapon '/dev/block/zram0'", kernel.commands.last())
    }

    @Test
    fun `explicit priority is preserved`() {
        val kernel = FakeKernel(priority = 32758)
        assertTrue(apply(kernel, "zstd").ok)
        assertEquals("swapon -p 32758 '/dev/block/zram0'", kernel.commands.last())
    }

    @Test
    fun `failure after swapoff rolls back to the previous algorithm`() {
        val kernel = FakeKernel(rejectAlgorithm = "zstd")
        assertFalse(apply(kernel, "zstd").ok)
        kernel.assertIntact("lz4")
    }

    @Test
    fun `failed swapoff leaves the device untouched`() {
        val kernel = FakeKernel(failSwapOff = true)
        assertEquals("cannot allocate memory", apply(kernel, "zstd").err)
        kernel.assertIntact("lz4")
    }

    @Test
    fun `refuses to start without enough free memory`() {
        val kernel = FakeKernel(usedKb = 3_000_000, availableKb = 1_000_000)
        assertEquals(ZramManager.REASON_LOW_MEMORY, apply(kernel, "zstd").err)
        assertTrue(kernel.commands.isEmpty())
    }

    @Test
    fun `unsupported or current algorithm does nothing`() {
        val kernel = FakeKernel()
        assertFalse(apply(kernel, "brotli").ok)
        assertTrue(apply(kernel, "lz4").ok)
        assertTrue(kernel.commands.isEmpty())
    }

    @Test
    fun `cancellation in the middle does not leave the device without swap`() = runBlocking {
        val kernel = FakeKernel()
        val swapIsOff = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val job = launch {
            ZramManager(kernel).applyCompressionAlgorithm("zstd") { stage, _ ->
                if (stage == ZramApplyStage.RESETTING) {
                    swapIsOff.complete(Unit)
                    resume.await()
                }
            }
        }
        swapIsOff.await()
        assertFalse(kernel.swapOn)
        job.cancel()
        yield()
        resume.complete(Unit)
        job.cancelAndJoin()
        kernel.assertIntact("zstd")
    }

    @Test
    fun `swap that disappears after the timeout is turned back on`() {
        val kernel = FakeKernel(lateSwapOff = 3)
        assertTrue(apply(kernel, "zstd").ok)
        kernel.assertIntact("zstd")
    }

    @Test
    fun `swapoff that never finishes is reported and nothing is rebuilt`() {
        val kernel = FakeKernel(lateSwapOff = 0)
        assertEquals("swapoff_timeout", apply(kernel, "zstd").err)
        kernel.assertIntact("lz4")
    }

    /** Виконує сторожа справжньою оболонкою; повертає, чи дійшло до відновлення. */
    private fun runGuard(swapOn: Boolean, tokenId: String, pid: Int): Boolean {
        val dir = java.nio.file.Files.createTempDirectory("zram").toFile()
        val token = java.io.File(dir, "token").apply { writeText(tokenId) }
        val swaps = java.io.File(dir, "swaps").apply { writeText(if (swapOn) "/dev/block/zram0 partition" else "") }
        val done = java.io.File(dir, "done")
        val script = ZramManager.guardScript(token.path, "7", pid, "touch ${done.path}", swaps.path, pollSec = 0, polls = 3)
        assertEquals(0, ProcessBuilder("sh", "-c", script).start().waitFor())
        return done.exists().also { dir.deleteRecursively() }
    }

    @Test
    fun `guard enables swap only when the app left it off`() {
        val dead = 99_999_999
        assertTrue(runGuard(swapOn = false, tokenId = "7", pid = dead))
        assertTrue("frozen app", runGuard(swapOn = false, tokenId = "7", pid = 1))
        assertFalse(runGuard(swapOn = true, tokenId = "7", pid = dead))
        assertFalse("operation finished", runGuard(swapOn = false, tokenId = "", pid = dead))
        assertFalse("another operation", runGuard(swapOn = false, tokenId = "8", pid = dead))
    }

    @Test
    fun `recovery rebuilds the previous swap in order`() {
        assertEquals(
            listOf("reset", "backing_dev", "comp_algorithm", "disksize", "mkswap", "swapon -p 5"),
            ZramManager.recovery("'/dev/block/zram0'", "lz4", 1024, "/dev/block/loop5", 5).lines()
                .map { line -> if (" > " in line) line.substringAfterLast('/') else line.substringBefore(" '") }
        )
    }
}
