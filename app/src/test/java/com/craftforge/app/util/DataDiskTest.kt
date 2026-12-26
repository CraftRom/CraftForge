package com.craftforge.app.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataDiskTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var root: File

    @Before
    fun setUp() {
        root = tmp.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun node(path: String, value: String = "") =
        File(root, path).apply { parentFile!!.mkdirs(); writeText(value) }

    private fun link(path: String, target: String) {
        val file = File(root, path).apply { parentFile!!.mkdirs() }
        Files.createSymbolicLink(file.toPath(), File(root, target).toPath())
    }

    private fun disk(name: String) = node("sys/block/$name/queue/scheduler", "[none]")

    private fun partition(disk: String, name: String) {
        node("sys/block/$disk/$name/partition", "1")
        node("dev/block/$name")
        link("sys/class/block/$name", "sys/block/$disk/$name")
    }

    @Test
    fun `encrypted data on another ufs lun`() {
        disk("sda"); disk("sdc"); disk("dm-7"); disk("dm-45")
        partition("sdc", "sdc33")
        node("dev/block/dm-45")
        node("sys/block/dm-45/slaves/dm-7/x")
        node("sys/block/dm-7/slaves/sdc33/x")
        node("proc/mounts", "/dev/root / ext4 ro 0 0\n/dev/block/dm-45 /data f2fs rw 0 0\n/dev/block/dm-9 /data/x ext4 rw 0 0\n")

        val found = DataDisk.detect(root.path)!!

        assertEquals(DataDisk("sdc", listOf("dm-45", "dm-7")), found)
        assertEquals("UFS", found.type)
        assertEquals(listOf("sdc", "dm-45", "dm-7"), found.devicesFor(DataDisk.READ_AHEAD))
        assertEquals(listOf("sdc"), found.devicesFor("scheduler"))
    }

    @Test
    fun `unencrypted data on emmc`() {
        disk("mmcblk0"); disk("mmcblk1")
        partition("mmcblk0", "mmcblk0p80")
        node("proc/mounts", "/dev/block/mmcblk0p80 /data ext4 rw 0 0\n")

        val found = DataDisk.detect(root.path)!!

        assertEquals(DataDisk("mmcblk0", emptyList()), found)
        assertEquals("eMMC", found.type)
    }

    @Test
    fun `partition name is used when data is not in mounts`() {
        disk("sda")
        partition("sda", "sda20")
        link("dev/block/by-name/userdata", "dev/block/sda20")
        node("proc/mounts", "tmpfs /data tmpfs rw 0 0\n")
        assertEquals(DataDisk("sda", emptyList()), DataDisk.detect(root.path))
    }

    @Test
    fun `a known disk name is insufficient to identify userdata`() {
        node("proc/mounts")
        assertNull(DataDisk.detect(root.path))
        RootManager.clearNodeCaches()
        disk("mmcblk0")
        assertNull(DataDisk.detect(root.path))
    }

    @Test
    fun ambiguousMapperCannotTargetTheFirstDisk() {
        disk("sda"); disk("sdb"); disk("dm-1")
        node("dev/block/dm-1")
        node("sys/block/dm-1/slaves/sda/x")
        node("sys/block/dm-1/slaves/sdb/x")
        node("proc/mounts", "/dev/block/dm-1 /data f2fs rw 0 0\n")
        assertNull(DataDisk.detect(root.path))
    }

    @Test
    fun staleQueuePathsAreRejectedEvenWhenTheDeviceExists() {
        disk("sda"); disk("sdb")
        partition("sda", "sda1")
        partition("sdb", "sdb1")
        val mounts = node("proc/mounts", "/dev/block/sda1 /data ext4 rw 0 0\n")
        val queue = node("sys/block/sda/queue/read_ahead_kb", "128")
        assertEquals("sda", DataDisk.detect(root.path)?.name)
        mounts.writeText("/dev/block/sdb1 /data ext4 rw 0 0\n")
        assertEquals("storage_changed", RootManager.writeNode(queue.path, "512").err)
        assertEquals("128", queue.readText())
    }
}
