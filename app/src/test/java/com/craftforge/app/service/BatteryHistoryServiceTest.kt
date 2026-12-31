package com.craftforge.app.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.drawable.AnimationDrawable
import android.os.BatteryManager
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.receiver.BootReceiver
import com.craftforge.app.util.AlertLimits
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.ChargeLimiter
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.createFakeSu
import com.craftforge.app.util.grantReceiverPermission
import java.io.File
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
@Config(sdk = [31, 35])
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
        grantReceiverPermission()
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
    @Suppress("DEPRECATION")
    fun `icon reacts to the cable and then shows charging`() {
        val power = shadowOf(app.getSystemService(android.os.PowerManager::class.java))
        power.turnScreenOn(false)
        BatteryHistoryService.enable(app)
        fun battery(percent: Int, plugged: Int) = app.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, percent)
                .putExtra(BatteryManager.EXTRA_SCALE, 100).putExtra(BatteryManager.EXTRA_PLUGGED, plugged)
        )
        battery(60, 0)
        val shadow = shadowOf(run().get())
        val manager = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        fun awaitIcon(icon: Int, text: String) = await {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            manager.getNotification(shadow.lastForegroundNotificationId)?.let {
                it.smallIcon.resId == icon && text in it.extras.getString(Notification.EXTRA_TEXT).orEmpty()
            } == true
        }
        awaitIcon(R.drawable.ic_battery_history, "60%")
        // Поки екран вимкнено, анімація чекає, а ввімкнений екран її не обриває.
        battery(60, 1)
        awaitIcon(R.drawable.ic_battery_plugged, "60%")
        Thread.sleep(1_100)
        awaitIcon(R.drawable.ic_battery_plugged, "60%")
        power.turnScreenOn(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        awaitIcon(R.drawable.ic_battery_charging_2, "60%")
        battery(80, 1)
        awaitIcon(R.drawable.ic_battery_charging_3, "80%")
        battery(80, 0)
        awaitIcon(R.drawable.ic_battery_history, "80%")
    }

    @Test
    fun `status bar icons load and only charging moves without end`() {
        val levels = listOf(0, 25, 50, 75, 100).map { app.getDrawable(BatteryHistoryService.chargingIcon(it))!! }
        val moving = levels.filterIsInstance<AnimationDrawable>()
        // Перший кадр видно й там, де анімацію вимкнено, тож він відповідає справжньому заряду.
        assertEquals(listOf(5, 4, 3, 2), moving.map { it.numberOfFrames })
        assertTrue(moving.none { it.isOneShot })
        assertTrue((app.getDrawable(R.drawable.ic_battery_plugged) as AnimationDrawable).isOneShot)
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

    @Test
    fun `lowering an alert threshold uses the current level without a new broadcast`() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        BatteryHistoryService.setLimits(app, AlertLimits(chargePercent = 90))
        run()
        val manager = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        fun shown(field: String) = manager.allNotifications.any { "82%" in it.extras.getString(field).orEmpty() }
        // ACTION_BATTERY_CHANGED зберігає останній стан для обох приймачів незалежно від порядку реєстрації.
        @Suppress("DEPRECATION")
        app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_LEVEL, 82).putExtra(BatteryManager.EXTRA_PLUGGED, 1))
        fun await(field: String) {
            val deadline = System.nanoTime() + 5_000_000_000
            while (!shown(field) && System.nanoTime() < deadline) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(20)
            }
            assertTrue(shown(field))
        }
        await(Notification.EXTRA_TEXT)
        assertFalse(shown(Notification.EXTRA_TITLE))
        BatteryHistoryService.setLimits(app, AlertLimits(chargePercent = 80))
        await(Notification.EXTRA_TITLE)
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(condition())
    }

    @Test
    fun `an unfinished charge restoration is shown and retried without the service`() {
        val boot = File("/proc/sys/kernel/random/boot_id").readText().trim()
        val saved = File(app.filesDir, "charge-threshold")
        saved.writeText("$boot\n/sys/class/power_supply/battery/charge_control_end_threshold\n85\n80")
        try {
            ChargeLimiter.resetForTests()
            RootManager.resetForTests(emptyList())
            assertTrue(BatteryHistoryService.restore(app))
            await { BatteryHistoryService.limitUnrestored.value }
            assertTrue(saved.exists())
            assertTrue(started().isEmpty())

            // Тут вузла немає, тож із root повертати вже нічого.
            RootManager.resetForTests(listOf(createFakeSu(app.cacheDir)))
            BatteryHistoryService.restore(app)
            await { !BatteryHistoryService.limitUnrestored.value }
            assertFalse(saved.exists())
        } finally {
            saved.delete()
            RootManager.resetForTests(emptyList())
        }
    }

    @Test
    fun `a line left by the previous run is not extended to the present`() {
        history.add(BatterySample(System.currentTimeMillis() - 3_600_000, 50, false, true, "stock"))
        BatteryHistoryService.enable(app)
        run()
        assertTrue(BatteryHistoryService.isRunning)
        assertFalse(BatteryHistoryService.isLastSampleCurrent)
    }

    private fun refusing(error: RuntimeException) = object : ContextWrapper(app) {
        override fun startForegroundService(service: Intent): ComponentName? = throw error
    }

    @Test
    fun `a refused start keeps the choice, names the reason and can be repeated`() {
        assertFalse(BatteryHistoryService.enable(refusing(ForegroundServiceStartNotAllowedException("background"))))
        assertEquals(StartFailure.Background, BatteryHistoryService.startFailure.value)
        assertTrue(BatteryHistoryService.isEnabled(app))
        assertFalse(BatteryHistoryService.isRunning)
        assertFalse(BatteryHistoryService.restore(refusing(SecurityException())))
        assertEquals(StartFailure.Denied, BatteryHistoryService.startFailure.value)
        BatteryHistoryService.enable(refusing(IllegalStateException()))
        assertEquals(StartFailure.Other("IllegalStateException"), BatteryHistoryService.startFailure.value)

        assertTrue(BatteryHistoryService.enable(app))
        assertNull(BatteryHistoryService.startFailure.value)
        run()
        assertTrue(BatteryHistoryService.isRunning)
    }

    @Test
    fun `only a stop by the system is a failure`() {
        BatteryHistoryService.enable(app)
        run().destroy()
        assertEquals(StartFailure.Stopped, BatteryHistoryService.startFailure.value)
        BatteryHistoryService.enable(app)
        run(Intent().setAction(BatteryHistoryService.ACTION_STOP)).destroy()
        service = null
        assertNull(BatteryHistoryService.startFailure.value)
        assertFalse(BatteryHistoryService.isEnabled(app))
    }
}
