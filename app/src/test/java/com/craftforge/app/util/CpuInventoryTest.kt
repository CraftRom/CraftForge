package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CpuInventoryTest {
    @Test
    fun `present includes offline cores and allows gaps`() {
        assertEquals((0..9).toList(), CpuInventory.present { "0-9\n" })
        assertEquals(listOf(0, 1, 4, 6, 7), CpuInventory.present { "0-1,4,6-7" })
        assertEquals(listOf(0), CpuInventory.present { "0" })
    }

    @Test
    fun `invalid inventory triggers fallback without expanding huge ranges`() {
        for (raw in listOf(null, "", "0-3,error", "0-2147483647", "4-2", "0-999")) {
            assertTrue(CpuInventory.present { raw }.isEmpty())
        }
    }

    @Test
    fun `one batch fills only hidden cores without shifting offline neighbours`() {
        val paths = mapOf(0 to "a", 1 to "b", 2 to "c", 4 to "d")
        val direct = mapOf("a" to "1800000", "c" to "n/a", "d" to "3100000")
        var calls = 0
        val result = CpuInventory.frequencies(paths, direct::get) {
            calls++
            assertEquals(listOf("b", "c"), it)
            mapOf("c" to "2400000\n")
        }
        assertEquals(1, calls)
        assertEquals(listOf(1800, 0, 2400, 0, 3100), result)
        assertEquals(listOf(1800, 0, 0, 0, 3100), CpuInventory.frequencies(paths, direct::get, null))
    }

    @Test
    fun `direct readings avoid root and missing readings stay unknown`() {
        val paths = mapOf(0 to "a")
        assertEquals(listOf(1234), CpuInventory.frequencies(paths, { "1234000" }) { error("unexpected root") })
        assertTrue(CpuInventory.frequencies(paths, { null }, null).isEmpty())
    }
}
