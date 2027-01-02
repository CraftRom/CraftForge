package com.craftforge.app.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QuestionMemoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val file by lazy { File(tmp.root, "questions") }
    private val memory by lazy { QuestionMemory(file) }

    @Test
    fun `the same questions are asked next time`() {
        assertNull(memory.load())
        val swappiness = RootManager.nodeCommands("/proc/sys/vm/swappiness")
        val zram = RootManager.nodeCommands("/sys/block/zram0/disksize")
        memory.save(listOf(swappiness[2], zram[0], zram[1], "ls -d '/sys/x'/policy*", "exit 1"))
        assertEquals(setOf(swappiness[2], zram[0], zram[1]), memory.load()!!.toSet())
    }

    /** Файл читає root, тож нічого, крім шляхів вузлів, з нього взяти не можна. */
    @Test
    fun `nothing but paths of nodes is taken from the file`() {
        file.writeText("2 /proc/a'; reboot; '\n2 /data/data/x\n9 /proc/b\nreboot\n2 /sys/../data/x\n2 /proc/ok")
        assertEquals(listOf(RootManager.nodeCommands("/proc/ok")[2]), memory.load())
    }

    @Test
    fun `thresholds that may lock others are forgotten`() {
        memory.save(CpuTweak.UP_MIGRATE.nodes.flatMap(RootManager::nodeCommands))
        assertFalse(file.exists())
    }
}
