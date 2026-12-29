package com.craftforge.app.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.craftforge.app.util.DnsChoice
import com.craftforge.app.util.DnsResult
import com.craftforge.app.util.DnsServer
import com.craftforge.app.util.PrivateDns
import com.craftforge.app.util.SettingsShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@get:StringRes
private val DnsServer.text: Int
    get() = when (this) {
        DnsServer.ADGUARD -> R.string.dns_adguard
        DnsServer.ADGUARD_FAMILY -> R.string.dns_adguard_family
        DnsServer.CLOUDFLARE, DnsServer.GOOGLE -> R.string.dns_plain
        DnsServer.CLOUDFLARE_SECURITY, DnsServer.QUAD9 -> R.string.dns_security
    }

@get:StringRes
private val DnsResult.text: Int?
    get() = when (this) {
        DnsResult.DONE -> null
        DnsResult.BAD_ADDRESS -> R.string.dns_bad_address
        DnsResult.NO_ANSWER -> R.string.dns_no_answer
        DnsResult.REFUSED -> R.string.dns_refused
    }

@Composable
fun PrivateDnsScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val styles = infoCardStyles()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val hasAccess = isRooted || shizuku == ShizukuState.READY || remember { SettingsShell.isGranted(app) }
    val dns = remember { PrivateDns.open(app) }
    var current by remember { mutableStateOf<DnsChoice?>(null) }
    var isLoaded by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf<DnsChoice?>(null) }
    var result by remember { mutableStateOf<DnsResult?>(null) }
    LaunchedEffect(hasAccess) {
        if (!hasAccess) return@LaunchedEffect
        current = CrashLog.loadOrNull("PrivateDns") { dns.read() }
        isLoaded = true
    }
    ConfigScreenLayout(title = stringResource(R.string.hidden_private_dns), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            FadeSwitch(hasAccess to isLoaded, key = { it }) { (hasAccess, isLoaded) ->
                when {
                    !hasAccess -> StyledBlockCard(title = "", styles = styles) {
                        SettingsNavigationRow(stringResource(R.string.hidden_use_shizuku), stringResource(R.string.dns_needs_access), styles, AppIcons.Shizuku, onClick = onAccess)
                    }
                    !isLoaded -> LoadingCards(styles)
                    else -> PrivateDnsCards(current, checking, result, styles) { choice ->
                        if (checking == null) {
                            checking = choice
                            result = null
                            // Зміна має завершитися, навіть якщо вийти з екрана.
                            tweakScope.launch {
                                try {
                                    val (outcome, now) = withContext(Dispatchers.IO) { dns.set(choice) to dns.read() }
                                    result = outcome
                                    current = now
                                } finally {
                                    checking = null
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** @param current null — прочитати не вдалося. @param checking вибір, який зараз перевіряється. */
@Composable
internal fun PrivateDnsCards(current: DnsChoice?, checking: DnsChoice?, result: DnsResult?, styles: InfoCardStyles = infoCardStyles(), onChoose: (DnsChoice) -> Unit) {
    val own = current?.host?.takeIf { host -> DnsServer.entries.none { it.host == host } }
    @Composable
    fun Choice(choice: DnsChoice, title: String, text: String) {
        val isBusy = checking != null
        SettingsRow(
            title, if (checking == choice) stringResource(R.string.dns_checking) else text,
            Modifier.selectable(current == choice, enabled = !isBusy, role = Role.RadioButton) { onChoose(choice) }, styles
        ) { RadioButton(current == choice, onClick = null, enabled = !isBusy) }
    }
    StyledBlockCard(title = "", styles = styles) {
        SettingsRow(stringResource(R.string.dns_about), stringResource(R.string.dns_about_text), styles = styles)
        result?.text?.let { Text(stringResource(it), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
    StyledBlockCard(title = stringResource(R.string.dns_mode), styles = styles) {
        Choice(DnsChoice(DnsChoice.Mode.AUTO), stringResource(R.string.dns_auto), stringResource(R.string.dns_auto_text))
        SettingsDivider(styles)
        Choice(DnsChoice(DnsChoice.Mode.OFF), stringResource(R.string.dns_off), stringResource(R.string.dns_off_text))
    }
    StyledBlockCard(title = stringResource(R.string.dns_servers), styles = styles) {
        DnsServer.entries.forEachIndexed { index, server ->
            if (index > 0) SettingsDivider(styles)
            Choice(DnsChoice(DnsChoice.Mode.HOST, server.host), server.title, "${stringResource(server.text)}\n${server.host}")
        }
    }
    StyledBlockCard(title = stringResource(R.string.dns_own), styles = styles) {
        var typed by rememberSaveable(own) { mutableStateOf(own.orEmpty()) }
        val host = PrivateDns.clean(typed)
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            OutlinedTextField(
                typed, { typed = it }, Modifier.fillMaxWidth(), enabled = checking == null, label = { Text(stringResource(R.string.dns_own_label)) }, singleLine = true,
                isError = typed.isNotBlank() && host == null,
                supportingText = { Text(stringResource(if (typed.isNotBlank() && host == null) R.string.dns_bad_address else R.string.dns_own_text)) }
            )
            TextButton({ host?.let { onChoose(DnsChoice(DnsChoice.Mode.HOST, it)) } }, enabled = checking == null && host != null && host != current?.host) {
                Text(stringResource(if (checking != null && checking.host == host) R.string.dns_checking else R.string.dns_own_apply))
            }
        }
    }
}
