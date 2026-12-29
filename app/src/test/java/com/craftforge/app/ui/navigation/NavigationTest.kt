package com.craftforge.app.ui.navigation

import android.app.AppOpsManager
import android.os.Process
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.craftforge.app.ui.screens.TweaksRoute
import com.craftforge.app.ui.theme.Appearance
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.createFakeSu
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class NavigationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private var openHistory by mutableStateOf(false)
    private val route get() = nav.currentDestination?.route

    @Before
    fun setUp() {
        RootManager.resetForTests(emptyList())
        RootManager.hasRoot()
        val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication())
        compose.setContent {
            nav = rememberNavController()
            DeviceTheme { CraftForgeApp(viewModel, Appearance(), {}, nav, openHistory, onHistoryOpened = { openHistory = false }) }
        }
        compose.waitForIdle()
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun open(text: String) {
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text))
        compose.onNode(hasText(text)).performClick()
        compose.waitForIdle()
    }
    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun tapBack() {
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.waitForIdle()
    }

    @Test
    fun `there is no navigation bar`() {
        compose.onAllNodes(isSelectable()).assertCountEquals(0)
    }

    @Test
    fun `every section opens from home and returns there`() {
        for ((title, path) in listOf(
            "Профіль: Заводський" to TweaksRoute.PROFILES.path,
            "Root-доступ" to TweaksRoute.ACCESS.path,
            "Системні твіки" to TweaksRoute.MAIN.path,
            "Батарея, приховані налаштування, застосунки, root і Shizuku" to TweaksRoute.SYSTEM.path,
            "Пошук" to SEARCH_ROUTE,
            "Резервна копія" to BACKUP_ROUTE,
            "Оформлення" to APPEARANCE_ROUTE,
            "Програма та оновлення" to UPDATE_ROUTE
        )) {
            open(title)
            assertEquals(path, route)
            tapBack()
            assertEquals(HOME_ROUTE, route)
            open(title)
            back()
            assertEquals(HOME_ROUTE, route)
        }
    }

    @Test
    fun `advice stays in its section while there is nothing to change`() {
        compose.onNodeWithText("Рекомендовані налаштування").assertDoesNotExist()
        open("Системні твіки")
        open("Рекомендовані налаштування")
        assertEquals(TweaksRoute.RECOMMENDED.path, route)
    }

    @Test
    fun `screens inside a section return to its menu`() {
        open("Батарея, приховані налаштування, застосунки, root і Shizuku")
        open("Без root")
        assertEquals(TweaksRoute.HIDDEN.path, route)
        tapBack()
        assertEquals(TweaksRoute.SYSTEM.path, route)
        tapBack()
        assertEquals(HOME_ROUTE, route)
    }

    @Test
    fun `notification opens the battery history once`() {
        repeat(2) {
            openHistory = true
            compose.waitForIdle()
            assertEquals(TweaksRoute.BATTERY.path, route)
            assertEquals(false, openHistory)
        }
        tapBack()
        assertEquals(HOME_ROUTE, route)
    }

    @Test
    fun `search leads to the setting and back to the results`() {
        open("Пошук")
        compose.onNode(hasSetTextAction()).performTextInput("zram")
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("Алгоритм ZRAM")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Алгоритм ZRAM").performClick()
        compose.waitForIdle()
        assertEquals(TweaksRoute.IO_CONFIG.path, route)
        tapBack()
        assertEquals(SEARCH_ROUTE, route)
        compose.onNodeWithText("Алгоритм ZRAM").assertExists()
    }

    @Test
    fun `nights are found by search and explain an empty page`() {
        open("Пошук")
        compose.onNode(hasSetTextAction()).performTextInput("нічний розряд")
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("Перелік за 30 днів", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Перелік за 30 днів", substring = true)).performClick()
        compose.waitForIdle()
        assertEquals(TweaksRoute.NIGHTS.path, route)
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("Ночей ще немає")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `refresh rate and kernel log open without root`() {
        open("Батарея, приховані налаштування, застосунки, root і Shizuku")
        open("Частота екрана для застосунків")
        assertEquals(TweaksRoute.REFRESH_RATE.path, route)
        tapBack()
        open("Перезавантаження та журнал ядра")
        assertEquals(TweaksRoute.BOOT_LOG.path, route)
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("Останній запуск")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `battery history opens from the system section`() {
        open("Системні твіки")
        compose.onNodeWithText("Історія батареї").assertDoesNotExist()
        tapBack()
        open("Батарея, приховані налаштування, застосунки, root і Shizuku")
        open("Історія батареї")
        assertEquals(TweaksRoute.BATTERY.path, route)
        tapBack()
        assertEquals(TweaksRoute.SYSTEM.path, route)
    }

    @Test
    fun `battery use by apps leads to Shizuku without access`() {
        open("Батарея, приховані налаштування, застосунки, root і Shizuku")
        open("Витрата батареї програмами")
        assertEquals(TweaksRoute.APP_POWER.path, route)
        compose.onNodeWithText("Активність застосунків").assertDoesNotExist()
        compose.onNode(hasText("Витрату батареї за застосунками", substring = true)).performClick()
        assertEquals(TweaksRoute.ACCESS.path, route)
    }

    @Test
    fun `app activity opens from the apps section and asks for access`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_DEFAULT)
        open("Батарея, приховані налаштування, застосунки, root і Shizuku")
        open("Активність застосунків")
        assertEquals(TweaksRoute.APP_USAGE.path, route)
        compose.onNodeWithText("Потрібен доступ до статистики").assertExists()
        tapBack()
        assertEquals(TweaksRoute.SYSTEM.path, route)
    }

    @Test
    fun `the previous screen is gone before the next one appears`() {
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Оформлення"))
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Оформлення").performClick()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(APPEARANCE_ROUTE, route)
        assertEquals("both screens take part in the transition", 2, nav.visibleEntries.value.size)
        compose.mainClock.advanceTimeBy(400)
        assertEquals("and only one is left", 1, nav.visibleEntries.value.size)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun `back gesture follows the finger and can be cancelled`() {
        open("Оформлення")
        val back = compose.activity.onBackPressedDispatcher
        fun swipe(progress: Float) = BackEventCompat(progress * 100, 100f, progress, BackEventCompat.EDGE_LEFT)
        compose.runOnUiThread { back.dispatchOnBackStarted(swipe(0f)) }
        compose.waitForIdle()
        compose.runOnUiThread { back.dispatchOnBackProgressed(swipe(0.4f)) }
        compose.waitForIdle()
        compose.onNodeWithText("Резервна копія").assertExists("the previous screen is already visible")
        compose.runOnUiThread { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertEquals(APPEARANCE_ROUTE, route)
        compose.onNodeWithText("Резервна копія").assertDoesNotExist()

        compose.runOnUiThread { back.dispatchOnBackStarted(swipe(0f)); back.dispatchOnBackProgressed(swipe(0.6f)) }
        compose.waitForIdle()
        back()
        assertEquals(HOME_ROUTE, route)
    }

    @Test
    fun `asking for root again runs a new check`() {
        open("Root-доступ")
        compose.onNodeWithText("Немає root-доступу").assertExists()
        val dir = createTempDirectory().toFile()
        RootManager.suCandidates = listOf(createFakeSu(dir))
        compose.onNodeWithText("Запитати root ще раз").performClick()
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("Немає root-доступу")).fetchSemanticsNodes().isEmpty() && RootManager.rootState == true }
        dir.deleteRecursively()
    }
}
