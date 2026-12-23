package com.dualcam.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.protocol.PROTOCOL_VERSION
import com.dualcam.core.session.Endpoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

data class DiscoveredPrimary(val name: String, val sessionId: String, val endpoints: List<Endpoint>, val compatible: Boolean)

/** Finds primary phones on the local network with mDNS (Android NSD). */
@Singleton
class Discovery @Inject constructor(@ApplicationContext private val context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var registration: NsdManager.RegistrationListener? = null

    /** Announces this phone. The session id is not a secret: connecting still needs the code. */
    fun advertise(name: String, sessionId: String, port: Int) {
        stopAdvertising()
        val info = NsdServiceInfo().apply {
            serviceName = "DUALCAM ${name.take(40)}"
            serviceType = TYPE
            setPort(port)
            setAttribute("sid", sessionId)
            setAttribute("v", PROTOCOL_VERSION.toString())
            setAttribute("n", name.take(40))
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(i: NsdServiceInfo?, code: Int) = Unit // QR and manual pairing still work
            override fun onUnregistrationFailed(i: NsdServiceInfo?, code: Int) = Unit
            override fun onServiceRegistered(i: NsdServiceInfo?) = Unit
            override fun onServiceUnregistered(i: NsdServiceInfo?) = Unit
        }
        registration = listener
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopAdvertising() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
    }

    /** Primary phones that are visible now. Searches while collected. */
    fun primaries(): Flow<List<DiscoveredPrimary>> = callbackFlow {
        val multicast = context.getSystemService(WifiManager::class.java).createMulticastLock("dualcam:discovery").apply { setReferenceCounted(false) }
        runCatching { multicast.acquire() }
        val found = LinkedHashMap<String, DiscoveredPrimary>()
        val toResolve = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        trySend(emptyList())

        // Android resolves one service at a time, so requests are queued.
        launch {
            for (info in toResolve) {
                val r = withTimeoutOrNull(5_000) { resolve(info) } ?: continue
                found[info.serviceName] = r
                send(found.values.toList())
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(type: String?, code: Int) { close() }
            override fun onStopDiscoveryFailed(type: String?, code: Int) = Unit
            override fun onDiscoveryStarted(type: String?) = Unit
            override fun onDiscoveryStopped(type: String?) = Unit
            override fun onServiceFound(info: NsdServiceInfo) { toResolve.trySend(info) }
            override fun onServiceLost(info: NsdServiceInfo) {
                launch { if (found.remove(info.serviceName) != null) send(found.values.toList()) }
            }
        }
        nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose {
            runCatching { nsd.stopServiceDiscovery(listener) }
            runCatching { multicast.release() }
        }
    }.flowOn(Dispatchers.Main) // keeps the list confined to one thread

    /** Current addresses of a known session. The caller limits how long to search. */
    suspend fun locate(sessionId: String): List<Endpoint> =
        primaries().first { list -> list.any { it.sessionId == sessionId } }.first { it.sessionId == sessionId }.endpoints

    @Suppress("DEPRECATION") // the replacement needs API 34; DUALCAM supports API 29
    private suspend fun resolve(info: NsdServiceInfo): DiscoveredPrimary? = suspendCancellableCoroutine { c ->
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo?, code: Int) { if (c.isActive) c.resume(null) }
            override fun onServiceResolved(i: NsdServiceInfo) {
                val attributes = i.attributes.mapValues { (_, v) -> v?.toString(Charsets.UTF_8).orEmpty() }
                val sid = attributes["sid"].orEmpty()
                val host = i.host?.hostAddress.orEmpty()
                val result = if (sid.isEmpty() || !PairingLink.isLocalIpv4(host)) null else DiscoveredPrimary(
                    name = attributes["n"].orEmpty().ifBlank { i.serviceName },
                    sessionId = sid,
                    endpoints = listOf(Endpoint(host, i.port)),
                    compatible = attributes["v"] == PROTOCOL_VERSION.toString(),
                )
                if (c.isActive) c.resume(result)
            }
        }
        runCatching { nsd.resolveService(info, listener) }.onFailure { if (c.isActive) c.resume(null) }
    }

    private companion object { const val TYPE = "_dualcam._tcp." }
}
