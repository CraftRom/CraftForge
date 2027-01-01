package com.craftforge.app

import android.app.Application
import android.os.SystemClock
import android.widget.Toast
import com.craftforge.app.service.TweaksService
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.screens.onTweakFailed
import com.craftforge.app.ui.screens.tweakScope
import com.craftforge.app.ui.theme.AppearanceStore
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.KernelOperationNotifier
import com.craftforge.app.util.NetBlocks
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.ScreenDensity
import com.craftforge.app.util.ServiceLog
import com.craftforge.app.util.ShizukuNeeds
import com.craftforge.app.util.StockValues
import com.craftforge.app.util.SwapReader
import com.craftforge.app.util.ZramManager
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakTrial
import com.craftforge.app.util.restoreAfterBoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class CraftForgeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.default = CrashLog.open(this).apply { install() }
        onTweakFailed = { mainExecutor.execute { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_LONG).show() } }
        AppearanceStore.get(this)
        ShizukuAccess.init(this)
        StockValues.default = StockValues.open(this)
        SwapReader.apk = applicationInfo.sourceDir
        ZramManager.onLog = { ServiceLog.open(this).add("ZRAM", it) }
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
        TweakApplier.bootCount = { TweaksService.bootCount(this) }
        // До приймача завантаження та служби: непідтверджену зміну вони застосувати вже не повинні.
        val interrupted = trial.recover()
        if (AutoProfiles.get(this).recover(TweakPrefs.open(this))) KernelOperationNotifier.showAutoDisabled(this)
        if (interrupted) KernelOperationNotifier.showTrialReverted(this)
        val prefs = TweakPrefs.open(this)
        TweakApplier.recover(prefs, AutoProfiles.get(this))
        tweakScope.launch { TweakApplier.finishSwitch(prefs) }
        // Перше значення приходить одразу: з root чекати на Shizuku не треба.
        tweakScope.launch(Dispatchers.IO) {
            ShizukuAccess.state.collectLatest { state ->
                if (state == ShizukuState.READY) {
                    KernelOperationNotifier.hideShizukuNeeded(this@CraftForgeApplication)
                    RootManager.adoptShizukuRoot()
                } else RootManager.forgetShizukuRoot()
                // Пізніше досить однієї спроби: root-менеджер може щоразу показувати запит.
                val isBooting = SystemClock.elapsedRealtime() < BOOT_MS
                restoreAfterBoot(
                    mapOf(
                        "ScreenDensity" to { ScreenDensity.recoverIfNeeded(this@CraftForgeApplication) },
                        "NetBlocks" to { NetBlocks.applyIfNeeded(this@CraftForgeApplication) }
                    ),
                    attempts = if (isBooting) 6 else 1
                )
                if (isBooting && state != ShizukuState.READY) {
                    // Нові версії Shizuku запускаються самі, щойно з'явиться Wi-Fi.
                    delay(SHIZUKU_WAIT_MS)
                    if (ShizukuNeeds.isNeededAfterBoot(this@CraftForgeApplication)) KernelOperationNotifier.showShizukuNeeded(this@CraftForgeApplication)
                }
            }
        }
    }

    private companion object {
        const val BOOT_MS = 5 * 60_000L
        const val SHIZUKU_WAIT_MS = 60_000L
    }
}
