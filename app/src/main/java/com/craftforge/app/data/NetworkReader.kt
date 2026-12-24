package com.craftforge.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import com.craftforge.app.R
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.util.Collections

class NetworkReader(context: Context, private val mobileNetwork: MobileNetworkMonitor?) : InfoReader(context) {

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
            if (type == TelephonyManager.NETWORK_TYPE_IWLAN) str(R.string.value_iwlan) else DeviceFacts.mobileNetwork(type, mobileNetwork?.displayType)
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
        val transportInfo = capabilities?.transportInfo as? WifiInfo
        if (transportInfo != null) return transportInfo

        return runCatching {
            @Suppress("DEPRECATION")
            val wifiManager = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiManager.connectionInfo
        }.getOrNull()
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

        return if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            when {
                info.linkSpeed >= 2400 -> "Wi‑Fi 6 / 6E (Estimated)"
                info.linkSpeed >= 866 -> "Wi‑Fi 5 (Estimated)"
                info.linkSpeed >= 150 -> "Wi‑Fi 4 (Estimated)"
                info.linkSpeed > 0 -> "Legacy / Unknown"
                else -> null
            }
        } else {
            runCatching {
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
}

/**
 * Стежить за типом мережі, який показує сама система. У 5G NSA телефон тримає з'єднання через LTE, тому
 * `dataNetworkType` повертає LTE, а про 5G відомо лише звідси.
 */
class MobileNetworkMonitor(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    var displayType: Int? = null
        private set

    private var callback: DisplayCallback? = null

    fun start() {
        if (callback != null || appContext.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        val listener = DisplayCallback { displayType = it }
        runCatching {
            appContext.getSystemService(TelephonyManager::class.java).registerTelephonyCallback(appContext.mainExecutor, listener)
        }.onSuccess { callback = listener }
    }

    fun stop() {
        callback?.let { listener ->
            runCatching { appContext.getSystemService(TelephonyManager::class.java).unregisterTelephonyCallback(listener) }
        }
        callback = null
        displayType = null
    }

    private class DisplayCallback(val onChange: (Int) -> Unit) : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) = onChange(info.overrideNetworkType)
    }
}
