package com.craftforge.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsBadgeRow
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.FrequencyLimits
import com.craftforge.app.util.GpuController
import com.craftforge.app.util.GpuState
import com.craftforge.app.util.NodeValues

private val ADRENO_BOOST_LEVELS = listOf("0 (Off)", "1 (Low)", "2 (Medium)", "3 (High)")
private val IDLE_TIMERS_MS = listOf("10", "50", "80", "120", "250")

private sealed interface GpuUiState {
    data object Loading : GpuUiState
    data object Unsupported : GpuUiState
    data class Ready(val gpu: GpuState) : GpuUiState
}

@Composable
fun GpuConfigScreen(isRooted: Boolean, onBack: () -> Unit) {
    val styles = infoCardStyles()
    var uiState by remember { mutableStateOf<GpuUiState>(GpuUiState.Loading) }

    LaunchedEffect(isRooted) {
        if (isRooted) {
            uiState = GpuController.read()?.let { GpuUiState.Ready(it) } ?: GpuUiState.Unsupported
        }
    }

    ConfigScreenLayout(title = "GPU Tuning", styles = styles, onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp)
        ) {
            val state = uiState
            when {
                !isRooted -> GpuStatusCard("GPU", "", stringResource(R.string.common_locked), isRooted = false, styles)
                state is GpuUiState.Ready -> GpuControls(state.gpu, styles) { uiState = GpuUiState.Ready(it) }
                state is GpuUiState.Unsupported -> GpuStatusCard(
                    title = "Unsupported GPU",
                    subtitle = "The kernel does not expose a GPU devfreq device, so it cannot be tuned.",
                    value = stringResource(R.string.io_value_unavailable),
                    isRooted = true,
                    styles = styles
                )
                else -> GpuStatusCard(
                    title = "GPU",
                    subtitle = "Looking for a supported GPU driver.",
                    value = stringResource(R.string.common_scanning),
                    isRooted = true,
                    styles = styles
                )
            }
        }
    }
}

@Composable
private fun GpuStatusCard(title: String, subtitle: String, value: String, isRooted: Boolean, styles: InfoCardStyles) {
    StyledBlockCard(styles = styles, title = title) {
        SettingsBadgeRow(title = "GPU driver", subtitle = subtitle, value = value, isRooted = isRooted, styles = styles)
    }
}

@Composable
private fun GpuControls(gpu: GpuState, styles: InfoCardStyles, onChange: (GpuState) -> Unit) {
    val writer = rememberTweakWriter()
    val frequencyLabels = remember(gpu.frequencies) {
        gpu.frequencies.map { FrequencyLimits.label(it, gpu.unitsPerMhz) }.distinct()
    }

    fun setFrequency(label: String, isMax: Boolean) {
        val exact = FrequencyLimits.fromLabel(label, gpu.frequencies, gpu.unitsPerMhz) ?: return
        var applied = gpu
        writer.run(
            label = if (isMax) "Max Frequency" else "Min Frequency",
            prefKey = if (isMax) "saved_gpu_max_freq" else "saved_gpu_min_freq",
            prefValue = exact.toString(),
            onFailure = { onChange(applied) },
            onSuccess = { onChange(applied) }
        ) {
            val results = GpuController.setFrequencies(
                gpu.device,
                newMin = exact.takeIf { !isMax },
                newMax = exact.takeIf { isMax }
            )
            // Інша межа могла зміститися, тому показуємо те, що насправді в ядрі.
            GpuController.read()?.let { applied = it }
            results
        }
    }

    StyledBlockCard(styles = styles, title = "Graphics Engine") {
        SettingsBadgeRow(
            title = "GPU driver",
            subtitle = gpu.device.devfreqPath.substringAfterLast("/sys/class/"),
            value = if (gpu.device.isAdreno) "Adreno" else "devfreq",
            isRooted = true,
            styles = styles
        )
        if (gpu.governors.isNotEmpty()) {
            RowDivider(styles)
            SettingsDropdownRow(
                title = "GPU Governor",
                subtitle = "How the GPU picks its frequency under load.",
                currentValue = gpu.governor,
                availableValues = gpu.governors,
                isRooted = true,
                styles = styles
            ) { selected ->
                onChange(gpu.copy(governor = selected))
                writer.write("GPU Governor", listOf(gpu.device.governorPath), selected, "saved_gpu_governor") { onChange(gpu) }
            }
        }
        if (frequencyLabels.isNotEmpty()) {
            RowDivider(styles)
            SettingsDropdownRow(
                title = "Max Frequency",
                subtitle = "Cap maximum 3D performance to save battery.",
                currentValue = FrequencyLimits.label(gpu.maxFreq, gpu.unitsPerMhz),
                availableValues = frequencyLabels,
                isRooted = true,
                styles = styles
            ) { setFrequency(it, isMax = true) }
            RowDivider(styles)
            SettingsDropdownRow(
                title = "Min Frequency",
                subtitle = "Raise base frequency to eliminate UI stuttering.",
                currentValue = FrequencyLimits.label(gpu.minFreq, gpu.unitsPerMhz),
                availableValues = frequencyLabels,
                isRooted = true,
                styles = styles
            ) { setFrequency(it, isMax = false) }
        }
    }
    Spacer(modifier = Modifier.height(12.dp))

    if (gpu.adrenoIdler != null || gpu.idleTimerMs != null) {
        StyledBlockCard(styles = styles, title = "Power & Idle Management") {
            gpu.adrenoIdler?.let { enabled ->
                SettingsSwitchRow(
                    title = "Adreno Idler",
                    subtitle = "Aggressively drops GPU freq when idle to save battery.",
                    checked = enabled,
                    styles = styles
                ) { checked ->
                    onChange(gpu.copy(adrenoIdler = checked))
                    writer.write(
                        "Adreno Idler",
                        listOf(GpuController.ADRENO_IDLER_PATH),
                        if (checked) "Y" else "N",
                        "saved_adreno_idler"
                    ) { onChange(gpu) }
                }
            }
            gpu.idleTimerMs?.let { timer ->
                if (gpu.adrenoIdler != null) RowDivider(styles)
                SettingsDropdownRow(
                    title = "GPU Idle Timer",
                    subtitle = "Time before GPU sleeps. Higher = Smoother, Lower = Battery.",
                    currentValue = "$timer ms",
                    availableValues = IDLE_TIMERS_MS.map { "$it ms" },
                    isRooted = true,
                    styles = styles
                ) { selected ->
                    val value = selected.removeSuffix(" ms")
                    onChange(gpu.copy(idleTimerMs = value))
                    writer.write("GPU Idle Timer", listOf(gpu.device.idleTimerPath), value, "saved_gpu_idle_timer") { onChange(gpu) }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    gpu.adrenoBoost?.let { boost ->
        StyledBlockCard(styles = styles, title = "Advanced Rendering") {
            SettingsDropdownRow(
                title = "Adreno Boost",
                subtitle = "Dynamic frequency spike on heavy 3D load.",
                currentValue = NodeValues.findOption(boost, ADRENO_BOOST_LEVELS) ?: boost,
                availableValues = ADRENO_BOOST_LEVELS,
                isRooted = true,
                styles = styles
            ) { selected ->
                val level = selected.substringBefore(" ")
                onChange(gpu.copy(adrenoBoost = level))
                writer.write("Adreno Boost", listOf(gpu.device.adrenoBoostPath), level, "saved_adrenoboost") { onChange(gpu) }
            }
        }
    }
}

@Composable
private fun RowDivider(styles: InfoCardStyles) {
    HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
}
