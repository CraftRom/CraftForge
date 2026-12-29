package com.craftforge.app.util

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RestoreAfterBootTest {

    @Test
    fun `waits for late root and repeats only what is left`() = runTest {
        val calls = mutableListOf<String>()
        restoreAfterBoot(
            mapOf("done" to { calls += "done"; true }, "late" to { calls += "late"; calls.count { it == "late" } == 3 }),
            attempts = 6, retryMs = 1_000
        )
        assertEquals(listOf("done", "late", "late", "late"), calls)
        assertEquals(2_000L, currentTime)
    }

    @Test
    fun `gives up and survives an error`() = runTest {
        var calls = 0
        restoreAfterBoot(mapOf("broken" to { error("boom") }, "never" to { calls++; false }), attempts = 2, retryMs = 1_000)
        assertEquals(2, calls)
    }
}
