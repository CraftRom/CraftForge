package com.craftforge.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.*
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.NodeValues
import com.craftforge.app.util.RootManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun NetConfigScreen(isRooted: Boolean, onBack: () -> Unit) {
    val styles = infoCardStyles()
    val writer = rememberTweakWriter()
    val resources = LocalResources.current

    val scrollState = rememberScrollState()

    var tcpPath by remember { mutableStateOf<String?>(null) }
    val loadingText = stringResource(R.string.common_loading)
    var currentTcp by remember { mutableStateOf(loadingText) }
    var availableTcps by remember { mutableStateOf(listOf<String>()) }

    var tcpFastOpenPath by remember { mutableStateOf<String?>(null) }
    var isTcpFastOpenEnabled by remember { mutableStateOf(false) }

    var tcpEcnPath by remember { mutableStateOf<String?>(null) }
    var isTcpEcnEnabled by remember { mutableStateOf(false) }

    var windowScalingPath by remember { mutableStateOf<String?>(null) }
    var isWindowScalingEnabled by remember { mutableStateOf(false) }

    var ipv6AllPath by remember { mutableStateOf<String?>(null) }
    var ipv6DefaultPath by remember { mutableStateOf<String?>(null) }
    var isIpv6Disabled by remember { mutableStateOf(false) }

    var isLoading by remember { mutableStateOf(isRooted) }
    LaunchedEffect(isRooted) {
        if (isRooted) {
            isLoading = true
            NodeLoads.load {
                withContext(Dispatchers.IO) {
                    fun probeReadableWritable(path: String): String? {
                        val exists = RootManager.nodeExists(path)
                        val writable = RootManager.nodeWritable(path)
                        if (!exists || !writable) return null
                        return RootManager.readNode(path)?.trim()?.takeIf { it.isNotBlank() }
                    }

                    val tcpRaw = probeReadableWritable("/proc/sys/net/ipv4/tcp_congestion_control")
                    tcpPath = tcpRaw?.let { "/proc/sys/net/ipv4/tcp_congestion_control" }
                    currentTcp = tcpRaw ?: resources.getString(R.string.common_unknown)

                    val tcpListRaw = RootManager.readNode("/proc/sys/net/ipv4/tcp_available_congestion_control")?.trim().orEmpty()
                    availableTcps = tcpListRaw.split(" ").filter { it.isNotBlank() }

                    val tfoRaw = probeReadableWritable("/proc/sys/net/ipv4/tcp_fastopen")
                    tcpFastOpenPath = tfoRaw?.let { "/proc/sys/net/ipv4/tcp_fastopen" }
                    isTcpFastOpenEnabled = NodeValues.isFastOpen(tfoRaw)

                    val ecnRaw = probeReadableWritable("/proc/sys/net/ipv4/tcp_ecn")
                    tcpEcnPath = ecnRaw?.let { "/proc/sys/net/ipv4/tcp_ecn" }
                    isTcpEcnEnabled = ecnRaw == "1"

                    val wsRaw = probeReadableWritable("/proc/sys/net/ipv4/tcp_window_scaling")
                    windowScalingPath = wsRaw?.let { "/proc/sys/net/ipv4/tcp_window_scaling" }
                    isWindowScalingEnabled = wsRaw == "1"

                    val ipv6AllRaw = probeReadableWritable("/proc/sys/net/ipv6/conf/all/disable_ipv6")
                    ipv6AllPath = ipv6AllRaw?.let { "/proc/sys/net/ipv6/conf/all/disable_ipv6" }
                    val ipv6DefaultRaw = probeReadableWritable("/proc/sys/net/ipv6/conf/default/disable_ipv6")
                    ipv6DefaultPath = ipv6DefaultRaw?.let { "/proc/sys/net/ipv6/conf/default/disable_ipv6" }
                    isIpv6Disabled = ipv6AllRaw == "1" || ipv6DefaultRaw == "1"
                }
                isLoading = false
            }
        } else {
            currentTcp = resources.getString(R.string.common_locked)
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.net_screen_title), styles = styles, onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(bottom = 24.dp)
        ) {
            if (isLoading) {
                LoadingCards(styles)
                return@Column
            }
            if (isRooted) ExtraControls("Net", styles)
            val showCongestionSection = ((tcpPath != null && availableTcps.isNotEmpty()) || !isRooted)
            if (showCongestionSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.net_congestion_section)) {
                    SettingsDropdownRow(
                        title = stringResource(R.string.net_tcp),
                        subtitle = stringResource(R.string.net_tcp_subtitle),
                        currentValue = currentTcp,
                        availableValues = availableTcps,
                        isRooted = isRooted,
                        styles = styles,
                        onValueSelected = { selected ->
                            currentTcp = selected
                            writer.write(resources.getString(R.string.net_tcp), listOfNotNull(tcpPath), selected, "saved_tcp") { currentTcp = it.ifBlank { resources.getString(R.string.common_unknown) } }
                        }
                    )
                }

            }

            val showAdvancedSection = tcpFastOpenPath != null || tcpEcnPath != null || windowScalingPath != null || !isRooted
            if (showAdvancedSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.net_advanced_section)) {
                    var rowShown = false

                    if (tcpFastOpenPath != null || !isRooted) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.net_tfo),
                            subtitle = stringResource(R.string.net_tfo_subtitle),
                            checked = isTcpFastOpenEnabled,
                            styles = styles,
                            enabled = isRooted,
                            onCheckedChange = { isChecked ->
                                isTcpFastOpenEnabled = isChecked
                                val value = if (isChecked) "3" else "1"
                                writer.write(resources.getString(R.string.net_tfo), listOfNotNull(tcpFastOpenPath), value, "saved_tcp_fastopen") { isTcpFastOpenEnabled = NodeValues.isFastOpen(it) }
                            }
                        )
                        rowShown = true
                    }

                    if (tcpEcnPath != null || !isRooted) {
                        if (rowShown) SettingsDivider(styles)
                        SettingsSwitchRow(
                            title = stringResource(R.string.net_ecn),
                            subtitle = stringResource(R.string.net_ecn_subtitle),
                            checked = isTcpEcnEnabled,
                            styles = styles,
                            enabled = isRooted,
                            onCheckedChange = { isChecked ->
                                isTcpEcnEnabled = isChecked
                                val value = if (isChecked) "1" else "0"
                                writer.write(resources.getString(R.string.net_ecn), listOfNotNull(tcpEcnPath), value, "saved_tcp_ecn") { isTcpEcnEnabled = it == "1" }
                            }
                        )
                        rowShown = true
                    }

                    if (windowScalingPath != null || !isRooted) {
                        if (rowShown) SettingsDivider(styles)
                        SettingsSwitchRow(
                            title = stringResource(R.string.net_window),
                            subtitle = stringResource(R.string.net_window_subtitle),
                            checked = isWindowScalingEnabled,
                            styles = styles,
                            enabled = isRooted,
                            onCheckedChange = { isChecked ->
                                isWindowScalingEnabled = isChecked
                                val value = if (isChecked) "1" else "0"
                                writer.write(resources.getString(R.string.net_window), listOfNotNull(windowScalingPath), value, "saved_tcp_window") { isWindowScalingEnabled = it == "1" }
                            }
                        )
                    }
                }

            }

            val showProtocolSection = ipv6AllPath != null || ipv6DefaultPath != null || !isRooted
            if (!showCongestionSection && !showAdvancedSection && !showProtocolSection) NothingSupportedCard(styles)
            if (showProtocolSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.net_protocol_section)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.net_ipv6_off),
                        subtitle = stringResource(R.string.net_ipv6_off_subtitle),
                        checked = isIpv6Disabled,
                        styles = styles,
                        enabled = isRooted,
                        onCheckedChange = { isChecked ->
                            isIpv6Disabled = isChecked
                            val value = if (isChecked) "1" else "0"
                            writer.write(resources.getString(R.string.net_ipv6_off), listOfNotNull(ipv6AllPath, ipv6DefaultPath), value, "saved_disable_ipv6") { isIpv6Disabled = it == "1" }
                        }
                    )
                }
            }
        }
    }
}
