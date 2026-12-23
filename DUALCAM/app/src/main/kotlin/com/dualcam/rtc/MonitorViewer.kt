package com.dualcam.rtc

import com.dualcam.core.protocol.Message
import com.dualcam.core.protocol.RtcAnswer
import com.dualcam.core.protocol.RtcIce
import com.dualcam.core.protocol.RtcOffer
import com.dualcam.di.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.RTCStatsReport
import org.webrtc.RtpTransceiver
import org.webrtc.SessionDescription
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

sealed interface MonitorState {
    data object Idle : MonitorState
    data object Connecting : MonitorState
    data class Live(val width: Int = 0, val height: Int = 0, val fps: Int = 0, val lossPercent: Float = 0f, val roundTripMs: Int? = null) : MonitorState
    /** The picture stopped or never arrived. The session asks for a new stream. */
    data object Lost : MonitorState
}

/** Receives the live picture of the primary phone. */
@Singleton
class MonitorViewer @Inject constructor(
    val rtc: RtcEnvironment,
    @AppScope private val scope: CoroutineScope,
) {
    private class Stream(val id: String) {
        var connection: PeerConnection? = null
        var answered = false
        @Volatile var connected = false
        val early = ArrayList<IceCandidate>()
        var track: VideoTrack? = null
        var watch: Job? = null
        val frames = AtomicLong()
    }

    private val _state = MutableStateFlow<MonitorState>(MonitorState.Idle)
    val state: StateFlow<MonitorState> = _state.asStateFlow()

    private var stream: Stream? = null
    @Volatile private var output: VideoSink? = null

    /** Renderer of the visible screen, or null. The stream itself does not depend on it. */
    fun setOutput(sink: VideoSink?) { output = sink }

    /** Announces that a stream with this id was requested. */
    suspend fun expect(streamId: String) = withContext(rtc.dispatcher) {
        closeStream()
        runCatching { rtc.factory } // loading it takes a moment, which must not count as a missing picture
        stream = Stream(streamId).also { s -> s.watch = scope.launch(rtc.dispatcher) { watch(s) } }
        _state.value = MonitorState.Connecting
    }

    fun onOffer(m: RtcOffer, send: (Message) -> Unit) = rtcLaunch {
        val s = stream?.takeIf { it.id == m.streamId && it.connection == null } ?: return@rtcLaunch
        val connection = rtc.factory.createPeerConnection(rtc.configuration(), object : ConnectionObserver() {
            override fun onIceCandidate(c: IceCandidate) = send(RtcIce(m.streamId, c.sdpMid, c.sdpMLineIndex, c.sdp))
            override fun onTrack(t: RtpTransceiver) {
                val track = t.receiver.track() as? VideoTrack ?: return
                s.track = track
                track.addSink { frame -> s.frames.incrementAndGet(); output?.onFrame(frame) }
            }
            override fun onConnectionChange(c: PeerConnection.PeerConnectionState) {
                if (c == PeerConnection.PeerConnectionState.CONNECTED) s.connected = true
                if (c == PeerConnection.PeerConnectionState.FAILED) rtcLaunch { lose(s) }
            }
        }) ?: return@rtcLaunch lose(s)
        s.connection = connection
        connection.apply(local = false, SessionDescription(SessionDescription.Type.OFFER, m.sdp))
        val answer = connection.create(offer = false)
        connection.apply(local = true, answer)
        s.answered = true
        send(RtcAnswer(m.streamId, answer.description))
        s.early.forEach { connection.addIceCandidate(it) }
        s.early.clear()
    }

    fun onIce(m: RtcIce) = rtcLaunch {
        val s = stream?.takeIf { it.id == m.streamId } ?: return@rtcLaunch
        val c = IceCandidate(m.sdpMid, m.sdpMLineIndex, m.candidate)
        if (s.answered) s.connection?.addIceCandidate(c) else if (s.early.size < 64) s.early += c
    }

    fun stop() = rtcLaunch { closeStream(); _state.value = MonitorState.Idle }

    private fun rtcLaunch(block: suspend () -> Unit) {
        scope.launch(rtc.dispatcher) {
            runCatching { block() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else stream?.let(::lose) }
        }
    }

    private fun lose(s: Stream) {
        if (stream !== s) return
        closeStream()
        _state.value = MonitorState.Lost
    }

    private fun closeStream() {
        val s = stream ?: return
        stream = null
        s.watch?.cancel()
        s.connection?.dispose()
    }

    /** Detects a frozen picture and measures the quality. */
    private suspend fun watch(s: Stream) {
        var seen = 0L
        var idle = 0
        var connected = false
        var lost = 0L
        var received = 0L
        while (true) {
            delay(1_000)
            if (stream !== s) return
            val n = s.frames.get()
            idle = if (n == seen && s.connected == connected) idle + 1 else 0
            connected = s.connected
            val fps = (n - seen).toInt()
            seen = n
            if (idle >= if (!connected) CONNECT_S else if (n == 0L) FIRST_FRAME_S else FROZEN_S) return lose(s)
            if (n == 0L) continue
            s.connection?.getStats { report ->
                scope.launch(rtc.dispatcher) {
                    if (stream !== s) return@launch
                    val video = report.statsMap.values.firstOrNull { it.type == "inbound-rtp" }?.members.orEmpty()
                    val l = (video["packetsLost"] as? Number)?.toLong() ?: 0
                    val r = (video["packetsReceived"] as? Number)?.toLong() ?: 0
                    val total = (l - lost) + (r - received)
                    val loss = if (total > 0) ((l - lost) * 100f / total).coerceIn(0f, 100f) else 0f
                    lost = l; received = r
                    _state.value = MonitorState.Live(
                        width = (video["frameWidth"] as? Number)?.toInt() ?: 0,
                        height = (video["frameHeight"] as? Number)?.toInt() ?: 0,
                        fps = fps, lossPercent = loss, roundTripMs = roundTrip(report),
                    )
                }
            }
        }
    }

    private fun roundTrip(r: RTCStatsReport): Int? = r.statsMap.values
        .filter { it.type == "candidate-pair" && it.members["nominated"] == true }
        .firstNotNullOfOrNull { (it.members["currentRoundTripTime"] as? Number)?.toDouble() }
        ?.let { (it * 1000).toInt() }

    private companion object {
        const val CONNECT_S = 20
        const val FIRST_FRAME_S = 10
        const val FROZEN_S = 4
    }
}
