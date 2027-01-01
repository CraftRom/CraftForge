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
    private const val SHIZUKU_NOTIFICATION_ID = 2008
    private const val ALERT_NOTIFICATION_ID = 2010
    private const val ALERT_CHANNEL_ID = "craftforge_battery_alerts"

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
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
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

    fun showShizukuNeeded(context: Context) =
        showWarning(context, SHIZUKU_NOTIFICATION_ID, R.string.shizuku_needed_title, R.string.shizuku_needed_text)

    fun hideShizukuNeeded(context: Context) = manager(context).cancel(SHIZUKU_NOTIFICATION_ID)

    /** На відміну від решти, зі звуком: користувач сам просив його покликати. */
    fun showBatteryAlert(context: Context, alert: BatteryAlert, now: BatteryNow) {
        if (!canNotify(context)) return
        manager(context).createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL_ID, context.getString(R.string.battery_alert_channel), NotificationManager.IMPORTANCE_HIGH)
        )
        val (title, note) = when (alert) {
            BatteryAlert.CHARGED -> context.getString(R.string.battery_alert_charged_title, "${now.percent}%") to R.string.battery_alert_charged_note
            BatteryAlert.HOT -> context.getString(R.string.battery_alert_hot_title, "%.1f°C".format(now.temperatureC)) to R.string.battery_alert_hot_note
        }
        val id = ALERT_NOTIFICATION_ID + alert.ordinal
        val open = PendingIntent.getActivity(
            context, id, MainActivity.batteryHistoryIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_battery_history)
            .setContentTitle(title)
            .setContentText(context.getString(note))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(note)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager(context).notify(id, notification)
    }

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
