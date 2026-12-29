package com.craftforge.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.service.RefreshRateService
import com.craftforge.app.service.SystemModesService
import com.craftforge.app.service.TweaksService
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.KernelOperationNotifier
import com.craftforge.app.util.TweakPrefs

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED && intent.action !in BOOT_ACTIONS) return
        // Від твіків історія не залежить: її не зупиняють ні «Застосовувати при старті», ні захист від збоїв.
        if (!BatteryHistoryService.restore(context)) KernelOperationNotifier.showHistoryStopped(context)
        RefreshRateService.restore(context)
        SystemModesService.restore(context)

        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // Оновлення зупиняє службу, і сама вона вже не повернеться.
            if (TweaksService.isWanted(context) && !TweaksService.start(context)) KernelOperationNotifier.showStartFailed(context)
            return
        }
        val prefs = TweakPrefs.open(context)
        if (!prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false)) return

        val guard = BootGuard(prefs)
        if (!guard.onBoot(TweaksService.bootCount(context))) {
            Log.w(TAG, "Apply on boot disabled after repeated unstable boots")
            KernelOperationNotifier.showBootApplyDisabled(context)
            return
        }

        if (!TweaksService.start(context)) {
            guard.markStable()
            KernelOperationNotifier.showStartFailed(context)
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
