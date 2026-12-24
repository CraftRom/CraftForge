package com.craftforge.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.Appearance
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.ThemeMode
import com.craftforge.app.ui.theme.colorsFor
import com.craftforge.app.ui.theme.infoCardStyles

private fun ThemeMode.label() = when (this) {
    ThemeMode.SYSTEM -> R.string.appearance_system
    ThemeMode.LIGHT -> R.string.appearance_light
    ThemeMode.DARK -> R.string.appearance_dark
}

@Composable
fun AppearanceScreen(appearance: Appearance, onChange: (Appearance) -> Unit, onBack: () -> Unit) {
    val styles = infoCardStyles()
    ConfigScreenLayout(title = stringResource(R.string.appearance_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            StyledBlockCard(title = stringResource(R.string.appearance_theme), styles = styles) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = appearance.mode == mode,
                            onClick = { onChange(appearance.copy(mode = mode)) },
                            shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                            // Позначка обрізала б напис на вузькому екрані, а вибір видно й за кольором.
                            icon = {}
                        ) { Text(stringResource(mode.label()), maxLines = 1) }
                    }
                }
                SettingsDivider(styles)
                SettingsSwitchRow(
                    title = stringResource(R.string.appearance_black),
                    subtitle = stringResource(R.string.appearance_black_subtitle),
                    checked = appearance.blackBackground,
                    styles = styles,
                    onCheckedChange = { onChange(appearance.copy(blackBackground = it)) }
                )
            }
            StyledBlockCard(title = stringResource(R.string.appearance_colors), styles = styles) {
                Column(Modifier.selectableGroup()) {
                    PaletteRow(stringResource(R.string.app_name), stringResource(R.string.appearance_brand_subtitle), false, appearance, onChange, styles)
                    SettingsDivider(styles)
                    PaletteRow(stringResource(R.string.appearance_wallpaper), stringResource(R.string.appearance_wallpaper_subtitle), true, appearance, onChange, styles)
                }
            }
        }
    }
}

@Composable
private fun PaletteRow(title: String, subtitle: String, wallpaper: Boolean, appearance: Appearance, onChange: (Appearance) -> Unit, styles: InfoCardStyles) {
    val isSelected = appearance.wallpaperColors == wallpaper
    SettingsRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.selectable(isSelected, role = Role.RadioButton) { onChange(appearance.copy(wallpaperColors = wallpaper)) },
        styles = styles
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Swatches(colorsFor(wallpaper, isSystemInDarkTheme()))
            RadioButton(selected = isSelected, onClick = null)
        }
    }
}

@Composable
private fun Swatches(colors: ColorScheme) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    listOf(colors.primary, colors.secondary, colors.tertiary).forEach { Box(Modifier.size(16.dp).background(it, CircleShape)) }
}
