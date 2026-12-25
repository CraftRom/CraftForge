package com.craftforge.app.util

import com.craftforge.app.R
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FeatureSupportTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    @Test
    fun `writable, read only and missing nodes are told apart`() {
        val root = tmp.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        fun node(path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText("1") }
        node("proc/sys/vm/swappiness")
        node("proc/sys/net/ipv4/tcp_ecn").setReadOnly()

        val features = runBlocking { FeatureSupport(root.path).check() }.flatMap { it.features }
        fun of(title: Int) = features.single { it.title == title }
        assertEquals(Feature(R.string.io_zram_swappiness_title, Support.AVAILABLE, "/proc/sys/vm/swappiness"), of(R.string.io_zram_swappiness_title))
        assertEquals(Feature(R.string.net_ecn, Support.READ_ONLY, "/proc/sys/net/ipv4/tcp_ecn"), of(R.string.net_ecn))
        assertEquals(Support.MISSING, of(R.string.net_tcp).support)
        assertEquals(Support.MISSING, of(R.string.gpu_governor).support)
    }

    @Test
    fun `every tweak of the app is listed`() {
        // Пороги міграції в застосунку — один рядок.
        assertEquals(CpuTweak.entries.toSet() - CpuTweak.DOWN_MIGRATE, FeatureSupport.CPU_TITLES.keys)
        val listed = FeatureSupport.TASK_TITLES.keys + FeatureSupport.STORAGE_TITLES.keys + FeatureSupport.NETWORK_TITLES.keys
        assertEquals(SavedNodeTweaks.nodeKeys, listed)
        assertTrue(listed.all { SavedNodeTweaks.nodesOf(it).isNotEmpty() })
    }
}
