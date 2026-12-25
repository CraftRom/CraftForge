package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeValuesTest {

    @Test
    fun `scheduler readback lists every option with the active one in brackets`() {
        val raw = "mq-deadline kyber [bfq] none"
        assertEquals("bfq", NodeValues.selected(raw))
        assertEquals(listOf("mq-deadline", "kyber", "bfq", "none"), NodeValues.options(raw))
        assertTrue(NodeValues.matches("bfq", raw))
        assertFalse(NodeValues.matches("none", raw))
    }

    @Test
    fun `module bool parameters read back as letters`() {
        assertTrue(NodeValues.matches("1", "Y\n"))
        assertTrue(NodeValues.matches("0", "N"))
        assertFalse(NodeValues.matches("1", "N"))
    }

    @Test
    fun `mglru reads back as a hex mask`() {
        assertTrue(NodeValues.matches("y", "0x0007"))
        assertTrue(NodeValues.matches("n", "0x0000"))
        assertFalse(NodeValues.matches("n", "0x0007"))
    }

    @Test
    fun `different numbers never match`() {
        assertFalse(NodeValues.matches("60", "100"))
        assertFalse(NodeValues.matches("3", "1"))
        assertFalse(NodeValues.matches("60", null))
        assertTrue(NodeValues.matches("95 85", "95\t85\n"))
    }

    @Test
    fun `option lookup compares whole values`() {
        val options = listOf("0 (Disabled)", "60 (Balanced)", "100 (Aggressive)", "50")
        assertNull(NodeValues.findOption("6", options))
        assertNull(NodeValues.findOption("10", options))
        assertNull(NodeValues.findOption("", options))
        assertEquals("60 (Balanced)", NodeValues.findOption("60", options))
        assertEquals("50", NodeValues.findOption("50\n", options))
        assertEquals("85 75 (Default)", NodeValues.findOption("85 75", listOf("85 75 (Default)")))
    }

    @Test
    fun `cpu lists support ranges and separators`() {
        assertEquals(listOf(0, 1, 2, 3, 6), NodeValues.parseCpuList("0-3,6\n"))
        assertEquals(listOf(4, 5), NodeValues.parseCpuList("4 5"))
        assertEquals(emptyList<Int>(), NodeValues.parseCpuList("\n"))
        assertEquals(emptyList<Int>(), NodeValues.parseCpuList("3-"))
    }

    @Test
    fun `only the leading columns decide on a two cluster soc`() {
        // Ядро WALT показує стовпчики під чотири кластери, а записує лише перший із них.
        assertTrue(NodeValues.leadingColumnsMatch("90", "90\t95\t95", 1))
        assertFalse(NodeValues.leadingColumnsMatch("90", "90\t95\t95", 2))
        assertTrue(NodeValues.leadingColumnsMatch("90 90 90", "90\t90\t95", 2))
        assertFalse(NodeValues.leadingColumnsMatch("90", "95\t95\t95", 1))
        assertEquals("90 95", NodeValues.leadingColumns("90\t95\t95", 2))
    }

    @Test
    fun `one value fills every column of a multi cluster node`() {
        assertEquals("90 90", NodeValues.broadcast("90", "95\t85"))
        assertEquals("90", NodeValues.broadcast("90", "95"))
        assertEquals("schedutil", NodeValues.broadcast("schedutil", "walt performance"))
        assertEquals("90", NodeValues.collapse("90\t90"))
        assertEquals("95 85", NodeValues.collapse("95\t85"))
    }

    @Test
    fun `fast open is read by its first bits`() {
        listOf("3", "1027", " 3\n").forEach { assertTrue(it, NodeValues.isFastOpen(it)) }
        listOf("0", "1", "2", "1025", "", null).forEach { assertFalse(it, NodeValues.isFastOpen(it)) }
    }
}
