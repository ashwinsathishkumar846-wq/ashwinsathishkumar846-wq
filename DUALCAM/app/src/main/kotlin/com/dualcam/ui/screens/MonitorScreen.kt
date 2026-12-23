package com.dualcam.ui.screens

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dualcam.core.camera.FocusMode
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.TrackingStatus
import com.dualcam.core.protocol.SetFocus
import com.dualcam.core.protocol.SetPromptMode
import com.dualcam.core.session.EndReason
import com.dualcam.core.session.LinkState
import com.dualcam.core.speech.SpeechEngineState
import com.dualcam.rtc.MonitorState
import com.dualcam.rtc.MonitorViewer
import com.dualcam.secondary.RemoteRecording
import com.dualcam.secondary.SyncState
import com.dualcam.secondary.VoiceStatus
import com.dualcam.ui.CaptureConsole
import com.dualcam.ui.Chip
import com.dualcam.ui.ConsoleActions
import com.dualcam.ui.ConsoleState
import com.dualcam.ui.Palette
import com.dualcam.ui.PrimaryButton
import com.dualcam.ui.QuietButton
import com.dualcam.ui.SecondaryViewModel
import com.dualcam.ui.Toasts
import com.dualcam.ui.glass
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

@Composable
fun MonitorScreen(onScripts: () -> Unit, onModels: () -> Unit, onPair: () -> Unit, onLeave: () -> Unit, vm: SecondaryViewModel = hiltViewModel()) {
    val s = vm.session
    val link by s.link.collectAsStateWithLifecycle()
    val camera by s.camera.collectAsStateWithLifecycle()
    val recording by s.recording.collectAsStateWithLifecycle()
    val prompter by s.prompter.state.collectAsStateWithLifecycle()
    val control by s.control.collectAsStateWithLifecycle()
    val pending by s.pending.collectAsStateWithLifecycle()
    val monitor by s.monitor.state.collectAsStateWithLifecycle()
    val speech by s.speech.state.collectAsStateWithLifecycle()
    val voice by s.voice.collectAsStateWithLifecycle()
    val sync by s.sync.collectAsStateWithLifecycle()
    val roundTrip by s.roundTripMs.collectAsStateWithLifecycle()
    val style by vm.style.collectAsStateWithLifecycle()
    var confirmLeave by remember { mutableStateOf(false) }
    val online = link is LinkState.Connected

    CaptureWindow(rotateFreely = false)
    LifecycleStartEffect(Unit) {
        s.prepare()
        s.setVisible(true)
        onStopOrDispose { s.setVisible(false) }
    }
    BackHandler { confirmLeave = true }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { s.restartVoice() }

    Box(Modifier.fillMaxSize()) {
        CaptureConsole(
            state = ConsoleState(camera, recording.status.phase, elapsed(recording), recording.status.withAudio, prompter, control, style, pending, online),
            actions = ConsoleActions(s::perform, s::slide, s::moveTo, vm::setStyle, onScripts, back = { confirmLeave = true }),
            status = { QualityChip(online, monitor, roundTrip) },
            notice = {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!prompter.index.isEmpty) {
                        SyncChip(sync)
                        if (control.mode == PromptMode.VOICE) VoiceChip(speech, voice, control.running)
                    }
                }
                val failed = (speech as? SpeechEngineState.Failed)?.takeIf { control.mode == PromptMode.VOICE && control.running && !prompter.index.isEmpty }
                failed?.let { f ->
                    VoiceProblem(
                        f.detail,
                        when (f.reason) { SpeechEngineState.Reason.MODEL_MISSING, SpeechEngineState.Reason.MODEL_INVALID -> "Voice models" to onModels
                            SpeechEngineState.Reason.PERMISSION -> "Allow microphone" to { microphone.launch(android.Manifest.permission.RECORD_AUDIO) }
                            else -> "Try again" to s::restartVoice },
                        if (online) ({ s.perform(SetPromptMode(PromptMode.MANUAL)) }) else null,
                    )
                }
                if (online) camera.problem?.let { CameraProblem(it, null) }
            },
        ) {
            LivePicture(s.monitor, monitor, onFocus = { x, y -> if (online && FocusMode.POINT in camera.capabilities.focusModes) s.perform(SetFocus(FocusMode.POINT, x, y)) })
            LinkOverlay(link, monitor, camera.ready, recording.status.phase, s::retry, onPair)
        }
        Toasts(s.messages, Modifier.align(Alignment.BottomCenter).padding(bottom = 170.dp))
    }
    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text("Disconnect from the primary phone?") },
        text = { Text(if (recording.status.isActive) "The recording continues on the primary phone. You need to stop it there." else "You need to pair again to come back.", color = Palette.dim) },
        confirmButton = { TextButton({ confirmLeave = false; s.disconnect(); onLeave() }) { Text("Disconnect", color = Palette.amber) } },
        dismissButton = { TextButton({ confirmLeave = false }) { Text("Stay", color = Palette.text) } },
        containerColor = Palette.charcoal,
    )
}

/** Continues the timer between the status messages of the primary, and only while it records. */
@Composable
private fun elapsed(r: RemoteRecording): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val live = r.status.phase == RecordingPhase.RECORDING
    LaunchedEffect(live) { while (live) { now = SystemClock.elapsedRealtime(); delay(100) } }
    return r.status.elapsedMs + if (live) (now - r.receivedAt).coerceIn(0, 10_000) else 0
}

@Composable
private fun QualityChip(online: Boolean, m: MonitorState, roundTrip: Int?) {
    val live = m as? MonitorState.Live
    val delay = live?.roundTripMs ?: roundTrip
    val (text, color) = when {
        !online -> "Offline" to Palette.tally
        live == null -> "Connected" to Palette.amber
        live.lossPercent > 5 || (delay ?: 0) > 150 || live.fps in 1..9 -> "Weak  ${live.fps} fps" to Palette.tally
        live.lossPercent > 1 || (delay ?: 0) > 60 || live.fps < 18 -> "Fair  ${live.fps} fps" to Palette.amber
        else -> "Good  ${live.fps} fps" to Palette.good
    }
    Chip(text, Modifier.semantics { contentDescription = "Connection quality: $text" + (delay?.let { ", delay $it milliseconds" } ?: "") }, dot = color)
}

@Composable
private fun SyncChip(s: SyncState) {
    var shown by remember { mutableStateOf(s) }
    // Confirmations take a few milliseconds. Only a real delay is worth showing.
    LaunchedEffect(s) { if (s == SyncState.SYNCING) delay(400); shown = s }
    when (shown) {
        SyncState.SYNCED -> Chip("Script synced", dot = Palette.good)
        SyncState.SYNCING -> Chip("Syncing script", dot = Palette.amber)
        SyncState.OFFLINE -> Chip("Script on this phone only", dot = Color(0x66FFFFFF))
    }
}

@Composable
private fun VoiceChip(e: SpeechEngineState, v: VoiceStatus, running: Boolean) {
    val (text, color) = when {
        !running -> "Voice paused" to Color(0x66FFFFFF)
        e is SpeechEngineState.Failed -> "Voice off" to Palette.tally
        e !is SpeechEngineState.Listening -> "Preparing voice" to Palette.amber
        v.tracking == TrackingStatus.FOLLOWING && v.confidence >= 0.4f -> "Following you" to Palette.good
        v.tracking == TrackingStatus.FINISHED -> "End of script" to Palette.good
        v.tracking == TrackingStatus.WAITING -> "Listening" to Palette.good
        else -> "Waiting for the script" to Palette.amber
    }
    Chip(text, dot = color)
}

@Composable
private fun VoiceProblem(text: String, fix: Pair<String, () -> Unit>, onManual: (() -> Unit)?) {
    Column(Modifier.padding(top = 8.dp).fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(fix.first, fix.second)
            onManual?.let { QuietButton("Scroll by hand", it) }
        }
    }
}

/** Draws the stream of the primary. Tapping it focuses the primary's camera on that point. */
@Composable
private fun LivePicture(viewer: MonitorViewer, state: MonitorState, onFocus: (Float, Float) -> Unit) {
    var picture by remember { mutableStateOf(IntSize.Zero) }
    var ring by remember { mutableStateOf<Offset?>(null) }
    val focus by rememberUpdatedState(onFocus)
    AndroidView(
        modifier = Modifier.fillMaxSize().semantics { contentDescription = "Live picture of the primary camera" }.pointerInput(Unit) {
            detectTapGestures { p ->
                pictureAt(p, size, picture)?.let { (x, y) -> ring = p; focus(x, y) }
            }
        },
        factory = { context ->
            SurfaceViewRenderer(context).apply {
                init(viewer.rtc.egl.eglBaseContext, object : RendererCommon.RendererEvents {
                    override fun onFirstFrameRendered() = Unit
                    override fun onFrameResolutionChanged(w: Int, h: Int, rotation: Int) {
                        post { picture = if (rotation % 180 == 0) IntSize(w, h) else IntSize(h, w) }
                    }
                })
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                viewer.setOutput(this)
            }
        },
        onRelease = { viewer.setOutput(null); it.release() },
    )
    // An old picture must never look like a live one.
    if (state !is MonitorState.Live) Box(Modifier.fillMaxSize().background(Color.Black))
    FocusRing(ring) { ring = null }
}

/** Position inside the fitted picture as 0..1, or null when the tap was on the black border. */
internal fun pictureAt(p: Offset, view: IntSize, picture: IntSize): Pair<Float, Float>? {
    if (picture.width == 0 || picture.height == 0) return null
    val scale = minOf(view.width / picture.width.toFloat(), view.height / picture.height.toFloat())
    val x = (p.x - (view.width - picture.width * scale) / 2) / (picture.width * scale)
    val y = (p.y - (view.height - picture.height * scale) / 2) / (picture.height * scale)
    return if (x in 0f..1f && y in 0f..1f) x to y else null
}

@Composable
private fun BoxScope.LinkOverlay(link: LinkState, monitor: MonitorState, cameraReady: Boolean, phase: RecordingPhase, onRetry: () -> Unit, onPair: () -> Unit) {
    if (link is LinkState.Connected && monitor is MonitorState.Live) return
    Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        when (link) {
            is LinkState.Ended, LinkState.Idle -> {
                Text(if (link is LinkState.Ended) endMessage(link.reason) else "Not connected", style = MaterialTheme.typography.titleMedium)
                PrimaryButton("Pair again", onPair)
            }
            is LinkState.Connected -> {
                CircularProgressIndicator()
                Text(if (cameraReady) "Waiting for the picture" else "Waiting for the camera of the primary phone", style = MaterialTheme.typography.bodyLarge)
            }
            else -> {
                CircularProgressIndicator()
                Text("Reconnecting to the primary phone", style = MaterialTheme.typography.titleMedium)
                if (phase != RecordingPhase.IDLE) Text("The recording continues there.", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
                QuietButton("Try now", onRetry)
            }
        }
    }
}

fun endMessage(r: EndReason): String = when (r) {
    EndReason.USER -> "Disconnected"
    EndReason.ENDED_BY_PRIMARY -> "The primary phone ended the session."
    EndReason.REPLACED -> "Another phone took over the control."
    EndReason.NOT_AUTHORISED -> "The code is wrong or was already used. Use the code the primary phone shows now."
    EndReason.LOCKED -> "Too many wrong codes. Wait 30 seconds, then use the new code."
    EndReason.VERSION -> "The phones run different DUALCAM versions. Install the same version on both."
    EndReason.UNREACHABLE -> "The primary phone cannot be reached. Check that both phones are on the same Wi-Fi or hotspot."
}
