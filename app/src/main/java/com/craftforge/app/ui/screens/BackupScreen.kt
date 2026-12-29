package com.craftforge.app.ui.screens

import android.content.res.Resources
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.components.launchOrTell
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.SettingsBackup
import com.craftforge.app.util.readAtMost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val MAX_BACKUP_CHARS = 1024 * 1024

@Composable
fun BackupScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val backup = remember { SettingsBackup.open(app) }
    var isBusy by remember { mutableStateOf(false) }
    var toRestore by rememberSaveable { mutableStateOf<Uri?>(null) }
    var report by rememberSaveable { mutableStateOf<String?>(null) }

    /** Розпочате має завершитися, навіть якщо вийти з екрана. */
    fun run(work: suspend () -> Unit) {
        isBusy = true
        tweakScope.launch {
            try {
                work()
            } finally {
                isBusy = false
            }
        }
    }

    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        run {
            val ok = withContext(Dispatchers.IO) {
                runCatching { app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(backup.create().toByteArray()) } }.isSuccess
            }
            Toast.makeText(app, if (ok) R.string.backup_created else R.string.backup_create_failed, Toast.LENGTH_LONG).show()
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { toRestore = it }

    toRestore?.let { uri ->
        ConfirmDialog(R.string.backup_restore, stringResource(R.string.backup_restore_text), R.string.backup_restore_action, { toRestore = null }) {
            toRestore = null
            run {
                val restored = withContext(Dispatchers.IO) {
                    runCatching { app.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readAtMost(MAX_BACKUP_CHARS) } }
                        .getOrNull()?.let { backup.restore(it, resources.getString(R.string.backup_tweaks_profile)) }
                }
                report = restored?.let { describe(it, resources) } ?: resources.getString(R.string.backup_restore_failed)
            }
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.backup_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            report?.let {
                StyledBlockCard(title = "", styles = styles) { SettingsRow(stringResource(R.string.backup_restore), it, styles = styles) }
            }
            StyledBlockCard(title = "", styles = styles) {
                SettingsNavigationRow(
                    stringResource(R.string.backup_create), stringResource(R.string.backup_create_text), styles, AppIcons.Share, enabled = !isBusy
                ) { creator.launchOrTell(app, "CraftForge-${LocalDate.now()}.json") }
                SettingsDivider(styles)
                SettingsNavigationRow(
                    stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_subtitle), styles, AppIcons.Import, enabled = !isBusy
                ) { opener.launchOrTell(app, arrayOf("application/json", "text/plain", "application/octet-stream")) }
            }
        }
    }
}

internal fun describe(restored: SettingsBackup.Restored, resources: Resources): String = listOfNotNull(
    resources.getString(R.string.backup_restored, restored.profiles),
    restored.tweaksProfile?.let { resources.getString(R.string.backup_restored_tweaks, it) },
    resources.getString(R.string.backup_restored_rules).takeIf { restored.hasRules },
    resources.getString(R.string.backup_restored_rates).takeIf { restored.hasRates },
    resources.getString(R.string.backup_restored_modes).takeIf { restored.hasModes },
    resources.getString(R.string.backup_restored_foreign).takeIf { restored.foreign },
    resources.getString(R.string.battery_start_failed).takeIf { restored.isServiceRefused }
).joinToString("\n")
