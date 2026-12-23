package com.dualcam.rtc

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.dualcam.core.camera.MonitorProfile
import com.dualcam.core.camera.PlaneCopier
import com.dualcam.core.protocol.Message
import com.dualcam.core.protocol.RtcAnswer
import com.dualcam.core.protocol.RtcIce
import com.dualcam.core.protocol.RtcOffer
import com.dualcam.di.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.RtpParameters
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SessionDescription
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sends the camera picture to the secondary phone. Takes frames from the camera session that also
 * records; it never opens the camera and never touches the recording.
 */
@Singleton
class MonitorPublisher @Inject constructor(
    private val rtc: RtcEnvironment,
    @AppScope private val scope: CoroutineScope,
) : ImageAnalysis.Analyzer {

    private class Stream(val id: String, val connection: PeerConnection, val source: VideoSource, val track: VideoTrack, val sender: RtpSender) {
        var answered = false
        val early = ArrayList<IceCandidate>()
        var watch: Job? = null
    }

    // Used on the rtc thread only.
    private var stream: Stream? = null
    private var profile = MonitorProfile(1280, 720, 30, 3500)
    /** Set when the hardware H.264 encoder produced nothing, which happens on some phones during 4K recording. */
    private var avoidH264 = false

    /** Read by the camera thread. Null while nobody is watching, so that frames cost nothing. */
    @Volatile private var target: VideoSource? = null
    @Volatile private var minFrameGapNs = 0L

    /** Loads WebRTC ahead of time, so that the first picture appears quickly. */
    fun prepare() = rtcLaunch { rtc.factory }

    fun start(streamId: String, send: (Message) -> Unit) = rtcLaunch {
        closeStream()
        val factory = rtc.factory
        val connection = factory.createPeerConnection(rtc.configuration(), object : ConnectionObserver() {
            override fun onIceCandidate(c: IceCandidate) = send(RtcIce(streamId, c.sdpMid, c.sdpMLineIndex, c.sdp))
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState) {
                if (s == PeerConnection.PeerConnectionState.FAILED) rtcLaunch { if (stream?.id == streamId) closeStream() }
            }
        }) ?: return@rtcLaunch
        val source = factory.createVideoSource(false)
        val track = factory.createVideoTrack("camera", source)
        val transceiver = connection.addTransceiver(track, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("dualcam")))
        preferCodecs(transceiver)
        val s = Stream(streamId, connection, source, track, transceiver.sender)
        stream = s
        applyProfile(s)
        val offer = connection.create(offer = true)
        connection.apply(local = true, offer)
        source.capturerObserver.onCapturerStarted(true)
        target = source
        send(RtcOffer(streamId, offer.description))
        s.watch = scope.launch(rtc.dispatcher) { watchEncoder(s) }
    }

    fun onAnswer(m: RtcAnswer) = rtcLaunch {
        val s = stream?.takeIf { it.id == m.streamId && !it.answered } ?: return@rtcLaunch
        s.connection.apply(local = false, SessionDescription(SessionDescription.Type.ANSWER, m.sdp))
        s.answered = true
        s.early.forEach { s.connection.addIceCandidate(it) }
        s.early.clear()
        applyProfile(s)
    }

    fun onIce(m: RtcIce) = rtcLaunch {
        val s = stream?.takeIf { it.id == m.streamId } ?: return@rtcLaunch
        val c = IceCandidate(m.sdpMid, m.sdpMLineIndex, m.candidate)
        if (s.answered) s.connection.addIceCandidate(c) else if (s.early.size < 64) s.early += c
    }

    fun setProfile(p: MonitorProfile) = rtcLaunch {
        if (p == profile) return@rtcLaunch
        profile = p
        stream?.let(::applyProfile)
    }

    /** @param streamId stops only this stream, or whichever is running when null. */
    fun stop(streamId: String? = null) = rtcLaunch { if (streamId == null || stream?.id == streamId) closeStream() }

    private fun rtcLaunch(block: suspend () -> Unit) {
        scope.launch(rtc.dispatcher) {
            // A failed attempt is replaced: the secondary asks again when no picture arrives.
            runCatching { block() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else closeStream() }
        }
    }

    private fun closeStream() {
        target = null
        val s = stream ?: return
        stream = null
        s.watch?.cancel()
        s.connection.dispose()
        s.track.dispose()
        s.source.dispose()
    }

    private fun applyProfile(s: Stream) {
        val p = profile
        s.source.adaptOutputFormat(p.width, p.height, p.height, p.width, p.fps)
        minFrameGapNs = 1_000_000_000L / p.fps * 8 / 10
        val parameters = s.sender.parameters
        parameters.encodings.forEach { it.maxBitrateBps = p.maxBitrateKbps * 1000; it.maxFramerate = p.fps }
        // On a weak link both sharpness and motion give a little, instead of one of them collapsing.
        parameters.degradationPreference = RtpParameters.DegradationPreference.BALANCED
        s.sender.parameters = parameters
        s.connection.setBitrate(150_000, minOf(p.maxBitrateKbps, 1500) * 1000, p.maxBitrateKbps * 1000)
    }

    private fun preferCodecs(t: RtpTransceiver) {
        val codecs = rtc.factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs
        val h264First = rtc.hardwareH264 && !avoidH264
        t.setCodecPreferences(codecs.sortedBy { c ->
            when (c.name.uppercase()) { "H264" -> if (h264First) 0 else 2; "VP8" -> 1; else -> 3 }
        }.filter { !(avoidH264 && it.name.equals("H264", ignoreCase = true)) })
    }

    private suspend fun watchEncoder(s: Stream) {
        var silent = 0
        while (scope.isActive && stream === s) {
            delay(2_000)
            if (s.connection.connectionState() != PeerConnection.PeerConnectionState.CONNECTED) continue
            s.connection.getStats { report ->
                val encoded = report.statsMap.values.filter { it.type == "outbound-rtp" }.sumOf { (it.members["framesEncoded"] as? Number)?.toLong() ?: 0L }
                scope.launch(rtc.dispatcher) {
                    silent = if (encoded == 0L) silent + 1 else 0
                    if (silent >= 2 && stream === s && !avoidH264) {
                        avoidH264 = true
                        closeStream() // the secondary asks for a new stream, which then uses VP8
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- frames (camera thread)

    private val copier = PlaneCopier()
    private var lastFrameNs = 0L
    private val pool = ConcurrentLinkedQueue<ByteBuffer>()
    private val inFlight = AtomicInteger()

    override fun analyze(image: ImageProxy) {
        try {
            val source = target ?: return
            val now = image.imageInfo.timestamp
            if (now - lastFrameNs in 0 until minFrameGapNs || inFlight.get() >= MAX_IN_FLIGHT) return
            lastFrameNs = now
            val frame = VideoFrame(convert(image), image.imageInfo.rotationDegrees, System.nanoTime())
            try {
                source.capturerObserver.onFrameCaptured(frame)
            } finally {
                frame.release()
            }
        } catch (_: IllegalStateException) {
            // The stream was closed while this frame was on its way.
        } finally {
            image.close()
        }
    }

    private fun convert(image: ImageProxy): JavaI420Buffer {
        val w = image.width
        val h = image.height
        val cw = (w + 1) / 2
        val ch = (h + 1) / 2
        val size = w * h + 2 * cw * ch
        val memory = pool.poll()?.takeIf { it.capacity() == size } ?: ByteBuffer.allocateDirect(size)
        inFlight.incrementAndGet()
        fun plane(offset: Int, length: Int): ByteBuffer = memory.duplicate().run { position(offset); limit(offset + length); slice() }
        val y = plane(0, w * h)
        val u = plane(w * h, cw * ch)
        val v = plane(w * h + cw * ch, cw * ch)
        val p = image.planes
        copier.copy(p[0].buffer, p[0].rowStride, p[0].pixelStride, w, h, y, w)
        copier.copy(p[1].buffer, p[1].rowStride, p[1].pixelStride, cw, ch, u, cw)
        copier.copy(p[2].buffer, p[2].rowStride, p[2].pixelStride, cw, ch, v, cw)
        return JavaI420Buffer.wrap(w, h, y, w, u, cw, v, cw) {
            memory.clear()
            if (pool.size < MAX_IN_FLIGHT) pool.offer(memory)
            inFlight.decrementAndGet()
        }
    }

    private companion object { const val MAX_IN_FLIGHT = 4 }
}
