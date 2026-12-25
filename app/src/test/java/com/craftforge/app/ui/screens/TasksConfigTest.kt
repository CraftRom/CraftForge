package com.craftforge.app.ui.screens

import com.craftforge.app.util.NodeValues
import com.craftforge.app.util.coreSets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TasksConfigTest {

    @Test
    fun `core sets grow from the most efficient cluster`() {
        assertEquals(listOf("0-3", "0-6", "0-7"), coreSets(listOf(listOf(4, 5, 6), listOf(0, 1, 2, 3), listOf(7)), listOf(700, 300, 1024)))
        // Snapdragon 439: швидкі ядра — 0-3.
        assertEquals(listOf("4-7", "0-7"), coreSets(listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6, 7)), listOf(1024, 673)))
        assertEquals("0-1,3", NodeValues.formatCpuList(listOf(3, 0, 1)))
        assertEquals(emptyList<String>(), coreSets(emptyList(), emptyList()))
    }

    @Test
    fun `share is read the way the kernel prints it`() {
        assertEquals(listOf("20", "100", "0", "33.5"), listOf("20.00", "max", "0.00\n", "33.50").map(::shareOf))
        assertTrue(NodeValues.matches("20", "20.00"))
        assertTrue(NodeValues.matches("100", "max"))
        assertTrue(NodeValues.matches("max", "max"))
        assertFalse(NodeValues.matches("0", "20.00"))
        assertFalse(NodeValues.matches("1", "20.00"))
        assertFalse(NodeValues.matches("20", "max"))
    }
}
