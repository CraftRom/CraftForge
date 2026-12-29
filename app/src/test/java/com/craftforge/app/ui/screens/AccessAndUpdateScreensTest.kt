package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.update.Release
import com.craftforge.app.update.UpdateState
import com.craftforge.app.util.Advice
import com.craftforge.app.util.AppAction
import com.craftforge.app.util.AppState
import com.craftforge.app.util.Recommendation
import com.craftforge.app.util.RootProblem
import com.craftforge.app.util.RootTool
import com.craftforge.app.util.SystemApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-w400dp-h1000dp")
class AccessAndUpdateScreensTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val release = Release("v0.3.0", 30007, "2026-12-24", "### Нове\n- Підтримка Shizuku", "", "", 9_000_000, null, false)

    @Test
    fun `new version shows its changes and can be installed`() {
        var installed: Release? = null
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                UpdateCards(UpdateState(listOf(release)), infoCardStyles(), installed = 20204, isSupported = true) { installed = it }
            }
        }
        rule.onNodeWithText("Підтримка Shizuku").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Завантажити й встановити").performScrollTo().performClick()
        assertEquals(release, installed)
    }

    @Test
    fun `latest version offers nothing to install`() {
        rule.setContent { Column { UpdateCards(UpdateState(listOf(release)), infoCardStyles(), installed = 30007, isSupported = true) } }
        rule.onNodeWithText("У вас найновіша версія").assertIsDisplayed()
        rule.onNodeWithText("Завантажити й встановити").assertDoesNotExist()
    }

    @Test
    fun `root tool is named together with its manager`() {
        val tool = RootTool("KernelSU Next", "1.0.5", "12797", listOf(RootTool.Manager("KernelSU Next", "com.rifsxd.ksunext", "1.1")))
        rule.setContent { Column { AccessCards(true, tool, ShizukuState.MISSING, null, infoCardStyles()) } }
        rule.onNodeWithText("KernelSU Next 1.0.5").assertIsDisplayed()
        rule.onNodeWithText("Застосунок-менеджер: com.rifsxd.ksunext").assertIsDisplayed()
    }

    @Test
    fun `protected app has no actions and others can be turned off`() {
        val apps = listOf(
            SystemApp("com.miui.compass", "Compass", AppState.ENABLED, isHidden = true, isProtected = false),
            SystemApp("com.miui.securitycenter", "Безпека", AppState.ENABLED, isHidden = true, isProtected = true)
        )
        val actions = mutableListOf<Pair<String, AppAction>>()
        rule.setContent { SystemAppsList(apps, canChange = true, null, infoCardStyles(), {}) { app, action -> actions += app.packageName to action } }
        rule.onNodeWithText("Безпека").performClick()
        rule.onNodeWithText("Вимкнути").assertDoesNotExist()
        rule.onNodeWithText("Закрити").performClick()
        assertTrue(actions.isEmpty())
        rule.onNodeWithText("Compass").performClick()
        rule.onNodeWithText("Вимкнути").performClick()
        assertEquals(listOf("com.miui.compass" to AppAction.DISABLE), actions)
    }

    @Test
    fun `own app can only be disabled`() {
        val game = SystemApp("x.game", "Game", AppState.ENABLED, isHidden = true, isProtected = false, isSystem = false)
        rule.setContent { SystemAppsList(listOf(game), canChange = true, null, infoCardStyles(), {}) { _, _ -> } }
        rule.onNodeWithText("Game").assertDoesNotExist()
        rule.onNodeWithText("Встановлені вами · 1").performClick()
        rule.onNodeWithText("Game").performClick()
        rule.onNodeWithText("Вимкнути").assertExists()
        rule.onNodeWithText("Прибрати для цього користувача").assertDoesNotExist()
    }

    @Test
    fun `set asks first and everything can be brought back`() {
        val ads = SystemApp("com.miui.analytics", "Analytics", AppState.ENABLED, isHidden = true, isProtected = false)
        val off = SystemApp("com.miui.msa.global", "MSA", AppState.REMOVED, isHidden = true, isProtected = false)
        val calls = mutableListOf<Pair<List<SystemApp>, Boolean>>()
        rule.setContent {
            SystemAppsList(listOf(ads, off), canChange = true, null, infoCardStyles(), {}, setOf(off.packageName), { apps, turnOff -> calls += apps to turnOff }) { _, _ -> }
        }
        rule.onNodeWithText("Реклама та збір даних").performClick()
        assertTrue(calls.isEmpty())
        rule.onNodeWithText("Вимкнути").performClick()
        rule.onNodeWithText("Повернути все").performClick()
        assertEquals(listOf(listOf(ads) to true, listOf(off) to false), calls)
    }

    @Test
    fun `refused root can be asked for again`() {
        var retries = 0
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AccessCards(false, null, ShizukuState.MISSING, null, infoCardStyles(), RootProblem.REFUSED, { retries++ })
            }
        }
        rule.onNodeWithText("Root-менеджер відмовив", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Запитати root ще раз").performClick()
        assertEquals(1, retries)
        rule.onNodeWithText("Відкрити root-менеджер").assertDoesNotExist()
    }

    @Test
    fun `only missing permissions can be granted`() {
        val granted = mutableListOf<AppPermission>()
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { PermissionRows(setOf(AppPermission.USAGE), infoCardStyles()) { granted += it } } }
        rule.onNodeWithText("Доступ до статистики використання").performScrollTo().performClick()
        rule.onNodeWithText("Сповіщення").performScrollTo().assertHasNoClickAction()
        assertEquals(listOf(AppPermission.USAGE), granted)
    }

    @Test
    fun `advice is applied one by one or all at once`() {
        val items = listOf(Recommendation(Advice.DIRTY_RATIO, "99", "20"), Recommendation(Advice.SCHED_BOOST, "1", "0"))
        val applied = mutableListOf<List<Recommendation>>()
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { RecommendationCards(items, false, infoCardStyles()) { applied += it } } }
        rule.onNodeWithText("Варто змінити 2 налаштування").assertExists()
        rule.onNodeWithText("Зараз 1 → радимо лишити системі").assertExists()
        rule.onNodeWithText("Застосувати все").performClick()
        rule.onAllNodesWithText("Застосувати").onFirst().performScrollTo().performClick()
        assertEquals(listOf(items, items.take(1)), applied)
    }
}
