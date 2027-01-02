package com.craftforge.app.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.components.FadeSwitch
import com.craftforge.app.ui.components.LevelRow
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.RootRequiredCard
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.Feature
import com.craftforge.app.util.FeatureGroup
import com.craftforge.app.util.FeatureSupport
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.Support

@Composable
fun SupportScreen(isRooted: Boolean, onBack: () -> Unit) {
    val styles = infoCardStyles()
    var groups by remember { mutableStateOf<List<FeatureGroup>?>(null) }
    LaunchedEffect(isRooted) { if (isRooted) NodeLoads.load { groups = FeatureSupport.default.check() } }

    ConfigScreenLayout(title = stringResource(R.string.support_title), styles = styles, onBack = onBack) {
        if (!isRooted) RootRequiredCard(styles) else FadeSwitch(groups, key = { it == null }) { found ->
            if (found == null) LoadingCards(styles) else SupportList(found, styles)
        }
    }
}

@Composable
internal fun SupportList(groups: List<FeatureGroup>, styles: InfoCardStyles = infoCardStyles()) {
    val features = groups.flatMap { it.features }
    val available = features.count { it.support == Support.AVAILABLE }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            StyledBlockCard(title = "", styles = styles) {
                LevelRow(
                    label = stringResource(R.string.support_summary),
                    note = stringResource(R.string.support_summary_count, available, features.size),
                    percent = if (features.isEmpty()) 0 else available * 100 / features.size,
                    color = styles.accentColor,
                    styles = styles
                )
            }
        }
        items(groups, key = { it.title }) { group ->
            StyledBlockCard(title = stringResource(group.title), styles = styles) {
                group.features.forEachIndexed { index, feature ->
                    if (index > 0) SettingsDivider(styles)
                    FeatureRow(feature, styles)
                }
            }
        }
    }
}

@Composable
private fun FeatureRow(feature: Feature, styles: InfoCardStyles) {
    val explanation = when (feature.support) {
        Support.AVAILABLE -> feature.node.orEmpty()
        Support.PROTECTED -> stringResource(R.string.zram_config_protected)
        Support.UNVERIFIED -> stringResource(R.string.probe_unverified, feature.node.orEmpty())
        Support.READ_ONLY -> stringResource(R.string.support_read_only, feature.node.orEmpty())
        Support.MISSING -> stringResource(if (feature.needsGovernor) R.string.support_needs_governor else R.string.support_missing)
    }
    SettingsRow(
        title = stringResource(feature.title),
        subtitle = explanation,
        modifier = Modifier.semantics(mergeDescendants = true) {},
        styles = styles
    ) {
        val (icon, color, text) = when (feature.support) {
            Support.AVAILABLE -> Triple(AppIcons.Available, MaterialTheme.colorScheme.tertiary, R.string.common_supported)
            Support.READ_ONLY -> Triple(AppIcons.Lock, styles.mutedTextColor, R.string.common_locked)
            Support.PROTECTED, Support.UNVERIFIED, Support.MISSING -> Triple(AppIcons.Missing, styles.mutedTextColor, R.string.common_not_supported)
        }
        Icon(icon, contentDescription = stringResource(text), tint = color)
    }
}
