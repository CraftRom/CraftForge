package com.craftforge.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.craftforge.app.service.StartFailure
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.Coverage
import com.craftforge.app.util.Measurement
import com.craftforge.app.util.Metric
import com.craftforge.app.util.Night
import com.craftforge.app.util.Reading
import com.craftforge.app.util.ScreenUse
import com.craftforge.app.util.TweakProfiles
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class ResultsScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a measurement that ends immediately can be started again`() {
        compose.runOnIdle {
            var starts = 0
            val model = MeasureModel(compose.activity.application, measure = { _, _ -> starts++; null })
            repeat(2) {
                model.start()
                assertFalse(model.isRunning)
            }
            assertEquals(2, starts)
        }
    }

    /** Інакше згорнутий застосунок замерз би з чужим профілем, а числа були б із фонових ядер. */
    @Test
    fun `leaving the app stops the measurement but a rotation does not`() {
        val scenario = compose.activityRule.scenario
        lateinit var model: MeasureModel
        fun show(activity: ComponentActivity) = activity.setContent { DeviceTheme { MeasureScreen(isRooted = false, onBack = {}) } }
        scenario.onActivity { activity ->
            val factory = viewModelFactory { initializer { MeasureModel(activity.application, measure = { _, _ -> awaitCancellation() }) } }
            model = ViewModelProvider(activity, factory)[MeasureModel::class.java]
            show(activity)
            model.start()
        }
        compose.waitForIdle()
        scenario.recreate()
        scenario.onActivity(::show)
        compose.waitForIdle()
        assertTrue(model.isRunning)
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertFalse(model.isRunning)
        compose.onNodeWithText("Зупинено, бо CraftForge згорнули", substring = true).assertExists()
    }

    @Test
    fun `newest measurement is compared with the previous one`() {
        fun item(time: Long, value: Double, heat: Float) =
            Measurement(time, TweakProfiles.CUSTOM, 3, heat, false, mapOf(Metric.CPU_ALL to Reading(value, 0.0)))
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { ComparisonCards(listOf(item(2_000, 120.0, 40f), item(1_000, 100.0, 30f))) } } }
        compose.onNodeWithText("Краще (+20%)", substring = true).assertExists()
        compose.onNodeWithText("на 10°C", substring = true).assertExists()
        compose.onNodeWithText("Швидший", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the faster profile is named together with its limits`() {
        fun item(time: Long, value: Double, profile: String) = Measurement(time, profile, 3, 30f, false, mapOf(Metric.CPU_ALL to Reading(value, 0.0)))
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { ComparisonCards(listOf(item(2_000, 80.0, TweakProfiles.refOf("Ніч")), item(1_000, 100.0, TweakProfiles.refOf("Гра")))) } } }
        compose.onNodeWithText("Швидший: Гра").assertExists()
        compose.onNodeWithText("Краще: 1, гірше: 0. Усього показників: 1", substring = true).assertExists()
        compose.onNodeWithText("Витрату батареї", substring = true).assertExists()
    }

    @Test
    fun `empty history offers to turn recording on`() {
        compose.setContent { DeviceTheme { BatteryHistoryScreen(onNights = {}, onBack = {}) } }
        compose.onNodeWithText("Записувати історію").assertIsDisplayed()
        compose.waitUntil(20_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Даних ще немає")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Даних ще немає").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the current state says what the drain does not include yet`() {
        val hour = 3_600_000L
        val samples = listOf(BatterySample(0, 90, false, false, TweakProfiles.STOCK), BatterySample(hour, 88, false, false, TweakProfiles.STOCK))
        val period = BatteryHistory.period(samples, 6 * hour - BatteryHistory.DAY_MS, 6 * hour, isRecording = true)
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { BatteryPeriodCards(period) } } }
        compose.onNode(hasText("Живлення") and hasText("Від батареї")).assertExists()
        compose.onNode(hasText("Екран") and hasText("Вимкнено")).assertExists()
        compose.onNode(hasText("Без змін") and hasText("6 год 0 хв")).assertExists()
        compose.onNodeWithText("Останні 5 год 0 хв", substring = true).assertExists()
        compose.onNodeWithText("за годину, протягом 1 год 0 хв", substring = true).assertExists()
    }

    @Test
    fun `the report shows gaps and compares profiles only when there is enough data`() {
        val hour = 3_600_000L
        fun sample(hours: Int, percent: Int, profile: String, start: Boolean = false) = BatterySample(hours * hour, percent, false, false, profile, isStart = start)
        val samples = listOf(sample(0, 95, TweakProfiles.STOCK), sample(5, 75, "economy"), sample(10, 65, "economy"), sample(14, 60, "economy", start = true))
        var period by mutableStateOf(BatteryHistory.period(samples, 14 * hour - BatteryHistory.DAY_MS, 14 * hour, isRecording = false))
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { BatteryPeriodCards(period) } } }
        compose.onNodeWithText("Записано 41% часу").assertExists()
        compose.onNode(hasText("Від батареї") and hasText("10 год 0 хв")).assertExists()
        compose.onNode(hasText("Без даних") and hasText("14 год 0 хв")).assertExists()
        compose.onNode(hasText("Заряджання") and hasText("0 хв")).assertDoesNotExist()
        compose.onNodeWithText("Перерв у записі: 1, найдовша 4 год 0 хв", substring = true).assertExists()
        compose.onNodeWithText("З екраном: замало даних для порівняння\nБез екрана: на 2,0% за годину менше").assertExists()

        // Другий профіль щойно ввімкнули.
        period = BatteryHistory.period(samples.take(2) + sample(6, 73, "economy"), 6 * hour - BatteryHistory.DAY_MS, 6 * hour, isRecording = false)
        compose.waitForIdle()
        compose.onNodeWithText("за годину менше", substring = true).assertDoesNotExist()
        compose.onNodeWithText("щонайменше 2 години без заряджання", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl")
    fun `profiles are compared on phones with other digits`() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
        try {
            assertEquals("\u0662", "%d".format(2))
            val hour = 3_600_000L
            fun sample(hours: Int, percent: Int, profile: String) = BatterySample(hours * hour, percent, false, false, profile)
            val samples = listOf(sample(0, 95, TweakProfiles.STOCK), sample(5, 75, "economy"), sample(10, 65, "economy"))
            compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { BatteryPeriodCards(BatteryHistory.period(samples, 0, 10 * hour, isRecording = false)) } } }
            compose.onNodeWithText("per hour less", substring = true).assertExists()
            // Початок графіка ліворуч і там, де решта екрана віддзеркалена.
            fun left(time: Long) = compose.onAllNodesWithText(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(time)))[0].getBoundsInRoot().left
            assertTrue(left(0) < left(10 * hour))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `a few pending minutes are not explained`() {
        val minute = 60_000L
        val samples = listOf(BatterySample(0, 90, false, true, TweakProfiles.STOCK), BatterySample(60 * minute, 88, false, true, TweakProfiles.STOCK))
        val period = BatteryHistory.period(samples, 0, 62 * minute, isRecording = true)
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { BatteryPeriodCards(period) } } }
        compose.onNode(hasText("Екран") and hasText("Увімкнено")).assertExists()
        compose.onNodeWithText("увійдуть у витрату", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Записано 100% часу").assertExists()
    }

    @Test
    fun `coverage never rounds a gap away`() {
        fun percent(recordedMinutes: Long, missingMinutes: Long) = Coverage(recordedMinutes * 60_000, 0, missingMinutes * 60_000, 0, 0).percentText()
        assertEquals("99%", percent(1_436, 4))
        assertEquals("100%", percent(1_440, 0))
        assertEquals("<1%", percent(5, 10_000))
        assertEquals("0%", percent(0, 1_440))
        assertEquals("0%", percent(0, 0))
    }

    @Test
    fun `a night shows its drain with the error, sleep and starting charge`() {
        val hour = 3_600_000L
        var opened = 0
        val night = Night(0, 8 * hour, 82, 78, 0.5, 0.125, 6 * hour, 0, null)
        val samples = listOf(BatterySample(0, 82, false, false, TweakProfiles.STOCK), BatterySample(8 * hour, 78, false, true, TweakProfiles.STOCK))
        var period by mutableStateOf(BatteryHistory.period(samples, 0, 9 * hour, isRecording = false).copy(nights = listOf(night)))
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) { BatteryPeriodCards(period, onNights = { opened++ }) } } }
        compose.onNode(hasText("0,5%/год") and hasText("± 0,1%")).assertExists()
        compose.onNode(hasText("Заряд") and hasText("82% → 78%")).assertExists()
        compose.onNode(hasText("Сон системи") and hasText("75%")).assertExists()
        compose.onNode(hasText("Профіль") and hasText("змінювався протягом ночі")).assertExists()
        compose.onNodeWithText("Усі ночі й аналітика").performScrollTo().performClick()
        assertEquals(1, opened)
        // Тут лише остання ніч, решта — на окремому екрані.
        period = period.copy(nights = listOf(night, Night(24 * hour, 28 * hour, 60, 52, 2.0, 0.25, null, 0, TweakProfiles.STOCK)))
        compose.waitForIdle()
        compose.onNodeWithText("60% → 52%").assertDoesNotExist()
        period = period.copy(nights = listOf(night.copy(sleepMs = null)))
        compose.waitForIdle()
        compose.onNode(hasText("Сон системи") and hasText("Невідомо")).assertExists()
        period = period.copy(nights = emptyList())
        compose.waitForIdle()
        compose.onNodeWithText("Сон системи").assertDoesNotExist()
        compose.onNodeWithText("Усі ночі й аналітика").assertExists()
    }

    @Test
    fun `screen time is shown even before the first battery records`() {
        val period = BatteryHistory.period(emptyList(), 0, 1, isRecording = false)
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { BatteryPeriodCards(period, use = ScreenUse(null, 537 * 60_000L, 122)) } } }
        compose.onNode(hasText("Екран увімкнено") and hasText("8 год 57 хв")).assertExists()
        compose.onNode(hasText("Розблокувань") and hasText("122")).assertExists()
    }

    @Test
    fun `the switch shows the choice and the text shows what really happens`() {
        var isRecording by mutableStateOf(false)
        var failure by mutableStateOf<StartFailure?>(null)
        var retries = 0
        fun advance(ms: Long = 1_000) {
            Snapshot.sendApplyNotifications()
            compose.mainClock.advanceTimeBy(ms)
            compose.waitForIdle()
        }
        compose.mainClock.autoAdvance = false
        compose.setContent { DeviceTheme { androidx.compose.foundation.layout.Column { RecordRows(true, isRecording, failure, infoCardStyles()) { if (it) retries++ } } } }
        advance()
        compose.onNodeWithText("Запускається", substring = true).assertExists()
        compose.onNodeWithText("Спробувати запустити знову").assertDoesNotExist()

        // Прошивка не повідомила про відмову.
        advance(START_TIMEOUT_MS)
        compose.onNodeWithText("Система не відповіла", substring = true).assertExists()
        compose.onNodeWithText("Спробувати запустити знову").performClick()
        advance()
        assertEquals(1, retries)
        compose.onNodeWithText("Запускається", substring = true).assertExists()

        failure = StartFailure.Background
        advance()
        compose.onNodeWithText("Запису немає", substring = true).assertExists()
        compose.onNodeWithText("у фоні", substring = true).assertExists()

        failure = null
        isRecording = true
        advance()
        compose.onNodeWithText("Запис триває", substring = true).assertExists()
        compose.onNodeWithText("Спробувати запустити знову").assertDoesNotExist()
    }
}
