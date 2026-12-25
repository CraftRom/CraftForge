package com.craftforge.app

import android.app.Application
import android.widget.Toast
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.ui.theme.AppearanceStore
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.KernelOperationNotifier
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.StockValues
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakTrial

class CraftForgeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.open(this).install()
        AppearanceStore.get(this)
        ShizukuAccess.init(this)
        StockValues.default = StockValues.open(this)
        RootManager.beforeWrite = { path, current -> StockValues.default?.remember(path, current) }

        val trial = TweakTrial.open(this)
        TweakTrial.default = trial
        RootManager.onChange = trial::record
        trial.onReverted = { failed ->
            val text = if (failed == 0) getString(R.string.trial_reverted) else {
                resources.getQuantityString(R.plurals.trial_reverted_partly, failed, failed)
            }
            mainExecutor.execute { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
        }
        // До приймача завантаження та служби: непідтверджену зміну вони застосувати вже не повинні.
        val interrupted = trial.recover()
        if (AutoProfiles.get(this).recover(TweakPrefs.open(this))) KernelOperationNotifier.showAutoDisabled(this)
        if (interrupted) KernelOperationNotifier.showTrialReverted(this)
    }
}
