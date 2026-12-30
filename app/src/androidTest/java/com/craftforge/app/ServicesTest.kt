package com.craftforge.app

import android.app.NotificationManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.service.RefreshRateService
import com.craftforge.app.service.SystemModesService
import com.craftforge.app.service.TweaksService
import com.craftforge.app.util.AutoTrigger
import com.craftforge.app.util.ModeRules
import com.craftforge.app.util.RateRules
import com.craftforge.app.util.SystemMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Тип foreground-служби й дозволи на неї перевіряє лише справжня система, і з кожним Android суворіше. */
@RunWith(AndroidJUnit4::class)
class ServicesTest {

    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() = allowNotifications()

    @After
    fun tearDown() = stopAll()

    private fun stopAll() {
        TweaksService.stop(app)
        BatteryHistoryService.disable(app)
        RefreshRateService.setRules(app, RateRules())
        SystemModesService.setRules(app, ModeRules())
    }

    private fun shown() = app.getSystemService(NotificationManager::class.java).activeNotifications.map { it.id }.filter { it in SERVICES }.toSet()

    @Test
    fun everyServiceRunsInTheForegroundAndStops() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(TweaksService.start(app))
            assertTrue(BatteryHistoryService.enable(app))
            assertTrue(RefreshRateService.setRules(app, RateRules(true, mapOf(app.packageName to 60))))
            assertTrue(SystemModesService.setRules(app, ModeRules(true, mapOf(SystemMode.POWER_SAVE to AutoTrigger.LOW_BATTERY), 5)))
            await { shown() == SERVICES }
            assertEquals("Services with a notification", SERVICES, shown())
            assertTrue(await { BatteryHistoryService.isRunning && BatteryHistoryService.isLastSampleCurrent })

            stopAll()
            await { shown().isEmpty() }
            assertEquals("Services that did not stop", emptySet<Int>(), shown())
        }
    }

    private companion object {
        /** Номери сповіщень служб: твіки, історія батареї, частота екрана, режими системи. */
        val SERVICES = setOf(1001, 1002, 1003, 1004)
    }
}
