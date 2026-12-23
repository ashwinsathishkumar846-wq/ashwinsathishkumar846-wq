package com.dualcam.core.session

import com.dualcam.core.protocol.Ack
import com.dualcam.core.protocol.Bye
import com.dualcam.core.protocol.ByeReason
import com.dualcam.core.protocol.Command
import com.dualcam.core.protocol.Message
import com.dualcam.core.protocol.PROTOCOL_VERSION
import com.dualcam.core.protocol.PendingCommands
import com.dualcam.core.protocol.Ping
import com.dualcam.core.protocol.Pong
import com.dualcam.core.protocol.ProtocolCodec
import com.dualcam.core.protocol.ProtocolException
import com.dualcam.core.protocol.ResumeTicket
import com.dualcam.core.security.ChannelException
import com.dualcam.core.security.HandshakeKeys
import com.dualcam.core.security.SecureChannel
import com.dualcam.core.security.Secrets
import com.dualcam.core.session.HostServer.Companion.b64
import com.dualcam.core.session.HostServer.Companion.unb64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.java_websocket.client.WebSocketClient
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.framing.CloseFrame
import org.java_websocket.protocols.IProtocol
import org.java_websocket.protocols.Protocol
import org.java_websocket.handshake.ServerHandshake
import java.net.URI
import java.nio.ByteBuffer
import java.security.KeyPair
import javax.net.SocketFactory
import kotlin.random.Random

@Serializable
data class Endpoint(val host: String, val port: Int)

/** Everything needed to reach a primary phone. Stored so that a restarted secondary can resume. */
@Serializable
data class ConnectTarget(
    val endpoints: List<Endpoint>,
    val method: AuthMethod,
    val secret: String,
    /** Null when pairing by address, where the session id is learnt from the primary. */
    val sessionId: String? = null,
    val deviceName: String = "",
    val expiresAt: Long = Long.MAX_VALUE,
) {
    override fun toString() = "ConnectTarget(method=$method, endpoints=${endpoints.size})" // never log the secret
}

enum class EndReason { USER, ENDED_BY_PRIMARY, REPLACED, NOT_AUTHORISED, LOCKED, VERSION, UNREACHABLE }

sealed interface LinkState {
    data object Idle : LinkState
    data class Connecting(val attempt: Int) : LinkState
    data class Connected(val primaryName: String, val sessionId: String) : LinkState
    data class Reconnecting(val attempt: Int) : LinkState
    data class Ended(val reason: EndReason) : LinkState
}

/** Delay before each reconnection attempt: quick at first, then at most every ten seconds. */
class Backoff(private val random: Random = Random.Default) {
    private var attempt = 0
    fun reset() { attempt = 0 }
    fun nextDelayMs(): Long {
        val base = minOf(10_000L, 400L shl minOf(attempt, 5))
        attempt++
        return (base * (0.8 + random.nextDouble() * 0.4)).toLong()
    }
}

/**
 * The secondary phone's end of the link. Keeps one connection to the primary alive: it reconnects
 * with the resume ticket after a failure, tries newly discovered addresses, and stops for good
 * when either side ends the session on purpose.
 */
class ControllerClient(
    private val scope: CoroutineScope,
    private val clientId: String,
    private val deviceName: String,
    /** Binds sockets to the Wi-Fi network, which is not the default route on many hotspots. */
    private val socketFactory: () -> SocketFactory? = { null },
    /** Looks up current addresses of a session on the local network (mDNS). */
    private val rediscover: suspend (sessionId: String) -> List<Endpoint> = { emptyList() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val giveUpAfterMs: Long = 15 * 60_000L,
) {
    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    val state: StateFlow<LinkState> = _state.asStateFlow()

    private val _incoming = Channel<Message>(Channel.UNLIMITED)
    val incoming: Flow<Message> = _incoming.receiveAsFlow()

    /** Set when the primary issues a ticket and cleared when the session ends. Persist it. */
    private val _resumable = MutableStateFlow<ConnectTarget?>(null)
    val resumable: StateFlow<ConnectTarget?> = _resumable.asStateFlow()

    private val _roundTripMs = MutableStateFlow<Int?>(null)
    val roundTripMs: StateFlow<Int?> = _roundTripMs.asStateFlow()

    private val pending = PendingCommands()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    @Volatile private var current: Socket? = null

    @Synchronized
    fun connect(target: ConnectTarget) {
        job?.cancel()
        current?.shutdown()
        _state.value = LinkState.Connecting(1)
        job = scope.launch { run(target) }
    }

    /** Ends the session on purpose. The ticket is discarded on both phones. */
    @Synchronized
    fun disconnect() {
        send(Bye(ByeReason.USER))
        job?.cancel()
        job = null
        val s = current
        current = null
        s?.close()
        pending.failAll()
        _resumable.value = null
        _roundTripMs.value = null
        _state.value = LinkState.Ended(EndReason.USER)
    }

    /** Call when connectivity changed or the app returned to the foreground: retry immediately. */
    fun retryNow() { wake.trySend(Unit) }

    fun send(body: Message, id: String = ProtocolCodec.newId()): Boolean = current?.send(body, id) ?: false

    /** Sends a command and suspends until the primary confirms or rejects it. */
    suspend fun command(command: Command): Ack {
        val id = ProtocolCodec.newId()
        ProtocolCodec.validate(command)?.let { return Ack(id, it) }
        return pending.await(id) { send(command, id) }
    }

    private suspend fun run(initial: ConnectTarget) {
        var target = initial
        val backoff = Backoff()
        var everConnected = initial.method == AuthMethod.RESUME
        var attempt = 0
        var failingSince = clock()
        while (true) {
            attempt++
            _state.value = if (everConnected) LinkState.Reconnecting(attempt) else LinkState.Connecting(attempt)
            var endpoints = target.endpoints
            // After a few failures the address has probably changed.
            if (target.sessionId != null && (attempt > 1 || endpoints.isEmpty())) {
                val found = withTimeoutOrNull(4_000) { rediscover(target.sessionId!!) }.orEmpty()
                endpoints = (found + endpoints).distinct()
            }
            for (endpoint in endpoints) {
                val socket = Socket(endpoint, target)
                val outcome = socket.open()
                if (outcome is Outcome.Rejected) return finish(outcome.code)
                if (outcome !is Outcome.Ready) continue

                current = socket
                _state.value = LinkState.Connected(outcome.name, outcome.sessionId)
                attempt = 0
                backoff.reset()
                everConnected = true
                if (target.method == AuthMethod.RESUME) _resumable.value = target.copy(endpoints = listOf(endpoint) + (target.endpoints - endpoint))
                while (wake.tryReceive().isSuccess) Unit

                socket.serve()

                current = null
                pending.failAll()
                _roundTripMs.value = null
                socket.bye?.let { return finish(it) }
                failingSince = clock()
                val ticket = socket.ticket
                target = when {
                    ticket != null -> ConnectTarget(listOf(endpoint) + (target.endpoints - endpoint), AuthMethod.RESUME, ticket.secret, outcome.sessionId, outcome.name, ticket.expiresAt)
                    target.method == AuthMethod.RESUME -> target.copy(endpoints = listOf(endpoint) + (target.endpoints - endpoint))
                    else -> return finish(RejectCode.NOT_AUTHORISED)
                }
                _state.value = LinkState.Reconnecting(1)
                break
            }
            if (!everConnected && attempt >= 3 || clock() - failingSince > giveUpAfterMs) {
                _state.value = LinkState.Ended(EndReason.UNREACHABLE)
                return
            }
            withTimeoutOrNull(backoff.nextDelayMs()) { wake.receive() }
        }
    }

    private fun finish(code: RejectCode) {
        if (code == RejectCode.NOT_AUTHORISED) _resumable.value = null
        _state.value = LinkState.Ended(
            when (code) {
                RejectCode.NOT_AUTHORISED -> EndReason.NOT_AUTHORISED
                RejectCode.LOCKED -> EndReason.LOCKED
                RejectCode.VERSION -> EndReason.VERSION
            },
        )
    }

    private fun finish(reason: ByeReason) {
        _resumable.value = null
        _state.value = LinkState.Ended(if (reason == ByeReason.REPLACED) EndReason.REPLACED else EndReason.ENDED_BY_PRIMARY)
    }

    private sealed interface Outcome {
        data class Ready(val name: String, val sessionId: String) : Outcome
        data class Rejected(val code: RejectCode) : Outcome
        data object Unreachable : Outcome
    }

    private inner class Socket(private val endpoint: Endpoint, private val target: ConnectTarget) :
        WebSocketClient(
            URI("ws://${endpoint.host}:${endpoint.port}/"),
            Draft_6455(emptyList(), listOf<IProtocol>(Protocol("")), ProtocolCodec.MAX_MESSAGE_BYTES + 64),
            emptyMap(), CONNECT_TIMEOUT_MS,
        ) {
        private val outcome = CompletableDeferred<Outcome>()
        private val closed = CompletableDeferred<Unit>()
        private val pair: KeyPair = HandshakeKeys.ephemeral()
        private var hello = ""
        private var keys: HandshakeKeys? = null
        private var channel: SecureChannel? = null
        private var name = ""
        private var sid = ""
        @Volatile private var lastHeard = clock()
        @Volatile var ticket: ResumeTicket? = null
        @Volatile var bye: ByeReason? = null

        init {
            isTcpNoDelay = true
            connectionLostTimeout = 0
            isDaemon = true
            this@ControllerClient.socketFactory()?.let(::setSocketFactory)
        }

        suspend fun open(): Outcome {
            connect()
            return try {
                val r = withTimeoutOrNull(CONNECT_TIMEOUT_MS + LinkTimings.HANDSHAKE_LIMIT_MS) { outcome.await() } ?: Outcome.Unreachable
                if (r !is Outcome.Ready) shutdown()
                r
            } catch (e: Throwable) {
                shutdown() // cancelled while connecting
                throw e
            }
        }

        /** Runs the heartbeat until the connection is gone. */
        suspend fun serve() = try {
            coroutineScope {
                val heartbeat = launch {
                    while (true) {
                        send(Ping(clock()), ProtocolCodec.newId())
                        delay(LinkTimings.PING_EVERY_MS)
                        if (clock() - lastHeard > LinkTimings.DEAD_AFTER_MS) { shutdown(); closed.complete(Unit) }
                    }
                }
                closed.await()
                heartbeat.cancel()
            }
        } finally {
            shutdown()
        }

        fun shutdown() { runCatching { closeConnection(CloseFrame.GOING_AWAY, "") } }

        fun send(body: Message, id: String): Boolean = synchronized(this) {
            val c = channel ?: return false
            if (!isOpen) return false
            runCatching { send(c.seal(ProtocolCodec.encode(ProtocolCodec.envelope(sid, body, id, clock())))) }.isSuccess
        }

        override fun onOpen(handshake: ServerHandshake?) {
            hello = HandshakeCodec.encode(
                Hello(PROTOCOL_VERSION, target.method, clientId, deviceName, b64(pair.public.encoded), b64(Secrets.bytes(16))),
            )
            send(hello)
        }

        override fun onMessage(message: String) {
            if (channel != null) return shutdown()
            when (val m = HandshakeCodec.decode(message)) {
                is Challenge -> {
                    if (keys != null) return shutdown()
                    if (m.v != PROTOCOL_VERSION) return done(Outcome.Rejected(RejectCode.VERSION))
                    if (target.sessionId != null && m.sid != target.sessionId) return done(Outcome.Unreachable) // another phone took this address
                    name = m.name
                    sid = m.sid
                    val k = runCatching { HandshakeKeys.derive(pair, unb64(m.pub), target.secret, (hello + "\n" + message).toByteArray()) }
                        .getOrNull() ?: return done(Outcome.Unreachable)
                    keys = k
                    send(HandshakeCodec.encode(Proof(b64(k.clientProof()))))
                }
                is Welcome -> {
                    val k = keys ?: return shutdown()
                    // Proves that this really is the phone that showed the code.
                    if (!runCatching { k.verifyServer(unb64(m.mac)) }.getOrDefault(false)) return done(Outcome.Rejected(RejectCode.NOT_AUTHORISED))
                    synchronized(this) { channel = k.clientChannel() }
                    lastHeard = clock()
                    done(Outcome.Ready(name, sid))
                }
                is Reject -> done(Outcome.Rejected(m.code))
                else -> shutdown()
            }
        }

        private fun done(o: Outcome) { outcome.complete(o) }

        override fun onMessage(bytes: ByteBuffer) {
            val c = channel ?: return shutdown()
            val body = try {
                ProtocolCodec.decode(c.open(ByteArray(bytes.remaining()).also(bytes::get)), sid).body
            } catch (_: ChannelException) {
                return shutdown()
            } catch (_: ProtocolException) {
                return
            }
            lastHeard = clock()
            when (body) {
                is Pong -> _roundTripMs.value = (clock() - body.sentAt).coerceIn(0, 60_000).toInt()
                is Ack -> pending.onAck(body)
                is ResumeTicket -> {
                    ticket = body
                    _resumable.value = ConnectTarget(listOf(endpoint) + (target.endpoints - endpoint), AuthMethod.RESUME, body.secret, sid, name, body.expiresAt)
                }
                is Bye -> { bye = body.reason; close() }
                else -> _incoming.trySend(body)
            }
        }

        override fun onClose(code: Int, reason: String?, remote: Boolean) {
            outcome.complete(Outcome.Unreachable)
            closed.complete(Unit)
        }

        override fun onError(ex: Exception?) { outcome.complete(Outcome.Unreachable) }
    }

    private companion object { const val CONNECT_TIMEOUT_MS = 3_000 }
}
