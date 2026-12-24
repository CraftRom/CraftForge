package com.craftforge.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.craftforge.app.R

data class InfoCardStyles(
    val cardBackgroundColor: Color,
    val titleTextColor: Color,
    val valueTextColor: Color,
    val labelTextColor: Color,
    val progressTrackColor: Color,
    val accentColor: Color,
    val chartBackgroundColor: Color,
    val chipBackgroundColor: Color,
    val mutedTextColor: Color,

    val cardPadding: Dp = 16.dp,
    val innerColumnPadding: Dp = 16.dp,
    val cardCornerRadius: Dp = 20.dp,

    val progressSize: Dp = 80.dp,
    val progressStrokeWidth: Dp = 4.dp,

    val chartHeight: Dp = 100.dp,
    val chartLineThickness: Float = 3f,

    val titleFontSize: TextUnit = 18.sp,
    val rowFontSize: TextUnit = 12.sp,
    val progressFontSize: TextUnit = 20.sp,

    val titleSpacerHeight: Dp = 4.dp
)

@Composable
fun infoCardStyles(): InfoCardStyles {
    val colors = MaterialTheme.colorScheme

    return InfoCardStyles(
        cardBackgroundColor = colors.surface,
        titleTextColor = colors.onSurface,
        valueTextColor = colors.onSurface,
        labelTextColor = colors.onSurfaceVariant,
        progressTrackColor = colors.onSurface.copy(alpha = 0.1f),
        accentColor = colors.primary,
        chartBackgroundColor = colors.surfaceVariant.copy(alpha = 0.5f),
                chipBackgroundColor = colors.secondaryContainer,
        mutedTextColor = colors.onSurfaceVariant
    )
}

private val ROW_PADDING = 16.dp
private const val DISABLED_ALPHA = 0.5f

/** Картка розділу. Заголовок позначено для TalkBack, щоб розділи можна було перегортати. */
@Composable
fun StyledBlockCard(title: String, styles: InfoCardStyles = infoCardStyles(), content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title.isNotEmpty()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = styles.accentColor,
                modifier = Modifier
                    .padding(start = 4.dp, bottom = 8.dp)
                    .semantics { heading() }
            )
        }
        val shape = RoundedCornerShape(styles.cardCornerRadius)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(styles.cardBackgroundColor)
                .border(1.dp, styles.accentColor.copy(alpha = 0.12f), shape),
            content = content
        )
    }
}

@Composable
fun SettingsDivider(styles: InfoCardStyles = infoCardStyles()) {
    HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.08f), modifier = Modifier.padding(horizontal = ROW_PADDING))
}

/**
 * Основа всіх рядків налаштувань: однакові відступи, шрифти й висота. Натискається весь рядок, а не
 * лише елемент праворуч, і TalkBack озвучує його одним елементом.
 */
@Composable
fun SettingsRow(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    styles: InfoCardStyles = infoCardStyles(),
    icon: ImageVector? = null,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = ROW_PADDING, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = styles.accentColor.copy(alpha = if (enabled) 1f else DISABLED_ALPHA),
                modifier = Modifier.padding(end = 16.dp).size(24.dp)
            )
        }
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = styles.titleTextColor.copy(alpha = if (enabled) 1f else DISABLED_ALPHA)
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
            }
        }
        trailing()
    }
}

/** Значення праворуч у рядку. */
@Composable
private fun ValueText(value: String, color: Color) {
    Text(
        text = value,
        style = MaterialTheme.typography.labelLarge,
        color = color,
        textAlign = TextAlign.End,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 150.dp)
    )
}

@Composable
private fun LockedMark(styles: InfoCardStyles) {
    Icon(
        imageVector = Icons.Default.Lock,
        contentDescription = stringResource(R.string.common_locked),
        tint = styles.mutedTextColor,
        modifier = Modifier.size(20.dp)
    )
}

@Composable
fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    styles: InfoCardStyles = infoCardStyles(),
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        styles = styles,
        enabled = enabled,
        modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
    ) {
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
fun SettingsNavigationRow(
    title: String,
    subtitle: String,
    styles: InfoCardStyles = infoCardStyles(),
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        styles = styles,
        icon = icon,
        enabled = enabled,
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = styles.mutedTextColor.copy(alpha = if (enabled) 1f else DISABLED_ALPHA)
        )
    }
}

@Composable
fun SettingsBadgeRow(title: String, subtitle: String, value: String, isRooted: Boolean, styles: InfoCardStyles = infoCardStyles()) {
    SettingsRow(
        title = title,
        subtitle = if (isRooted) subtitle else stringResource(R.string.common_requires_root_read),
        styles = styles,
        enabled = isRooted,
        modifier = Modifier.semantics(mergeDescendants = true) {}
    ) {
        if (isRooted) ValueText(value, styles.accentColor) else LockedMark(styles)
    }
}

@Composable
fun SettingsDropdownRow(
    title: String,
    subtitle: String,
    currentValue: String,
    availableValues: List<String>,
    isRooted: Boolean,
    styles: InfoCardStyles = infoCardStyles(),
    isBusy: Boolean = false,
    progress: Float? = null,
    progressText: String? = null,
    onValueSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val canOpen = isRooted && availableValues.isNotEmpty() && !isBusy
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsRow(
            title = title,
            subtitle = if (isRooted) subtitle else stringResource(R.string.common_requires_root_modify),
            styles = styles,
            enabled = isRooted,
            modifier = Modifier.clickable(enabled = canOpen, role = Role.DropdownList) { expanded = true }
        ) {
            if (!isRooted) {
                LockedMark(styles)
            } else {
                Box {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ValueText(currentValue, styles.accentColor)
                        if (availableValues.isNotEmpty()) {
                            Icon(imageVector = Icons.Default.ArrowDropDown, contentDescription = null, tint = styles.accentColor)
                        }
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        availableValues.forEach { value ->
                            val isCurrent = value == currentValue
                            DropdownMenuItem(
                                text = { Text(text = value) },
                                trailingIcon = if (isCurrent) {
                                    { Icon(Icons.Default.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                                modifier = Modifier.semantics { selected = isCurrent },
                                onClick = { expanded = false; onValueSelected(value) }
                            )
                        }
                    }
                }
            }
        }

        if (isBusy || progress != null || !progressText.isNullOrBlank()) {
            Column(modifier = Modifier.padding(start = ROW_PADDING, end = ROW_PADDING, bottom = 12.dp)) {
                if (!progressText.isNullOrBlank()) {
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.bodySmall,
                        color = styles.mutedTextColor,
                        modifier = Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                val barModifier = Modifier.fillMaxWidth()
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = barModifier,
                        color = styles.accentColor,
                        trackColor = styles.progressTrackColor
                    )
                } else if (isBusy) {
                    LinearProgressIndicator(modifier = barModifier, color = styles.accentColor, trackColor = styles.progressTrackColor)
                }
            }
        }
    }
}

/** Пояснення на місці керування, якого без root не показати. */
@Composable
fun RootRequiredCard(styles: InfoCardStyles = infoCardStyles()) {
    StyledBlockCard(title = "", styles = styles) {
        SettingsRow(
            title = stringResource(R.string.common_locked),
            subtitle = stringResource(R.string.common_root_required_text),
            styles = styles,
            icon = Icons.Default.Lock
        )
    }
}
