package com.dualcam.core.session

import com.dualcam.core.pairing.PairingLink
import com.dualcam.core.protocol.Bye
import com.dualcam.core.protocol.ByeReason
import com.dualcam.core.protocol.Envelope
import com.dualcam.core.protocol.Message
import com.dualcam.core.protocol.PROTOCOL_VERSION
import com.dualcam.core.protocol.Ping
import com.dualcam.core.protocol.Pong
import com.dualcam.core.protocol.ProtocolCodec
import com.dualcam.core.protocol.ProtocolException
import com.dualcam.core.protocol.ResumeTicket
import com.dualcam.core.security.ChannelException
import com.dualcam.core.security.HandshakeKeys
import com.dualcam.core.security.PairingOffer
import com.dualcam.core.security.SecureChannel
import com.dualcam.core.security.Secrets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.java_websocket.WebSocket
import org.java_websocket.drafts.Draft
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.exceptions.InvalidDataException
import org.java_websocket.framing.CloseFrame
import org.java_websocket.protocols.IProtocol
import org.java_websocket.protocols.Protocol
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.handshake.ServerHandshakeBuilder
import org.java_websocket.server.WebSocketServer
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.Base64

/** Things the host reports, in order, on one stream. */
sealed interface HostEvent {
    data class PeerConnected(val peer: PeerInfo, val resumed: Boolean) : HostEvent
    data class PeerLost(val peer: PeerInfo, val deliberate: Boolean) : HostEvent
    data class Received(val envelope: Envelope) : HostEvent
}

/**
 * The primary phone's end of the link: a WebSocket server for exactly one authenticated controller.
 *
 * It keeps running when the controller disappears; the controller comes back with its resume
 * ticket. Nothing that is not authenticated reaches [events].
 */
class HostServer(
    private val scope: CoroutineScope,
    private val deviceName: String,
    val sessionId: String = Secrets.token(9),
    private val preferredPort: Int = DEFAULT_PORT,
    private val offerLifetimeMs: Long = 10 * 60_000L,
    private val sessionLifetimeMs: Long = 12 * 3600_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _events = Channel<HostEvent>(Channel.UNLIMITED)
    val events: Flow<HostEvent> = _events.receiveAsFlow()

    private val _peer = MutableStateFlow<PeerInfo?>(null)
    val peer: StateFlow<PeerInfo?> = _peer.asStateFlow()

    private val _offer = MutableStateFlow(Secrets.offer(clock(), offerLifetimeMs))
    val offer: StateFlow<PairingOffer> = _offer.asStateFlow()

    private val lock = Any()
    private var server: Server? = null
    private var watchdog: Job? = null
    private var active: Connection? = null
    private var ticket: ResumeTicket? = null
    private var failures = 0
    private var lockedUntil = 0L

    private class Connection(val ws: WebSocket, val openedAt: Long) {
        var hello: String? = null
        var method: AuthMethod? = null
        var info: PeerInfo? = null
        var usedOffer: PairingOffer? = null
        var keys: HandshakeKeys? = null
        var channel: SecureChannel? = null
        @Volatile var lastHeard = openedAt
        var saidBye = false
    }

    /** Starts listening. Returns the port, or null when the network stack refuses. */
    suspend fun start(): Int? {
        for (port in listOf(preferredPort, 0)) {
            val s = Server(port)
            s.start()
            val bound = withTimeoutOrNull(5_000) { s.bound.await() }
            if (bound != null) {
                synchronized(lock) { server = s }
                watchdog = scope.launch { watch() }
                return bound
            }
            runCatching { s.stop(200) }
        }
        return null
    }

    fun stop() {
        send(Bye(ByeReason.SESSION_ENDED))
        val s = synchronized(lock) {
            watchdog?.cancel()
            ticket = null
            server.also { server = null }
        }
        runCatching { s?.stop(500) }
        dropActive(deliberate = true)
    }

    /** Invalidates the shown code and creates a new one. */
    fun renewOffer() { _offer.value = Secrets.offer(clock(), offerLifetimeMs) }

    /** Ends the controller's session, including its right to reconnect. */
    fun disconnectPeer() {
        send(Bye(ByeReason.USER))
        synchronized(lock) { ticket = null }
        dropActive(deliberate = true)
    }

    /** Queues a message for the controller. False when none is connected. */
    fun send(body: Message, id: String = ProtocolCodec.newId()): Boolean {
        val c = synchronized(lock) { active } ?: return false
        return sendTo(c, body, id)
    }

    private fun sendTo(c: Connection, body: Message, id: String = ProtocolCodec.newId()): Boolean {
        val text = ProtocolCodec.encode(ProtocolCodec.envelope(sessionId, body, id, clock()))
        // Sealing and queueing must not interleave: the receiver expects consecutive counters.
        return synchronized(c) {
            val channel = c.channel ?: return false
            runCatching { c.ws.send(channel.seal(text)) }.isSuccess
        }
    }

    private suspend fun watch() {
        while (scope.isActive) {
            delay(1_000)
            val now = clock()
            if (!_offer.value.isValid(now)) renewOffer()
            val s = synchronized(lock) { server } ?: return
            for (ws in s.connections.toList()) {
                val c = ws.getAttachment<Connection>() ?: continue
                if (c.channel == null && now - c.openedAt > LinkTimings.HANDSHAKE_LIMIT_MS) ws.close(CloseFrame.POLICY_VALIDATION)
            }
            val a = synchronized(lock) { active }
            if (a != null && now - a.lastHeard > LinkTimings.DEAD_AFTER_MS) {
                a.ws.closeConnection(CloseFrame.ABNORMAL_CLOSE, "timeout")
                dropActive(deliberate = false, only = a)
            }
        }
    }

    private fun dropActive(deliberate: Boolean, only: Connection? = null) {
        val gone = synchronized(lock) {
            val a = active ?: return
            if (only != null && a !== only) return
            active = null
            _peer.value = null
            // Inside the lock so that events of a replacement cannot overtake this one.
            _events.trySend(HostEvent.PeerLost(a.info!!, deliberate || a.saidBye))
            a
        }
        gone.ws.close()
    }

    // ---------------------------------------------------------------- handshake

    private fun onHandshakeText(c: Connection, text: String) {
        when (val m = HandshakeCodec.decode(text)) {
            is Hello -> onHello(c, m, text)
            is Proof -> onProof(c, m)
            else -> c.ws.close(CloseFrame.PROTOCOL_ERROR)
        }
    }

    private fun reject(c: Connection, code: RejectCode) {
        c.ws.send(HandshakeCodec.encode(Reject(code)))
        c.ws.close(CloseFrame.POLICY_VALIDATION)
    }

    private fun onHello(c: Connection, m: Hello, raw: String) {
        if (c.hello != null) return c.ws.close(CloseFrame.PROTOCOL_ERROR)
        if (m.v != PROTOCOL_VERSION) return reject(c, RejectCode.VERSION)
        val now = clock()
        if (synchronized(lock) { now < lockedUntil } && m.method != AuthMethod.RESUME) return reject(c, RejectCode.LOCKED)
        if (m.method != AuthMethod.RESUME) c.usedOffer = _offer.value.takeIf { it.isValid(now) }
        val secret = when (m.method) {
            AuthMethod.QR -> c.usedOffer?.token
            AuthMethod.CODE -> c.usedOffer?.manualCode
            AuthMethod.RESUME -> synchronized(lock) { ticket }?.takeIf { now < it.expiresAt }?.secret
        } ?: return reject(c, RejectCode.NOT_AUTHORISED)
        if (m.clientId.length !in 1..64) return reject(c, RejectCode.NOT_AUTHORISED)

        val pair = HandshakeKeys.ephemeral()
        val challenge = HandshakeCodec.encode(
            Challenge(PROTOCOL_VERSION, sessionId, deviceName, b64(pair.public.encoded), b64(Secrets.bytes(16))),
        )
        c.hello = raw
        c.method = m.method
        c.info = PeerInfo(m.clientId, m.name.filter { !it.isISOControl() }.take(60).ifBlank { "Controller" }, c.ws.remoteSocketAddress?.address?.hostAddress.orEmpty())
        try {
            c.keys = HandshakeKeys.derive(pair, unb64(m.pub), secret, m.method == AuthMethod.CODE, (raw + "\n" + challenge).toByteArray())
        } catch (_: Exception) {
            return reject(c, RejectCode.NOT_AUTHORISED)
        }
        c.ws.send(challenge)
    }

    private fun onProof(c: Connection, m: Proof) {
        val keys = c.keys ?: return c.ws.close(CloseFrame.PROTOCOL_ERROR)
        c.keys = null
        val ok = runCatching { keys.verifyClient(unb64(m.mac)) }.getOrDefault(false)
        if (!ok) {
            synchronized(lock) {
                if (++failures >= MAX_FAILURES) {
                    failures = 0
                    lockedUntil = clock() + LOCK_MS
                    renewOffer()
                }
            }
            return reject(c, RejectCode.NOT_AUTHORISED)
        }

        val resumed = c.method == AuthMethod.RESUME
        if (!resumed) {
            // Every code works once, even when two phones present it at the same moment.
            val consumed = synchronized(lock) { (_offer.value === c.usedOffer).also { if (it) renewOffer() } }
            if (!consumed) return reject(c, RejectCode.NOT_AUTHORISED)
        }
        val fresh = ResumeTicket(Secrets.token(32), clock() + sessionLifetimeMs)
        val previous = synchronized(lock) { active }
        if (previous != null) {
            // The same phone reconnecting leaves a dead socket behind; another phone is told why.
            if (previous.info?.clientId != c.info?.clientId) sendTo(previous, Bye(ByeReason.REPLACED))
            dropActive(deliberate = false, only = previous)
        }
        synchronized(c) {
            c.ws.send(HandshakeCodec.encode(Welcome(b64(keys.serverProof()))))
            c.channel = keys.serverChannel()
        }
        c.lastHeard = clock()
        synchronized(lock) {
            failures = 0
            if (!resumed) ticket = fresh
            active = c
            _peer.value = c.info
            _events.trySend(HostEvent.PeerConnected(c.info!!, resumed))
        }
        if (!resumed) sendTo(c, fresh)
    }

    private fun onFrame(c: Connection, bytes: ByteArray) {
        val channel = c.channel ?: return c.ws.close(CloseFrame.PROTOCOL_ERROR)
        val envelope = try {
            ProtocolCodec.decode(channel.open(bytes), sessionId)
        } catch (_: ChannelException) {
            return c.ws.close(CloseFrame.POLICY_VALIDATION)
        } catch (_: ProtocolException) {
            c.lastHeard = clock()
            return // one bad message must not take the link down
        }
        c.lastHeard = clock()
        when (val body = envelope.body) {
            is Ping -> sendTo(c, Pong(body.sentAt))
            is Bye -> {
                c.saidBye = true
                synchronized(lock) { ticket = null }
                dropActive(deliberate = true, only = c)
            }
            else -> synchronized(lock) { if (active === c) _events.trySend(HostEvent.Received(envelope)) }
        }
    }

    // ---------------------------------------------------------------- transport

    private inner class Server(port: Int) : WebSocketServer(
        InetSocketAddress(port), listOf<Draft>(Draft_6455(emptyList(), listOf<IProtocol>(Protocol("")), ProtocolCodec.MAX_MESSAGE_BYTES + 64)),
    ) {
        val bound = CompletableDeferred<Int?>()

        init {
            isReuseAddr = true
            isTcpNoDelay = true
            connectionLostTimeout = 0 // DUALCAM has its own heartbeat
            isDaemon = true
        }

        override fun onStart() { bound.complete(getPort()) }

        override fun onWebsocketHandshakeReceivedAsServer(conn: WebSocket, draft: Draft?, request: ClientHandshake): ServerHandshakeBuilder {
            // Browsers always send Origin. DUALCAM never does, so web pages cannot even connect.
            if (request.hasFieldValue("Origin")) throw InvalidDataException(CloseFrame.POLICY_VALIDATION, "Not allowed")
            return super.onWebsocketHandshakeReceivedAsServer(conn, draft, request)
        }

        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
            val address = conn.remoteSocketAddress?.address
            val waiting = connections.count { it !== conn && it.getAttachment<Connection>()?.channel == null }
            if (address == null || !isLocal(address) || waiting >= MAX_WAITING) return conn.close(CloseFrame.POLICY_VALIDATION)
            conn.setAttachment(Connection(conn, clock()))
        }

        override fun onMessage(conn: WebSocket, message: String) {
            val c = conn.getAttachment<Connection>() ?: return
            if (c.channel != null) return conn.close(CloseFrame.PROTOCOL_ERROR) // clear text after the handshake
            onHandshakeText(c, message)
        }

        override fun onMessage(conn: WebSocket, message: ByteBuffer) {
            val c = conn.getAttachment<Connection>() ?: return
            onFrame(c, ByteArray(message.remaining()).also(message::get))
        }

        override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
            conn.getAttachment<Connection>()?.let { dropActive(deliberate = false, only = it) }
        }

        override fun onError(conn: WebSocket?, ex: Exception) {
            if (conn == null) bound.complete(null)
        }
    }

    private fun isLocal(a: InetAddress): Boolean = when {
        a is Inet6Address -> a.isLoopbackAddress || a.isLinkLocalAddress || (a.address[0].toInt() and 0xfe) == 0xfc
        else -> PairingLink.isLocalIpv4(a.hostAddress.orEmpty())
    }

    companion object {
        const val DEFAULT_PORT = 47820
        private const val MAX_FAILURES = 5
        private const val LOCK_MS = 30_000L
        private const val MAX_WAITING = 4
        internal fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
        internal fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)
    }
}
