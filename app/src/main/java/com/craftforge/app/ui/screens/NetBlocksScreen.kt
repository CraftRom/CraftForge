package com.craftforge.app.ui.screens

import android.widget.Toast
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.craftforge.app.util.BlockSupport
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.NetApp
import com.craftforge.app.util.NetBlocks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NetBlocksScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val blocks = remember { NetBlocks.get(app) }
    val scope = rememberCoroutineScope()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val hasAccess = isRooted || shizuku == ShizukuState.READY
    var support by remember { mutableStateOf<BlockSupport?>(null) }
    var apps by remember { mutableStateOf<List<NetApp>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hasAccess) {
        support = null
        if (!hasAccess) return@LaunchedEffect
        support = CrashLog.loadOrNull("NetBlocks") {
            // Показане має діяти насправді, навіть якщо після перезавантаження заборони ще не повернулися.
            blocks.support().let { if (it == BlockSupport.READY && !blocks.apply()) BlockSupport.REFUSED else it }.also { apps = blocks.list() }
        } ?: BlockSupport.REFUSED
    }
    ConfigScreenLayout(title = stringResource(R.string.block_title), styles = styles, onBack = onBack) {
        FadeSwitch(hasAccess to support, key = { it }) { (hasAccess, now) ->
            when {
                !hasAccess -> StyledBlockCard(title = "", styles = styles) {
                    val lost = remember { blocks.blocked().size }
                    val text = stringResource(R.string.block_needs_access) + if (lost > 0) "\n" + stringResource(R.string.block_not_active, lost) else ""
                    SettingsNavigationRow(stringResource(R.string.hidden_use_shizuku), text, styles, AppIcons.Shizuku, onClick = onAccess)
                }
                now == null -> LoadingCards(styles)
                now == BlockSupport.UNSUPPORTED -> StyledBlockCard(title = "", styles = styles) {
                    SettingsRow(stringResource(R.string.common_unavailable), stringResource(R.string.block_unsupported), styles = styles)
                }
                else -> NetBlocksList(apps, isRefused = now == BlockSupport.REFUSED, busy, styles) { target, isBlocked ->
                    busy = target.packageName
                    // Дія має завершитися, навіть якщо вийти з екрана.
                    tweakScope.launch {
                        val error = try {
                            withContext(Dispatchers.IO) { blocks.set(target.packageName, isBlocked) }
                        } finally {
                            busy = null
                        }
                        if (error == null) scope.launch { apps = apps.map { if (it.packageName == target.packageName) it.copy(isBlocked = isBlocked) else it } }
                        else Toast.makeText(app, resources.getString(R.string.apps_failed, target.name, error), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}

/** Порядок під час змін не міняється, щоб рядок не тікав з-під пальця. */
@Composable
internal fun NetBlocksList(apps: List<NetApp>, isRefused: Boolean, busy: String?, styles: InfoCardStyles, onChange: (NetApp, Boolean) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val text = query.trim()
    val shown = remember(apps, text) { apps.filter { it.name.contains(text, true) || it.packageName.contains(text, true) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            StyledBlockCard(title = "", styles = styles) {
                SettingsRow(stringResource(R.string.block_about), stringResource(R.string.block_about_text), styles = styles)
                if (isRefused) Text(stringResource(R.string.block_refused), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            }
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                label = { Text(stringResource(R.string.auto_app_search)) }, singleLine = true
            )
        }
        if (shown.isEmpty() && text.isNotEmpty()) item(key = "empty") { SettingsRow(stringResource(R.string.search_empty), stringResource(R.string.search_empty_text), styles = styles) }
        items(shown, key = { it.packageName }) { item ->
            Row(
                Modifier.animateItem().fillMaxWidth().toggleable(!item.isBlocked, enabled = busy == null, role = Role.Switch) { onChange(item, !it) }
                    .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppIcon(item.packageName)
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor)
                    Text(
                        if (item.isBlocked) stringResource(R.string.block_on) else item.packageName, style = MaterialTheme.typography.bodySmall,
                        color = if (item.isBlocked) MaterialTheme.colorScheme.error else styles.mutedTextColor
                    )
                }
                Switch(!item.isBlocked, onCheckedChange = null, enabled = busy == null)
            }
        }
    }
}
