package com.craftforge.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles

/** Те, що стосується прошивки, а не ядра: більшість працює і без root. */
@Composable
internal fun SystemMenu(onNavigate: (TweaksRoute) -> Unit) {
    val styles = infoCardStyles()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            text = stringResource(R.string.system_title),
            style = MaterialTheme.typography.headlineLarge,
            color = styles.titleTextColor,
            modifier = Modifier.padding(16.dp).semantics { heading() }
        )
        StyledBlockCard(title = stringResource(R.string.system_access), styles = styles) {
            SettingsNavigationRow(stringResource(R.string.access_title), stringResource(R.string.access_subtitle), styles, AppIcons.Root) {
                onNavigate(TweaksRoute.ACCESS)
            }
        }
        StyledBlockCard(title = stringResource(R.string.tweaks_hidden_section), styles = styles) {
            SettingsNavigationRow(stringResource(R.string.tweaks_hidden), stringResource(R.string.tweaks_hidden_subtitle), styles, AppIcons.Hidden) {
                onNavigate(TweaksRoute.HIDDEN)
            }
            SettingsDivider(styles)
            SettingsNavigationRow(stringResource(R.string.tweaks_hidden_root), stringResource(R.string.tweaks_hidden_root_subtitle), styles, AppIcons.HiddenRoot) {
                onNavigate(TweaksRoute.HIDDEN_ROOT)
            }
        }
        StyledBlockCard(title = stringResource(R.string.system_apps), styles = styles) {
            SettingsNavigationRow(stringResource(R.string.apps_title), stringResource(R.string.apps_subtitle), styles, AppIcons.Apps) {
                onNavigate(TweaksRoute.APPS)
            }
        }
    }
}
