package com.craftforge.app.ui.screens

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftforge.app.DeviceDetailActivity
import com.craftforge.app.R
import com.craftforge.app.ui.components.InfoSectionCard
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val styles = infoCardStyles()
    val unknown = stringResource(R.string.common_unknown)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            text = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
            style = MaterialTheme.typography.headlineLarge,
            color = styles.titleTextColor,
            modifier = Modifier.padding(16.dp).semantics { heading() }
        )
        InfoSectionCard(
            title = stringResource(R.string.home_device),
            rows = listOf(
                stringResource(R.string.info_codename) to Build.DEVICE,
                stringResource(R.string.info_android_version) to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                stringResource(R.string.home_security_patch) to (Build.VERSION.SECURITY_PATCH ?: unknown),
                stringResource(R.string.home_board) to "${Build.BOARD} (${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL})",
                stringResource(R.string.home_kernel) to (System.getProperty("os.version") ?: unknown)
            ),
            styles = styles
        )
        StyledBlockCard(title = "", styles = styles) {
            SettingsNavigationRow(
                title = stringResource(R.string.detail_title),
                subtitle = stringResource(R.string.detail_subtitle),
                icon = Icons.Default.PhoneAndroid,
                styles = styles
            ) { context.startActivity(Intent(context, DeviceDetailActivity::class.java)) }
        }
    }
}
