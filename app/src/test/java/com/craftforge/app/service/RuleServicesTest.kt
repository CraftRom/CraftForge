package com.craftforge.app.service

import android.app.Application
import android.app.Service
import android.content.Context
import com.craftforge.app.util.AutoTrigger
import com.craftforge.app.util.ModeRules
import com.craftforge.app.util.RateRules
import com.craftforge.app.util.SystemMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RuleServicesTest {

    private val app: Application = RuntimeEnvironment.getApplication()

    @Test
    fun `refresh rate rules enabled while the service is stopping start it again`() =
        check(RefreshRateService::class.java) { on -> RefreshRateService.setRules(this, RateRules(on, mapOf("x.a" to 60))) }

    @Test
    fun `mode rules enabled while the service is stopping start it again`() =
        check(SystemModesService::class.java) { on -> SystemModesService.setRules(this, ModeRules(on, mapOf(SystemMode.DARK_THEME to AutoTrigger.CHARGING))) }

    private fun <T : Service> check(type: Class<T>, setRules: Context.(Boolean) -> Boolean) {
        assertTrue(app.setRules(true))
        val controller = Robolectric.buildService(type).create().startCommand(0, 1)
        try {
            app.setRules(false)
            controller.startCommand(0, 2)
            // Лише номер каже системі не зупиняти службу, якщо новіша команда вже в дорозі.
            assertEquals(2, shadowOf(controller.get()).stopSelfId)
            shadowOf(app).clearStartedServices()
            assertTrue(app.setRules(true))
            assertNotNull(shadowOf(app).nextStartedService)
        } finally {
            app.setRules(false)
            controller.destroy()
        }
    }
}
