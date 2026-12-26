package com.craftforge.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import com.craftforge.app.R
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.util.Collections

class NetworkReader(context: Context, private val monitor: NetworkMonitor?) : InfoReader(context) {

    private val notConnected = str(R.string.value_not_connected)
    private val telephonyManager by lazy(LazyThreadSafetyMode.NONE) {
        appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    }

    @Volatile
    private var cachedConnectivitySnapshot: ConnectivitySnapshot? = null
    @Volatile
    private var cachedConnectivitySnapshotAtMs: Long = 0L

    @SuppressLint("MissingPermission")
    private fun getReadableNetworkType(): String {
        if (appContext.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            return str(R.string.permission_missing)
        }
        return runCatching {
            val type = telephonyManager.dataNetworkType
            if (type == TelephonyManager.NETWORK_TYPE_IWLAN) str(R.string.value_iwlan) else DeviceFacts.mobileNetwork(type, monitor?.displayType)
        }.getOrNull() ?: unknown
    }

    /** Можливості адаптера доступні й без активного підключення. Збій одного запиту не приховує решту. */
    fun capabilities(): String? {
        val wifi = runCatching { appContext.getSystemService(WifiManager::class.java) }.getOrNull() ?: return null
        return buildList {
            fun check(name: String, supported: () -> Boolean) {
                if (runCatching(supported).getOrDefault(false)) add(name)
            }
            check("2.4 GHz") { wifi.is24GHzBandSupported }
            check("5 GHz") { wifi.is5GHzBandSupported }
            check("6 GHz") { wifi.is6GHzBandSupported }
            check("60 GHz") { wifi.is60GHzBandSupported }
            check("Wi-Fi 5") { wifi.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11AC) }
            check("Wi-Fi 6") { wifi.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11AX) }
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                check("Wi-Fi 7") { wifi.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11BE) }
            }
            check("WPA3-SAE") { wifi.isWpa3SaeSupported }
            check("Enhanced Open") { wifi.isEnhancedOpenSupported }
        }.joinToString(" · ").ifEmpty { null }
    }

    fun snapshot(maxAgeMs: Long = 4_500L): ConnectivitySnapshot {
        val now = SystemClock.elapsedRealtime()
        cachedConnectivitySnapshot?.let { if (now - cachedConnectivitySnapshotAtMs <= maxAgeMs) return it }

        val (ipv4Address, ipv6Address) = getNetworkIpAddresses()
        val wifi = getActiveWifiInfo()
        return ConnectivitySnapshot(
            networkOperator = getNetworkOperatorName(),
            networkType = getReadableNetworkType(),
            ipv4Address = ipv4Address,
            ipv6Address = ipv6Address,
            wifiLinkSpeedMbps = runCatching { wifi?.linkSpeed }.getOrNull()?.takeIf { it > 0 },
            wifiStandard = wifi?.let(::getWifiStandard),
            wifiFrequency = runCatching { wifi?.frequency }.getOrNull()?.takeIf { it > 0 },
            wifiRssi = runCatching { wifi?.rssi }.getOrNull()?.takeIf { it in -126..-1 }
        ).also {
            cachedConnectivitySnapshot = it
            cachedConnectivitySnapshotAtMs = now
        }
    }

    private fun getNetworkIpAddresses(): Pair<String, String> {
        val fromLinkProperties = runCatching {
            val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            extractIpAddresses(connectivityManager.getLinkProperties(connectivityManager.activeNetwork))
        }.getOrNull()

        if (fromLinkProperties != null && fromLinkProperties != (notConnected to notConnected)) {
            return fromLinkProperties
        }

        return runCatching {
            var ipv4 = notConnected
            var ipv6 = notConnected
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            interfaces.forEach { networkInterface ->
                if (!networkInterface.isUp || networkInterface.isLoopback) return@forEach
                Collections.list(networkInterface.inetAddresses).forEach { address ->
                    if (address.isLoopbackAddress) return@forEach
                    when (address) {
                        is Inet4Address -> ipv4 = address.hostAddress.orUnknown()
                        is Inet6Address -> if (!address.isLinkLocalAddress) ipv6 = address.hostAddress?.substringBefore('%').orUnknown()
                    }
                }
            }
            ipv4 to ipv6
        }.getOrDefault(notConnected to notConnected)
    }

    private fun extractIpAddresses(linkProperties: LinkProperties?): Pair<String, String> {
        var ipv4 = notConnected
        var ipv6 = notConnected
        linkProperties?.linkAddresses?.forEach { linkAddress ->
            val address = linkAddress.address ?: return@forEach
            if (address.isLoopbackAddress) return@forEach
            when (address) {
                is Inet4Address -> ipv4 = address.hostAddress.orUnknown()
                is Inet6Address -> if (!address.isLinkLocalAddress) ipv6 = address.hostAddress?.substringBefore('%').orUnknown()
            }
        }
        return ipv4 to ipv6
    }

    private fun getNetworkOperatorName(): String? = runCatching {
        telephonyManager.networkOperatorName?.takeIf(String::isNotBlank)
    }.getOrNull()

    private fun getActiveWifiInfo(): WifiInfo? {
        if (appContext.checkSelfPermission(Manifest.permission.ACCESS_WIFI_STATE) != PackageManager.PERMISSION_GRANTED) return null
        // VPN може приховати Wi-Fi, а прошивка — заборонити читання активної мережі.
        return runCatching {
            val manager = appContext.getSystemService(ConnectivityManager::class.java)
            manager.getNetworkCapabilities(manager.activeNetwork)?.transportInfo as? WifiInfo
        }.getOrNull() ?: monitor?.wifi
    }

    @SuppressLint("SwitchIntDef")
    private fun getWifiStandard(info: WifiInfo): String? {
        return runCatching {
            when (info.wifiStandard) {
                1 -> str(R.string.value_wifi_legacy)
                4 -> "Wi‑Fi 4 (802.11n)"
                5 -> "Wi‑Fi 5 (802.11ac)"
                6 -> "Wi‑Fi 6 (802.11ax)"
                7 -> "WiGig (802.11ad)"
                8 -> "Wi‑Fi 7 (802.11be)"
                else -> unknown
            }
        }.getOrNull()
    }
}

/** Стежить за тим, чого не можна надійно спитати одним викликом. Працює, лише поки екран видно. */
class NetworkMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val connectivity get() = appContext.getSystemService(ConnectivityManager::class.java)
    private val telephony get() = appContext.getSystemService(TelephonyManager::class.java)

    /**
     * Тип мережі, який показує сама система. У 5G NSA телефон тримає з'єднання через LTE, тому
     * `dataNetworkType` повертає LTE, а про 5G відомо лише звідси.
     */
    val displayType: Int? get() = displayCallback?.type

    /** З'єднання Wi-Fi, навіть коли активна мережа — VPN поверх нього. */
    val wifi: WifiInfo? get() = wifiCallback?.info

    // Запізніла подія після stop() змінить тільки старий об'єкт слухача.
    @Volatile private var displayCallback: DisplayCallback? = null
    @Volatile private var wifiCallback: WifiCallback? = null

    fun start() {
        if (wifiCallback == null) {
            val listener = WifiCallback()
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            runCatching { connectivity.registerNetworkCallback(request, listener) }.onSuccess { wifiCallback = listener }
        }
        if (displayCallback == null && appContext.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            val listener = DisplayCallback()
            runCatching { telephony.registerTelephonyCallback(appContext.mainExecutor, listener) }.onSuccess { displayCallback = listener }
        }
    }

    fun stop() {
        wifiCallback?.let { listener -> runCatching { connectivity.unregisterNetworkCallback(listener) } }
        displayCallback?.let { listener -> runCatching { telephony.unregisterTelephonyCallback(listener) } }
        wifiCallback = null
        displayCallback = null
    }

    private class DisplayCallback : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        @Volatile var type: Int? = null
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            type = info.overrideNetworkType
        }
    }

    private class WifiCallback : ConnectivityManager.NetworkCallback() {
        private val connections = linkedMapOf<Network, WifiInfo>()
        @Volatile var info: WifiInfo? = null

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val wifi = capabilities.transportInfo as? WifiInfo
            if (wifi == null) connections.remove(network) else connections[network] = wifi
            info = connections.values.lastOrNull()
        }

        override fun onLost(network: Network) {
            connections.remove(network)
            info = connections.values.lastOrNull()
        }
    }
}
