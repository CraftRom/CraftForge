package com.craftforge.app

import android.Manifest
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.craftforge.app.ui.screens.DeviceDetailScreen
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import com.craftforge.app.util.PermissionManager
import kotlinx.coroutines.launch

class DeviceDetailActivity : ComponentActivity() {

    private val viewModel: DeviceDetailViewModel by viewModels {
        DeviceDetailViewModel.provideFactory(applicationContext)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) Toast.makeText(this, R.string.permission_phone_denied, Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val phoneGranted = PermissionManager.hasPermission(this, Manifest.permission.READ_PHONE_STATE)
        if (savedInstanceState == null && !phoneGranted) {
            permissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
        }

        // Згорнутий екран не повинен щосекунди опитувати систему.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.observe() }
        }

        setContent {
            DeviceTheme {
                DeviceDetailScreen(viewModel = viewModel)
            }
        }
    }
}
