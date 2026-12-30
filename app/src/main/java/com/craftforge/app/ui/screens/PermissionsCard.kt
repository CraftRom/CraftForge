package com.craftforge.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.util.BackgroundAccess
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.ForegroundApp
import com.craftforge.app.util.PermissionManager
import com.craftforge.app.util.SettingsShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** @param isNeeded без нього програма працює гірше; решта потрібна лише окремим можливостям. */
internal enum class AppPermission(@param:StringRes val title: Int, @param:StringRes val reason: Int, val icon: ImageVector, val isNeeded: Boolean = false) {
    NOTIFICATIONS(R.string.perm_notifications, R.string.perm_notifications_text, AppIcons.Info, isNeeded = true),
    BACKGROUND(R.string.perm_background, R.string.perm_background_text, AppIcons.BatteryLimit, isNeeded = true),
    USAGE(R.string.perm_usage, R.string.perm_usage_text, AppIcons.Measure),
    SETTINGS(R.string.perm_settings, R.string.perm_settings_text, AppIcons.Shizuku),
    BATTERY_HEALTH(R.string.perm_battery, R.string.perm_battery_text, AppIcons.Battery),
    INSTALL(R.string.perm_install, R.string.perm_install_text, AppIcons.Download),
    PHONE(R.string.perm_phone, R.string.perm_phone_text, AppIcons.Device);

    companion object {
        /** Стан батареї у відсотках система знає лише з Android 14. */
        val available get() = entries.filter { it != BATTERY_HEALTH || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
    }
}

/** Викликати поза головним потоком. */
internal fun missingPermissions(context: Context, isPrivileged: Boolean): Set<AppPermission> = AppPermission.available.filterNot { permission ->
    when (permission) {
        AppPermission.NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled()
        AppPermission.BACKGROUND -> !BackgroundAccess(context).isLimited(isPrivileged)
        AppPermission.USAGE -> ForegroundApp.hasAccess(context)
        AppPermission.SETTINGS -> SettingsShell.isGranted(context)
        AppPermission.BATTERY_HEALTH -> PermissionManager.hasPermission(context, Manifest.permission.BATTERY_STATS)
        AppPermission.INSTALL -> context.packageManager.canRequestPackageInstalls()
        AppPermission.PHONE -> PermissionManager.hasPermission(context, Manifest.permission.READ_PHONE_STATE)
    }
}.toSet()

private class Permissions(val missing: Set<AppPermission>?, val isPrivileged: Boolean, val refresh: () -> Unit)

/** Дозвіл могли змінити в налаштуваннях системи, тож після повернення перевіряємо знову. */
@Composable
private fun rememberPermissions(isRooted: Boolean): Permissions {
    val app = LocalContext.current.applicationContext
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val isPrivileged = isRooted || shizuku == ShizukuState.READY
    val scope = rememberCoroutineScope()
    var missing by remember { mutableStateOf<Set<AppPermission>?>(null) }
    fun refresh() = scope.launch { CrashLog.loadOrNull("Permissions") { missingPermissions(app, isPrivileged) }?.let { missing = it } }
    LifecycleResumeEffect(isPrivileged) {
        val check = refresh()
        onPauseOrDispose { check.cancel() }
    }
    return Permissions(missing, isPrivileged) { refresh() }
}

@Composable
internal fun PermissionsCard(isRooted: Boolean, styles: InfoCardStyles) {
    val context = LocalContext.current
    val app = context.applicationContext
    val resources = LocalResources.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val permissions = rememberPermissions(isRooted)
    val missing = permissions.missing ?: return

    var asked by rememberSaveable { mutableStateOf(Manifest.permission.READ_PHONE_STATE) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        permissions.refresh()
        // Після двох відмов система більше не показує запиту: лишаються тільки її налаштування.
        if (!isGranted && activity?.shouldShowRequestPermissionRationale(asked) != true) openPermissionSettings(context, asked)
    }

    fun grant(permission: AppPermission) {
        when (permission) {
            AppPermission.NOTIFICATIONS -> {
                val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null
                if (name == null || PermissionManager.hasPermission(app, name)) return openNotificationSettings(context)
                asked = name
                request.launch(name)
            }
            AppPermission.BACKGROUND -> scope.launch {
                val access = BackgroundAccess(context)
                val isLimited = withContext(Dispatchers.IO) {
                    if (permissions.isPrivileged) access.allow()
                    access.isLimited(permissions.isPrivileged)
                }
                if (isLimited) access.openSettings(context)
                permissions.refresh()
            }
            AppPermission.USAGE -> scope.launch {
                if (!grantUsageAccess(app)) openUsageAccess(context)
                permissions.refresh()
            }
            AppPermission.SETTINGS, AppPermission.BATTERY_HEALTH -> scope.launch {
                val name = if (permission == AppPermission.SETTINGS) Manifest.permission.WRITE_SECURE_SETTINGS else Manifest.permission.BATTERY_STATS
                val error = withContext(Dispatchers.IO) { SettingsShell.grant(app, name) }
                if (error != null) {
                    val text = if (permissions.isPrivileged) resources.getString(R.string.perm_settings_failed, error) else resources.getString(R.string.perm_settings_access)
                    Toast.makeText(app, text, Toast.LENGTH_LONG).show()
                }
                permissions.refresh()
            }
            AppPermission.INSTALL -> askToInstall(context)
            AppPermission.PHONE -> {
                asked = Manifest.permission.READ_PHONE_STATE
                request.launch(asked)
            }
        }
    }
    PermissionRows(missing, styles, ::grant)
}

@Composable
internal fun PermissionRows(missing: Set<AppPermission>, styles: InfoCardStyles, onGrant: (AppPermission) -> Unit) {
    StyledBlockCard(title = stringResource(R.string.perm_title), styles = styles) {
        AppPermission.available.forEachIndexed { index, permission ->
            if (index > 0) SettingsDivider(styles)
            val title = stringResource(permission.title)
            val reason = stringResource(permission.reason)
            if (permission in missing) {
                SettingsNavigationRow(title, stringResource(R.string.perm_missing, reason), styles, permission.icon) { onGrant(permission) }
            } else {
                SettingsRow(title, reason, Modifier.semantics(mergeDescendants = true) {}, styles, permission.icon) {
                    Icon(AppIcons.Available, contentDescription = stringResource(R.string.perm_granted), tint = MaterialTheme.colorScheme.tertiary)
                }
            }
        }
    }
}

/** Видно лише тоді, коли бракує дозволу, без якого програма працює гірше. */
@Composable
internal fun MissingPermissionsCard(isRooted: Boolean, styles: InfoCardStyles, onOpen: () -> Unit) {
    val needed = rememberPermissions(isRooted).missing.orEmpty().filter { it.isNeeded }
    if (needed.isEmpty()) return
    StyledBlockCard(title = stringResource(R.string.perm_title), styles = styles) {
        SettingsNavigationRow(
            stringResource(R.string.perm_some_missing), needed.map { stringResource(it.title) }.joinToString(), styles, AppIcons.Warning, onClick = onOpen
        )
    }
}

private fun openPermissionSettings(context: Context, permission: String) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && permission == Manifest.permission.POST_NOTIFICATIONS) return openNotificationSettings(context)
    openSettings(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
}

private fun openNotificationSettings(context: Context) =
    openSettings(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))

private fun openSettings(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context.applicationContext, R.string.common_unavailable, Toast.LENGTH_LONG).show() }
}
