package com.craftforge.app.ui.screens

import com.craftforge.app.util.FeatureSupport
import com.craftforge.app.util.kernelOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class SearchTest {

    private val items = listOf(
        Found("Сховище", "Планувальник і пам'ять", TweaksRoute.IO_CONFIG),
        Found("Пам'ять ZRAM", "Стиснення", TweaksRoute.IO_CONFIG),
        Found("Мережа", "TCP", TweaksRoute.NET_CONFIG)
    )
    private fun titles(query: String) = search(items, query).map { it.title }

    @Test
    fun `title matches come first and every word is needed`() {
        assertEquals(listOf("Пам'ять ZRAM", "Сховище"), titles("ПАМ\u2019ЯТЬ"))
        assertEquals(listOf("Пам'ять ZRAM"), titles(" zram  пам "))
        assertTrue(titles("zram tcp").isEmpty())
        assertTrue(titles("  ").isEmpty())
    }

    @Test
    fun `every kernel setting can be found`() {
        val titles = kernelOptions.filterNot { it.isRepair }.map { it.title } + FeatureSupport.CPU_TITLES.values + FeatureSupport.TASK_TITLES.values +
            FeatureSupport.STORAGE_TITLES.values + FeatureSupport.NETWORK_TITLES.values
        val resources = RuntimeEnvironment.getApplication().resources
        assertEquals(emptyList<String>(), (titles - SETTINGS.map { it.title }.toSet()).map(resources::getString))
    }

    @Test
    fun `no entry has an unfilled placeholder`() {
        val resources = RuntimeEnvironment.getApplication().resources
        SETTINGS.forEach { entry ->
            val text = resources.getString(entry.title) + resources.getString(entry.subtitle)
            assertFalse(text, "%1" in text)
        }
    }

    @Test
    fun `trim is found where it works without root`() {
        val resources = org.robolectric.RuntimeEnvironment.getApplication().resources
        fun route(isRooted: Boolean) = ownSettings(resources, isRooted).single { it.title == resources.getString(com.craftforge.app.R.string.care_trim) }.route
        assertEquals(TweaksRoute.IO_CONFIG, route(isRooted = true))
        assertEquals(TweaksRoute.SYSTEM, route(isRooted = false))
    }
}
