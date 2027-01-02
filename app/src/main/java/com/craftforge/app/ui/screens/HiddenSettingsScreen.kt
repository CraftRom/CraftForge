package com.craftforge.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.data.DeviceFacts
import com.craftforge.app.data.HiddenAccess
import com.craftforge.app.data.HiddenCategory
import com.craftforge.app.data.HiddenOrigin
import com.craftforge.app.data.HiddenSettingsResolver
import com.craftforge.app.data.ResolvedHiddenSetting
import com.craftforge.app.data.RomMatch
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.Preloader
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.RootRequiredCard
import com.craftforge.app.ui.theme.SettingsBadgeRow
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.FlagState
import com.craftforge.app.util.SystemFlag
import com.craftforge.app.util.SystemFlagController
import com.craftforge.app.util.SettingsShell
import com.craftforge.app.util.SystemProps
import com.craftforge.app.util.TweakPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Екрани, які відкриваються без root, і сервісні коди. */
@Composable
fun HiddenSettingsScreen(onBack: () -> Unit) {
    val styles = infoCardStyles()
    ConfigScreenLayout(title = stringResource(R.string.hidden_title), styles = styles, onBack = onBack) {
        HiddenSettingsList(HiddenAccess.DIRECT, stringResource(R.string.hidden_note), styles) {
            item { ServiceCodesCard(styles) }
        }
    }
}

/** Захищені екрани та системні прапорці, для яких потрібен root. */
@Composable
fun HiddenRootSettingsScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val styles = infoCardStyles()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val hasSettings = remember { SettingsShell.isGranted(context) }
    ConfigScreenLayout(title = stringResource(R.string.hidden_root_title), styles = styles, onBack = onBack) {
        if (!isRooted && shizuku != ShizukuState.READY) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                RootRequiredCard(styles)
                // Прості прапорці з наданим дозволом працюють і без Shizuku.
                if (hasSettings) SystemFlagsCard(remember { DeviceFacts.detectRom(SystemProps::get) }, styles, onlyShell = true)
                StyledBlockCard(title = "", styles = styles) {
                    SettingsNavigationRow(stringResource(R.string.hidden_use_shizuku), stringResource(R.string.hidden_use_shizuku_text), styles, onClick = onAccess)
                }
            }
        } else {
            val rom = remember { DeviceFacts.detectRom(SystemProps::get) }
            HiddenSettingsList(
                HiddenAccess.ROOT, stringResource(if (isRooted) R.string.hidden_root_note else R.string.hidden_shizuku_note), styles, onlyShell = !isRooted
            ) {
                item { SystemFlagsCard(rom, styles, onlyShell = !isRooted) }
            }
        }
    }
}

@Composable
private fun HiddenSettingsList(
    access: HiddenAccess,
    note: String,
    styles: InfoCardStyles,
    onlyShell: Boolean = false,
    extra: LazyListScope.() -> Unit
) {
    val context = LocalContext.current
    val resolver = remember(context) { HiddenSettingsResolver(context) }
    fun fitting(all: List<ResolvedHiddenSetting>) = all.filter { it.access == access && (!onlyShell || it.worksWithShell) }
    var settings by remember { mutableStateOf(Preloader.hidden?.let(::fitting)) }
    val rom = remember { DeviceFacts.detectRom(SystemProps::get) }

    LaunchedEffect(resolver, access, onlyShell) {
        settings = fitting(withContext(Dispatchers.IO) { resolver.resolve().also { Preloader.hidden = it } })
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            StyledBlockCard(title = "", styles = styles) {
                SettingsBadgeRow(
                    title = stringResource(R.string.hidden_system),
                    subtitle = note,
                    value = rom?.let { "${it.name} ${it.version}" } ?: "Android ${Build.VERSION.RELEASE}",
                    isRooted = true,
                    styles = styles
                )
            }
        }
        val found = settings
        when {
            found == null -> item {
                LoadingCards(styles)
            }
            // Самі прапорці теж корисні, тож відсутність екранів окремо не пояснюємо.
            found.isEmpty() && onlyShell -> Unit
            found.isEmpty() -> item {
                StyledBlockCard(title = "", styles = styles) {
                    SettingsRow(stringResource(R.string.hidden_empty), stringResource(R.string.hidden_empty_text), styles = styles)
                }
            }
            else -> items(groups(found), key = { "${it.first.origin}/${it.first.category}" }) { (group, rows) ->
                val category = stringResource(group.category.title)
                val title = if (group.isMixed) stringResource(R.string.hidden_group, category, stringResource(group.origin.title)) else category
                StyledBlockCard(title = title, styles = styles) {
                    rows.forEachIndexed { index, row ->
                        if (index > 0) SettingsDivider(styles)
                        SettingsNavigationRow(
                            title = stringResource(row.setting.title),
                            subtitle = stringResource(row.setting.description),
                            styles = styles
                        ) { openHidden(context, resolver, row) }
                    }
                }
            }
        }
        extra()
    }
}

private data class HiddenGroup(val origin: HiddenOrigin, val category: HiddenCategory, val isMixed: Boolean)

/** Спершу екрани виробника, далі — самого Android; походження підписуємо лише там, де їх кілька. */
private fun groups(found: List<ResolvedHiddenSetting>): List<Pair<HiddenGroup, List<ResolvedHiddenSetting>>> {
    val isMixed = found.distinctBy { it.setting.origin }.size > 1
    return found.groupBy { HiddenGroup(it.setting.origin, it.setting.category, isMixed) }
        .toList().sortedWith(compareBy({ it.first.origin }, { it.first.category }))
}

internal fun openHidden(context: Context, resolver: HiddenSettingsResolver, target: ResolvedHiddenSetting) {
    tweakScope.launch {
        val error = if (target.access == HiddenAccess.ROOT) {
            withContext(Dispatchers.IO) { resolver.open(target) }
        } else {
            resolver.open(target)
        } ?: return@launch
        val text = context.getString(R.string.hidden_open_failed, context.getString(target.setting.title), error)
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun ServiceCodesCard(styles: InfoCardStyles) {
    val context = LocalContext.current
    val codes = remember(context) { HiddenSettingsResolver(context).codes }
    StyledBlockCard(title = stringResource(R.string.hidden_codes), styles = styles) {
        Text(
            text = stringResource(R.string.hidden_codes_note),
            style = MaterialTheme.typography.bodySmall,
            color = styles.mutedTextColor,
            modifier = Modifier.padding(16.dp)
        )
        codes.forEach { code ->
            SettingsDivider(styles)
            SettingsNavigationRow(title = stringResource(code.title), subtitle = code.code, styles = styles) {
                dial(context, code.code)
            }
        }
    }
}

private fun dial(context: Context, code: String) {
    // Без кодування символ # обрізав би номер.
    val intent = Intent(Intent.ACTION_DIAL, "tel:${Uri.encode(code)}".toUri())
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, R.string.hidden_no_dialer, Toast.LENGTH_LONG).show() }
}

private val flagOrder = Mutex()

@Composable
private fun SystemFlagsCard(rom: RomMatch?, styles: InfoCardStyles, onlyShell: Boolean) {
    val flags = remember(rom, onlyShell) { SystemFlag.availableOn(rom).filter { !onlyShell || it.worksWithShell } }
    if (flags.isEmpty()) return

    val context = LocalContext.current
    val resources = LocalResources.current
    val controller = remember(context, rom) { SystemFlagController(TweakPrefs.open(context), major = SystemFlag.majorOf(rom), exec = SettingsShell.open(context)) }
    val states = remember { mutableStateMapOf<SystemFlag, FlagState>() }
    val busy = remember { mutableStateMapOf<SystemFlag, Boolean>() }
    var pending by rememberSaveable { mutableStateOf<SystemFlag?>(null) }

    LaunchedEffect(controller, flags) {
        val loaded = withContext(Dispatchers.IO) { flagOrder.withLock { flags.associateWith(controller::state) } }
        states.putAll(loaded)
    }

    fun change(flag: SystemFlag, enable: Boolean) {
        busy[flag] = true
        // Перемикання має завершитися, навіть якщо вийти з екрана.
        tweakScope.launch {
            val (result, state) = try {
                withContext(Dispatchers.IO) {
                    flagOrder.withLock {
                        val result = if (enable) controller.enable(flag) else controller.disable(flag)
                        result to controller.state(flag)
                    }
                }
            } finally {
                busy[flag] = false
            }
            states[flag] = state
            if (!result.ok) {
                val text = resources.getString(R.string.tweak_apply_failed, resources.getString(flag.title), context.kernelFailure(result.err))
                Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
            }
        }
    }

    flags.groupBy { it.isAndroid }.forEach { (isAndroid, group) -> StyledBlockCard(title = stringResource(if (isAndroid) R.string.flags_android else R.string.hidden_flags), styles = styles) {
        group.forEachIndexed { index, flag ->
            if (index > 0) SettingsDivider(styles)
            val state = states[flag]
            SettingsSwitchRow(
                title = stringResource(flag.title),
                subtitle = stringResource(if (state == FlagState.NATIVE) R.string.hidden_flag_native else flag.description),
                checked = state == FlagState.ON || state == FlagState.NATIVE,
                enabled = state != null && state != FlagState.NATIVE && busy[flag] != true,
                styles = styles
            // Прапорці самого Android повертаються одним дотиком, тож питати про них зайве.
            ) { enable -> if (enable && !flag.isAndroid) pending = flag else change(flag, enable) }
        }
    } }

    pending?.let { flag ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.hidden_flag_confirm_title)) },
            text = { Text(stringResource(flag.description) + "\n\n" + stringResource(R.string.hidden_flag_confirm_text)) },
            confirmButton = {
                TextButton(onClick = { pending = null; change(flag, enable = true) }) { Text(stringResource(R.string.hidden_flag_confirm)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.common_cancel)) } }
        )
    }
}
