package com.craftforge.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.craftforge.app.ui.navigation.CraftForgeApp
import com.craftforge.app.ui.theme.AppearanceStore
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import com.craftforge.app.service.TweaksService
import com.craftforge.app.update.Updater
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.PermissionManager
import com.craftforge.app.util.RootManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val deviceInfo: DeviceDetailViewModel by viewModels { DeviceDetailViewModel.provideFactory(applicationContext) }

    /** Без дозволу застосунок працює так само, лише без сповіщень, тож відмову не коментуємо. */
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appearance = AppearanceStore.get(this)
        setContent {
            val current by appearance.state.collectAsStateWithLifecycle()
            DeviceTheme(current) { CraftForgeApp(deviceInfo, current, appearance::set) }
        }
        if (savedInstanceState == null) requestNotifications()
        lifecycleScope.launch(Dispatchers.IO) { RootManager.hasRoot() }
    }

    override fun onStart() {
        super.onStart()
        Updater.get(this).checkIfDue()
        // Службу могла зупинити система: повертаємо її, а автоматичному профілю даємо завершитися.
        val isNeeded = TweaksService.isWanted(this) || AutoProfiles.get(this).active.value != null
        if (isNeeded && !TweaksService.isRunning) TweaksService.start(this)
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (!PermissionManager.hasPermission(this, permission)) notificationPermission.launch(permission)
    }
}
