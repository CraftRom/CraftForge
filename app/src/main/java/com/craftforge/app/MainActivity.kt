package com.craftforge.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.lifecycle.lifecycleScope
import com.craftforge.app.base.BaseActivity
import com.craftforge.app.ui.navigation.CraftForgeApp
import com.craftforge.app.util.PermissionManager
import com.craftforge.app.util.RootManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : BaseActivity() {

    /** Без дозволу застосунок працює так само, лише без сповіщень, тож відмову не коментуємо. */
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) requestNotifications()
        lifecycleScope.launch(Dispatchers.IO) { RootManager.hasRoot() }
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (!PermissionManager.hasPermission(this, permission)) notificationPermission.launch(permission)
    }

    @Composable
    override fun Content() {
        CraftForgeApp()
    }
}
