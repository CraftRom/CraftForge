package com.craftforge.app.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SwapReaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `only kernels with the slow swapoff need help`() {
        listOf("4.9.337-perf", "4.19.325-cip", "5.0.0").forEach { assertTrue(it, SwapReader.isWorthIt(it)) }
        listOf("5.1.0", "5.10.198-android13", "6.1.99", "", null).forEach { assertFalse("$it", SwapReader.isWorthIt(it)) }
    }

    @Test
    fun `only regions with swapped pages are read`() {
        val smaps = """
            12c00000-13000000 rw-p 00000000 00:00 0                                  [anon:dalvik-main space]
            Rss:                 100 kB
            Swap:                 40 kB
            SwapPss:              40 kB
            7f0000-7f1000 r--p 00000000 fe:01 77 /system/lib64/libc.so
            Swap:                  0 kB
            ffffffffff600000-ffffffffff601000 r-xp 00000000 00:00 0                  [vsyscall]
            Swap:                  4 kB
        """.trimIndent()
        assertEquals(listOf(0x12c00000L until 0x13000000L), SwapReader.swappedRegions(smaps.lineSequence()))
    }

    /** Процес може зникнути або мати незвичні файли: решту це не зупиняє. */
    @Test
    fun `broken processes are skipped`() {
        val proc = tmp.newFolder("proc")
        File(proc, "1").mkdir()
        File(proc, "2").mkdir()
        File(proc, "2/status").writeText("VmSwap:\t 40 kB\n")
        SwapReader.readAll(proc, 4096, threads = 2)
    }

    @Test
    fun `swappiness is zero only while pages are read`() {
        val swappiness = tmp.newFile().apply { writeText("60\n") }
        val seen = File(tmp.root, "seen")
        fun run(exit: String) {
            val bin = File(tmp.root, "bin").apply { mkdir() }
            File(bin, "app_process").apply { writeText("#!/bin/sh\ncat ${swappiness.path} > ${seen.path}; echo \"\$CLASSPATH \$*\" >> ${seen.path}\n$exit\n"); setExecutable(true) }
            ProcessBuilder("sh", "-c", RootManager.LEAVE_CGROUPS.replace("/sys/fs/cgroup", "/none").replace("/acct", "/none") + SwapReader.command("/data/a b.apk", 4096, 5, swappiness.path))
                .apply { environment()["PATH"] = "${bin.path}:${System.getenv("PATH")}" }.start().waitFor()
            assertEquals(listOf("0", "/data/a b.apk /system/bin com.craftforge.app.util.SwapReader 4096"), seen.readLines())
            assertEquals("60", swappiness.readText().trim())
        }
        run("exit 0")
        run("exit 1")
        run("kill -TERM \$PPID")
    }

    @Test
    fun missingSwappinessIsNeverCreated() {
        val missing = File(tmp.root, "absent")
        val command = SwapReader.command("app.apk", 4096, 1, missing.path)
        ProcessBuilder("sh", "-c", command).start().waitFor()
        assertFalse(missing.exists())
    }

    @Test
    fun vendorFieldsAndTruncatedHeadersNeverBreakTheWorker() {
        val smaps = sequenceOf(
            "4000-8000 rw-p 00000000 00:00 0", "anon_pages: 16 kB", "Swap: 16 kB",
            "a000-b000", "Swap: 4 kB", "c000-10000\trw-p 00000000 00:00 0", "Swap: 16 kB",
            "10000-14000 ---p 00000000 00:00 0", "Swap: 16 kB"
        )
        assertEquals(listOf(0x4000L until 0x8000L, 0xc000L until 0x10000L), SwapReader.swappedRegions(smaps))
    }

    @Test
    fun malformedReleaseDisablesOptionalHelper() {
        assertFalse(SwapReader.isWorthIt("999999999999.4"))
    }
}
