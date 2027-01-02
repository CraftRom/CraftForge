package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.RootRequiredCard
import com.craftforge.app.ui.theme.SettingsBadgeRow
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.FrequencyLimits
import com.craftforge.app.util.GpuController
import com.craftforge.app.util.GpuState
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.NodeValues
import com.craftforge.app.util.TweakPrefs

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
            NodeLoads.load { uiState = GpuController.default.read()?.let { GpuUiState.Ready(it) } ?: GpuUiState.Unsupported }
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.gpu_screen_title), styles = styles, onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp)
        ) {
            val state = uiState
            when {
                !isRooted -> RootRequiredCard(styles)
                state is GpuUiState.Ready -> GpuControls(state.gpu, styles) { change ->
                    // Зміна накладається на поточний стан: відкат одного твіка не має скасувати інший.
                    (uiState as? GpuUiState.Ready)?.let { uiState = GpuUiState.Ready(change(it.gpu)) }
                }
                state is GpuUiState.Unsupported -> GpuStatusCard(
                    title = stringResource(R.string.gpu_unsupported),
                    subtitle = stringResource(R.string.gpu_unsupported_subtitle),
                    value = stringResource(R.string.common_unavailable),
                    isRooted = true,
                    styles = styles
                )
                else -> GpuStatusCard(
                    title = "GPU",
                    subtitle = stringResource(R.string.gpu_searching),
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
        SettingsBadgeRow(title = stringResource(R.string.gpu_driver), subtitle = subtitle, value = value, isRooted = isRooted, styles = styles)
    }
}

@Composable
private fun GpuControls(gpu: GpuState, styles: InfoCardStyles, onChange: ((GpuState) -> GpuState) -> Unit) {
    val writer = rememberTweakWriter()
    val context = LocalContext.current
    val resources = LocalResources.current
    val prefs = TweakPrefs.open(context)
    val maxFrequencyText = stringResource(R.string.common_max_frequency)
    val minFrequencyText = stringResource(R.string.common_min_frequency)
    val frequencyLabels = remember(gpu.frequencies) {
        gpu.frequencies.map { FrequencyLimits.label(it, gpu.unitsPerMhz) }.distinct()
    }

    fun setFrequency(label: String, isMax: Boolean) {
        val exact = FrequencyLimits.fromLabel(label, gpu.frequencies, gpu.unitsPerMhz) ?: return
        var applied = gpu
        var limited = false
        val title = if (isMax) maxFrequencyText else minFrequencyText
        fun showLimits(real: GpuState) = onChange { it.copy(minFreq = real.minFreq, maxFreq = real.maxFreq) }
        writer.run(
            label = title,
            prefKey = if (isMax) GpuController.KEY_MAX else GpuController.KEY_MIN,
            prefValue = exact.toString(),
            onFailure = { showLimits(applied) },
            save = { TweakPrefs.saveFrequencyLimit(prefs, GpuController.KEY_MIN, GpuController.KEY_MAX, isMax, exact) },
            onSuccess = {
                showLimits(applied)
                if (limited) {
                    val real = FrequencyLimits.label(if (isMax) applied.maxFreq else applied.minFreq, applied.unitsPerMhz)
                    Toast.makeText(context.applicationContext, resources.getString(R.string.tweak_limited, title, real), Toast.LENGTH_LONG).show()
                }
            }
        ) {
            val results = GpuController.default.setFrequencies(
                gpu.device,
                newMin = exact.takeIf { !isMax },
                newMax = exact.takeIf { isMax },
                ownMin = prefs.getString(GpuController.KEY_MIN, null)?.toLongOrNull(),
                ownMax = prefs.getString(GpuController.KEY_MAX, null)?.toLongOrNull()
            )
            // Інша межа могла зміститися, тому показуємо те, що насправді в ядрі.
            GpuController.default.read()?.let { applied = it }
            limited = results.any { it.limited }
            results
        }
    }

    StyledBlockCard(styles = styles, title = stringResource(R.string.gpu_engine_section)) {
        SettingsBadgeRow(
            title = stringResource(R.string.gpu_driver),
            subtitle = gpu.device.path,
            value = gpu.device.driver,
            isRooted = true,
            styles = styles
        )
        val governorPath = gpu.device.governorPath
        if (governorPath != null && gpu.governor != null && gpu.governors.isNotEmpty()) {
            SettingsDivider(styles)
            val governorTitle = stringResource(R.string.gpu_governor)
            SettingsDropdownRow(
                title = governorTitle,
                subtitle = stringResource(R.string.gpu_governor_subtitle),
                currentValue = gpu.governor,
                availableValues = gpu.governors,
                isRooted = true,
                styles = styles
            ) { selected ->
                onChange { it.copy(governor = selected) }
                writer.write(governorTitle, listOf(governorPath), selected, GpuController.KEY_GOVERNOR) { actual -> onChange { it.copy(governor = actual) } }
            }
        }
        if (frequencyLabels.isNotEmpty()) {
            SettingsDivider(styles)
            SettingsDropdownRow(
                title = maxFrequencyText,
                subtitle = stringResource(R.string.gpu_max_freq_subtitle),
                currentValue = FrequencyLimits.label(gpu.maxFreq, gpu.unitsPerMhz),
                availableValues = frequencyLabels,
                isRooted = true,
                styles = styles
            ) { setFrequency(it, isMax = true) }
        }
        if (frequencyLabels.isNotEmpty() && gpu.device.minPath != null) {
            SettingsDivider(styles)
            SettingsDropdownRow(
                title = minFrequencyText,
                subtitle = stringResource(R.string.gpu_min_freq_subtitle),
                currentValue = FrequencyLimits.label(gpu.minFreq, gpu.unitsPerMhz),
                availableValues = frequencyLabels,
                isRooted = true,
                styles = styles
            ) { setFrequency(it, isMax = false) }
        }
    }

    if (gpu.adrenoIdler != null || gpu.idleTimerMs != null || gpu.powerPolicies.size > 1) {
        StyledBlockCard(styles = styles, title = stringResource(R.string.gpu_idle_section)) {
            gpu.adrenoIdler?.let { enabled ->
                val idlerTitle = stringResource(R.string.gpu_idler)
                SettingsSwitchRow(
                    title = idlerTitle,
                    subtitle = stringResource(R.string.gpu_idler_subtitle),
                    checked = enabled,
                    styles = styles
                ) { checked ->
                    onChange { it.copy(adrenoIdler = checked) }
                    writer.write(
                        idlerTitle,
                        listOfNotNull(gpu.device.adrenoIdlerPath),
                        if (checked) "Y" else "N",
                        GpuController.KEY_IDLER
                    ) { actual -> onChange { it.copy(adrenoIdler = NodeValues.toBooleanOrNull(actual) == true) } }
                }
            }
            gpu.idleTimerMs?.let { timer ->
                if (gpu.adrenoIdler != null) SettingsDivider(styles)
                val timerTitle = stringResource(R.string.gpu_idle_timer)
                SettingsDropdownRow(
                    title = timerTitle,
                    subtitle = stringResource(R.string.gpu_idle_timer_subtitle),
                    currentValue = "$timer ms",
                    availableValues = IDLE_TIMERS_MS.map { "$it ms" },
                    isRooted = true,
                    styles = styles
                ) { selected ->
                    val value = selected.removeSuffix(" ms")
                    onChange { it.copy(idleTimerMs = value) }
                    writer.write(timerTitle, listOfNotNull(gpu.device.idleTimerPath), value, GpuController.KEY_IDLE_TIMER) { actual -> onChange { it.copy(idleTimerMs = actual) } }
                }
            }
            if (gpu.powerPolicy != null && gpu.powerPolicies.size > 1) {
                if (gpu.adrenoIdler != null || gpu.idleTimerMs != null) SettingsDivider(styles)
                val policyTitle = stringResource(R.string.gpu_power_policy)
                SettingsDropdownRow(
                    title = policyTitle,
                    subtitle = stringResource(R.string.gpu_power_policy_subtitle),
                    currentValue = gpu.powerPolicy,
                    availableValues = gpu.powerPolicies,
                    isRooted = true,
                    styles = styles
                ) { selected ->
                    onChange { it.copy(powerPolicy = selected) }
                    writer.write(policyTitle, listOfNotNull(gpu.device.powerPolicyPath), selected, GpuController.KEY_POWER_POLICY) { actual ->
                        onChange { it.copy(powerPolicy = NodeValues.selected(actual)) }
                    }
                }
            }
        }
    }

    gpu.adrenoBoost?.let { boost ->
        val boostLevels = listOf(
            stringResource(R.string.gpu_boost_0),
            stringResource(R.string.gpu_boost_1),
            stringResource(R.string.gpu_boost_2),
            stringResource(R.string.gpu_boost_3)
        )
        StyledBlockCard(styles = styles, title = stringResource(R.string.gpu_boost_section)) {
            val boostTitle = stringResource(R.string.gpu_boost)
            SettingsDropdownRow(
                title = boostTitle,
                subtitle = stringResource(R.string.gpu_boost_subtitle),
                currentValue = NodeValues.findOption(boost, boostLevels) ?: boost,
                availableValues = boostLevels,
                isRooted = true,
                styles = styles
            ) { selected ->
                val level = selected.substringBefore(" ")
                onChange { it.copy(adrenoBoost = level) }
                writer.write(boostTitle, listOfNotNull(gpu.device.adrenoBoostPath), level, GpuController.KEY_BOOST) { actual -> onChange { it.copy(adrenoBoost = actual) } }
            }
        }
    }
}
