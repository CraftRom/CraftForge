package com.craftforge.app.service

import android.app.Notification
import android.content.Intent
import android.os.BatteryManager
import androidx.core.content.edit
import com.craftforge.app.receiver.BootReceiver
import com.craftforge.app.util.AlertLimits
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.TweakPrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BatteryHistoryServiceTest {

    private val app = RuntimeEnvironment.getApplication()
    private val history get() = BatteryHistory.get(app)
    private var service: ServiceController<BatteryHistoryService>? = null

    /** Назви служб, які попросили запустити. */
    private fun started() = generateSequence { shadowOf(app).nextStartedService }.map { it.component!!.shortClassName.substringAfterLast('.') }.toList()
    private fun boot() = BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
    private fun run(intent: Intent = Intent()) = Robolectric.buildService(BatteryHistoryService::class.java, intent).create().startCommand(0, 1).also { service = it }

    @Before
    fun setUp() {
        history.clear()
        BatteryHistoryService.prefs(app).edit(commit = true) { clear() }
    }

    @After
    fun tearDown() {
        service?.destroy()
        history.clear()
    }

    @Test
    fun `starts after boot on its own, whatever the tweaks do`() {
        boot()
        assertTrue(started().isEmpty())

        assertTrue(BatteryHistoryService.enable(app))
        started()
        boot()
        assertEquals(listOf("BatteryHistoryService"), started())

        // Захист від збоїв вимикає твіки, але не історію.
        val prefs = TweakPrefs.open(app)
        prefs.edit(commit = true) { putBoolean(BootGuard.KEY_RUN_ON_BOOT, true) }
        repeat(2) { BootGuard(prefs).onBoot() }
        boot()
        assertEquals(listOf("BatteryHistoryService"), started())

        BatteryHistoryService.disable(app)
        boot()
        assertTrue(started().isEmpty())
    }

    @Test
    fun `update starts it again`() {
        BatteryHistoryService.enable(app)
        started()
        BootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(listOf("BatteryHistoryService"), started())
    }

    @Test
    fun `those who already have a history keep recording`() {
        history.add(BatterySample(System.currentTimeMillis(), 50, false, true, "stock"))
        assertTrue(BatteryHistoryService.isEnabled(app))
        history.clear()
        assertTrue(BatteryHistoryService.isEnabled(app))
    }

    @Test
    fun `records and shows the level in its own notification`() {
        BatteryHistoryService.enable(app)
        val shadow = shadowOf(run().get())
        assertTrue(BatteryHistoryService.isRunning)
        assertFalse(TweaksService.isRunning)
        fun text() = shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).getNotification(shadow.lastForegroundNotificationId)
            ?.extras?.getString(Notification.EXTRA_TEXT).orEmpty()
        val deadline = System.nanoTime() + 10_000_000_000
        // Приймач служба реєструє у фоні, тож повторюємо, доки він почує.
        while ("73%" !in text() && System.nanoTime() < deadline) {
            app.sendBroadcast(
                Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 73).putExtra(BatteryManager.EXTRA_SCALE, 100)
            )
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(text(), "73%" in text())
        val sample = history.list(0).single()
        assertEquals(73, sample.percent)
        assertTrue(sample.isStart)
    }

    @Test
    fun `button in the notification turns it off for good`() {
        BatteryHistoryService.enable(app)
        val stopped = run(Intent().setAction(BatteryHistoryService.ACTION_STOP))
        assertTrue(shadowOf(stopped.get()).isStoppedBySelf)
        assertFalse(BatteryHistoryService.isEnabled(app))
        started()
        boot()
        assertNull(started().firstOrNull())
    }

    @Test
    fun `alerts keep the service without recording`() {
        BatteryHistoryService.disable(app)
        assertTrue(BatteryHistoryService.setLimits(app, AlertLimits(chargePercent = 80)))
        run()
        assertFalse(BatteryHistoryService.isRunning)
        val manager = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        fun isAnnounced() = manager.allNotifications.any { "80%" in it.extras.getString(Notification.EXTRA_TITLE).orEmpty() }
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val deadline = System.nanoTime() + 10_000_000_000
        while (!isAnnounced() && System.nanoTime() < deadline) {
            app.sendBroadcast(
                Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 80).putExtra(BatteryManager.EXTRA_SCALE, 100)
                    .putExtra(BatteryManager.EXTRA_PLUGGED, 1)
            )
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(isAnnounced())
        assertTrue(history.list(0).isEmpty())

        // Вимкнено останнє, заради чого служба працювала.
        started()
        BatteryHistoryService.setLimits(app, AlertLimits())
        assertEquals(listOf("BatteryHistoryService"), started())
        service!!.startCommand(0, 2)
        assertTrue(shadowOf(service!!.get()).isStoppedBySelf)
    }
}
