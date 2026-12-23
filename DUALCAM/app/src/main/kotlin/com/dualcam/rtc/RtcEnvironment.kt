package com.dualcam.rtc

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.HardwareVideoEncoderFactory
import org.webrtc.IceCandidate
import org.webrtc.Logging
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.DataChannel
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Process-wide WebRTC objects, created on first use. */
@Singleton
class RtcEnvironment @Inject constructor(@ApplicationContext private val context: Context) {
    /** All calls into peer connections happen here, never on the main thread. */
    val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "rtc") }.asCoroutineDispatcher()

    val egl: EglBase by lazy { EglBase.create() }

    val hardwareH264: Boolean by lazy {
        HardwareVideoEncoderFactory(egl.eglBaseContext, true, false).supportedCodecs.any { it.name.equals("H264", ignoreCase = true) }
    }

    val factory: PeerConnectionFactory by lazy {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
        // WebRTC would otherwise write connection credentials and addresses to the system log. An
        // injected logger does not stop that, and this call is not allowed together with one.
        Logging.enableLogToDebugOutput(Logging.Severity.LS_NONE)
        PeerConnectionFactory.builder()
            // Sockets follow the network DUALCAM is routed to. A hotspot of this phone is not a
            // "network" for Android's monitor, which would otherwise hide it.
            .setOptions(PeerConnectionFactory.Options().apply { disableNetworkMonitor = true })
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, false))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    /** No STUN or TURN: both phones are on the same local network and nothing leaves it. */
    fun configuration() = PeerConnection.RTCConfiguration(emptyList()).apply {
        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
        bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
        rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
    }
}

internal open class ConnectionObserver : PeerConnection.Observer {
    override fun onSignalingChange(s: PeerConnection.SignalingState?) = Unit
    override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) = Unit
    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
    override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) = Unit
    override fun onIceCandidate(c: IceCandidate) = Unit
    override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) = Unit
    override fun onAddStream(s: MediaStream?) = Unit
    override fun onRemoveStream(s: MediaStream?) = Unit
    override fun onDataChannel(c: DataChannel?) = Unit
    override fun onRenegotiationNeeded() = Unit
    override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) = Unit
}

private abstract class Sdp : SdpObserver {
    override fun onCreateSuccess(d: SessionDescription) = Unit
    override fun onSetSuccess() = Unit
    override fun onCreateFailure(e: String?) = Unit
    override fun onSetFailure(e: String?) = Unit
}

internal class RtcException(message: String) : Exception(message)

internal suspend fun PeerConnection.create(offer: Boolean): SessionDescription = suspendCancellableCoroutine { c ->
    val o = object : Sdp() {
        override fun onCreateSuccess(d: SessionDescription) = c.resume(d)
        override fun onCreateFailure(e: String?) = c.resumeWithException(RtcException("description"))
    }
    if (offer) createOffer(o, MediaConstraints()) else createAnswer(o, MediaConstraints())
}

internal suspend fun PeerConnection.apply(local: Boolean, d: SessionDescription): Unit = suspendCancellableCoroutine { c ->
    val o = object : Sdp() {
        override fun onSetSuccess() = c.resume(Unit)
        override fun onSetFailure(e: String?) = c.resumeWithException(RtcException("negotiation"))
    }
    if (local) setLocalDescription(o, d) else setRemoteDescription(o, d)
}
