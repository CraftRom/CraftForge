package com.craftforge.app.ui.screens

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AppPower
import com.craftforge.app.util.AppPowerStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface PowerState {
    data object Loading : PowerState
    data object Refused : PowerState
    data class Ready(val apps: List<AppPower>) : PowerState
}

@Composable
fun AppPowerScreen(isRooted: Boolean, onAccess: () -> Unit, onUsage: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val scope = rememberCoroutineScope()
    val store = remember { AppPowerStats.open(app) }
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val hasAccess = isRooted || shizuku == ShizukuState.READY
    var state by remember { mutableStateOf<PowerState>(PowerState.Loading) }
    var isBusy by remember { mutableStateOf(false) }

    suspend fun load() {
        state = withContext(Dispatchers.IO) { store.list() }?.let(PowerState::Ready) ?: PowerState.Refused
    }
    LaunchedEffect(hasAccess) { if (hasAccess) load() }

    ConfigScreenLayout(title = stringResource(R.string.power_title), styles = styles, onBack = onBack) {
        if (!hasAccess) {
            StyledBlockCard(title = "", styles = styles) {
                SettingsNavigationRow(stringResource(R.string.hidden_use_shizuku), stringResource(R.string.power_needs_shizuku), styles, AppIcons.Shizuku, onClick = onAccess)
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.usage_title), stringResource(R.string.usage_subtitle), styles, AppIcons.Measure, onClick = onUsage)
            }
            return@ConfigScreenLayout
        }
        when (val now = state) {
            PowerState.Loading -> LoadingCards(styles)
            PowerState.Refused -> StyledBlockCard(title = "", styles = styles) {
                SettingsRow(stringResource(R.string.power_refused), stringResource(R.string.power_refused_text), styles = styles)
            }
            is PowerState.Ready -> AppPowerList(now.apps, isBusy, styles) { target, on ->
                isBusy = true
                // Дія має завершитися, навіть якщо вийти з екрана.
                tweakScope.launch {
                    val error = withContext(Dispatchers.IO) { store.setRestricted(target, on) }
                    if (error != null) Toast.makeText(app, resources.getString(R.string.apps_failed, target.name.orEmpty(), error), Toast.LENGTH_LONG).show()
                    scope.launch {
                        load()
                        isBusy = false
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppPowerList(apps: List<AppPower>, isBusy: Boolean, styles: InfoCardStyles = infoCardStyles(), onRestrict: (AppPower, Boolean) -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val top = apps.maxOfOrNull { it.mah ?: 0.0 } ?: 0.0
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "hint") {
            Text(
                stringResource(if (top > 0) R.string.power_hint else R.string.power_empty),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = styles.mutedTextColor, style = MaterialTheme.typography.bodyMedium
            )
        }
        items(apps, key = { "app:" + it.key }) { item -> AppPowerRow(item, top, enabled = !isBusy && item.packages.isNotEmpty(), styles) { selected = item.key } }
    }
    apps.firstOrNull { it.packages.isNotEmpty() && it.key == selected }?.let { item ->
        PowerDialog(item, onDismiss = { selected = null }) {
            selected = null
            onRestrict(item, it)
        }
    }
}

@Composable
private fun AppPowerRow(item: AppPower, top: Double, enabled: Boolean, styles: InfoCardStyles, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
) {
    AppIcon(item.packages.firstOrNull() ?: "android")
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Позначка поруч із назвою, а не збоку: інакше смуги в рядках мали б різну шкалу.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(item.name ?: stringResource(R.string.power_android), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor)
            if (item.isRestricted) Text(stringResource(R.string.power_restricted), style = MaterialTheme.typography.labelMedium, color = styles.accentColor)
        }
        item.mah?.let { mah ->
            val share = item.share?.let { "%.1f".format(it * 100) }
            Text(
                if (share == null) stringResource(R.string.power_mah, AppPowerStats.format(mah)) else stringResource(R.string.power_mah_share, AppPowerStats.format(mah), share),
                style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor
            )
            if (top > 0) Box(
                Modifier.fillMaxWidth((mah / top).toFloat().coerceIn(0.01f, 1f)).height(4.dp)
                    .background(styles.accentColor, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
            )
        }
    }
}

@Composable
private fun PowerDialog(item: AppPower, onDismiss: () -> Unit, onRestrict: (Boolean) -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name.orEmpty()) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.packages.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                Text(
                    stringResource(
                        when {
                            item.isRestricted -> R.string.power_allow_text
                            item.isProtected -> R.string.power_protected_text
                            else -> R.string.power_restrict_text
                        }
                    )
                )
                Column {
                    if (item.isRestricted) TextButton({ onRestrict(false) }) { Text(stringResource(R.string.power_allow)) }
                    else if (!item.isProtected) TextButton({ onRestrict(true) }) { Text(stringResource(R.string.power_restrict)) }
                    TextButton({ open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${item.key}".toUri())) }) {
                        Text(stringResource(R.string.apps_info))
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_close)) } }
    )
}
