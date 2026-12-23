package com.dualcam.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.PowerManager
import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.session.Endpoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalNetwork @Inject constructor(@ApplicationContext private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var joinCallback: ConnectivityManager.NetworkCallback? = null

    /** IPv4 addresses under which other phones may reach this one: Wi-Fi and hotspot, never mobile data. */
    fun addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("rmnet") && !it.name.startsWith("ccmni") && !it.name.startsWith("dummy") }
            .sortedBy { nic -> PREFERRED.indexOfFirst { nic.name.startsWith(it) }.let { if (it < 0) PREFERRED.size else it } }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .filter(PairingLink::isLocalIpv4)
            .distinct()
            .toList()
    }.getOrDefault(emptyList())

    /**
     * Sends this app's traffic through the network the primary is on. Without this, Android prefers
     * mobile data whenever the Wi-Fi or hotspot has no internet access.
     */
    fun routeTo(endpoint: Endpoint) {
        connectivity.bindProcessToNetwork(networkOf(endpoint.host))
    }

    /** True when this phone is already on the network of one of these addresses. */
    fun canReach(hosts: List<String>): Boolean = hosts.any { networkOf(it) != null }

    fun stopRouting() {
        connectivity.bindProcessToNetwork(null)
        joinCallback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        joinCallback = null
    }

    @Suppress("DEPRECATION") // the replacement cannot answer "which networks exist right now"
    private fun networkOf(host: String): Network? {
        val target = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return null
        return connectivity.allNetworks.firstOrNull { n ->
            connectivity.getLinkProperties(n)?.linkAddresses.orEmpty().any { sameSubnet(it, target) }
        }
    }

    private fun sameSubnet(link: LinkAddress, target: InetAddress): Boolean {
        val a = link.address.address
        val b = target.address
        if (a.size != b.size || link.prefixLength == a.size * 8) return false
        return (0 until link.prefixLength).all { bit -> (a[bit / 8].toInt() xor b[bit / 8].toInt()) shr (7 - bit % 8) and 1 == 0 }
    }

    /** Emits whenever a network appears, disappears or changes its addresses. */
    val changes: Flow<Unit> = callbackFlow {
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(Unit) }
            override fun onLost(network: Network) { trySend(Unit) }
            override fun onLinkPropertiesChanged(network: Network, p: android.net.LinkProperties) { trySend(Unit) }
        }
        connectivity.registerNetworkCallback(wifiRequest().build(), cb)
        awaitClose { connectivity.unregisterNetworkCallback(cb) }
    }

    /**
     * Joins the hotspot described in the pairing code. Android shows its own confirmation. The
     * connection belongs to DUALCAM and ends with the session. [onResult] is called once.
     */
    fun join(ssid: String, password: String?, onResult: (Boolean) -> Unit) {
        stopRouting()
        val specifier = WifiNetworkSpecifier.Builder().setSsid(ssid).apply { if (!password.isNullOrEmpty()) setWpa2Passphrase(password) }.build()
        var reported = false
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                connectivity.bindProcessToNetwork(network)
                if (!reported) { reported = true; onResult(true) }
            }
            override fun onUnavailable() { if (!reported) { reported = true; onResult(false) } }
        }
        joinCallback = cb
        connectivity.requestNetwork(wifiRequest().setNetworkSpecifier(specifier).build(), cb, 60_000)
    }

    private fun wifiRequest() = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)

    /** Keeps Wi-Fi responsive and the CPU awake while two phones work together. */
    inner class Locks(tag: String) {
        @Suppress("DEPRECATION")
        private val wifi = context.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "dualcam:$tag").apply { setReferenceCounted(false) }
        private val cpu = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dualcam:$tag").apply { setReferenceCounted(false) }

        fun wifi(on: Boolean) { runCatching { if (on) wifi.acquire() else wifi.release() } }
        fun cpu(on: Boolean) { runCatching { if (on) cpu.acquire(12 * 3600_000L) else if (cpu.isHeld) cpu.release() } }
        fun release() { wifi(false); cpu(false) }
    }

    private companion object { val PREFERRED = listOf("wlan", "ap", "swlan", "softap", "eth") }
}
