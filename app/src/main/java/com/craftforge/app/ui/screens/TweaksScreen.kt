package com.craftforge.app.ui.screens

import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.craftforge.app.R
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.service.TweaksService
import com.craftforge.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ОПТИМІЗАЦІЯ: Розділили I/O та Мережу
enum class TweaksRoute {
    MAIN, CPU_CONFIG, GPU_CONFIG, IO_CONFIG, NET_CONFIG
}

@Composable
fun TweaksScreen() {
    var currentRoute by rememberSaveable { mutableStateOf(TweaksRoute.MAIN) }
    var isRooted by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // Саме надані права, а не наявність файлу su: інакше після відмови екрани були б порожні.
        isRooted = withContext(Dispatchers.IO) { RootManager.hasRoot() }
        if (isRooted) withContext(Dispatchers.IO) { runCatching { KernelControlEngine.warmUpBackgroundScan() } }
    }

    BackHandler(enabled = currentRoute != TweaksRoute.MAIN) {
        currentRoute = TweaksRoute.MAIN
    }

    // Маршрутизатор
    when (currentRoute) {
        TweaksRoute.MAIN -> MainTweaksMenu(isRooted = isRooted, onNavigate = { currentRoute = it })
        TweaksRoute.CPU_CONFIG -> CpuConfigScreen(isRooted) { currentRoute = TweaksRoute.MAIN }
        TweaksRoute.GPU_CONFIG -> GpuConfigScreen(isRooted) { currentRoute = TweaksRoute.MAIN }
        TweaksRoute.IO_CONFIG -> IoConfigScreen(isRooted) { currentRoute = TweaksRoute.MAIN }
        TweaksRoute.NET_CONFIG -> NetConfigScreen(isRooted) { currentRoute = TweaksRoute.MAIN }
    }
}

@Composable
fun MainTweaksMenu(isRooted: Boolean, onNavigate: (TweaksRoute) -> Unit) {
    val context = LocalContext.current
    val prefs = TweakPrefs.open(context)
    val styles = infoCardStyles()

    var runInBg by remember { mutableStateOf(isServiceRunning(context, TweaksService::class.java)) }
    var savedCount by remember { mutableIntStateOf(TweakPrefs.savedCount(prefs)) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    var runOnBoot by remember { mutableStateOf(prefs.getBoolean("run_on_boot", false)) }

    if (showResetDialog) {
        ResetTweaksDialog(
            onDismiss = { showResetDialog = false },
            onConfirm = {
                TweakPrefs.clearSaved(prefs)
                savedCount = 0
                showResetDialog = false
                Toast.makeText(context, R.string.tweaks_reset_done, Toast.LENGTH_LONG).show()
            }
        )
    }

    Surface(color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            item {
                Text(
                    text = stringResource(R.string.tweaks_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = styles.titleTextColor,
                    modifier = Modifier.padding(16.dp)
                )
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_service_section)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.tweaks_run_background), subtitle = stringResource(R.string.tweaks_run_background_subtitle), checked = runInBg, styles = styles,
                        onCheckedChange = {
                            runInBg = it
                            if (it) startTweakService(context) else context.stopService(Intent(context, TweaksService::class.java))
                        }
                    )
                    HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                    SettingsSwitchRow(
                        title = stringResource(R.string.tweaks_apply_boot), subtitle = stringResource(R.string.tweaks_apply_boot_subtitle), checked = runOnBoot, styles = styles,
                        onCheckedChange = {
                            runOnBoot = it
                            prefs.edit().putBoolean("run_on_boot", it).apply()
                        }
                    )
                }
            }

            // ОПТИМІЗАЦІЯ: 4 окремі кнопки
            item {
                Spacer(modifier = Modifier.height(8.dp))
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_kernel_profiles)) {
                    SettingsNavigationRow(title = stringResource(R.string.tweaks_cpu_config), subtitle = stringResource(R.string.tweaks_cpu_config_subtitle), styles = styles) { onNavigate(TweaksRoute.CPU_CONFIG) }
                    HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

                    SettingsNavigationRow(title = stringResource(R.string.tweaks_gpu_config), subtitle = stringResource(R.string.tweaks_gpu_config_subtitle), styles = styles) { onNavigate(TweaksRoute.GPU_CONFIG) }
                    HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

                    SettingsNavigationRow(title = stringResource(R.string.tweaks_io_config), subtitle = stringResource(R.string.tweaks_io_config_subtitle), styles = styles) { onNavigate(TweaksRoute.IO_CONFIG) }
                    HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

                    SettingsNavigationRow(title = stringResource(R.string.tweaks_net_config), subtitle = stringResource(R.string.tweaks_net_config_subtitle), styles = styles) { onNavigate(TweaksRoute.NET_CONFIG) }
                }
            }

            item {
                Spacer(modifier = Modifier.height(8.dp))
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_saved_section)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_reset),
                        subtitle = if (savedCount > 0) stringResource(R.string.tweaks_reset_count, savedCount) else stringResource(R.string.tweaks_reset_empty),
                        styles = styles,
                        action = stringResource(R.string.tweaks_reset_action),
                        enabled = savedCount > 0
                    ) { showResetDialog = true }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ResetTweaksDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tweaks_reset_dialog_title)) },
        text = { Text(stringResource(R.string.tweaks_reset_dialog_text)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.tweaks_reset_action)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}

// ================= СПІЛЬНІ UI КОМПОНЕНТИ =================
@Composable
fun SettingsNavigationRow(
    title: String,
    subtitle: String,
    styles: InfoCardStyles,
    action: String = stringResource(R.string.common_open),
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(styles.rowCornerRadius))
            .background(styles.rowBackgroundColor)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = styles.titleTextColor)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = subtitle, fontSize = 12.sp, color = styles.mutedTextColor, lineHeight = 16.sp)
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(styles.chipBackgroundColor)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = action, fontSize = 12.sp, color = if (enabled) styles.accentColor else styles.mutedTextColor, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun ConfigScreenLayout(title: String, styles: InfoCardStyles, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = styles.titleTextColor)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(text = title, style = MaterialTheme.typography.headlineMedium, color = styles.titleTextColor)
                    Text(text = stringResource(R.string.config_screen_subtitle), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
                }
            }
            content()
        }
    }
}

// ================= ROOT МЕНЕДЖЕР ТА СЕРВІСИ =================

private fun startTweakService(context: Context) {
    val intent = Intent(context, TweaksService::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
}

@Suppress("DEPRECATION")
private fun isServiceRunning(context: Context, serviceClass: Class<*>): Boolean {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    for (service in manager.getRunningServices(Int.MAX_VALUE)) {
        if (serviceClass.name == service.service.className) return true
    }
    return false
}