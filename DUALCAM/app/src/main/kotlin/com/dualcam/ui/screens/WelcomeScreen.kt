package com.dualcam.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.session.LinkState
import com.dualcam.data.SessionEntity
import com.dualcam.ui.Icons
import com.dualcam.ui.Palette
import com.dualcam.ui.Panel
import com.dualcam.ui.PrimaryButton
import com.dualcam.ui.QuietButton
import com.dualcam.ui.RoundIcon
import com.dualcam.ui.WelcomeViewModel
import java.text.DateFormat
import java.util.Date

@Composable
fun WelcomeScreen(onPrimary: () -> Unit, onPair: () -> Unit, onMonitor: () -> Unit, onScripts: () -> Unit, onSettings: () -> Unit, vm: WelcomeViewModel = hiltViewModel()) {
    val recent by vm.recent.collectAsStateWithLifecycle()
    val running by vm.primaryRunning.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val resumable by vm.resumable.collectAsStateWithLifecycle()
    val lastRole by vm.lastRole.collectAsStateWithLifecycle()
    val linked = link is LinkState.Connected || link is LinkState.Reconnecting
    WelcomeContent(
        recent = recent, primaryRunning = running, connectedTo = (link as? LinkState.Connected)?.primaryName ?: if (linked) "the primary phone" else null,
        resumeName = resumable?.takeIf { !linked && !running }?.deviceName, lastRole = lastRole,
        onPrimary = { vm.choose(DeviceRole.PRIMARY); onPrimary() },
        onSecondary = { vm.choose(DeviceRole.SECONDARY); if (linked) onMonitor() else onPair() },
        onResume = { resumable?.let { vm.reconnect(it); onMonitor() } },
        onDisconnect = vm::leaveSecondary, onScripts = onScripts, onSettings = onSettings,
    )
}

@Composable
fun WelcomeContent(
    recent: List<SessionEntity>, primaryRunning: Boolean, connectedTo: String?, resumeName: String?, lastRole: DeviceRole?,
    onPrimary: () -> Unit, onSecondary: () -> Unit, onResume: () -> Unit, onDisconnect: () -> Unit, onScripts: () -> Unit, onSettings: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Palette.ink)) {
        Glow()
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val wide = maxWidth > 640.dp
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                    RoundIcon(Icons.Script, "Scripts", onScripts)
                    RoundIcon(Icons.Settings, "Settings", onSettings)
                }
                Spacer(Modifier.height(if (wide) 4.dp else 34.dp))
                Logo(Modifier.size(width = 118.dp, height = 78.dp))
                Spacer(Modifier.height(20.dp))
                Text("DUALCAM", style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(8.dp))
                Text("Two phones. One camera crew.", style = MaterialTheme.typography.bodyLarge, color = Palette.dim)
                Spacer(Modifier.height(if (wide) 24.dp else 40.dp))

                val primary: @Composable (Modifier) -> Unit = { m ->
                    RoleCard("Primary camera", if (primaryRunning) "The camera is running. Tap to return." else "Goes on the tripod and records", Icons.Camera, lastRole == DeviceRole.PRIMARY, enabled = connectedTo == null, m, onPrimary)
                }
                val secondary: @Composable (Modifier) -> Unit = { m ->
                    RoleCard("Secondary controller", if (connectedTo != null) "Connected to $connectedTo" else "Monitor and remote in your hand", Icons.Monitor, lastRole == DeviceRole.SECONDARY, enabled = !primaryRunning, m, onSecondary)
                }
                Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { primary(Modifier.weight(1f)); secondary(Modifier.weight(1f)) }
                    else { primary(Modifier.fillMaxWidth()); secondary(Modifier.fillMaxWidth()) }
                    when {
                        connectedTo != null -> QuietButton("Disconnect to change the role", onDisconnect, Modifier.fillMaxWidth())
                        resumeName != null -> PrimaryButton("Reconnect to ${resumeName.ifBlank { "the last phone" }}", onResume, Modifier.fillMaxWidth(), icon = Icons.Phones)
                    }
                    Spacer(Modifier.height(8.dp))
                    Recent(recent)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun RoleCard(title: String, detail: String, icon: ImageVector, last: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.extraLarge
    Row(
        modifier.clip(shape).background(Brush.linearGradient(listOf(Color(0xFF22262C), Color(0xFF14161A)))).border(1.dp, if (last) Palette.amber.copy(alpha = 0.55f) else Palette.line, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 22.dp, vertical = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        val tint = if (enabled) 1f else 0.4f
        Icon(icon, null, Modifier.size(32.dp), tint = Palette.amber.copy(alpha = tint))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Palette.text.copy(alpha = tint))
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = Palette.dim.copy(alpha = tint))
        }
        Icon(Icons.Forward, null, Modifier.size(20.dp), tint = Palette.dim.copy(alpha = tint))
    }
}

@Composable
private fun Recent(recent: List<SessionEntity>) {
    Text("Recent sessions", style = MaterialTheme.typography.titleMedium)
    if (recent.isEmpty()) {
        Text("Your sessions appear here after you pair two phones.", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
        return
    }
    val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    Panel {
        recent.take(5).forEach { s ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(if (s.role == DeviceRole.PRIMARY) Icons.Camera else Icons.Monitor, null, Modifier.size(20.dp), tint = Palette.dim)
                Column(Modifier.weight(1f)) {
                    Text(s.peerName, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                    Text(format.format(Date(s.lastActiveAt)), style = MaterialTheme.typography.bodySmall, color = Palette.dim)
                }
                if (s.recordings > 0) Text(if (s.recordings == 1) "1 video" else "${s.recordings} videos", style = MaterialTheme.typography.labelMedium, color = Palette.dim)
            }
        }
    }
}

/** Two lenses that overlap in the recording light. */
@Composable
fun Logo(modifier: Modifier = Modifier) = Canvas(modifier) {
    val r = size.height / 2 - 4.dp.toPx()
    val stroke = Stroke(3.dp.toPx())
    val left = Offset(size.width / 2 - r * 0.52f, size.height / 2)
    val right = Offset(size.width / 2 + r * 0.52f, size.height / 2)
    drawCircle(Palette.text, r, left, style = stroke)
    drawCircle(Palette.amber, r, right, style = stroke)
    drawCircle(Palette.tally, r * 0.2f, center)
}

@Composable
private fun Glow() = Canvas(Modifier.fillMaxSize()) {
    drawRect(Brush.radialGradient(listOf(Color(0x2BF2B544), Color.Transparent), center = Offset(size.width * 0.5f, size.height * 0.16f), radius = maxOf(size.width, size.height) * 0.5f))
}
