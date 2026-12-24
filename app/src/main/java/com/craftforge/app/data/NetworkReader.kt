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
import android.net.wifi.WifiInfo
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

    fun snapshot(maxAgeMs: Long = 4_500L): ConnectivitySnapshot {
        val now = SystemClock.elapsedRealtime()
        cachedConnectivitySnapshot?.let { if (now - cachedConnectivitySnapshotAtMs <= maxAgeMs) return it }

        val (ipv4Address, ipv6Address) = getNetworkIpAddresses()
        return ConnectivitySnapshot(
            networkOperator = getNetworkOperatorName(),
            networkType = getReadableNetworkType(),
            ipv4Address = ipv4Address,
            ipv6Address = ipv6Address,
            wifiLinkSpeedMbps = getWifiSpeed(),
            wifiStandard = getWifiStandard()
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
        val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
        // За увімкненого VPN активна мережа про Wi-Fi не знає, тоді питаємо монітор.
        return capabilities?.transportInfo as? WifiInfo ?: monitor?.wifi
    }

    private fun getWifiSpeed(): Int? {
        if (appContext.checkSelfPermission(Manifest.permission.ACCESS_WIFI_STATE) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            getActiveWifiInfo()?.linkSpeed?.takeIf { it > 0 }
        }.getOrNull()
    }

    @SuppressLint("SwitchIntDef")
    private fun getWifiStandard(): String? {
        if (appContext.checkSelfPermission(Manifest.permission.ACCESS_WIFI_STATE) != PackageManager.PERMISSION_GRANTED) return null
        val info = getActiveWifiInfo() ?: return null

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
    @Volatile
    var displayType: Int? = null
        private set

    /** З'єднання Wi-Fi, навіть коли активна мережа — VPN поверх нього. */
    @Volatile
    var wifi: WifiInfo? = null
        private set

    private var displayCallback: DisplayCallback? = null
    private var wifiCallback: WifiCallback? = null

    fun start() {
        if (wifiCallback == null) {
            val listener = WifiCallback { wifi = it }
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            runCatching { connectivity.registerNetworkCallback(request, listener) }.onSuccess { wifiCallback = listener }
        }
        if (displayCallback == null && appContext.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            val listener = DisplayCallback { displayType = it }
            runCatching { telephony.registerTelephonyCallback(appContext.mainExecutor, listener) }.onSuccess { displayCallback = listener }
        }
    }

    fun stop() {
        wifiCallback?.let { listener -> runCatching { connectivity.unregisterNetworkCallback(listener) } }
        displayCallback?.let { listener -> runCatching { telephony.unregisterTelephonyCallback(listener) } }
        wifiCallback = null
        displayCallback = null
        wifi = null
        displayType = null
    }

    private class DisplayCallback(val onChange: (Int) -> Unit) : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) = onChange(info.overrideNetworkType)
    }

    private class WifiCallback(val onChange: (WifiInfo?) -> Unit) : ConnectivityManager.NetworkCallback() {
        private var current: Network? = null

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            current = network
            onChange(capabilities.transportInfo as? WifiInfo)
        }

        override fun onLost(network: Network) {
            // Під час переходу між точками нова мережа з'являється раніше, ніж зникає стара.
            if (network == current) onChange(null)
        }
    }
}
