package com.dualcam.core.protocol

import com.dualcam.core.camera.CameraStatus
import com.dualcam.core.camera.FocusMode
import com.dualcam.core.camera.MonitorQuality
import com.dualcam.core.camera.RecordingStatus
import com.dualcam.core.camera.VideoResolution
import com.dualcam.core.prompter.PromptCursor
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.ScriptPayload
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Raised when two different DUALCAM versions could not understand each other. */
const val PROTOCOL_VERSION = 1

@Serializable
data class Envelope(
    val v: Int = PROTOCOL_VERSION,
    /** Unique per message. Commands are acknowledged and de-duplicated by this id. */
    val id: String,
    /** Session the message belongs to. */
    val sid: String,
    val ts: Long,
    val body: Message,
)

@Serializable
sealed interface Message

/** Sent by the secondary, executed by the primary and always answered with an [Ack]. */
@Serializable
sealed interface Command : Message

@Serializable @SerialName("START_RECORDING") data object StartRecording : Command
@Serializable @SerialName("STOP_RECORDING") data object StopRecording : Command
@Serializable @SerialName("PAUSE_RECORDING") data object PauseRecording : Command
@Serializable @SerialName("RESUME_RECORDING") data object ResumeRecording : Command
@Serializable @SerialName("SWITCH_CAMERA") data object SwitchCamera : Command
@Serializable @SerialName("SET_ZOOM") data class SetZoom(val ratio: Float) : Command
@Serializable @SerialName("SET_EXPOSURE") data class SetExposure(val index: Int, val locked: Boolean = false) : Command
/** [x] and [y] are 0..1 in the upright monitor picture; [distance] is 0 (far) to 1 (closest). */
@Serializable @SerialName("SET_FOCUS")
data class SetFocus(val mode: FocusMode, val x: Float = 0.5f, val y: Float = 0.5f, val distance: Float = 0f) : Command
@Serializable @SerialName("SET_FLASH") data class SetFlash(val on: Boolean) : Command
@Serializable @SerialName("SET_RESOLUTION") data class SetResolution(val resolution: VideoResolution) : Command
@Serializable @SerialName("SET_FPS") data class SetFps(val fps: Int) : Command
@Serializable @SerialName("UPDATE_SCRIPT") data class UpdateScript(val script: ScriptPayload) : Command
@Serializable @SerialName("UPDATE_CURSOR") data class UpdateCursor(val cursor: PromptCursor) : Command
@Serializable @SerialName("UPDATE_SCROLL_SPEED") data class UpdateScrollSpeed(val wordsPerMinute: Int) : Command
@Serializable @SerialName("SET_PROMPT_MODE") data class SetPromptMode(val mode: PromptMode) : Command
@Serializable @SerialName("PAUSE_TELEPROMPTER") data object PauseTeleprompter : Command
@Serializable @SerialName("RESUME_TELEPROMPTER") data object ResumeTeleprompter : Command
@Serializable @SerialName("REQUEST_CAMERA_STATUS") data object RequestCameraStatus : Command
/** Asks for a (new) monitor stream. [streamId] ties the WebRTC messages to this attempt. */
@Serializable @SerialName("REQUEST_STREAM") data class RequestStream(val streamId: String, val quality: MonitorQuality) : Command

@Serializable
enum class ErrorCode {
    UNSUPPORTED, INVALID_ARGUMENT, INVALID_STATE, CAMERA_NOT_READY, PERMISSION_DENIED, STORAGE, TIMEOUT, NOT_CONNECTED, INTERNAL,
}

@Serializable
data class CommandError(val code: ErrorCode, val message: String)

/** Actual outcome of a command. [error] is null on success. [note] explains an adjusted result. */
@Serializable @SerialName("ACK")
data class Ack(val commandId: String, val error: CommandError? = null, val note: String? = null) : Message

/** Shared teleprompter transport state. Owned by the primary. */
@Serializable
data class PromptControl(
    val mode: PromptMode = PromptMode.VOICE,
    val running: Boolean = true,
    val wordsPerMinute: Int = com.dualcam.core.prompter.AutoScroller.DEFAULT_WPM,
)

@Serializable @SerialName("CAMERA_STATUS") data class CameraStatusEvent(val status: CameraStatus) : Message
@Serializable @SerialName("RECORDING_STATUS") data class RecordingStatusEvent(val status: RecordingStatus) : Message
@Serializable @SerialName("PROMPT_CONTROL") data class PromptControlEvent(val control: PromptControl) : Message
@Serializable @SerialName("SCRIPT") data class ScriptEvent(val script: ScriptPayload) : Message
@Serializable @SerialName("CURSOR") data class CursorEvent(val cursor: PromptCursor) : Message

/** First message after every (re)connection, in both directions: brings the other phone up to date. */
@Serializable @SerialName("SNAPSHOT")
data class Snapshot(
    val scriptId: String? = null,
    val scriptVersion: Long = 0,
    val cursor: PromptCursor? = null,
    val camera: CameraStatus? = null,
    val recording: RecordingStatus? = null,
    val control: PromptControl? = null,
) : Message

/** Sent when a [Snapshot] names a script this phone does not have. */
@Serializable @SerialName("REQUEST_SCRIPT") data object RequestScript : Message

@Serializable @SerialName("RTC_OFFER") data class RtcOffer(val streamId: String, val sdp: String) : Message
@Serializable @SerialName("RTC_ANSWER") data class RtcAnswer(val streamId: String, val sdp: String) : Message
@Serializable @SerialName("RTC_ICE")
data class RtcIce(val streamId: String, val sdpMid: String, val sdpMLineIndex: Int, val candidate: String) : Message

/** The secondary no longer shows the monitor, so the primary can stop encoding it. */
@Serializable @SerialName("RTC_CLOSE") data class RtcClose(val streamId: String) : Message

/**
 * Whether the sender listens to the speaker ([active]) and still understands the script
 * ([following]). The primary listens itself whenever the secondary does not follow.
 */
@Serializable @SerialName("VOICE_LISTENING") data class VoiceListening(val active: Boolean = false, val following: Boolean = false) : Message

/** Lets the secondary come back after a network loss or restart without pairing again. Encrypted in transit. */
@Serializable @SerialName("RESUME_TICKET")
data class ResumeTicket(val secret: String, val expiresAt: Long) : Message {
    override fun toString() = "ResumeTicket(expiresAt=$expiresAt)"
}

@Serializable @SerialName("PING") data class Ping(val sentAt: Long) : Message
@Serializable @SerialName("PONG") data class Pong(val sentAt: Long) : Message

@Serializable
enum class ByeReason { USER, REPLACED, SESSION_ENDED }
/** Deliberate end of the session: the receiver must not try to reconnect. */
@Serializable @SerialName("BYE") data class Bye(val reason: ByeReason) : Message
