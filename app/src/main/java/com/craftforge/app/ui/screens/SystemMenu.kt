package com.craftforge.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.RootManager

/** Те, що стосується прошивки, а не ядра: більшість працює і без root. */
@Composable
internal fun SystemMenu(onNavigate: (TweaksRoute) -> Unit, onBack: () -> Unit) {
    val styles = infoCardStyles()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    ConfigScreenLayout(title = stringResource(R.string.system_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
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
            StyledBlockCard(title = stringResource(R.string.system_battery), styles = styles) {
                SettingsNavigationRow(stringResource(R.string.battery_history), stringResource(R.string.battery_history_subtitle), styles, AppIcons.BatteryHistory) {
                    onNavigate(TweaksRoute.BATTERY)
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.power_title), stringResource(R.string.power_subtitle), styles, AppIcons.Battery) {
                    onNavigate(TweaksRoute.APP_POWER)
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.wake_title), stringResource(R.string.wake_subtitle), styles, AppIcons.History) {
                    onNavigate(TweaksRoute.WAKE)
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.modes_title), stringResource(R.string.modes_subtitle), styles, AppIcons.AutoProfiles) {
                    onNavigate(TweaksRoute.MODES)
                }
            }
            StyledBlockCard(title = stringResource(R.string.system_apps), styles = styles) {
                SettingsNavigationRow(stringResource(R.string.apps_title), stringResource(R.string.apps_subtitle), styles, AppIcons.Apps) {
                    onNavigate(TweaksRoute.APPS)
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.grants_title), stringResource(R.string.grants_subtitle), styles, AppIcons.Lock) {
                    onNavigate(TweaksRoute.GRANTS)
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.usage_title), stringResource(R.string.usage_subtitle), styles, AppIcons.Measure) {
                    onNavigate(TweaksRoute.APP_USAGE)
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.rate_title), stringResource(R.string.rate_subtitle), styles, AppIcons.RefreshRate) {
                    onNavigate(TweaksRoute.REFRESH_RATE)
                }
            }
            StyledBlockCard(title = stringResource(R.string.dns_section), styles = styles) {
                SettingsNavigationRow(stringResource(R.string.hidden_private_dns), stringResource(R.string.dns_subtitle), styles, AppIcons.Network) {
                    onNavigate(TweaksRoute.DNS)
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.block_title), stringResource(R.string.block_subtitle), styles, AppIcons.Wifi) {
                    onNavigate(TweaksRoute.NET_BLOCKS)
                }
            }
            StyledBlockCard(title = stringResource(R.string.density_section), styles = styles) {
                SettingsNavigationRow(stringResource(R.string.density_title), stringResource(R.string.density_subtitle), styles, AppIcons.Device) {
                    onNavigate(TweaksRoute.DENSITY)
                }
            }
            // З root ця картка стоїть серед твіків пам'яті та сховища, а без нього той екран порожній.
            if (shizuku == ShizukuState.READY && RootManager.rootState != true) StorageCareCard(styles)
            StyledBlockCard(title = stringResource(R.string.boot_section), styles = styles) {
                SettingsNavigationRow(stringResource(R.string.boot_title), stringResource(R.string.boot_subtitle), styles, AppIcons.Crash) {
                    onNavigate(TweaksRoute.BOOT_LOG)
                }
            }
        }
    }
}
