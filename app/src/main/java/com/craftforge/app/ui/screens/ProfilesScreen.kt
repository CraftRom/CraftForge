package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.RootRequiredCard
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfile
import com.craftforge.app.util.TweakProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_FILE_CHARS = 64 * 1024

@Composable
fun ProfilesScreen(isRooted: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val scope = rememberCoroutineScope()
    val prefs = remember { TweakPrefs.open(context) }
    val store = remember { TweakProfiles.open(context) }
    val auto = remember { AutoProfiles.get(context) }
    val active by auto.active.collectAsStateWithLifecycle()

    var saved by remember { mutableStateOf(auto.base(prefs)) }
    var profiles by remember { mutableStateOf(store.list()) }
    var economy by remember { mutableStateOf(store.economy()) }
    var isApplying by remember { mutableStateOf(false) }
    var toConfirm by remember { mutableStateOf<TweakProfile?>(null) }
    var toDelete by remember { mutableStateOf<TweakProfile?>(null) }
    var toExport by rememberSaveable { mutableStateOf<String?>(null) }
    var showSaveDialog by rememberSaveable { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(app, text, Toast.LENGTH_LONG).show()

    LaunchedEffect(isRooted) {
        if (isRooted && economy == null) economy = withContext(Dispatchers.IO) { store.createEconomy() }
    }

    fun apply(profile: TweakProfile) {
        isApplying = true
        tweakScope.launch {
            val summary = withContext(Dispatchers.IO) { TweakApplier.switchTo(prefs, profile.tweaks, auto) }
            saved = auto.base(prefs)
            isApplying = false
            toast(
                when {
                    summary.rebootNeeded -> resources.getString(R.string.tweaks_reset_done)
                    summary.failed > 0 -> resources.getString(R.string.profile_applied_partly, profile.name, summary.failed)
                    else -> resources.getString(R.string.profile_applied, profile.name)
                }
            )
        }
    }

    val stock = TweakProfile(stringResource(R.string.profile_stock), emptyMap())
    val builtIn = listOfNotNull(stock, economy?.let { TweakProfile(stringResource(R.string.profile_economy), it) })
    val isSaved = saved.isEmpty() || (builtIn + profiles).any { it.tweaks == saved }

    fun choose(profile: TweakProfile) {
        if (isSaved) apply(profile) else toConfirm = profile
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val profile = profiles.firstOrNull { it.name == toExport }
        toExport = null
        if (uri == null || profile == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(store.export(profile).toByteArray()) } }.isSuccess
            }
            toast(resources.getString(if (ok) R.string.profile_exported else R.string.profile_export_failed))
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)!!.bufferedReader().use { reader ->
                        val buffer = CharArray(MAX_FILE_CHARS)
                        var length = 0
                        while (length < buffer.size) {
                            val read = reader.read(buffer, length, buffer.size - length)
                            if (read < 0) break
                            length += read
                        }
                        String(buffer, 0, length)
                    }
                }.getOrNull()?.let(store::import)
            }
            profiles = store.list()
            toast(
                when {
                    imported == null -> resources.getString(R.string.profile_import_failed)
                    imported.foreign -> resources.getString(R.string.profile_imported_foreign, imported.profile.name)
                    else -> resources.getString(R.string.profile_imported, imported.profile.name)
                }
            )
        }
    }

    toConfirm?.let { profile ->
        ConfirmDialog(R.string.profile_replace_title, stringResource(R.string.profile_replace_text), R.string.profile_apply, { toConfirm = null }) {
            toConfirm = null
            apply(profile)
        }
    }
    toDelete?.let { profile ->
        ConfirmDialog(R.string.profile_delete_title, stringResource(R.string.profile_delete_text, profile.name), R.string.profile_delete, { toDelete = null }) {
            store.delete(profile.name)
            profiles = store.list()
            toDelete = null
        }
    }
    if (showSaveDialog) {
        SaveProfileDialog(existing = profiles.map { it.name }.toSet(), onDismiss = { showSaveDialog = false }) { name ->
            store.save(TweakProfile(name, saved))
            profiles = store.list()
            showSaveDialog = false
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.profiles_title), styles = styles, onBack = onBack) {
        if (!isRooted) {
            RootRequiredCard(styles)
            return@ConfigScreenLayout
        }
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            active?.let { AutoActiveCard(it, styles) }
            StyledBlockCard(title = stringResource(R.string.profiles_builtin), styles = styles) {
                ProfileRow(stock, stringResource(R.string.profile_stock_subtitle), saved.isEmpty(), !isApplying, styles, ::choose)
                builtIn.drop(1).forEach {
                    SettingsDivider(styles)
                    ProfileRow(it, stringResource(R.string.profile_economy_subtitle), it.tweaks == saved, !isApplying, styles, ::choose)
                }
            }

            if (profiles.isNotEmpty()) {
                StyledBlockCard(title = stringResource(R.string.profiles_mine), styles = styles) {
                    profiles.forEachIndexed { index, profile ->
                        if (index > 0) SettingsDivider(styles)
                        ProfileRow(profile, stringResource(R.string.profile_tweak_count, profile.tweaks.size), profile.tweaks == saved, !isApplying, styles, ::choose) {
                            IconButton(onClick = {
                                toExport = profile.name
                                exporter.launch("CraftForge-${profile.name.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_")}.json")
                            }) {
                                Icon(Icons.Default.SaveAlt, stringResource(R.string.profile_export_named, profile.name), tint = styles.accentColor)
                            }
                            IconButton(onClick = { toDelete = profile }) {
                                Icon(Icons.Default.Delete, stringResource(R.string.profile_delete_named, profile.name), tint = styles.mutedTextColor)
                            }
                        }
                    }
                }
            }

            StyledBlockCard(title = stringResource(R.string.profiles_manage), styles = styles) {
                SettingsNavigationRow(
                    title = stringResource(R.string.profile_save_current),
                    subtitle = if (saved.isEmpty()) stringResource(R.string.tweaks_reset_empty) else stringResource(R.string.profile_tweak_count, saved.size),
                    icon = Icons.Default.Add,
                    styles = styles,
                    enabled = saved.isNotEmpty() && !isApplying
                ) { showSaveDialog = true }
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.profile_import),
                    subtitle = stringResource(R.string.profile_import_subtitle),
                    icon = Icons.Default.FileOpen,
                    styles = styles
                ) { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
            }
        }
    }
}

@Composable
private fun ProfileRow(
    profile: TweakProfile,
    subtitle: String,
    isActive: Boolean,
    enabled: Boolean,
    styles: InfoCardStyles,
    onApply: (TweakProfile) -> Unit,
    actions: @Composable () -> Unit = {}
) {
    SettingsRow(
        title = profile.name,
        subtitle = subtitle,
        styles = styles,
        enabled = enabled,
        modifier = Modifier
            .clickable(enabled = enabled, role = Role.Button) { onApply(profile) }
            .semantics { selected = isActive }
    ) {
        Row {
            if (isActive) {
                Icon(Icons.Default.Check, stringResource(R.string.profile_active), tint = styles.accentColor, modifier = Modifier.padding(12.dp))
            }
            actions()
        }
    }
}

@Composable
private fun ConfirmDialog(@StringRes title: Int, text: String, @StringRes action: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(action)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
private fun SaveProfileDialog(existing: Set<String>, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val clean = name.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_save_current)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(TweakProfiles.MAX_NAME) },
                label = { Text(stringResource(R.string.profile_name)) },
                singleLine = true,
                supportingText = if (clean in existing) {
                    { Text(stringResource(R.string.profile_name_taken)) }
                } else {
                    null
                }
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(clean) }, enabled = clean.isNotEmpty()) { Text(stringResource(R.string.profile_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}
