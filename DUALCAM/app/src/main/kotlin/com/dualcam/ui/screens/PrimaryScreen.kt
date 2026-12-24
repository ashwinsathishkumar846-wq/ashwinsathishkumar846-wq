package com.dualcam.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dualcam.core.pairing.QrCodes
import com.dualcam.net.Hotspot
import com.dualcam.net.HotspotState
import com.dualcam.primary.PairingInfo
import com.dualcam.ui.Asks
import com.dualcam.ui.CaptureConsole
import com.dualcam.ui.Chip
import com.dualcam.ui.ConsoleActions
import com.dualcam.ui.ConsoleState
import com.dualcam.ui.Icons
import com.dualcam.ui.Palette
import com.dualcam.ui.PermissionGate
import com.dualcam.ui.PrimaryButton
import com.dualcam.ui.PrimaryViewModel
import com.dualcam.ui.QuietButton
import com.dualcam.ui.RoundIcon
import com.dualcam.ui.Toasts
import com.dualcam.ui.glass
import kotlinx.coroutines.delay

@Composable
fun PrimaryScreen(onScripts: () -> Unit, onModels: () -> Unit, onLeave: () -> Unit, vm: PrimaryViewModel = hiltViewModel()) =
    PermissionGate("Primary camera", listOf(Asks.camera, Asks.sound, Asks.network, Asks.notifications), onLeave) {
        val running by vm.session.running.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { vm.open() }
        CaptureWindow(rotateFreely = true)
        if (running) Running(vm, onScripts, onModels, onLeave) else Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }

@Composable
private fun Running(vm: PrimaryViewModel, onScripts: () -> Unit, onModels: () -> Unit, onLeave: () -> Unit) {
    val s = vm.session
    val camera by s.camera.status.collectAsStateWithLifecycle()
    val recording by s.camera.recording.collectAsStateWithLifecycle()
    val prompter by s.prompter.state.collectAsStateWithLifecycle()
    val control by s.control.collectAsStateWithLifecycle()
    val peer by s.peer.collectAsStateWithLifecycle()
    val pairing by s.pairing.collectAsStateWithLifecycle()
    val peerVoice by s.peerVoice.collectAsStateWithLifecycle()
    val hotspot by s.hotspot.state.collectAsStateWithLifecycle()
    val style by vm.style.collectAsStateWithLifecycle()
    var showPairing by rememberSaveable { mutableStateOf(true) }
    var confirmLeave by remember { mutableStateOf(false) }
    LaunchedEffect(peer) { if (peer != null) showPairing = false }
    BackHandler { if (showPairing) showPairing = false else confirmLeave = true }

    Box(Modifier.fillMaxSize()) {
        CaptureConsole(
            state = ConsoleState(camera, recording.phase, recording.elapsedMs, recording.withAudio, prompter, control, style),
            actions = ConsoleActions(s::perform, s::perform, s::moveTo, vm::setStyle, onScripts, back = { confirmLeave = true }),
            status = {
                val p = peer
                if (p != null) Chip(p.name, Modifier.widthIn(max = 150.dp), dot = Palette.good, onClick = { showPairing = true })
                else Chip("Pair", icon = Icons.Phones, onClick = { showPairing = true })
            },
            notice = {
                if (!prompter.index.isEmpty) VoicePanel(s.follower, control, otherListens = peerVoice.active, otherName = "Second phone", canControl = true, perform = s::perform, onModels = onModels)
                camera.problem?.let { CameraProblem(it, s::reopenCamera) }
            },
        ) { LocalPreview(vm) }
        if (showPairing) PairingSheet(pairing, hotspot, peer?.name, s.hotspot::start, s.hotspot::stop, s::renewCode, s::disconnectPeer) { showPairing = false }
        Toasts(s.messages, Modifier.align(Alignment.BottomCenter).padding(bottom = 170.dp))
    }
    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text(if (recording.isActive) "Stop recording and leave?" else "End this session?") },
        text = { Text(if (recording.isActive) "The video is saved first." else "The camera closes and the second phone is disconnected.", color = Palette.dim) },
        confirmButton = {
            TextButton({
                confirmLeave = false
                vm.leave(onLeave)
            }) { Text(if (recording.isActive) "Stop and leave" else "End session", color = Palette.amber) }
        },
        dismissButton = { TextButton({ confirmLeave = false }) { Text("Stay", color = Palette.text) } },
        containerColor = Palette.charcoal,
    )
}

@Composable
fun CameraProblem(text: String, onRetry: (() -> Unit)?) {
    Column(Modifier.padding(top = 10.dp).fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        onRetry?.let { QuietButton("Try again", it, icon = Icons.Refresh) }
    }
}

/** The camera's own preview. The view belongs to the session and is only shown here. */
@SuppressLint("ClickableViewAccessibility") // tapping a point has no accessible equivalent; the focus panel does the same
@Composable
private fun LocalPreview(vm: PrimaryViewModel) {
    var focus by remember { mutableStateOf<Offset?>(null) }
    val view = vm.session.camera.previewView
    AndroidView(
        modifier = Modifier.fillMaxSize().semantics { contentDescription = "Camera preview" },
        factory = { FrameLayout(it) },
        update = { frame ->
            if (view.parent !== frame) {
                (view.parent as? ViewGroup)?.removeView(view)
                frame.addView(view)
            }
            view.setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_UP) {
                    focus = Offset(e.x, e.y)
                    vm.session.focusAt(view.meteringPointFactory.createPoint(e.x, e.y))
                    v.performClick()
                }
                true
            }
        },
        onRelease = { it.removeAllViews() },
    )
    FocusRing(focus) { focus = null }
}

@Composable
fun FocusRing(at: Offset?, onDone: () -> Unit) {
    if (at == null) return
    LaunchedEffect(at) { delay(1_100); onDone() }
    Canvas(Modifier.fillMaxSize()) {
        val r = 34.dp.toPx()
        drawRoundRect(Palette.amber, Offset(at.x - r, at.y - r), Size(2 * r, 2 * r), androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()), style = Stroke(1.6.dp.toPx()))
    }
}

/** Full screen, awake and, on the tripod phone, turning with the phone even when rotation is locked. */
@Composable
fun CaptureWindow(rotateFreely: Boolean) {
    val view = LocalView.current
    val activity = LocalActivity.current ?: return
    DisposableEffect(Unit) {
        val bars = WindowCompat.getInsetsController(activity.window, view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        view.keepScreenOn = true
        val before = activity.requestedOrientation
        if (rotateFreely) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            view.keepScreenOn = false
            if (rotateFreely) activity.requestedOrientation = before
        }
    }
}

@Composable
fun PairingSheet(info: PairingInfo?, hotspot: HotspotState, peer: String?, onHotspot: () -> Unit, onHotspotOff: () -> Unit, onRenew: () -> Unit, onDisconnect: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onHotspot() }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xEB08090B)).clickable(interactionSource = null, indication = null) {}) {
        val wide = maxWidth > maxHeight
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pair the second phone", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                RoundIcon(Icons.Close, "Close", onClose)
            }
            val code: @Composable () -> Unit = {
                val link = info?.link
                if (peer != null) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("$peer is connected.", style = MaterialTheme.typography.bodyLarge)
                    QuietButton("Disconnect $peer", onDisconnect, danger = true)
                } else if (link != null) QrCode(link.encode(), Modifier.size(if (wide) 210.dp else 264.dp))
                else Text("This phone is not on a Wi-Fi network. Join one, or create a hotspot below.", style = MaterialTheme.typography.bodyLarge)
            }
            val details: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (peer == null) {
                        Text("On the other phone, open DUALCAM, choose Secondary controller and scan this code. Both phones need the same Wi-Fi or this phone's hotspot.", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
                        info?.let {
                            Text("Or type this code", style = MaterialTheme.typography.labelMedium, color = Palette.dim)
                            Text(it.manualCode.chunked(4).joinToString(" "), style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 0.14.em, fontSize = 27.sp))
                            it.link?.let { l -> Text("Address ${l.hosts.first()}   Port ${l.port}", style = MaterialTheme.typography.bodyMedium, color = Palette.dim) }
                        }
                        QuietButton("New code", onRenew, icon = Icons.Refresh)
                    }
                    HotspotPart(hotspot, { ask.launch(if (Build.VERSION.SDK_INT >= 33) arrayOf(permission) else arrayOf(permission, Manifest.permission.ACCESS_COARSE_LOCATION)) }, onHotspotOff) { Hotspot.openSystemSettings(context) }
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) { code(); Box(Modifier.weight(1f)) { details() } }
            else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) { code(); details() }
        }
    }
}

@Composable
private fun HotspotPart(state: HotspotState, onStart: () -> Unit, onStop: () -> Unit, onSystem: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("No Wi-Fi here?", style = MaterialTheme.typography.titleMedium)
        when (state) {
            is HotspotState.On -> {
                Text("The hotspot ${state.ssid} is on. The code above also lets the other phone join it.", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
                QuietButton("Turn hotspot off", onStop)
            }
            HotspotState.Starting -> Text("Starting the hotspot…", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
            else -> {
                Text((state as? HotspotState.Failed)?.message ?: "This phone can create its own network for the two phones.", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
                PrimaryButton("Create hotspot", onStart, icon = Icons.Wifi)
                QuietButton("Use the system hotspot", onSystem)
                if (state is HotspotState.Failed) Text("Turn the hotspot on in the system settings, connect the other phone to it, then come back. The code updates by itself.", style = MaterialTheme.typography.bodySmall, color = Palette.dim)
            }
        }
    }
}

/** Dark on light with a quiet zone, which every scanner can read. */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val m = remember(text) { QrCodes.encode(text) }
    Canvas(modifier.clip(RoundedCornerShape(18.dp)).background(Color.White).semantics { contentDescription = "Pairing code" }) {
        val quiet = 4
        val cell = size.width / (m.size + 2 * quiet)
        for (y in 0 until m.size) for (x in 0 until m.size) if (m[x, y]) drawRect(Color.Black, Offset((x + quiet) * cell, (y + quiet) * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}
