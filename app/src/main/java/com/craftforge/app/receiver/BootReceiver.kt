package com.craftforge.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.craftforge.app.service.TweaksService
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.KernelOperationNotifier
import com.craftforge.app.util.TweakPrefs

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in BOOT_ACTIONS) return

        val prefs = TweakPrefs.open(context)
        if (!prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false)) return

        val guard = BootGuard(prefs)
        if (!guard.onBoot()) {
            Log.w(TAG, "Apply on boot disabled after repeated unstable boots")
            KernelOperationNotifier.showBootApplyDisabled(context)
            return
        }

        try {
            context.startForegroundService(Intent(context, TweaksService::class.java))
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start tweaks service", e)
            guard.markStable()
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
        val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}
