package com.craftforge.app.ui.screens

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import com.craftforge.app.R
import com.craftforge.app.ui.theme.*
import com.craftforge.app.util.*
import com.craftforge.app.util.NodeLoads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Control(val option: KernelOption, val paths: List<String>, val current: String, val choices: List<String>)

/** @param isPreload пропустити вузли, придатність яких видно лише з пробного запису. */
internal fun loadControls(group: String, isPreload: Boolean = false): List<Control> =
    kernelOptions.filter { it.group == group && !it.isRepair && !(isPreload && it.probeWrite) }.mapNotNull { option ->
        val paths = option.paths("")
        val path = paths.firstOrNull() ?: return@mapNotNull null
        val raw = RootManager.readNode(path, true) ?: return@mapNotNull null
        if (option.readOnly) return@mapNotNull compressionSummary(raw)?.let { Control(option, paths, it, emptyList()) }
        if (!paths.all { option.canWrite(it, true) }) return@mapNotNull null
        val choices = option.choicesFor(path)
        val current = if (option.leaf.startsWith("cpu.uclamp.")) {
            val scale = KernelValidation.scale(path)
            KernelValidation.share(raw, scale)?.let { ((it * 100 / scale) + 0.5).toInt().toString() } ?: return@mapNotNull null
        } else option.shown(raw)
        if (choices.isEmpty()) null else Control(option, paths, current, choices)
    }

/** @param refresh інше значення означає, що набір вузлів міг змінитися й читати їх треба знову. */
@Composable
internal fun ExtraControls(group: String, styles: InfoCardStyles, refresh: Int = 0) {
    val writer = rememberTweakWriter()
    var generation by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf(emptyList<Control>()) }
    LaunchedEffect(group, generation, refresh) {
        NodeLoads.load { rows = withContext(Dispatchers.IO) { loadControls(group) } }
    }
    if (rows.isEmpty()) return
    StyledBlockCard(styles = styles, title = stringResource(R.string.probe_probed_controls)) {
        rows.forEachIndexed { index, row ->
            if (index > 0) SettingsDivider(styles)
            val title = stringResource(row.option.title)
            val help = stringResource(row.option.help)
            if (row.option.readOnly) {
                SettingsBadgeRow(title = title, subtitle = help, value = row.current, isRooted = true, styles = styles)
            } else {
                SettingsDropdownRow(title = title, subtitle = help, currentValue = row.option.label(row.current),
                    availableValues = row.choices.map(row.option::label), isRooted = true, styles = styles) { label ->
                    val value = row.choices.first { row.option.label(it) == label }
                    writer.write(title, row.paths, value, row.option.key) { generation++ }
                }
            }
        }
    }
}
