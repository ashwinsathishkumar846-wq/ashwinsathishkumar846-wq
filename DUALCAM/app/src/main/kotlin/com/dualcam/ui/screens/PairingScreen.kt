package com.dualcam.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dualcam.core.pairing.QrCodes
import com.dualcam.core.session.EndReason
import com.dualcam.core.session.LinkState
import com.dualcam.net.DiscoveredPrimary
import com.dualcam.ui.Asks
import com.dualcam.ui.Icons
import com.dualcam.ui.PairingViewModel
import com.dualcam.ui.Palette
import com.dualcam.ui.Panel
import com.dualcam.ui.PermissionGate
import com.dualcam.ui.PrimaryButton
import com.dualcam.ui.QuietButton
import com.dualcam.ui.Segmented
import com.dualcam.ui.TopBar
import com.dualcam.ui.has
import java.util.concurrent.Executors

private enum class Way { SCAN, NEARBY, ADDRESS }

@Composable
fun PairingScreen(onBack: () -> Unit, onConnected: () -> Unit, vm: PairingViewModel = hiltViewModel()) =
    PermissionGate("Secondary controller", listOf(Asks.scan, Asks.voice, Asks.network), onBack) {
        val link by vm.link.collectAsStateWithLifecycle()
        val problem by vm.problem.collectAsStateWithLifecycle()
        val joining by vm.joining.collectAsStateWithLifecycle()
        val nearby by vm.nearby.collectAsStateWithLifecycle()
        LaunchedEffect(link) { if (link is LinkState.Connected) onConnected() }
        PairingContent(link, problem, joining, nearby, vm::onCode, { d, c -> vm.connect(d.endpoints, d.sessionId, c) }, vm::connectTo, vm::cancel, vm::clearProblem, onBack)
    }

@Composable
fun PairingContent(
    link: LinkState, problem: String?, joining: Boolean, nearby: List<DiscoveredPrimary>, onCode: (String) -> Unit, onNearby: (DiscoveredPrimary, String) -> Unit,
    onAddress: (String, String, String) -> Unit, onCancel: () -> Unit, onClearProblem: () -> Unit, onBack: () -> Unit,
) {
    var way by rememberSaveable { mutableStateOf(Way.SCAN) }
    val busy = joining || link is LinkState.Connecting || link is LinkState.Reconnecting
    val message = problem ?: (link as? LinkState.Ended)?.takeIf { it.reason != EndReason.USER }?.let { endMessage(it.reason) }
    Column(Modifier.fillMaxSize().background(Palette.ink).windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        TopBar("Connect to the camera", onBack)
        Column(Modifier.widthIn(max = 560.dp).weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (busy) {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 3.dp)
                        Text(if (joining) "Joining the hotspot of the primary phone. Confirm it when Android asks." else "Connecting to the primary phone", style = MaterialTheme.typography.bodyLarge)
                    }
                    if (!joining) QuietButton("Cancel", onCancel, Modifier.fillMaxWidth())
                }
                return@Column
            }
            Segmented(listOf(Way.SCAN to "Scan", Way.NEARBY to "Nearby", Way.ADDRESS to "Address"), way, { way = it; onClearProblem() })
            message?.let { Panel { Text(it, style = MaterialTheme.typography.bodyLarge, color = Color(0xFFFFB4AE)) } }
            when (way) {
                Way.SCAN -> Scan(onCode)
                Way.NEARBY -> Nearby(nearby, onNearby)
                Way.ADDRESS -> Address(onAddress)
            }
        }
    }
}

@Composable
private fun Scan(onCode: (String) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.has(Manifest.permission.CAMERA)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    Text("Start the primary camera on the other phone and scan the code it shows.", style = MaterialTheme.typography.bodyLarge)
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(26.dp)).background(Palette.charcoal), contentAlignment = Alignment.Center) {
        if (allowed) {
            Scanner(onCode)
            Canvas(Modifier.fillMaxSize()) {
                val side = size.minDimension * 0.68f
                drawRoundRect(Palette.amber, Offset((size.width - side) / 2, (size.height - side) / 2), Size(side, side), CornerRadius(24.dp.toPx()), style = Stroke(2.5.dp.toPx()))
            }
        } else PrimaryButton("Allow the camera", { ask.launch(Manifest.permission.CAMERA) }, icon = Icons.Camera)
    }
}

/** Reads codes from this phone's camera. The camera is closed as soon as this leaves the screen. */
@Composable
private fun Scanner(onCode: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val found by rememberUpdatedState(onCode)
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val preview = remember { Preview.Builder().build() }
    val analysis = remember {
        ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(android.util.Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()).build()
    }
    LaunchedEffect(owner) {
        var last = ""
        analysis.setAnalyzer(executor) { image ->
            val text = image.use {
                val plane = it.planes[0]
                val bytes = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
                QrCodes.decode(bytes, plane.rowStride, it.width, it.height)
            }
            if (text != null && text != last) { last = text; ContextCompat.getMainExecutor(context).execute { found(text) } }
        }
        runCatching {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val selector = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
            preview.surfaceProvider = view.surfaceProvider
            provider.bindToLifecycle(owner, selector, preview, analysis)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            analysis.clearAnalyzer()
            val provider = ProcessCameraProvider.getInstance(context)
            provider.addListener({ runCatching { provider.get().unbind(preview, analysis) } }, ContextCompat.getMainExecutor(context))
            executor.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

@Composable
private fun Nearby(list: List<DiscoveredPrimary>, onConnect: (DiscoveredPrimary, String) -> Unit) {
    var chosen by remember { mutableStateOf<String?>(null) }
    var code by rememberSaveable { mutableStateOf("") }
    if (list.isEmpty()) {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 3.dp)
                Text("Looking for primary phones", style = MaterialTheme.typography.bodyLarge)
            }
            Text("Both phones must be on the same Wi-Fi or on the primary phone's hotspot. Some guest networks keep phones apart; use the hotspot there.", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
        }
        return
    }
    list.forEach { d ->
        Panel(Modifier.clickable(enabled = d.compatible, role = Role.Button) { chosen = d.sessionId }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(Icons.Camera, null, Modifier.size(24.dp), tint = Palette.amber)
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.titleMedium)
                    Text(if (d.compatible) d.endpoints.first().host else "Runs a different DUALCAM version", style = MaterialTheme.typography.bodySmall, color = Palette.dim)
                }
            }
            if (chosen == d.sessionId || list.size == 1 && d.compatible) {
                CodeField(code) { code = it }
                PrimaryButton("Connect", { onConnect(d, code) }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Address(onConnect: (String, String, String) -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    Text("Type what the pairing page of the primary phone shows.", style = MaterialTheme.typography.bodyLarge)
    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Address") }, placeholder = { Text("192.168.1.20") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.fillMaxWidth(), label = { Text("Port") }, placeholder = { Text("47820") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    CodeField(code) { code = it }
    PrimaryButton("Connect", { onConnect(address, port, code) }, Modifier.fillMaxWidth())
}

@Composable
private fun CodeField(code: String, onChange: (String) -> Unit) = OutlinedTextField(
    code, { onChange(it.uppercase().take(12)) }, Modifier.fillMaxWidth(), label = { Text("Code from the primary phone") }, singleLine = true,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
)
