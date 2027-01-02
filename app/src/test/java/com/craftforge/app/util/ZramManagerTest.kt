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

    @Test
    fun parsesActiveSwapAndRefusesAmbiguousDevices() {
        val header = "Filename Type Size Used Priority\n"
        val entry = "/dev/zram3 partition 30000 404 -2\n"
        assertEquals(ZramManager.Companion.Swap("/dev/zram3", 404, -2), ZramManager.active(header + entry))
        assertEquals(null, ZramManager.active(header + entry + entry.replace("3 ", "4 ")))
        assertEquals(null, ZramManager.active(header + entry.replace("404", "40000")))
        assertEquals(null, ZramManager.active(entry))
        assertEquals(null, ZramManager.active(header + entry.replace("zram3", "zram3;id")))
    }

    @Test
    fun refusesMissingMemoryOrWatchdogBeforeSwapoff() = runBlocking {
        val fake = FakeKernel()
        val missing = object : ZramBackend by fake {
            override fun read(path: String) = if (path == ZramManager.MEMINFO_PATH) null else fake.read(path)
        }
        val unsafe = object : ZramBackend by fake {
            override fun startGuard(recovery: String, name: String, resume: String) = false
        }
        for (backend in listOf(missing, unsafe)) assertFalse(ZramManager(backend).rebuild("zstd").ok)
        assertTrue(fake.commands.isEmpty())
        fake.assertIntact("lz4")
    }

    @Test
    fun alignsToVendorPagesAndRetriesUnsupportedPriorityOnly() = runBlocking {
        val fake = FakeKernel(priority = 9)
        val backend = object : ZramBackend by fake {
            override fun pageSize() = 16384L
            override fun exec(cmd: String, timeoutSec: Long) =
                if (cmd.startsWith("swapon -p")) RootManager.CmdResult(1, "", "unknown option -p")
                else fake.exec(cmd, timeoutSec)
        }
        val result = ZramManager(backend).rebuild("zstd", 1073741825L) { _, _ -> error("Activity closed") }
        assertTrue(result.ok)
        assertEquals(1073758208L, fake.diskSize)
        assertEquals("swapon '/dev/block/zram0'", fake.commands.last())
        assertTrue(fake.swapOn)
        assertEquals(null, ZramManager.alignSize(Long.MAX_VALUE, 16384))
    }

    @Test
    fun failedFormatRestoresSwapAndOriginalSize() = runBlocking {
        val fake = FakeKernel()
        var failed = false
        val backend = object : ZramBackend by fake {
            override fun exec(cmd: String, timeoutSec: Long): RootManager.CmdResult {
                if (!failed && cmd.startsWith("mkswap")) {
                    failed = true
                    return RootManager.CmdResult(1, "", "EBUSY")
                }
                return fake.exec(cmd, timeoutSec)
            }
        }
        assertFalse(ZramManager(backend).rebuild("zstd", 1073741824L).ok)
        fake.assertIntact("lz4")
    }

    @Test
    fun onlineCpuCountChangingDuringResetIsNotAStreamSetting() = runBlocking {
        val fake = FakeKernel()
        var writes = 0
        val backend = object : ZramBackend by fake {
            override fun read(path: String) = when (path) {
                "/sys/block/zram0/max_comp_streams" -> if (fake.swapOn) "8" else "4"
                "/sys/devices/system/cpu/online" -> if (fake.swapOn) "0-7" else "0-3"
                else -> fake.read(path)
            }
            override fun write(path: String, value: String): RootManager.CmdResult {
                if (path.endsWith("max_comp_streams")) {
                    writes++
                    return RootManager.CmdResult(0, "", "")
                }
                return fake.write(path, value)
            }
        }
        assertTrue(ZramManager(backend).rebuild("zstd").ok)
        assertEquals(0, writes)
        fake.assertIntact("zstd")
    }

    @Test
    fun protectedCompressionStateIsNeverReset() = runBlocking {
        val fake = FakeKernel()
        val backend = object : ZramBackend by fake {
            override fun readRecompression(sys: String): String? = null
        }
        assertEquals("zram_config_protected", ZramManager(backend).rebuild("zstd").err)
        assertTrue(fake.commands.isEmpty())
        fake.assertIntact("lz4")
    }

    /** Ядра 6.2+: reset стирає й алгоритми повторного стиснення. */
    private class Recompressing(private val kernel: FakeKernel, private val refuse: Boolean = false) : ZramBackend by kernel {
        val secondary = sortedMapOf(1 to "zstd", 2 to "deflate")
        override fun readRecompression(sys: String) = secondary.entries.joinToString("\n") { "#${it.key}: lzo lz4 [${it.value}] 842 " }
        override fun write(path: String, value: String): RootManager.CmdResult {
            if (path == ZramManager.RESET_PATH) secondary.clear()
            if (!path.endsWith("/recomp_algorithm")) return kernel.write(path, value)
            if (refuse) return RootManager.CmdResult(1, "", "invalid argument")
            assertEquals("set before the size", 0L, kernel.diskSize)
            val (algorithm, priority) = Regex("algo=(\\S+) priority=(\\d)").matchEntire(value)!!.destructured
            secondary[priority.toInt()] = algorithm
            return RootManager.CmdResult(0, "", "")
        }
    }

    @Test
    fun `secondary compressors survive a rebuild`() = runBlocking {
        val kernel = FakeKernel()
        val backend = Recompressing(kernel)
        assertTrue(ZramManager(backend).rebuild("zstd").ok)
        assertEquals(mapOf(1 to "zstd", 2 to "deflate"), backend.secondary.toMap())
        kernel.assertIntact("zstd")
    }

    @Test
    fun `swap comes back even if secondary compressors do not`() = runBlocking {
        val kernel = FakeKernel()
        assertFalse(ZramManager(Recompressing(kernel, refuse = true)).rebuild("zstd").ok)
        kernel.assertIntact("lz4")
    }

    @Test
    fun `recompression algorithm is changed by a rebuild and needs none when already set`() = runBlocking {
        val kernel = FakeKernel()
        val backend = object : ZramBackend by Recompressing(kernel) {
            override fun exists(path: String) = kernel.exists(path) || path.endsWith("/recomp_algorithm")
        }
        val previous = mutableListOf<String>()
        val manager = ZramManager(backend) { path, value -> previous += "$path=$value" }
        assertEquals("noop_same_value", manager.apply(ZramChoice(secondary = "deflate")).err)
        assertEquals(ZramManager.REASON_RECOMPRESSION_UNSUPPORTED, manager.apply(ZramChoice(secondary = "brotli")).err)
        assertTrue(kernel.commands.isEmpty())

        assertTrue(manager.apply(ZramChoice(secondary = "lzo")).ok)
        assertEquals(mapOf(1 to "zstd", 2 to "lzo"), ZramManager.parseRecompression(backend.readRecompression("")))
        assertEquals(listOf("/sys/block/zram0/recomp_algorithm=deflate"), previous)
        kernel.assertIntact("lz4")
    }

    /** Snapdragon 4.19 приймає цей вибір, лише поки пристрій порожній. */
    @Test
    fun `duplicates are merged only after a rebuild`() = runBlocking {
        val kernel = FakeKernel()
        var dedup = "0"
        val order = mutableListOf<String>()
        val backend = object : ZramBackend by kernel {
            override fun exists(path: String) = kernel.exists(path) || path.endsWith("/use_dedup")
            override fun read(path: String) = if (path.endsWith("/use_dedup")) dedup else kernel.read(path)
            override fun write(path: String, value: String): RootManager.CmdResult {
                order += path.substringAfterLast('/')
                if (!path.endsWith("/use_dedup")) return kernel.write(path, value)
                dedup = value
                return RootManager.CmdResult(0, "", "")
            }
        }
        val previous = mutableListOf<String>()
        val manager = ZramManager(backend) { path, value -> previous += "$path=$value" }
        assertEquals("noop_same_value", manager.apply(ZramChoice(dedup = false)).err)
        assertTrue(order.isEmpty())
        assertTrue(manager.apply(ZramChoice(dedup = true)).ok)
        assertEquals("1", dedup)
        assertTrue(order.indexOf("use_dedup") in order.indexOf("reset") + 1 until order.indexOf("disksize"))
        assertEquals(listOf("/sys/block/zram0/use_dedup=0"), previous)
        assertEquals(ZramManager.REASON_DEDUP_UNSUPPORTED, ZramManager(kernel).apply(ZramChoice(dedup = true)).err)
        kernel.assertIntact("lz4")
    }

    @Test
    fun `kernel without recompression keeps its device untouched`() = runBlocking {
        val kernel = FakeKernel()
        assertEquals(ZramManager.REASON_RECOMPRESSION_UNSUPPORTED, ZramManager(kernel).apply(ZramChoice(secondary = "zstd")).err)
        assertEquals(ZramRecompression(0, ZramManager.REASON_NO_RECOMPRESSION), ZramManager(kernel).recompress())
        assertTrue(kernel.commands.isEmpty())
    }

    @Test
    fun `recompression reports how much smaller the pool became`() = runBlocking {
        val kernel = FakeKernel()
        var pool = 100L * 1024 * 1024
        var isRefused = false
        var isSettingUp = false
        val commands = mutableListOf<String>()
        val backend = object : ZramBackend by Recompressing(kernel) {
            override fun exists(path: String) = kernel.exists(path) || path.endsWith("/compact")
            override fun setupRunning() = isSettingUp
            override fun read(path: String) = if (path.endsWith("/mm_stat")) "300000000 90000000 $pool 0 0 0 0 0" else kernel.read(path)
            override fun exec(cmd: String, timeoutSec: Long): RootManager.CmdResult {
                commands += cmd
                if (isRefused) return RootManager.CmdResult(1, "", "invalid argument")
                if ("/recompress" in cmd) pool -= 10L * 1024 * 1024
                if ("/compact" in cmd) pool -= 5L * 1024 * 1024
                return RootManager.CmdResult(0, "", "")
            }
        }
        val manager = ZramManager(backend)
        assertEquals(ZramRecompression(15L * 1024), manager.recompress())
        assertEquals(
            listOf("sh -c 'echo algo=deflate > /sys/block/zram0/recompress'", "sh -c 'echo 1 > /sys/block/zram0/compact'"), commands
        )
        isRefused = true
        assertEquals(ZramRecompression(0, "invalid argument"), manager.recompress())
        isSettingUp = true
        assertEquals(ZramRecompression(0, "mmd_setup_running"), manager.recompress())
        assertEquals(3, commands.size)
        kernel.assertIntact("lz4")
    }

    @Test
    fun `the same algorithm twice gives nothing to recompress with`() {
        assertEquals("zstd", ZramManager.recompressionAlgorithm("lzo [lz4] zstd", "#1: lzo lz4 [zstd]"))
        assertEquals(null, ZramManager.recompressionAlgorithm("lzo lz4 [zstd]", "#1: lzo lz4 [zstd]"))
        assertEquals(null, ZramManager.recompressionAlgorithm("lzo [lz4] zstd", ""))
        assertEquals(null, ZramManager.recompressionAlgorithm("lzo [lz4] zstd", null))
    }

    @Test
    fun `recovery script returns secondary compressors before the size`() {
        val lines = ZramManager.recovery("'/dev/block/zram0'", "lz4", 1024, null, null, secondary = mapOf(1 to "zstd")).lines()
        val index = lines.indexOf("echo 'algo=zstd priority=1' > /sys/block/zram0/recomp_algorithm")
        assertTrue(index > lines.indexOfFirst { "comp_algorithm" in it } && index < lines.indexOfFirst { "disksize" in it })
    }

    @Test
    fun dynamicDevicePreservesMemoryLimitAndStreams() = runBlocking {
        val fake = FakeKernel()
        var limit = "536870912"
        var streams = "4"
        val backend = object : ZramBackend by fake {
            override fun exists(path: String) = path in listOf("/dev/zram3", "/sys/block/zram3/mem_limit", "/sys/block/zram3/max_comp_streams")
            override fun read(path: String): String? = when (path) {
                "/sys/block/zram3/mm_stat" -> "0 0 0 $limit 0"
                "/sys/block/zram3/max_comp_streams" -> streams
                ZramManager.SWAPS_PATH -> fake.read(path)?.replace("/dev/block/zram0", "/dev/zram3")
                else -> fake.read(path.replace("zram3", "zram0"))
            }
            override fun write(path: String, value: String): RootManager.CmdResult {
                when (path) {
                    "/sys/block/zram3/mem_limit" -> limit = value
                    "/sys/block/zram3/max_comp_streams" -> streams = value
                    else -> {
                        if (path == "/sys/block/zram3/reset") {
                            limit = "0"
                            streams = "1"
                        }
                        return fake.write(path.replace("zram3", "zram0"), value)
                    }
                }
                return RootManager.CmdResult(0, "", "")
            }
        }
        val result = ZramManager(backend).rebuild("zstd")
        assertTrue(result.ok)
        assertEquals("/sys/block/zram3/comp_algorithm", result.used)
        assertEquals("536870912", limit)
        assertEquals("4", streams)
        assertTrue(fake.commands.all { it.endsWith("'/dev/zram3'") })
        fake.assertIntact("zstd")
    }

    @Test
    fun deviceDisappearingBeforeSwapoffDisarmsRecovery() = runBlocking {
        val fake = FakeKernel()
        var stopped = false
        val backend = object : ZramBackend by fake {
            override fun startGuard(recovery: String, name: String, resume: String): Boolean {
                fake.swapOn = false
                return true
            }
            override fun stopGuard() { stopped = true }
        }
        assertEquals("zram_device_changed", ZramManager(backend).rebuild("zstd").err)
        assertTrue(stopped)
        assertTrue(fake.commands.isEmpty())
        assertEquals(4_294_967_296L, fake.diskSize)
    }

    /** Виконує сторожа справжньою оболонкою; повертає, чи дійшло до відновлення. */
    private fun runGuard(swapOn: Boolean, tokenId: String, pid: Int, armed: Boolean = true, reset: Boolean = true): Boolean {
        val dir = java.nio.file.Files.createTempDirectory("zram").toFile()
        val token = java.io.File(dir, "token").apply { writeText(tokenId) }
        if (armed) java.io.File(dir, "token.armed").writeText(tokenId)
        if (reset) java.io.File(dir, "token.reset").writeText(tokenId)
        val swaps = java.io.File(dir, "swaps").apply { writeText("Filename Type Size Used Priority\n" + if (swapOn) "/dev/block/zram0 partition 4000 1 -2" else "") }
        val done = java.io.File(dir, "done")
        val script = ZramManager.guardScript(token.path, "7", pid, "touch ${done.path}", swaps.path, pollSec = 0, polls = 3, resume = "touch ${dir.path}/resume")
        assertEquals(0, ProcessBuilder("sh", "-c", script).start().waitFor())
        if (!reset) assertTrue(java.io.File(dir, "resume").exists())
        return done.exists().also { dir.deleteRecursively() }
    }

    @Test
    fun `guard enables swap only when the app left it off`() {
        val dead = 99_999_999
        assertFalse(runGuard(swapOn = false, tokenId = "7", pid = dead, reset = false))
        assertFalse(runGuard(swapOn = false, tokenId = "7", pid = dead, armed = false))
        assertTrue(runGuard(swapOn = false, tokenId = "7", pid = dead))
        assertTrue("frozen app", runGuard(swapOn = false, tokenId = "7", pid = 1))
        assertFalse(runGuard(swapOn = true, tokenId = "7", pid = dead))
        assertFalse("operation finished", runGuard(swapOn = false, tokenId = "", pid = dead))
        assertFalse("another operation", runGuard(swapOn = false, tokenId = "8", pid = dead))
    }

    @Test
    fun `recovery rebuilds the previous swap in order`() {
        assertEquals(
            listOf("reset", "backing_dev", "comp_algorithm", "disksize", "timeout 20 mkswap", "timeout 20 swapon -p 5"),
            ZramManager.recovery("'/dev/block/zram0'", "lz4", 1024, "/dev/block/loop5", 5).lines()
                .map { line -> if (" > " in line) line.substringAfterLast('/').substringBefore(" ||") else line.substringBefore(" '") }
        )
    }

    private class Killed : Error()

    /** Виконує [ZramManager.recovery] на моделі так, як це зробила б оболонка. */
    private fun recoverLikeShell(kernel: FakeKernel, script: String) {
        fun run(command: String): Boolean = when {
            command == "exit 1" -> throw AssertionError("recovery stopped")
            command.startsWith("echo ") -> command.removePrefix("echo ").split(" > ").let { (value, path) -> kernel.write(path, value.trim('\'')).ok }
            else -> kernel.exec(command.removePrefix("timeout 20 "), 20).ok
        }
        script.lines().forEach { line -> line.split(" || ").any(::run) }
    }

    @Test
    fun `swap and the way back survive a crash after every step`() {
        var steps = 0
        var outcomes = emptySet<String>()
        while (true) {
            val kernel = FakeKernel()
            var left = steps
            var script: String? = null
            var isGuarded = false
            var isArmed = false
            var stock: String? = null
            fun step() { if (left-- <= 0) throw Killed() }
            val backend = object : ZramBackend {
                override fun exists(path: String): Boolean { step(); return kernel.exists(path) }
                override fun read(path: String): String? { step(); return kernel.read(path) }
                override fun write(path: String, value: String): RootManager.CmdResult { step(); return kernel.write(path, value) }
                override fun exec(cmd: String, timeoutSec: Long): RootManager.CmdResult { step(); return kernel.exec(cmd, timeoutSec) }
                override fun swapOff(device: String, timeoutSec: Long): RootManager.CmdResult { step(); isArmed = true; return kernel.exec("swapoff $device", timeoutSec) }
                override fun startGuard(recovery: String, name: String, resume: String): Boolean { step(); script = recovery; isGuarded = true; return true }
                override fun stopGuard() { step(); isGuarded = false }
            }
            val result = runCatching {
                runBlocking { ZramManager(backend, swapOffPollMs = 1) { _, before -> step(); stock = before }.applyCompressionAlgorithm("zstd") }
            }
            if (isGuarded && isArmed && !kernel.swapOn) recoverLikeShell(kernel, script!!)
            kernel.assertIntact(kernel.algorithm)
            if (kernel.algorithm == "zstd") assertEquals("original algorithm is lost after $steps steps", "lz4", stock)
            outcomes = outcomes + kernel.algorithm
            if (result.isSuccess) break
            steps++
        }
        assertTrue("$steps", steps > 15)
        assertEquals(setOf("lz4", "zstd"), outcomes)
    }

    @Test
    fun `a new guard does not replace the one that waits for a running swapoff`() {
        val dir = java.nio.file.Files.createTempDirectory("swapoff").toFile()
        try {
            val tools = java.io.File(dir, "bin").apply { mkdir() }
            fun tool(name: String, text: String) = java.io.File(tools, name).apply { writeText("#!/bin/sh\n$text\n"); setExecutable(true) }
            listOf("timeout", "swapoff", "mkswap", "swapon", "setsid").forEach { tool(it, "exit 0") }
            val token = java.io.File(dir, "token").apply { writeText("old") }
            val armed = java.io.File(dir, "token.armed").apply { writeText("old") }
            fun prepare(isRunning: Boolean): Int {
                tool("pidof", if (isRunning) "[ \"${'$'}1\" = swapoff ] && echo 5" else "exit 1")
                return ProcessBuilder("sh", "-c", ZramManager.guardPrepare(token.path, "new"))
                    .apply { environment()["PATH"] = "${tools.path}:${System.getenv("PATH")}" }.start().waitFor()
            }
            assertTrue(prepare(isRunning = true) != 0)
            assertEquals(listOf("old", "old"), listOf(token, armed).map { it.readText().trim() })
            assertEquals(0, prepare(isRunning = false))
            assertEquals("new", token.readText().trim())
            assertFalse(armed.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun legacyStreamsEqualToCpuCountSurviveReset() = runBlocking {
        val fake = FakeKernel()
        var streams = "4"
        val backend = object : ZramBackend by fake {
            override fun read(path: String) = when (path) {
                "/sys/block/zram0/max_comp_streams" -> streams
                "/sys/devices/system/cpu/online" -> "0-3"
                else -> fake.read(path)
            }
            override fun write(path: String, value: String): RootManager.CmdResult {
                if (path == ZramManager.RESET_PATH) streams = "1"
                if (path.endsWith("/max_comp_streams")) streams = value
                return fake.write(path, value)
            }
        }
        assertTrue(ZramManager(backend).rebuild("zstd").ok)
        assertEquals("4", streams)
    }

    @Test
    fun failedClientAfterSuccessfulSwapoffRestoresSwap() = runBlocking {
        val fake = FakeKernel(priority = 42)
        val backend = object : ZramBackend by fake {
            override fun swapOff(device: String, timeoutSec: Long): RootManager.CmdResult {
                fake.swapOn = false
                return RootManager.CmdResult(1, "", "shell_dead")
            }
        }
        assertEquals("shell_dead", ZramManager(backend).applyCompressionAlgorithm("zstd").err)
        fake.assertIntact("lz4")
        assertEquals(listOf("swapon -p 42 '/dev/block/zram0'"), fake.commands)
    }

    @Test
    fun liveSetupDefersSwapoffEvenAfterPreparation() = runBlocking {
        val fake = FakeKernel()
        val backend = object : ZramBackend by fake {
            var checks = 0
            override fun setupRunning() = ++checks == 2
        }
        val failure = ZramManager(backend).applyCompressionAlgorithm("zstd")
        assertEquals("mmd_setup_running", failure.err)
        assertTrue(ZramManager.isTemporary(failure.err))
        assertTrue(fake.commands.isEmpty())
        fake.assertIntact("lz4")
    }

    @Test
    fun guardSurvivesClientLossWhileSwapStillLooksActive() = runBlocking {
        val fake = FakeKernel()
        var stopped = false
        val backend = object : ZramBackend by fake {
            override fun swapOff(device: String, timeoutSec: Long) = RootManager.CmdResult(1, "", "shell_dead")
            override fun stopGuard() { stopped = true }
        }
        assertFalse(ZramManager(backend).applyCompressionAlgorithm("zstd").ok)
        assertFalse(stopped)
        fake.assertIntact("lz4")
    }

    @Test
    fun markerFailureReactivatesWithoutFormatting() = runBlocking {
        val fake = FakeKernel()
        val backend = object : ZramBackend by fake {
            override fun prepareReset() = false
        }
        assertEquals("guard_unavailable", ZramManager(backend).rebuild("zstd").err)
        assertEquals(listOf("swapoff '/dev/block/zram0'", "swapon '/dev/block/zram0'"), fake.commands)
        fake.assertIntact("lz4")
    }

    @Test
    fun mixedSwapSkipsGlobalPageReader() = runBlocking {
        val fake = FakeKernel(usedKb = 80_000)
        var reads = 0
        val backend = object : ZramBackend by fake {
            override fun read(path: String) = if (path == ZramManager.SWAPS_PATH)
                fake.read(path) + "\n/data/swapfile file 8000000 3000000 -3" else fake.read(path)
            override fun readBack(timeoutSec: Long) { reads++ }
        }
        assertTrue(ZramManager(backend).rebuild("zstd").ok)
        assertEquals(0, reads)
        fake.assertIntact("zstd")
    }

    @Test
    fun stalePoolStatisticsCannotConsumeMemoryReserve() = runBlocking {
        val fake = FakeKernel(usedKb = 1_000, availableKb = 50_000)
        val backend = object : ZramBackend by fake {
            override fun read(path: String) = if (path.endsWith("/mm_stat"))
                "0 0 268435456 0 0 0 0" else fake.read(path)
        }
        assertEquals(ZramManager.REASON_LOW_MEMORY, ZramManager(backend, 1).rebuild("zstd").err)
        assertTrue(fake.commands.isEmpty())
        fake.assertIntact("lz4")
    }

    @Test
    fun duplicateCompressorPriorityBlocksReset() = runBlocking {
        val fake = FakeKernel()
        val backend = object : ZramBackend by fake {
            override fun readRecompression(sys: String) = "#1: [zstd]\n#1: [lz4]"
        }
        assertEquals("zram_config_protected", ZramManager(backend).rebuild("zstd").err)
        assertTrue(fake.commands.isEmpty())
        fake.assertIntact("lz4")
    }

    @Test
    fun setupAlreadyRunningSkipsReadBack() = runBlocking {
        val fake = FakeKernel(usedKb = 80_000)
        var reads = 0
        val backend = object : ZramBackend by fake {
            override fun setupRunning() = true
            override fun readBack(timeoutSec: Long) { reads++ }
        }
        assertEquals("mmd_setup_running", ZramManager(backend).rebuild("zstd").err)
        assertEquals(0, reads)
        fake.assertIntact("lz4")
    }

    @Test
    fun unknownRamDoesNotAllowUnboundedResize() = runBlocking {
        val fake = FakeKernel()
        val backend = object : ZramBackend by fake {
            override fun read(path: String) = if (path == ZramManager.MEMINFO_PATH)
                "MemAvailable: 2000000 kB" else fake.read(path)
        }
        val result = ZramManager(backend).rebuild(null, 1L shl 40)
        assertEquals("memory_unavailable", result.err)
        assertTrue(fake.commands.isEmpty())
        fake.assertIntact("lz4")
    }
}
