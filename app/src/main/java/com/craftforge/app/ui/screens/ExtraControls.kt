package com.craftforge.app.ui.screens

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import com.craftforge.app.R
import com.craftforge.app.ui.theme.*
import com.craftforge.app.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Control(val option: KernelOption, val path: String, val current: String, val choices: List<String>)

@Composable
internal fun ExtraControls(group: String, styles: InfoCardStyles) {
    val writer = rememberTweakWriter()
    var generation by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf(emptyList<Control>()) }
    LaunchedEffect(group, generation) {
        rows = withContext(Dispatchers.IO) {
            kernelOptions.filter { it.group == group }.mapNotNull { option ->
                val path = option.paths("").singleOrNull() ?: return@mapNotNull null
                val raw = RootManager.readNode(path, true) ?: return@mapNotNull null
                if (option.readOnly) return@mapNotNull compressionSummary(raw)?.let { Control(option, path, it, emptyList()) }
                if (!RootManager.nodeWritable(path, true)) return@mapNotNull null
                val choices = option.choicesFor(path)
                val current = if (option.leaf.startsWith("cpu.uclamp.")) {
                    val scale = KernelValidation.scale(path)
                    KernelValidation.share(raw, scale)?.let { ((it * 100 / scale) + 0.5).toInt().toString() } ?: return@mapNotNull null
                } else raw
                if (choices.isEmpty()) null else Control(option, path, current, choices)
            }
        }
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
                SettingsDropdownRow(title = title, subtitle = help, currentValue = row.current,
                    availableValues = row.choices, isRooted = true, styles = styles) { value ->
                    writer.write(title, listOf(row.path), value, row.option.key) { generation++ }
                }
            }
        }
    }
}
