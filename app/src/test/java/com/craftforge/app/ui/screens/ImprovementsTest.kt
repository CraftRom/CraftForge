package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.craftforge.app.ui.Preloader
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.Advice
import com.craftforge.app.util.CpuTweak
import com.craftforge.app.util.TweakApplier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class ImprovementsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `each parameter belongs to the page where it is changed`() {
        val expected = mapOf(
            "saved_watermark_scale" to TweaksRoute.IO_CONFIG, TweakApplier.ZRAM_KEY to TweaksRoute.IO_CONFIG, "saved_readahead" to TweaksRoute.IO_CONFIG,
            "saved_cpuset_bg" to TweaksRoute.TASKS_CONFIG, "saved_uclamp_top_min" to TweaksRoute.TASKS_CONFIG,
            "saved_probe_hispeed_load" to TweaksRoute.CPU_CONFIG, "cluster_0_max_khz" to TweaksRoute.CPU_CONFIG, "saved_group_up_migrate" to TweaksRoute.CPU_CONFIG
        )
        assertEquals(expected, expected.mapValues { Improvements.routeOf(it.key) })
        assertEquals(TweaksRoute.CPU_CONFIG, Improvements.routeOf(Advice.SLEEP.key))
    }

    @Test
    fun `own choice is not called a mistake, but a harmful value still is`() {
        val found = Improvements.merge(listOf("saved_watermark_scale", "saved_dirty_ratio", "saved_page_cluster"), listOf(Advice.DIRTY_RATIO, Advice.PAGE_CLUSTER), setOf("saved_watermark_scale", "saved_dirty_ratio"))
        assertEquals(mapOf("saved_dirty_ratio" to false, "saved_page_cluster" to true), found.associate { it.key to it.isScheme })
    }

    @Test
    fun `page names what can be improved and leads there`() {
        var opened: TweaksRoute? = null
        val items = listOf("saved_watermark_scale", "saved_dirty_ratio").map { Improvement(TweaksRoute.IO_CONFIG, it, isScheme = true) }
        compose.setContent { DeviceTheme { ImprovementsCard(items, infoCardStyles()) { opened = it } } }
        compose.onNodeWithText("Можна поліпшити 2 параметри").assertIsDisplayed().performClick()
        assertEquals(TweaksRoute.SCHEMES, opened)
    }

    @Test
    fun `every advice has a name here too`() = Advice.entries.forEach { assertEquals(it.title, titleOf(it.key)) }

    /** На Snapdragon 8 Elite Gen 5 саме читання цих вузлів закриває сусідні до перезавантаження. */
    @Test
    fun `migration thresholds are never read ahead blindly`() {
        val commands = Preloader.commands()
        assertEquals(commands.distinct(), commands)
        assertTrue(CpuTweak.entries.filter { it.isThreshold }.flatMap { it.nodes }.none { node -> commands.any { node in it } })
        assertTrue(commands.any { "/proc/sys/vm/swappiness" in it })
    }
}
