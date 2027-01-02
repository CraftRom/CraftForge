package com.craftforge.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.craftforge.app.receiver.BootReceiver
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.service.ProfileShortcuts
import com.craftforge.app.service.RefreshRateService
import com.craftforge.app.service.SystemModesService
import com.craftforge.app.service.TweaksService
import com.craftforge.app.ui.intro.IntroOverlay
import com.craftforge.app.ui.intro.IntroState
import com.craftforge.app.ui.intro.Launch
import com.craftforge.app.ui.intro.isAppLaunch
import com.craftforge.app.ui.navigation.CraftForgeApp
import com.craftforge.app.ui.theme.AppearanceStore
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.fadeOutSplash
import com.craftforge.app.ui.theme.handOverSplash
import com.craftforge.app.ui.theme.splashBackground
import com.craftforge.app.ui.theme.splashTheme
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import com.craftforge.app.update.Updater
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.PermissionManager
import com.craftforge.app.util.RootManager
import com.craftforge.app.widget.Refresh
import com.craftforge.app.widget.WidgetUpdates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_BATTERY = "open_battery_history"

        fun batteryHistoryIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_BATTERY, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    /** Сповіщення просить відкрити історію батареї. */
    private val isHistoryRequested = MutableStateFlow(false)

    private val deviceInfo: DeviceDetailViewModel by viewModels { DeviceDetailViewModel.provideFactory(applicationContext) }

    private val launch: Launch by viewModels()

    private var scene: IntroState? = null

    /** Без дозволу застосунок працює так само, лише без сповіщень, тож відмову не коментуємо. */
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        checkRoot()
        launch.preload(this, withRoot = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val intro = launch.intro(intent).also { scene = it }
        if (intro != null) handOverSplash(intro) else fadeOutSplash()
        val appearance = AppearanceStore.get(this)
        setContent {
            val current by appearance.state.collectAsStateWithLifecycle()
            LaunchedEffect(current) { splashScreen.setSplashScreenTheme(current.splashTheme()) }
            val openHistory by isHistoryRequested.collectAsStateWithLifecycle()
            DeviceTheme(current) {
                CraftForgeApp(deviceInfo, current, appearance::set, openHistory = openHistory, onHistoryOpened = { isHistoryRequested.value = false })
                if (intro != null) IntroOverlay(intro, remember(current) { current.splashBackground(this) })
            }
        }
        // Вікно root-менеджера не має з'являтися під запитом системи: там його легко не помітити.
        if (savedInstanceState == null) launch.isPermissionDue = true
        val missing = if (launch.isPermissionDue) missingPermission() else null
        val reading = launch.preload(this, withRoot = missing == null)
        intro?.waitFor(reading)
        if (missing == null) checkRoot() else lifecycleScope.launch {
            // Запит системи закрив би сцену, а під час першого запуску вона найважливіша.
            intro?.awaitEnd()
            launch.isPermissionDue = false
            notificationPermission.launch(missing)
        }
        if (savedInstanceState == null) {
            // Повернення з «Недавніх» приносить той самий намір ще раз.
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handle(intent)
        }
    }

    /** Питаємо при кожному запуску: після відмови менеджер міг уже дозволити доступ. */
    private fun checkRoot() {
        lifecycleScope.launch(Dispatchers.IO) { ProfileShortcuts.refresh(applicationContext, RootManager.hasRoot()) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Після смерті процесу система відтворює активність зі старим наміром значка, а сповіщення приходить уже сюди.
        scene?.takeIf { !it.isOver && !intent.isAppLaunch() }?.let {
            it.finish()
            fadeOutSplash()
        }
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_BATTERY, false)) isHistoryRequested.value = true
    }

    override fun onStart() {
        super.onStart()
        Updater.get(this).checkIfDue()
        // Службу могла зупинити система: повертаємо її, а автоматичному профілю даємо завершитися.
        val isNeeded = !BootReceiver.catchUp(this) && (TweaksService.isWanted(this) || AutoProfiles.get(this).active.value != null)
        if (isNeeded && !TweaksService.isRunning) TweaksService.start(this)
        BatteryHistoryService.restore(this)
        RefreshRateService.restore(this)
        SystemModesService.restore(this)
        lifecycleScope.launch(Dispatchers.IO + CrashLog.handler("SystemModes")) { SystemModesService.cleanUp(applicationContext) }
        lifecycleScope.launch(Dispatchers.IO + CrashLog.handler("RefreshRate")) { RefreshRateService.cleanUp(applicationContext) }
        lifecycleScope.launch(Dispatchers.IO + CrashLog.handler("Widgets")) {
            WidgetUpdates.refresh(applicationContext, Refresh.OPEN)
        }
    }

    override fun onResume() {
        super.onResume()
        Updater.get(this).setVisible(true)
    }

    override fun onPause() {
        super.onPause()
        Updater.get(this).setVisible(false)
    }

    /** Дозвіл на сповіщення, якщо його ще немає; до Android 13 він не потрібен. */
    private fun missingPermission(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return Manifest.permission.POST_NOTIFICATIONS.takeUnless { PermissionManager.hasPermission(this, it) }
    }
}
