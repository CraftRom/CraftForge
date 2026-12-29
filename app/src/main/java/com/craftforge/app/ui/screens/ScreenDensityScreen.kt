package com.craftforge.app.ui.screens

import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.components.FadeSwitch
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.Density
import com.craftforge.app.util.ScreenDensity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ScreenDensityScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val styles = infoCardStyles()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val hasAccess = isRooted || shizuku == ShizukuState.READY
    val store = remember { ScreenDensity.get(app) }
    val state by store.state.collectAsStateWithLifecycle()
    var isLoaded by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    val widthPx = remember(state) { context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.let { minOf(it.width(), it.height()) } }
    LaunchedEffect(hasAccess) {
        isLoaded = false
        if (hasAccess) CrashLog.loadOrNull("ScreenDensity") { store.read() }
        isLoaded = true
    }
    // Екран після зміни створюється наново, тож дія має його пережити.
    fun act(action: () -> Boolean) {
        if (isBusy) return
        isBusy = true
        tweakScope.launch {
            val isDone = try {
                withContext(Dispatchers.IO) { action() }
            } finally {
                isBusy = false
            }
            if (!isDone) Toast.makeText(app, R.string.density_refused, Toast.LENGTH_LONG).show()
        }
    }
    ConfigScreenLayout(title = stringResource(R.string.density_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            FadeSwitch(Triple(hasAccess, isLoaded, state.density), key = { if (it.first && it.third != null) true else it.first to it.second }) { (hasAccess, isLoaded, density) ->
                when {
                    !hasAccess -> StyledBlockCard(title = "", styles = styles) {
                        SettingsNavigationRow(stringResource(R.string.hidden_use_shizuku), stringResource(R.string.density_needs_access), styles, AppIcons.Shizuku, onClick = onAccess)
                    }
                    density != null -> DensityCards(density, widthPx, isBusy, styles) { value -> act { store.change(value, tweakScope) } }
                    !isLoaded -> LoadingCards(styles)
                    else -> StyledBlockCard(title = "", styles = styles) {
                        SettingsRow(stringResource(R.string.power_refused), stringResource(R.string.density_refused), styles = styles)
                    }
                }
            }
        }
    }
    state.until?.let { until ->
        DensityDialog(until, { act { store.revert() } }) { act { store.keep(); true } }
    }
}

@Composable
internal fun DensityCards(density: Density, widthPx: Int, isBusy: Boolean, styles: InfoCardStyles = infoCardStyles(), onChoose: (Int?) -> Unit) {
    StyledBlockCard(title = "", styles = styles) {
        SettingsRow(stringResource(R.string.density_about), stringResource(R.string.density_about_text), styles = styles)
    }
    StyledBlockCard(title = stringResource(R.string.density_choice), styles = styles) {
        // Вибране деінде теж має бути в переліку, інакше здавалося б, що не діє нічого.
        val values = (ScreenDensity.options(density.stock, widthPx) + density.stock + density.current).distinct().sorted()
        values.forEachIndexed { index, value ->
            if (index > 0) SettingsDivider(styles)
            val isStock = value == density.stock
            val percent = value * 100f / density.stock
            SettingsRow(
                if (isStock) stringResource(R.string.density_stock) else stringResource(R.string.density_percent, Math.round(percent)),
                stringResource(R.string.density_value, value.toString(), (widthPx * 160 / value).toString()),
                Modifier.selectable(value == density.current, enabled = !isBusy, role = Role.RadioButton) { if (value != density.current) onChoose(value.takeUnless { isStock }) },
                styles
            ) { RadioButton(value == density.current, onClick = null, enabled = !isBusy) }
        }
    }
}

@Composable
internal fun DensityDialog(until: Long, onRevert: () -> Unit, onKeep: () -> Unit) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(until) {
        while (now < until) {
            delay(250)
            now = SystemClock.elapsedRealtime()
        }
    }
    AlertDialog(
        // Дотик повз вікно — ще не відповідь: нічого не робимо, і зміна скасується сама.
        onDismissRequest = {},
        title = { Text(stringResource(R.string.trial_question)) },
        text = { Text(stringResource(R.string.trial_countdown, ((until - now).coerceAtLeast(0) + 999) / 1000)) },
        confirmButton = { TextButton(onKeep) { Text(stringResource(R.string.trial_keep)) } },
        dismissButton = { TextButton(onRevert) { Text(stringResource(R.string.trial_revert)) } }
    )
}
