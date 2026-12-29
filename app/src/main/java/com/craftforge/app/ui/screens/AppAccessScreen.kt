package com.craftforge.app.ui.screens

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.components.FadeSwitch
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AccessGroup
import com.craftforge.app.util.AppAccess
import com.craftforge.app.util.AppAccessList
import com.craftforge.app.util.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@get:StringRes
private val AccessGroup.title: Int
    get() = when (this) {
        AccessGroup.CAMERA -> R.string.grants_camera
        AccessGroup.MICROPHONE -> R.string.grants_microphone
        AccessGroup.LOCATION -> R.string.grants_location
        AccessGroup.CONTACTS -> R.string.grants_contacts
        AccessGroup.SMS -> R.string.grants_sms
        AccessGroup.CALLS -> R.string.grants_calls
    }

@Composable
fun AppAccessScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val store = remember { AppAccessList.open(app) }
    val scope = rememberCoroutineScope()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    var apps by remember { mutableStateOf<List<AppAccess>?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    suspend fun load() {
        apps = CrashLog.loadOrNull("AppAccess") { store.read() } ?: apps.orEmpty()
    }
    LaunchedEffect(Unit) { load() }
    ConfigScreenLayout(title = stringResource(R.string.grants_title), styles = styles, onBack = onBack) {
        FadeSwitch(apps, key = { it == null }) { loaded -> if (loaded == null) LoadingCards(styles)
        else AppGrants(loaded, canChange = isRooted || shizuku == ShizukuState.READY, isBusy, styles, onAccess) { target, group, backgroundOnly ->
            isBusy = true
            tweakScope.launch {
                val error = try {
                    withContext(Dispatchers.IO) { store.revoke(target, group, backgroundOnly) }
                } finally {
                    isBusy = false
                }
                if (error != null) Toast.makeText(app, resources.getString(R.string.apps_failed, target.name, error), Toast.LENGTH_LONG).show()
                scope.launch { load() }
            }
        }
        }
    }
}

@Composable
internal fun AppGrants(
    apps: List<AppAccess>, canChange: Boolean, isBusy: Boolean, styles: InfoCardStyles, onAccess: () -> Unit,
    onRevoke: (AppAccess, AccessGroup, backgroundOnly: Boolean) -> Unit
) {
    var group by rememberSaveable { mutableStateOf(AccessGroup.CAMERA) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    // Захищені — наприкінці: змінити їх не можна.
    val shown = remember(apps, group) { apps.filter { it.has(group) }.sortedBy { it.isProtected } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            if (!canChange) StyledBlockCard(title = "", styles = styles) {
                SettingsNavigationRow(stringResource(R.string.apps_view_only), stringResource(R.string.grants_needs_access), styles, AppIcons.Lock, onClick = onAccess)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
                AccessGroup.entries.forEach { item ->
                    FilterChip(group == item, { group = item }, { Text("${stringResource(item.title)} · ${apps.count { it.has(item) }}") })
                }
            }
            if (shown.isEmpty()) SettingsRow(stringResource(R.string.grants_empty), "", styles = styles)
        }
        items(shown, key = { it.packageName }) { item ->
            Row(
                Modifier.animateItem().fillMaxWidth().clickable(enabled = !isBusy, role = Role.Button) { selected = item.packageName }
                    .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppIcon(item.packageName)
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor)
                    Text(item.packageName, style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
                    if (group == AccessGroup.LOCATION && item.seesLocationInBackground) {
                        Text(stringResource(R.string.grants_background), style = MaterialTheme.typography.bodySmall, color = styles.accentColor)
                    }
                }
                if (item.isProtected) Icon(AppIcons.Lock, stringResource(R.string.apps_protected), tint = styles.mutedTextColor)
            }
        }
    }
    shown.firstOrNull { it.packageName == selected }?.let { item ->
        GrantDialog(item, group, canChange, { selected = null }) { backgroundOnly ->
            selected = null
            onRevoke(item, group, backgroundOnly)
        }
    }
}

@Composable
private fun GrantDialog(item: AppAccess, group: AccessGroup, canChange: Boolean, onDismiss: () -> Unit, onRevoke: (Boolean) -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${stringResource(group.title)}\n${item.packageName}", style = MaterialTheme.typography.bodySmall)
                val text = if (item.isProtected) R.string.grants_protected else if (canChange) R.string.grants_revoke_text else R.string.grants_needs_access
                Text(stringResource(text))
                Column {
                    if (canChange && !item.isProtected) {
                        if (group == AccessGroup.LOCATION && item.seesLocationInBackground) TextButton({ onRevoke(true) }) { Text(stringResource(R.string.grants_revoke_background)) }
                        TextButton({ onRevoke(false) }) { Text(stringResource(R.string.grants_revoke)) }
                    }
                    TextButton({ open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${item.packageName}".toUri())) }) {
                        Text(stringResource(R.string.apps_info))
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_close)) } }
    )
}
