package com.craftforge.app.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.craftforge.app.ui.screens.TweaksRoute
import com.craftforge.app.ui.theme.Appearance
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import com.craftforge.app.util.RootManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class NavigationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private val route get() = nav.currentDestination?.route

    @Before
    fun setUp() {
        RootManager.resetForTests(emptyList())
        RootManager.hasRoot()
        val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication())
        compose.setContent {
            nav = rememberNavController()
            DeviceTheme { CraftForgeApp(viewModel, Appearance(), {}, nav) }
        }
        compose.waitForIdle()
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun tab(name: String) = compose.onNode(hasText(name) and isSelectable())
    private fun open(text: String) {
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text))
        compose.onNode(hasText(text)).performClick()
        compose.waitForIdle()
    }
    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun `each tab keeps its own screen and a second tap returns to its start`() {
        tab("Система").performClick()
        open("Без root")
        assertEquals(TweaksRoute.HIDDEN.path, route)
        tab("Головна").performClick()
        compose.waitForIdle()
        assertEquals(AppDestinations.HOME.route, route)
        tab("Твіки").performClick()
        compose.waitForIdle()
        assertEquals(TweaksRoute.MAIN.path, route)
        tab("Система").performClick()
        compose.waitForIdle()
        assertEquals(TweaksRoute.HIDDEN.path, route)
        tab("Система").performClick()
        compose.waitForIdle()
        assertEquals(TweaksRoute.SYSTEM.path, route)
        back()
        assertEquals(AppDestinations.HOME.route, route)
    }

    @Test
    fun `screens opened from home return there`() {
        open("Оформлення")
        assertEquals(APPEARANCE_ROUTE, route)
        tab("Головна").assertIsSelected()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.waitForIdle()
        assertEquals(AppDestinations.HOME.route, route)

        open("Профіль: Заводський")
        assertEquals(TweaksRoute.PROFILES.path, route)
        tab("Твіки").assertIsSelected()
        back()
        assertEquals(AppDestinations.HOME.route, route)

        open("Профіль: Заводський")
        tab("Твіки").performClick()
        compose.waitForIdle()
        assertEquals(TweaksRoute.MAIN.path, route)
        compose.onNode(hasText("Системні твіки")).assertIsDisplayed()
    }

    @Test
    fun `every section can be opened from home`() {
        for ((title, path, section) in listOf(
            Triple("Системні твіки", TweaksRoute.MAIN.path, "Твіки"),
            Triple("Приховані налаштування, застосунки, root і Shizuku", TweaksRoute.SYSTEM.path, "Система"),
            Triple("Root-доступ", TweaksRoute.ACCESS.path, "Система"),
            Triple("Програма та оновлення", UPDATE_ROUTE, "Головна")
        )) {
            open(title)
            assertEquals(path, route)
            tab(section).assertIsSelected()
            back()
            assertEquals(AppDestinations.HOME.route, route)
        }
    }
}
