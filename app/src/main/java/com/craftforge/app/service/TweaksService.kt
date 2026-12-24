package com.craftforge.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.craftforge.app.MainActivity
import com.craftforge.app.R
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.GpuController
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SavedNodeTweaks
import com.craftforge.app.util.TweakGroup
import com.craftforge.app.util.TweakMonitor
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakQueue
import com.craftforge.app.util.ZramApplyStage
import com.craftforge.app.util.ZramManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

class TweaksService : Service() {

    companion object {
        private const val TAG = "TweaksService"
        private const val CHANNEL_ID = "craftforge_core_service_v3"
        private const val NOTIFICATION_ID = 1001
        private const val EXECUTION_TIMEOUT = 30_000L
        private const val CHECK_INTERVAL_MS = 60_000L

        /** Після завантаження root-менеджер може підніматися довше за сам BOOT_COMPLETED. */
        private const val ROOT_ATTEMPTS = 6
        private const val ROOT_RETRY_MS = 10_000L
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val applyMutex = Mutex()
    private var applyJob: Job? = null
    private lateinit var notificationManager: NotificationManager
    private lateinit var notificationBuilder: NotificationCompat.Builder

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pendingIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        notificationBuilder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(getString(R.string.service_notification_init))
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        try {
            startForeground(NOTIFICATION_ID, notificationBuilder.build())
        } catch (e: Exception) {
            // Без foreground-стану система однаково вб'є сервіс посеред застосування.
            Log.e(TAG, "startForeground rejected", e)
            stopSelf()
            return START_NOT_STICKY
        }

        applyJob?.cancel()
        applyJob = serviceScope.launch {
            applyMutex.withLock { applySystemTweaksWithProgress() }
            delay(BootGuard.STABILITY_WINDOW_MS)
            BootGuard(TweakPrefs.open(this@TweaksService)).markStable()
            keepTweaks()
        }

        return START_STICKY
    }

    /**
     * Прошивка й служби виробника самі міняють частоти та параметри ядра. Перевіряємо, лише поки екран
     * увімкнено: у сні [delay] не йде, а будити пристрій заради твіків не варто.
     */
    private suspend fun keepTweaks() {
        val prefs = TweakPrefs.open(this)
        val power = getSystemService(PowerManager::class.java)
        val monitor = TweakMonitor(
            targets = {
                KernelControlEngine.savedTargets(prefs) + GpuController.default.savedTargets(prefs) + SavedNodeTweaks.default.targets(prefs)
            },
            readNodes = { RootManager.readNodes(it) },
            reapply = { groups ->
                RootManager.clearNodeCaches()
                if (TweakGroup.CPU in groups) KernelControlEngine.applySavedCpuTweaks(prefs)
                if (TweakGroup.GPU in groups) GpuController.default.applySaved(prefs)
                if (TweakGroup.NODES in groups) SavedNodeTweaks.default.apply(prefs)
            }
        )
        var shown = TweakMonitor.Report(watched = 0, restored = 0, abandoned = 0)
        while (true) {
            delay(CHECK_INTERVAL_MS)
            if (!power.isInteractive || !RootManager.hasRoot()) continue
            val report = try {
                monitor.check()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Unable to check tweaks", e)
                continue
            }
            // Поки втручань не було, лишаємо підсумок застосування: у ньому видно й відмови.
            if (report != shown && (report.restored > 0 || report.abandoned > 0)) {
                showFinal(getString(R.string.service_notification_watching, report.watched, report.restored, report.abandoned))
            }
            shown = report
        }
    }

    private suspend fun applySystemTweaksWithProgress() {
        val prefs = TweakPrefs.open(this)
        if (!awaitRoot()) {
            Log.w(TAG, "No root access, saved tweaks are not applied")
            showFinal(getString(R.string.service_notification_no_root))
            return
        }
        updateNotificationProgress(getString(R.string.service_notification_cpu_scan), 1, 4)

        var applied = 0
        var failed = 0
        fun count(ok: Boolean) { if (ok) applied++ else failed++ }

        val cpuResults = withTimeoutOrNull(EXECUTION_TIMEOUT) {
            TweakQueue.run { KernelControlEngine.applySavedCpuTweaks(prefs) }
        }
        cpuResults?.forEach { count(it.ok) } ?: count(false)

        val savedZramComp = prefs.getString("saved_zram_comp", null)?.trim().orEmpty()
        if (savedZramComp.isNotEmpty()) {
            updateNotificationProgress(getString(R.string.service_notification_zram), 2, 4)
            // Без зовнішнього тайм-ауту: переривання між swapoff і swapon лишило б пристрій без swap.
            val zramResult = ZramManager.default.applyCompressionAlgorithm(savedZramComp) { stage, progress ->
                val text = when (stage) {
                    ZramApplyStage.PREPARING -> getString(R.string.zram_progress_preparing)
                    ZramApplyStage.SWAPOFF -> getString(R.string.zram_progress_swapoff)
                    ZramApplyStage.RESETTING -> getString(R.string.zram_progress_reset)
                    ZramApplyStage.SETTING_ALGO -> getString(R.string.zram_progress_set_algo)
                    ZramApplyStage.RESTORING_SIZE -> getString(R.string.zram_progress_restore_size)
                    ZramApplyStage.REENABLING_SWAP -> getString(R.string.zram_progress_reenable_swap)
                    ZramApplyStage.VERIFYING -> getString(R.string.zram_progress_verify)
                    ZramApplyStage.DONE -> getString(R.string.zram_progress_done)
                }
                notificationBuilder.setContentText(text).setProgress(100, progress, false)
                notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
            }
            count(zramResult.ok)
        }

        updateNotificationProgress(getString(R.string.service_notification_other), 3, 4)
        TweakQueue.run { SavedNodeTweaks.default.apply(prefs) }.forEach { result ->
            if (!result.ok) Log.w(TAG, "Saved tweak rejected: ${result.used} ${result.err}")
            count(result.ok)
        }

        val gpuResults = withTimeoutOrNull(EXECUTION_TIMEOUT) { TweakQueue.run { GpuController.default.applySaved(prefs) } }
        gpuResults?.forEach { count(it.ok) } ?: count(false)

        updateNotificationProgress(getString(R.string.service_notification_finalize), 4, 4)
        showFinal(
            when {
                applied + failed == 0 -> getString(R.string.service_notification_nothing_saved)
                failed == 0 -> getString(R.string.service_notification_active_ok, applied)
                else -> getString(R.string.service_notification_active_mixed, applied, failed)
            }
        )
    }

    private suspend fun awaitRoot(): Boolean {
        repeat(ROOT_ATTEMPTS) { attempt ->
            if (RootManager.hasRoot()) return true
            if (attempt < ROOT_ATTEMPTS - 1) delay(ROOT_RETRY_MS)
        }
        return false
    }

    private fun updateNotificationProgress(taskText: String, step: Int, totalSteps: Int) {
        notificationBuilder
            .setContentText(getString(R.string.service_notification_step_format, taskText, step, totalSteps))
            .setProgress(totalSteps, step, false)
        notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
    }

    private fun showFinal(finalText: String) {
        notificationBuilder.setContentText(finalText)
            .setProgress(0, 0, false)
        notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        // Сервіс зупинили штатно — це не ознака нестабільних твіків.
        BootGuard(TweakPrefs.open(this@TweaksService)).markStable()
        serviceScope.cancel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.service_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }
    }
}
