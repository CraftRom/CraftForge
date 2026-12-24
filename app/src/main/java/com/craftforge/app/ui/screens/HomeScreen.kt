package com.craftforge.app.ui.screens

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.craftforge.app.DeviceDetailActivity
import com.craftforge.app.R
import com.craftforge.app.ui.theme.InfoCardUniversal

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val deviceName = remember {
        "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
    }

    val unknown = stringResource(R.string.common_unknown)
    val deviceInfo = listOf(
        stringResource(R.string.home_device) to Build.DEVICE,
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        stringResource(R.string.home_security_patch) to (Build.VERSION.SECURITY_PATCH ?: unknown),
        stringResource(R.string.home_board) to "${Build.BOARD} (${Build.SOC_MANUFACTURER}-${Build.SOC_MODEL})",
        stringResource(R.string.home_kernel) to (System.getProperty("os.version") ?: unknown)
    )

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            InfoCardUniversal(
                title = deviceName,
                info = deviceInfo,
                onClick = {
                    context.startActivity(Intent(context, DeviceDetailActivity::class.java))
                }
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun HomeScreenPreview() {
    HomeScreen()
}