package com.craftforge.app.ui.screens

import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.craftforge.app.R
import com.craftforge.app.data.DeviceFacts
import com.craftforge.app.data.LiveStats
import com.craftforge.app.service.TweaksService
import com.craftforge.app.ui.components.InfoSectionCard
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SystemProps
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val STATUS_REFRESH_MS = 2_000L

@Composable
fun HomeScreen(live: State<LiveStats>, onDetails: () -> Unit, onAppearance: () -> Unit, onProfiles: () -> Unit) {
    val styles = infoCardStyles()
    val unknown = stringResource(R.string.common_unknown)
    val status = rememberTweakStatus()
    val rom = remember { DeviceFacts.detectRom(SystemProps::get) }
    val android = "Android ${Build.VERSION.RELEASE}"
    val stats = live.value
    val heat = MaterialTheme.colorScheme.tertiary

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "title") {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
                    style = MaterialTheme.typography.headlineLarge,
                    color = styles.titleTextColor,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = listOfNotNull(rom?.let { "${it.name} ${it.version}".trim() }, android).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = styles.mutedTextColor
                )
            }
        }
        item(key = "now") { NowCard(stats, styles, MaterialTheme.colorScheme.error) }
        item(key = "tweaks") {
            StyledBlockCard(title = stringResource(R.string.home_status), styles = styles) {
                SettingsRow(
                    title = stringResource(R.string.info_root_access),
                    subtitle = stringResource(rootText(status.root)),
                    icon = Icons.Default.AdminPanelSettings,
                    styles = styles
                )
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.home_profile, status.profile ?: stringResource(status.builtInProfile)),
                    subtitle = status.trigger?.let { stringResource(R.string.auto_active_now, stringResource(it)) }
                        ?: stringResource(if (status.isWatched) R.string.home_service_on else R.string.home_service_off, status.tweakCount),
                    icon = Icons.Default.Tune,
                    styles = styles,
                    onClick = onProfiles
                )
            }
        }
        metric(R.string.info_cpu_temp, stats.cpuTemperature, ::celsius, "", heat, styles)
        item(key = "links") {
            StyledBlockCard(title = "", styles = styles) {
                SettingsNavigationRow(
                    title = stringResource(R.string.detail_title),
                    subtitle = stringResource(R.string.detail_subtitle),
                    icon = Icons.Default.PhoneAndroid,
                    styles = styles,
                    onClick = onDetails
                )
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.appearance_title),
                    subtitle = stringResource(R.string.appearance_subtitle),
                    icon = Icons.Default.Palette,
                    styles = styles,
                    onClick = onAppearance
                )
            }
        }
        item(key = "device") {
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
        }
    }
}

@StringRes
private fun rootText(root: Boolean?) = when (root) {
    true -> R.string.value_root_granted
    false -> R.string.common_none
    null -> R.string.value_root_checking
}

/** @param profile назва профілю користувача; null — діє [builtInProfile]. */
private data class TweakStatus(
    val root: Boolean? = null,
    val profile: String? = null,
    @param:StringRes val builtInProfile: Int = R.string.profile_stock,
    val tweakCount: Int = 0,
    val isWatched: Boolean = false,
    @param:StringRes val trigger: Int? = null
)

private fun readStatus(context: Context): TweakStatus {
    val saved = TweakPrefs.saved(TweakPrefs.open(context))
    AutoProfiles.get(context).active.value?.let { now ->
        return TweakStatus(RootManager.rootState, context.profileTitle(now.choice.profile), 0, saved.size, TweaksService.isRunning, now.choice.trigger.label)
    }
    val profiles = TweakProfiles.open(context)
    val isEconomy = saved.isNotEmpty() && profiles.economy() == saved
    return TweakStatus(
        root = RootManager.rootState,
        profile = if (saved.isEmpty() || isEconomy) null else profiles.list().firstOrNull { it.tweaks == saved }?.name,
        builtInProfile = when {
            saved.isEmpty() -> R.string.profile_stock
            isEconomy -> R.string.profile_economy
            else -> R.string.profile_custom
        },
        tweakCount = saved.size,
        isWatched = TweaksService.isRunning && saved.isNotEmpty()
    )
}

/** Профіль може змінити й плитка в шторці, тож, поки екран видно, стан перечитуємо. */
@Composable
private fun rememberTweakStatus(): TweakStatus {
    val app = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var status by remember { mutableStateOf(TweakStatus(root = RootManager.rootState)) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                status = withContext(Dispatchers.IO) { readStatus(app) }
                delay(STATUS_REFRESH_MS)
            }
        }
    }
    return status
}
