package com.craftforge.app.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat

/** Отримує від системи хід встановлення. Після успіху процес завершується, тож цей випадок тут не обробляємо. */
class InstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val updater = Updater.get(context)
        if (!updater.isExpected(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0))) return
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                runCatching { context.startActivity(confirm!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { updater.onInstallEnded(it.message, isCancelled = false) }
            }
            PackageInstaller.STATUS_SUCCESS -> updater.onInstallEnded(null, isCancelled = true)
            else -> updater.onInstallEnded(
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                isCancelled = status == PackageInstaller.STATUS_FAILURE_ABORTED
            )
        }
    }
}
