package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

class RootToolTest {

    private fun parse(answer: String, vararg installed: String) = RootTool.parse(answer, "27000") { name -> "1.0".takeIf { name in installed } }

    @Test
    fun `tool is recognised by its answer`() {
        assertEquals("Magisk" to "27.0", parse("27.0:MAGISKSU").let { it.name to it.version })
        assertEquals("KernelSU" to "1.0.5", parse("1.0.5:KernelSU").let { it.name to it.version })
        assertEquals("APatch" to "11039", parse("11039:APatch").let { it.name to it.version })
        assertEquals("su", parse("").name)
        assertEquals("OTHER", parse("2:OTHER").name)
    }

    @Test
    fun `manager tells forks apart unless there are several`() {
        assertEquals("KernelSU Next", parse("1.0.5:KernelSU", "com.rifsxd.ksunext").name)
        assertEquals("SukiSU Ultra", parse("1.0.5:KernelSU", "com.sukisu.ultra", "com.topjohnwu.magisk").name)
        val both = parse("1.0.5:KernelSU", "com.rifsxd.ksunext", "me.weishu.kernelsu")
        assertEquals("KernelSU", both.name)
        assertEquals(2, both.managers.size)
    }

    @Test
    fun `reason of missing root tells what to do`() {
        val absent = listOf("su: not found", "/sbin/su: not allowed to run")
        assertEquals(RootProblem.NONE, RootProblem.of(absent, hasManager = false))
        assertEquals(RootProblem.HIDDEN, RootProblem.of(absent, hasManager = true))
        assertEquals(RootProblem.REFUSED, RootProblem.of(listOf("su: refused, Permission denied"), hasManager = true))
        assertEquals(RootProblem.NO_ANSWER, RootProblem.of(listOf("su: no answer to the request"), hasManager = true))
    }
}
