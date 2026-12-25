package com.craftforge.app.data

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NetworkMonitorTest {

    private val app = RuntimeEnvironment.getApplication()
    private val connectivity = shadowOf(app.getSystemService(ConnectivityManager::class.java))

    private fun ConnectivityManager.NetworkCallback.connected(network: Network): WifiInfo {
        val info = WifiInfo.Builder().setNetworkId(network.hashCode()).build()
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).setTransportInfo(info)
        onCapabilitiesChanged(network, capabilities as NetworkCapabilities)
        return info
    }

    @Test
    fun `late callbacks cannot replace a new session or revive a stopped one`() {
        val monitor = NetworkMonitor(app)
        monitor.start()
        val stale = connectivity.networkCallbacks.single()
        monitor.stop()
        stale.connected(ShadowNetwork.newInstance(1))
        assertNull(monitor.wifi)
        monitor.start()
        val current = connectivity.networkCallbacks.single().connected(ShadowNetwork.newInstance(2))
        stale.connected(ShadowNetwork.newInstance(3))
        assertEquals(current, monitor.wifi)
        monitor.stop()
    }

    @Test
    fun `losing a second wifi connection restores the first one`() {
        val monitor = NetworkMonitor(app)
        monitor.start()
        val callback = connectivity.networkCallbacks.single()
        val first = callback.connected(ShadowNetwork.newInstance(1))
        val second = ShadowNetwork.newInstance(2)
        callback.connected(second)
        callback.onLost(second)
        assertEquals(first, monitor.wifi)
        monitor.stop()
    }

    @Test
    fun `wifi is followed across a handover and forgotten on stop`() {
        val monitor = NetworkMonitor(app)
        monitor.start()
        monitor.start()
        val callback = connectivity.networkCallbacks.single()
        val old = ShadowNetwork.newInstance(1)
        val new = ShadowNetwork.newInstance(2)

        callback.connected(old)
        val current = callback.connected(new)
        callback.onLost(old)
        assertEquals(current, monitor.wifi)
        callback.onLost(new)
        assertNull(monitor.wifi)

        callback.connected(new)
        monitor.stop()
        assertNull(monitor.wifi)
        assertTrue(connectivity.networkCallbacks.isEmpty())
    }
}
