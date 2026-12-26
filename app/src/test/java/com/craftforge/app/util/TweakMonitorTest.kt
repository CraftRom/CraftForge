package com.craftforge.app.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class TweakMonitorTest {

    private val saved = mutableMapOf("a" to "10", "b" to "20")
    private val kernel = mutableMapOf("a" to "10", "b" to "20")
    private val stubborn = mutableSetOf<String>()
    private val applied = mutableListOf<Set<TweakGroup>>()

    private fun target(path: String) =
        NodeTarget(if (path == "a") TweakGroup.CPU else TweakGroup.GPU, path, saved.getValue(path))

    private val monitor = TweakMonitor(
        targets = { saved.keys.map(::target) },
        readNodes = { paths -> kernel.filterKeys { it in paths } },
        reapply = { groups ->
            applied += groups
            saved.keys.filter { target(it).group in groups && it !in stubborn }.forEach { kernel[it] = saved.getValue(it) }
        },
        confirmDelayMs = 0L
    )

    private fun check() = runBlocking { monitor.check() }

    @Test
    fun `nothing is written while values hold`() {
        assertEquals(TweakMonitor.Report(2, 0, 0), check())
        assertEquals(emptyList<Set<TweakGroup>>(), applied)
    }

    @Test
    fun `only the changed group is restored`() {
        kernel["b"] = "5"
        assertEquals(TweakMonitor.Report(2, 1, 0), check())
        assertEquals("20", kernel["b"])
        assertEquals(listOf(setOf(TweakGroup.GPU)), applied)
    }

    @Test
    fun `gives up on a value the system keeps changing`() {
        stubborn += "a"
        kernel["a"] = "1"
        repeat(6) { check() }
        assertEquals(TweakMonitor.MAX_ATTEMPTS, applied.size)
        assertEquals(TweakMonitor.Report(2, 0, 1), check())
    }

    @Test
    fun `value reset after every restore is also abandoned`() {
        repeat(6) { kernel["a"] = "1"; check() }
        assertEquals(TweakMonitor.MAX_ATTEMPTS, applied.size)
    }

    @Test
    fun `attempts are forgotten after a quiet period`() {
        repeat(3) { kernel["a"] = "1"; check() }
        repeat(TweakMonitor.STABLE_CHECKS) { check() }
        kernel["a"] = "1"
        check()
        assertEquals("10", kernel["a"])
    }

    @Test
    fun `a new choice starts with fresh attempts`() {
        stubborn += "a"
        kernel["a"] = "1"
        repeat(4) { check() }
        stubborn.clear()
        saved["a"] = "15"
        assertEquals(TweakMonitor.Report(2, 1, 0), check())
        assertEquals("15", kernel["a"])
    }

    @Test
    fun `missing nodes are ignored`() {
        kernel.remove("a")
        assertEquals(TweakMonitor.Report(2, 0, 0), check())
        assertEquals(0, applied.size)
    }

    @Test
    fun `choice made while waiting is not reverted`() {
        // Користувач змінив значення, доки служба чекала підтвердження: ядро й налаштування вже нові.
        var reads = 0
        val racing = TweakMonitor(
            targets = { saved.keys.map(::target) },
            readNodes = { paths ->
                kernel.filterKeys { it in paths }.also { if (reads++ == 0) { saved["a"] = "1" } }
            },
            reapply = { applied += it },
            confirmDelayMs = 0L
        )
        kernel["a"] = "1"
        runBlocking { racing.check() }
        assertEquals(0, applied.size)
    }

    @Test
    fun `a different change during confirmation needs its own check`() = runBlocking {
        var reads = 0
        val racing = TweakMonitor(
            targets = { saved.keys.map(::target) },
            readNodes = { if (reads++ == 0) mapOf("a" to "1") else mapOf("a" to "10", "b" to "1") },
            reapply = { applied += it },
            confirmDelayMs = 0L
        )
        racing.check()
        assertEquals(0, applied.size)
    }

    @Test
    fun `confirmations of other nodes do not shorten the quiet period`() {
        repeat(3) { kernel["a"] = "1"; check() }
        repeat(TweakMonitor.STABLE_CHECKS - 1) { kernel["b"] = "1"; check() }
        kernel["a"] = "1"
        check()
        assertEquals("1", kernel["a"])
    }

    @Test
    fun `idle checks enumerate targets only once`() = runBlocking {
        var scans = 0
        TweakMonitor(
            targets = { scans++; saved.keys.map(::target) },
            readNodes = { kernel },
            reapply = { error("already stable") }
        ).check()
        assertEquals(1, scans)
    }

    @Test(timeout = 5000)
    fun `screen off before a write cancels the restore`() = runBlocking {
        val confirming = CompletableDeferred<Unit>()
        val resumeRead = CompletableDeferred<Unit>()
        var reads = 0
        val keeper = TweakMonitor(
            targets = { listOf(target("a")) },
            readNodes = {
                if (++reads == 2) {
                    confirming.complete(Unit)
                    resumeRead.await()
                }
                mapOf("a" to "1")
            },
            reapply = { applied += it },
            confirmDelayMs = 0L
        )
        val job = launch { keeper.check() }
        confirming.await()
        job.cancelAndJoin()
        assertEquals(0, applied.size)
    }

    @Test(timeout = 5000)
    fun `screen off during a write still completes verification`() = runBlocking {
        val writing = CompletableDeferred<Unit>()
        val resumeWrite = CompletableDeferred<Unit>()
        var reads = 0
        val keeper = TweakMonitor(
            targets = { listOf(target("a")) },
            readNodes = { reads++; kernel },
            reapply = {
                writing.complete(Unit)
                resumeWrite.await()
                kernel["a"] = "10"
            },
            confirmDelayMs = 0L
        )
        kernel["a"] = "1"
        val job = launch { keeper.check() }
        writing.await()
        job.cancel()
        resumeWrite.complete(Unit)
        job.join()
        assertEquals(3, reads)
        assertEquals("10", kernel["a"])
    }
}
