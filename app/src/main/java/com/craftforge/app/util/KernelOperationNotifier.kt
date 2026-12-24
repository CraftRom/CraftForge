package com.craftforge.app.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.craftforge.app.MainActivity
import com.craftforge.app.R

object KernelOperationNotifier {
    private const val CHANNEL_ID = "craftforge_kernel_ops"
    private const val NOTIFICATION_ID = 2002
    private const val BOOT_GUARD_NOTIFICATION_ID = 2003
    private const val TRIAL_NOTIFICATION_ID = 2004
    private const val AUTO_NOTIFICATION_ID = 2005
    private const val START_NOTIFICATION_ID = 2006
    private const val HISTORY_NOTIFICATION_ID = 2007

    private fun manager(context: Context): NotificationManager {
        return context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    private fun canNotify(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.zram_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.zram_notification_channel_desc)
            setShowBadge(false)
        }
        manager(context).createNotificationChannel(channel)
    }

    fun showProgress(context: Context, text: String, progress: Int) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(context.getString(R.string.zram_notification_title))
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(progress in 0 until 100)
            .setProgress(100, progress.coerceIn(0, 100), false)
            .build()
        manager(context).notify(NOTIFICATION_ID, notification)
    }

    fun showFinished(context: Context, text: String, success: Boolean) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(context.getString(R.string.zram_notification_title))
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(false)
            .setProgress(0, 0, false)
            .build()
        manager(context).notify(NOTIFICATION_ID, notification)
    }

    fun showBootApplyDisabled(context: Context) =
        showWarning(context, BOOT_GUARD_NOTIFICATION_ID, R.string.boot_guard_notification_title, R.string.boot_guard_notification_text)

    fun showTrialReverted(context: Context) =
        showWarning(context, TRIAL_NOTIFICATION_ID, R.string.trial_notification_title, R.string.trial_notification_text)

    fun showAutoDisabled(context: Context) =
        showWarning(context, AUTO_NOTIFICATION_ID, R.string.auto_disabled_title, R.string.auto_disabled_text)

    fun showStartFailed(context: Context) =
        showWarning(context, START_NOTIFICATION_ID, R.string.start_failed_title, R.string.start_failed_text)

    fun showHistoryStopped(context: Context) =
        showWarning(context, HISTORY_NOTIFICATION_ID, R.string.start_failed_title, R.string.battery_start_failed)

    private fun showWarning(context: Context, id: Int, @StringRes title: Int, @StringRes message: Int) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val text = context.getString(message)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(context.getString(title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .setAutoCancel(true)
            .build()
        manager(context).notify(id, notification)
    }
}
