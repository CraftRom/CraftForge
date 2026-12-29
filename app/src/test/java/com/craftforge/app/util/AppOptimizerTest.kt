package com.craftforge.app.util

import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test

class AppOptimizerTest {

    private fun AppOptimizer.finish(): OptimizeState {
        val deadline = System.nanoTime() + 10_000_000_000
        while (state.value.isRunning && System.nanoTime() < deadline) Thread.sleep(5)
        return state.value
    }

    @Test
    fun `refusals are counted`() {
        val optimizer = AppOptimizer { RootManager.CmdResult(0, if ("x.bad" in it) "Failure: package not found" else "Success", "") }
        optimizer.start(CoroutineScope(Dispatchers.IO), listOf("x.a", "x.bad", "x.b"))
        assertEquals(OptimizeState(done = 3, total = 3, failed = 1), optimizer.finish())
    }

    @Test
    fun `it runs once and stops after the current app`() {
        val started = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val optimizer = AppOptimizer { started.countDown(); gate.await(); RootManager.CmdResult(0, "Success", "") }
        val scope = CoroutineScope(Dispatchers.IO)
        optimizer.start(scope, listOf("x.a", "x.b", "x.c"))
        started.await()
        optimizer.start(scope, listOf("x.other"))
        optimizer.stop()
        gate.countDown()
        assertEquals(OptimizeState(done = 1, total = 3), optimizer.finish())
    }

    @Test
    fun `stopping before the first app does not hang`() {
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(dispatcher)
        val optimizer = AppOptimizer { error("must not run") }
        optimizer.start(scope, listOf("x.a"))
        optimizer.stop()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(OptimizeState(done = 0, total = 1), optimizer.state.value)
    }
}
