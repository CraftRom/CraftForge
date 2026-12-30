package com.craftforge.app.service

import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.BootGuard
import androidx.core.content.edit
import android.content.Intent
import android.provider.Settings
import com.craftforge.app.R
import com.craftforge.app.receiver.BootReceiver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    @Config(qualifiers = "uk")
    fun `notifications distinguish failed writes and use Ukrainian quantities`() {
        val app = RuntimeEnvironment.getApplication()
        val result = app.getString(R.string.service_notification_active_mixed, 0, 2)
        assertFalse(result.contains("активні"))
        assertTrue(result.contains("Невдалих: 2"))
        fun rollback(count: Int) = app.resources.getQuantityString(R.plurals.trial_reverted_partly, count, count)
        assertTrue(rollback(1).contains("відновиться 1 значення"))
        assertTrue(rollback(3).contains("відновляться 3 значення"))
        assertTrue(rollback(11).contains("відновиться 11 значень"))
    }

    @Test
    fun `running flag follows the service`() {
        assertFalse(TweaksService.isRunning)
        val service = Robolectric.buildService(TweaksService::class.java).create().startCommand(0, 1)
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

    @Test
    fun `a long task keeps the process alive until it ends`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val gate = CompletableDeferred<Unit>()
        val tasks = List(2) { launch(Dispatchers.Default) { LongTasks.run(app) { if (it == 0) gate.await() } } }
        tasks[1].join()
        val command = generateSequence { shadowOf(app).nextStartedService }.last()
        val service = Robolectric.buildService(TweaksService::class.java, command).create().startCommand(0, 1)
        assertNotNull(shadowOf(service.get()).lastForegroundNotification)
        assertFalse(TweaksService.isRunning)
        Thread.sleep(200)
        assertFalse("one task is still running", shadowOf(service.get()).isStoppedBySelf)
        gate.complete(Unit)
        val deadline = System.nanoTime() + 10_000_000_000
        while (!shadowOf(service.get()).isStoppedBySelf && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
        Unit
    }

    @Test
    fun `a failed or cancelled task does not hold the process forever`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(runCatching { LongTasks.run(app) { error("boom") } }.isFailure)
        launch(Dispatchers.Default) { LongTasks.run(app) { awaitCancellation() } }.apply { Thread.sleep(50) }.cancelAndJoin()
        withTimeout(5_000) { LongTasks.awaitAll() }
    }

    @Test
    fun `update restarts the service only if it was wanted in this boot`() {
        val app = RuntimeEnvironment.getApplication()
        fun boot(number: Int) = Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, number)
        fun startedAfterUpdate(): Boolean {
            while (shadowOf(app).nextStartedService != null) { /* спорожнити чергу */ }
            BootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            return shadowOf(app).nextStartedService != null
        }
        boot(5)
        assertFalse(startedAfterUpdate())
        TweaksService.start(app)
        assertTrue(startedAfterUpdate())
        boot(6)
        assertFalse(startedAfterUpdate())
        TweaksService.start(app)
        TweaksService.stop(app)
        assertFalse(startedAfterUpdate())
    }

    @Test
    fun `opening the app catches up on a boot the firmware kept silent about`() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = TweakPrefs.open(app)
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 5)
        fun started() = shadowOf(app).nextStartedService != null
        assertFalse(BootReceiver.catchUp(app))
        prefs.edit(commit = true) { putBoolean(BootGuard.KEY_RUN_ON_BOOT, true) }
        assertTrue(BootReceiver.catchUp(app))
        assertTrue(started())
        assertTrue(BootGuard(prefs).isPending)
        assertFalse(BootReceiver.catchUp(app))
        // Коли подія дійшла, надолужувати нічого.
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 6)
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(BootReceiver.catchUp(app))
    }
}
