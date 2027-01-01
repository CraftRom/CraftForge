package com.craftforge.app.util

import com.craftforge.app.shell.PrivilegeLevel
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StorageCareTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun node(path: String, value: String) = File(tmp.root, path).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    private fun entry(bytes: Long, time: Long) =
        "========================================\n2026-12-30 03:00:00 storage_trim (text, 25 bytes)\nunknown 9 9\ninternal $bytes $time\n"

    private fun care(trim: RootManager.CmdResult, vararg reports: String, onTrim: () -> Unit = {}): StorageCare {
        val left = reports.toMutableList()
        return StorageCare(tmp.root.path) { command, _ ->
            if ("sm fstrim" in command) trim.also { onTrim() } else RootManager.CmdResult(0, "Drop box contents: 5 entries\n\n" + left.removeAt(0), "")
        }
    }

    private val ok = RootManager.CmdResult(0, "PersistableBundle[{}]", "")

    @Test
    fun `state of the data partition is read from its own device`() {
        node("proc/mounts", "/dev/block/dm-1 / ext4 ro 0 0\n/dev/block/sda9 /data ext4 rw 0 0\n/dev/block/dm-48 /data f2fs rw,discard 0 0\n/dev/block/dm-48 /data/user/0 f2fs rw 0 0")
        node("sys/fs/f2fs/dm-48/free_segments", "1024\n")
        node("sys/fs/f2fs/dm-48/dirty_segments", "10\n")
        node("sys/fs/f2fs/dm-48/lifetime_write_kbytes", "2048\n")
        node("data/system/last-fstrim", "").setLastModified(1_700_000_000_000)
        assertEquals(StorageState("f2fs", 2L shl 30, 20L shl 20, 2048, 1_700_000_000_000), StorageCare(tmp.root.path).read())
    }

    @Test
    fun `without root the last maintenance comes from the storage service`() {
        RootManager.resetForTests(emptyList())
        node("proc/mounts", "/dev/block/dm-48 /data f2fs rw 0 0")
        node("sys/fs/f2fs/dm-48/free_segments", "1024\n")
        fun read(answer: String) = StorageCare(tmp.root.path, { PrivilegeLevel.SHELL }) { command, _ ->
            assertTrue("dumpsys mount" in command)
            RootManager.CmdResult(0, answer, "")
        }.read()
        val time = java.time.LocalDateTime.of(2026, 12, 30, 3, 0, 5).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(StorageState("f2fs", null, null, null, time), read("Last maintenance: 2026-12-30 03:00:05"))
        assertNull(read("Last maintenance: unknown")?.maintainedMs)
    }

    @Test
    fun `missing values are not made up`() {
        assertNull(StorageCare(tmp.root.path).read())
        node("proc/mounts", "/dev/block/sda9 /data ext4 rw 0 0")
        assertEquals(StorageState("ext4", null, null, null, null), StorageCare(tmp.root.path).read())
    }

    @Test
    fun `only a new report counts as the result`() {
        val old = entry(100, 5)
        assertEquals(TrimResult.Done(300), care(ok, old, old + entry(300, 7)).trim())
        assertEquals(TrimResult.Done(0), care(ok, "", entry(0, 7)).trim())
        assertEquals(TrimResult.Unknown, care(ok, old, old).trim())
    }

    @Test
    fun `timeout and refusal are different`() {
        assertEquals(TrimResult.Slow, care(RootManager.CmdResult(124, "", ""), "").trim())
        assertEquals(TrimResult.Slow, care(RootManager.CmdResult(-1, "", RootManager.ERR_TIMEOUT), "").trim())
        assertEquals(TrimResult.Failed, care(RootManager.CmdResult(127, "", "not found"), "").trim())
    }

    @Test
    fun `second trim does not start while the first one runs`() {
        lateinit var care: StorageCare
        care = care(ok, "", "") {
            assertTrue(care.isTrimming.value)
            assertNull(care.trim())
        }
        assertEquals(TrimResult.Unknown, care.trim())
        assertFalse(care.isTrimming.value)
    }
}
