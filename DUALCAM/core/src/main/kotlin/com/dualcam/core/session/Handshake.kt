package com.dualcam.core.session

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Clear-text messages exchanged before the encrypted channel exists. They contain no secrets. */
@Serializable
internal sealed interface HandshakeMessage

@Serializable
enum class AuthMethod { QR, CODE, RESUME }

@Serializable
enum class RejectCode {
    /** Wrong code or token, or the session no longer exists. */
    NOT_AUTHORISED,
    /** Too many wrong attempts; pairing is paused for a moment. */
    LOCKED,
    VERSION,
}

@Serializable @SerialName("hello")
internal data class Hello(val v: Int, val method: AuthMethod, val clientId: String, val name: String, val pub: String, val nonce: String) : HandshakeMessage

@Serializable @SerialName("challenge")
internal data class Challenge(val v: Int, val sid: String, val name: String, val pub: String, val nonce: String) : HandshakeMessage

@Serializable @SerialName("proof") internal data class Proof(val mac: String) : HandshakeMessage
@Serializable @SerialName("welcome") internal data class Welcome(val mac: String) : HandshakeMessage
@Serializable @SerialName("reject") internal data class Reject(val code: RejectCode) : HandshakeMessage

internal object HandshakeCodec {
    const val MAX_CHARS = 4096
    private val json = Json { classDiscriminator = "t"; ignoreUnknownKeys = true }
    fun encode(m: HandshakeMessage) = json.encodeToString(HandshakeMessage.serializer(), m)
    fun decode(s: String): HandshakeMessage? =
        if (s.length > MAX_CHARS) null else runCatching { json.decodeFromString(HandshakeMessage.serializer(), s) }.getOrNull()
}

data class PeerInfo(val clientId: String, val name: String, val address: String)

internal object LinkTimings {
    const val PING_EVERY_MS = 2_000L
    const val DEAD_AFTER_MS = 7_000L
    const val HANDSHAKE_LIMIT_MS = 20_000L
}
