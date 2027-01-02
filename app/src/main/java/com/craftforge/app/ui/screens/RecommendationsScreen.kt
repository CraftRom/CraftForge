package com.craftforge.app.ui.screens

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.components.FadeSwitch
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.RootRequiredCard
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.service.TweaksService
import com.craftforge.app.util.Advice
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.Recommendation
import com.craftforge.app.util.Recommendations
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import kotlinx.coroutines.launch

internal fun applyRecommendations(
    chosen: List<Recommendation>,
    write: suspend (Recommendation) -> RootManager.CmdResult,
    onFinished: (Pair<Advice, String>?) -> Unit
) {
    tweakScope.launch {
        val failure = runGuardedTweak {
            var firstError: Pair<Advice, String>? = null
            for (item in chosen) {
                val result = runCatching { write(item) }.getOrElse(::failedResult)
                if (!result.ok && firstError == null) firstError = item.advice to result.err
            }
            firstError
        }
        onFinished(failure)
    }
}

/** Поради саме для цього телефона: що змінити, чому і якою кнопкою. */
@Composable
fun RecommendationsScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val prefs = remember(context) { TweakPrefs.open(context) }
    var items by remember { mutableStateOf<List<Recommendation>?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var changes by remember { mutableIntStateOf(0) }
    val runsOnBoot by rememberFromPrefs(prefs) { prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false) }
    val savedCount by rememberFromPrefs(prefs) { TweakPrefs.savedCount(prefs) }

    LaunchedEffect(isRooted, changes) { if (isRooted) NodeLoads.load { items = Recommendations.default.find(prefs) } }

    fun apply(chosen: List<Recommendation>) {
        val app = context.applicationContext
        isBusy = true
        applyRecommendations(chosen, { Recommendations.default.apply(prefs, it) }) { failure ->
            isBusy = false
            changes++
            val text = failure?.let { (advice, error) ->
                val reason = app.kernelFailure(error)
                if (error == Recommendations.STALE) resources.getString(R.string.advice_stale, resources.getString(advice.title))
                else resources.getString(R.string.tweak_apply_failed, resources.getString(advice.title), reason)
            } ?: resources.getString(R.string.advice_done)
            Toast.makeText(app, text, Toast.LENGTH_LONG).show()
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.advice_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            if (isRooted) {
                FadeSwitch(items, key = { it?.isEmpty() }) { found -> if (found == null) LoadingCards(styles) else RecommendationCards(found, isBusy, styles, ::apply) }
                if (savedCount > 0 && !runsOnBoot) StyledBlockCard(title = "", styles = styles) {
                    SettingsNavigationRow(stringResource(R.string.advice_boot), stringResource(R.string.auto_boot_hint_subtitle), styles, AppIcons.Reset) {
                        BootGuard(prefs).setRunOnBoot(true, TweaksService.bootCount(context))
                    }
                }
            } else {
                RootRequiredCard(styles)
            }
            MissingPermissionsCard(isRooted, styles, onAccess)
        }
    }
}

@Composable
internal fun RecommendationCards(items: List<Recommendation>, isBusy: Boolean, styles: InfoCardStyles, onApply: (List<Recommendation>) -> Unit) {
    if (items.isEmpty()) {
        StyledBlockCard(title = "", styles = styles) {
            SettingsRow(stringResource(R.string.advice_none), stringResource(R.string.advice_none_text), styles = styles, icon = AppIcons.Check)
        }
        return
    }
    StyledBlockCard(title = "", styles = styles) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(pluralStringResource(R.plurals.advice_count, items.size, items.size), style = MaterialTheme.typography.titleMedium, color = styles.titleTextColor)
            Text(stringResource(R.string.advice_intro), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor, modifier = Modifier.padding(top = 4.dp))
            Button(onClick = { onApply(items) }, shapes = ButtonDefaults.shapes(), enabled = !isBusy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text(stringResource(R.string.advice_apply_all))
            }
        }
    }
    StyledBlockCard(title = stringResource(R.string.advice_list), styles = styles) {
        items.forEachIndexed { index, item ->
            if (index > 0) SettingsDivider(styles)
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(item.advice.title), style = MaterialTheme.typography.titleMedium, color = styles.titleTextColor)
                Text(stringResource(R.string.advice_change, shown(item, item.current), recommended(item)), style = MaterialTheme.typography.bodyMedium, color = styles.accentColor, modifier = Modifier.padding(top = 2.dp))
                Text(stringResource(item.advice.reason), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor, modifier = Modifier.padding(top = 4.dp))
                OutlinedButton(onClick = { onApply(listOf(item)) }, shapes = ButtonDefaults.shapes(), enabled = !isBusy, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.advice_apply))
                }
            }
        }
    }
}

@Composable
private fun recommended(item: Recommendation): String =
    if (item.advice == Advice.SCHED_BOOST) stringResource(R.string.advice_by_system) else shown(item, item.value)

/** Самі числа ядра без одиниць тут нічого б не сказали. */
@Composable
private fun shown(item: Recommendation, value: String): String {
    val number = value.toLongOrNull() ?: return value
    return when (item.advice) {
        Advice.MIN_FREE -> Formatter.formatShortFileSize(LocalContext.current, number * 1024)
        Advice.ZRAM_LIMIT -> if (number == 0L) stringResource(R.string.advice_no_limit) else Formatter.formatShortFileSize(LocalContext.current, number)
        Advice.TOP_MIN, Advice.FOREGROUND_MIN -> "$value%"
        else -> value
    }
}
