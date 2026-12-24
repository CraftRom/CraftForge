package com.craftforge.app.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class TweakQueueTest {

    /** Потік, який нічого не виконує, як завислий головний. */
    private object Stuck : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
    }

    @Test
    fun `a busy caller thread does not hold the queue`() = runBlocking {
        val done = CompletableDeferred<Unit>()
        CoroutineScope(Stuck).launch(start = CoroutineStart.UNDISPATCHED) { TweakQueue.run { done.complete(Unit) } }
        withTimeout(5_000) {
            done.await()
            assertEquals(1, TweakQueue.run { 1 })
        }
    }

    @Test
    fun `a cancelled or failed write frees the queue`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val job = launch { TweakQueue.run { started.complete(Unit); CompletableDeferred<Unit>().await() } }
        started.await()
        val waiting = launch { TweakQueue.run { } }
        waiting.cancel()
        job.cancel()
        runCatching { TweakQueue.run { error("boom") } }
        withTimeout(5_000) { assertEquals(2, TweakQueue.run { 2 }) }
    }
}
