package com.craftforge.app.service

import org.junit.Assert.assertFalse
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
@Config(sdk = [35])
class TweaksServiceTest {

    @Test
    fun `running flag follows the service`() {
        assertFalse(TweaksService.isRunning)
        val service = Robolectric.buildService(TweaksService::class.java).create()
        assertTrue(TweaksService.isRunning)
        service.destroy()
        assertFalse(TweaksService.isRunning)
    }

    @Test
    fun `stop command shows the notification before stopping`() {
        val app = RuntimeEnvironment.getApplication()
        TweaksService.stop(app)
        val service = Robolectric.buildService(TweaksService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        assertNotNull(shadowOf(service.get()).lastForegroundNotification)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }
}
