package com.dualcam.core.protocol

import com.dualcam.core.prompter.AutoScroller
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.util.UUID

class ProtocolException(message: String) : Exception(message)

/** JSON encoding plus validation of everything that arrives from the network. */
object ProtocolCodec {
    const val MAX_SCRIPT_CHARS = 200_000
    const val MAX_MESSAGE_BYTES = 1_500_000
    private const val MAX_SDP_CHARS = 60_000

    private val json = Json {
        classDiscriminator = "type"
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun newId(): String = UUID.randomUUID().toString()

    fun envelope(sid: String, body: Message, id: String = newId(), ts: Long = System.currentTimeMillis()) =
        Envelope(id = id, sid = sid, ts = ts, body = body)

    fun encode(envelope: Envelope): String = json.encodeToString(Envelope.serializer(), envelope)

    /** Error messages never quote the payload: it may contain a script. */
    fun decode(text: String, expectedSid: String): Envelope {
        if (text.length > MAX_MESSAGE_BYTES) throw ProtocolException("Message too large")
        val e = try {
            json.decodeFromString(Envelope.serializer(), text)
        } catch (_: SerializationException) {
            throw ProtocolException("Malformed or unknown message")
        } catch (_: IllegalArgumentException) {
            throw ProtocolException("Malformed message")
        }
        if (e.v != PROTOCOL_VERSION) throw ProtocolException("Unsupported protocol version ${e.v}")
        if (e.sid != expectedSid) throw ProtocolException("Message for a different session")
        if (e.id.isBlank() || e.id.length > 64) throw ProtocolException("Invalid message id")
        validateTransport(e.body)
        return e
    }

    private fun validateTransport(m: Message) {
        when (m) {
            is ScriptEvent -> requireScript(m.script.text, m.script.title)
            is RtcOffer -> if (m.sdp.length > MAX_SDP_CHARS) throw ProtocolException("Session description too large")
            is RtcAnswer -> if (m.sdp.length > MAX_SDP_CHARS) throw ProtocolException("Session description too large")
            is RtcIce -> if (m.candidate.length > 2000) throw ProtocolException("Candidate too large")
            else -> Unit
        }
    }

    private fun requireScript(text: String, title: String) {
        if (text.length > MAX_SCRIPT_CHARS || title.length > 300) throw ProtocolException("Script too large")
    }

    /**
     * Checks command arguments that are wrong on every device. Returns null when valid.
     * Limits that depend on the camera are checked where the command is executed.
     */
    fun validate(c: Command): CommandError? {
        fun invalid(m: String) = CommandError(ErrorCode.INVALID_ARGUMENT, m)
        return when (c) {
            is SetZoom -> if (!c.ratio.isFinite() || c.ratio <= 0f || c.ratio > 1000f) invalid("Zoom value is not valid.") else null
            is SetExposure -> if (c.index !in -100..100) invalid("Exposure value is not valid.") else null
            is SetFocus -> if (listOf(c.x, c.y, c.distance).any { !it.isFinite() || it !in 0f..1f }) invalid("Focus point is outside the picture.") else null
            is SetFps -> if (c.fps !in 1..240) invalid("Frame rate is not valid.") else null
            is UpdateScrollSpeed -> if (c.wordsPerMinute !in AutoScroller.MIN_WPM..AutoScroller.MAX_WPM)
                invalid("Scroll speed must be between ${AutoScroller.MIN_WPM} and ${AutoScroller.MAX_WPM} words per minute.") else null
            is UpdateScript -> if (c.script.text.length > MAX_SCRIPT_CHARS || c.script.title.length > 300 || c.script.scriptId.isBlank() || c.script.version <= 0)
                invalid("The script is not valid or is longer than $MAX_SCRIPT_CHARS characters.") else null
            is UpdateCursor -> if (c.cursor.tokenIndex < 0 || c.cursor.scriptId.isBlank()) invalid("Script position is not valid.") else null
            is RequestStream -> if (c.streamId.isBlank() || c.streamId.length > 64) invalid("Stream request is not valid.") else null
            else -> null
        }
    }
}
