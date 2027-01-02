package com.craftforge.app.ui.screens

import android.content.Context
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
import com.craftforge.app.service.LongTasks
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.Preloader
import com.craftforge.app.ui.components.FadeSwitch
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AppAction
import com.craftforge.app.util.AppSet
import com.craftforge.app.util.AppState
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.SystemApp
import com.craftforge.app.util.SystemApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class AppFilter(@param:StringRes val title: Int, val matches: (SystemApp) -> Boolean) {
    HIDDEN(R.string.apps_hidden, { it.isHidden && it.isSystem && it.state == AppState.ENABLED }),
    USER(R.string.apps_user, { !it.isSystem }),
    OFF(R.string.apps_off, { it.state != AppState.ENABLED || it.isQuiet }),
    ALL(R.string.apps_all, { true })
}

@StringRes
private fun AppState.text() = when (this) {
    AppState.ENABLED -> R.string.apps_state_on
    AppState.DISABLED -> R.string.apps_state_off
    AppState.REMOVED -> R.string.apps_state_removed
}

@StringRes
private fun AppAction.text() = when (this) {
    AppAction.DISABLE -> R.string.apps_disable
    AppAction.ENABLE -> R.string.apps_enable
    AppAction.REMOVE -> R.string.apps_remove
    AppAction.RESTORE -> R.string.apps_restore
    AppAction.QUIET -> R.string.apps_quiet
    AppAction.LOUD -> R.string.apps_loud
}

@StringRes
private fun SystemApp.stateText() = if (state == AppState.ENABLED && isQuiet) R.string.apps_state_quiet else state.text()

private fun SystemApp.actions(): List<AppAction> = when {
    state == AppState.DISABLED -> listOf(AppAction.ENABLE)
    state == AppState.REMOVED -> listOf(AppAction.RESTORE)
    isProtected -> emptyList()
    !isSystem -> listOf(AppAction.DISABLE)
    else -> listOf(AppAction.DISABLE, AppAction.REMOVE, if (isQuiet) AppAction.LOUD else AppAction.QUIET)
}

@Composable
fun SystemAppsScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val store = remember { SystemApps(app) }
    val scope = rememberCoroutineScope()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    var apps by remember { mutableStateOf(Preloader.apps) }
    var busy by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        apps = CrashLog.loadOrNull("SystemApps") { store.list() } ?: apps.orEmpty()
        Preloader.apps = apps
    }
    LaunchedEffect(Unit) { load() }

    fun change(target: SystemApp, action: AppAction) {
        if (busy != null) return
        busy = target.packageName
        // Дія має завершитися, навіть якщо вийти з екрана.
        tweakScope.launch {
            val error = try {
                withContext(Dispatchers.IO) { store.change(target.packageName, action) }
            } finally {
                busy = null
            }
            if (error != null) Toast.makeText(app, resources.getString(R.string.apps_failed, target.name, error), Toast.LENGTH_LONG).show()
            scope.launch { load() }
        }
    }

    fun changeMany(targets: List<SystemApp>, turnOff: Boolean) {
        if (busy != null || targets.isEmpty()) return
        busy = ""
        tweakScope.launch {
            val failed = try {
                LongTasks.run(app) { withContext(Dispatchers.IO) { if (turnOff) store.turnOff(targets) else store.restore(targets) } }
            } finally {
                busy = null
            }
            val text = if (failed.isEmpty()) resources.getString(R.string.apps_set_done, targets.size)
            else resources.getString(R.string.apps_failed, failed.keys.joinToString(), failed.values.first())
            Toast.makeText(app, text, Toast.LENGTH_LONG).show()
            scope.launch { load() }
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.apps_title), styles = styles, onBack = onBack) {
        FadeSwitch(apps, key = { it == null }) { loaded -> if (loaded == null) LoadingCards(styles)
        else SystemAppsList(loaded, canChange = isRooted || shizuku == ShizukuState.READY, busy, styles, onAccess, remember(loaded) { store.changedHere() }, ::changeMany, ::change)
        }
    }
}

@Composable
internal fun SystemAppsList(
    apps: List<SystemApp>, canChange: Boolean, busy: String?, styles: InfoCardStyles, onAccess: () -> Unit,
    changedHere: Set<String> = emptySet(), onMany: (List<SystemApp>, Boolean) -> Unit = { _, _ -> }, onAction: (SystemApp, AppAction) -> Unit
) {
    var filter by rememberSaveable { mutableStateOf(AppFilter.HIDDEN) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val text = query.trim()
    val shown = remember(apps, filter, text) { apps.filter { filter.matches(it) && (it.name.contains(text, true) || it.packageName.contains(text, true)) } }
    val counts = remember(apps) { AppFilter.entries.associateWith { apps.count(it.matches) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            if (!canChange) {
                StyledBlockCard(title = "", styles = styles) {
                    SettingsNavigationRow(
                        stringResource(R.string.apps_view_only), stringResource(R.string.apps_view_only_text), styles, AppIcons.Lock, onClick = onAccess
                    )
                }
            }
            if (canChange) AppSetsCard(apps, changedHere, isBusy = busy != null, styles, onMany)
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text(stringResource(R.string.auto_app_search)) }, singleLine = true
            )
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
                AppFilter.entries.forEach { item ->
                    FilterChip(filter == item, { filter = item }, { Text("${stringResource(item.title)} · ${counts[item]}") })
                }
            }
        }
        if (shown.isEmpty() && text.isNotEmpty()) item(key = "empty") { SettingsRow(stringResource(R.string.search_empty), stringResource(R.string.search_empty_text), styles = styles) }
        items(shown, key = { it.packageName }) { item ->
            Row(
                Modifier.animateItem()
                    .fillMaxWidth()
                    .clickable(enabled = busy == null, role = Role.Button) { selected = item.packageName }
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppIcon(item.packageName)
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor)
                    Text(item.packageName, style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
                }
                if (item.isProtected) Icon(AppIcons.Lock, stringResource(R.string.apps_protected), tint = styles.mutedTextColor)
                else if (item.state != AppState.ENABLED || item.isQuiet || busy == item.packageName) Text(
                    stringResource(if (busy == item.packageName) R.string.profile_applying else item.stateText()),
                    style = MaterialTheme.typography.labelMedium, color = styles.accentColor
                )
            }
        }
    }

    apps.firstOrNull { it.packageName == selected }?.let { item ->
        AppDialog(item, canChange, onDismiss = { selected = null }) {
            selected = null
            onAction(item, it)
        }
    }
}

@get:StringRes
private val AppSet.title: Int
    get() = when (this) {
        AppSet.ADS -> R.string.apps_set_ads
        AppSet.FACEBOOK -> R.string.apps_set_facebook
    }

/** Готові набори показуємо, лише якщо в них лишилося що вимикати. */
@Composable
private fun AppSetsCard(apps: List<SystemApp>, changedHere: Set<String>, isBusy: Boolean, styles: InfoCardStyles, onMany: (List<SystemApp>, Boolean) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<AppSet?>(null) }
    val sets = AppSet.entries.associateWith { it.activeIn(apps) }.filterValues { it.isNotEmpty() }
    val toRestore = apps.filter { it.isQuiet || (it.packageName in changedHere && it.state != AppState.ENABLED) }
    if (sets.isNotEmpty() || toRestore.isNotEmpty()) {
        StyledBlockCard(title = stringResource(R.string.apps_sets), styles = styles) {
            sets.entries.forEachIndexed { index, (set, members) ->
                if (index > 0) SettingsDivider(styles)
                SettingsNavigationRow(
                    stringResource(set.title), members.joinToString { it.name }, styles, AppIcons.Delete, enabled = !isBusy
                ) { chosen = set }
            }
            if (toRestore.isNotEmpty()) {
                if (sets.isNotEmpty()) SettingsDivider(styles)
                SettingsNavigationRow(
                    stringResource(R.string.apps_restore_all), toRestore.joinToString { it.name }, styles, AppIcons.Reset, enabled = !isBusy
                ) { onMany(toRestore, false) }
            }
        }
    }
    chosen?.let { set ->
        val members = sets[set].orEmpty()
        ConfirmDialog(set.title, members.joinToString("\n") { it.name } + "\n\n" + stringResource(R.string.apps_set_text), R.string.apps_disable, { chosen = null }) {
            chosen = null
            onMany(members, true)
        }
    }
}

@Composable
private fun AppDialog(item: SystemApp, canChange: Boolean, onDismiss: () -> Unit, onAction: (AppAction) -> Unit) {
    val context = LocalContext.current
    val actions = if (canChange) item.actions() else emptyList()
    val launch = remember(item) { context.packageManager.getLaunchIntentForPackage(item.packageName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${item.packageName}\n${stringResource(item.stateText())}", style = MaterialTheme.typography.bodySmall)
                Text(
                    stringResource(
                        when {
                            item.isProtected -> R.string.apps_protected_text
                            !canChange -> R.string.apps_view_only_text
                            item.state == AppState.ENABLED -> if (item.isSystem) R.string.apps_warning else R.string.apps_user_text
                            else -> R.string.apps_return_text
                        }
                    )
                )
                Column {
                    actions.forEach { action -> TextButton({ onAction(action) }) { Text(stringResource(action.text())) } }
                    if (launch != null && item.state == AppState.ENABLED) TextButton({ open(context, launch) }) { Text(stringResource(R.string.apps_open)) }
                    if (item.state != AppState.REMOVED) {
                        TextButton({ open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${item.packageName}".toUri())) }) {
                            Text(stringResource(R.string.apps_info))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_close)) } }
    )
}

internal fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context.applicationContext, R.string.common_unavailable, Toast.LENGTH_LONG).show() }
}
