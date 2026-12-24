package com.craftforge.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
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
}
