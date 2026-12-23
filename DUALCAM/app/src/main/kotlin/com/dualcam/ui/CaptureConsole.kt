package com.dualcam.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dualcam.core.camera.CameraStatus
import com.dualcam.core.camera.FocusMode
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.prompter.AutoScroller
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.protocol.*
import com.dualcam.data.PromptPosition
import com.dualcam.data.PrompterStyle
import kotlin.math.ln
import kotlin.math.pow
import kotlin.reflect.KClass

/** Everything both phones show about the camera. The values always come from the primary's camera. */
data class ConsoleState(
    val camera: CameraStatus,
    val phase: RecordingPhase,
    val elapsedMs: Long,
    val withAudio: Boolean = true,
    val prompter: SharedPrompter.State,
    val control: PromptControl,
    val style: PrompterStyle,
    /** Commands waiting for confirmation. */
    val busy: List<KClass<out Command>> = emptyList(),
    /** False while the primary cannot be reached. */
    val online: Boolean = true,
)

class ConsoleActions(
    val perform: (Command) -> Unit,
    /** For values that change continuously under a finger. */
    val slide: (Command) -> Unit,
    val moveTo: (Int) -> Unit,
    val style: (PrompterStyle) -> Unit,
    val scripts: () -> Unit,
    val back: () -> Unit,
)

private enum class Tool(val label: String, val icon: ImageVector) {
    ZOOM("Zoom", Icons.Zoom), EXPOSURE("Exposure", Icons.Exposure), FOCUS("Focus", Icons.Focus), FORMAT("Format", Icons.Format), PROMPTER("Prompter", Icons.Script),
}

/**
 * Camera controls over a full-screen [picture]. Used by both phones, so they look and behave the
 * same; only the picture and the status chips differ.
 */
@Composable
fun CaptureConsole(state: ConsoleState, actions: ConsoleActions, status: @Composable RowScope.() -> Unit, notice: @Composable () -> Unit = {}, picture: @Composable BoxScope.() -> Unit) {
    var tool by rememberSaveable { mutableStateOf<Tool?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val wide = maxWidth > maxHeight
        picture()
        Scrims(wide)

        val insets = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
        val prompterHeight = maxHeight * if (wide) 0.52f else 0.34f
        val prompter: @Composable (Modifier) -> Unit = { m ->
            AnimatedVisibility(state.style.visible, enter = fadeIn(), exit = fadeOut(), modifier = m) {
                if (state.prompter.index.isEmpty) EmptyPrompter(actions.scripts)
                else Teleprompter(state.prompter, state.style, actions.moveTo, Modifier.fillMaxWidth().height(prompterHeight))
            }
        }
        val toolPanel: @Composable (Modifier) -> Unit = { m ->
            AnimatedContent(tool, m, transitionSpec = { ContentTransform(fadeIn(tween(160)) + slideInVertically { it / 8 }, fadeOut(tween(120)) + slideOutVertically { it / 8 }) }, label = "tool") { t ->
                if (t != null) Column(
                    Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).heightIn(max = if (wide) 230.dp else 330.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { ToolContent(t, state, actions) } else Spacer(Modifier.height(0.dp))
            }
        }

        if (wide) Row(insets) {
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp, top = 6.dp, bottom = 10.dp)) {
                Header(state, actions.back, status)
                notice()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    prompter(Modifier.align(state.style.position.alignment()).padding(vertical = 8.dp).widthIn(max = 760.dp))
                    toolPanel(Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp))
                }
            }
            Column(Modifier.fillMaxHeight().padding(horizontal = 10.dp), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                Tool.entries.forEach { t -> ToolButton(t, tool == t, 44) { tool = if (tool == t) null else t } }
            }
            Column(Modifier.fillMaxHeight().padding(end = 14.dp), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                FlashButton(state, actions); Shutter(state, actions); SideButton(state, actions)
            }
        } else Column(insets.padding(horizontal = 12.dp)) {
            Spacer(Modifier.height(6.dp))
            Header(state, actions.back, status)
            notice()
            Box(Modifier.weight(1f).fillMaxWidth()) { prompter(Modifier.align(state.style.position.alignment()).padding(vertical = 10.dp)) }
            toolPanel(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Tool.entries.forEach { t -> ToolButton(t, tool == t, 48) { tool = if (tool == t) null else t } }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                FlashButton(state, actions); Shutter(state, actions); SideButton(state, actions)
            }
        }
    }
}

private fun PromptPosition.alignment() = when (this) { PromptPosition.TOP -> Alignment.TopCenter; PromptPosition.CENTER -> Alignment.Center; PromptPosition.BOTTOM -> Alignment.BottomCenter }

@Composable
private fun BoxScope.Scrims(wide: Boolean) {
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(130.dp).background(Brush.verticalGradient(listOf(Color(0xA6000000), Color.Transparent))))
    if (wide) Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(230.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xB3000000)))))
    else Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(260.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
}

@Composable
private fun Header(s: ConsoleState, onBack: () -> Unit, status: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RoundIcon(Icons.Close, "Leave", onBack)
        Timecode(s)
        Spacer(Modifier.weight(1f))
        status()
    }
}

/** Running time with a tally light. The light only shines while the primary confirms a recording. */
@Composable
private fun Timecode(s: ConsoleState) {
    val pulse by rememberInfiniteTransition(label = "tally").animateFloat(1f, 0.25f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "tally")
    val label = when (s.phase) {
        RecordingPhase.IDLE -> "Standby"; RecordingPhase.STARTING -> "Starting"; RecordingPhase.RECORDING -> "Recording"
        RecordingPhase.PAUSED -> "Paused"; RecordingPhase.SAVING -> "Saving"
    }
    val live = s.phase == RecordingPhase.RECORDING
    val back by animateColorAsState(if (live) Color(0xE0A51B14) else Palette.glass, label = "timer")
    Row(
        Modifier.clip(CircleShape).background(back).border(1.dp, Palette.line, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp).semantics(mergeDescendants = true) { contentDescription = "$label, ${timecode(s.elapsedMs)}" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(Modifier.size(9.dp).alpha(if (live) pulse else 1f).background(when { live -> Color.White; s.phase == RecordingPhase.PAUSED -> Palette.amber; else -> Color(0x66FFFFFF) }, CircleShape))
        if (s.phase == RecordingPhase.STARTING || s.phase == RecordingPhase.SAVING) Text(label, style = timecodeStyle) else Text(timecode(s.elapsedMs), style = timecodeStyle)
    }
}

@Composable
private fun Shutter(s: ConsoleState, a: ConsoleActions) {
    val recording = s.phase == RecordingPhase.RECORDING || s.phase == RecordingPhase.PAUSED
    val waiting = s.phase == RecordingPhase.STARTING || s.phase == RecordingPhase.SAVING || StartRecording::class in s.busy || StopRecording::class in s.busy
    val enabled = s.online && !waiting && (recording || s.camera.ready)
    val size by animateDpAsState(if (recording) 30.dp else 62.dp, label = "shutter")
    val corner by animateDpAsState(if (recording) 8.dp else 31.dp, label = "shutter")
    Box(
        Modifier.size(82.dp).border(4.dp, Color.White.copy(alpha = if (enabled) 0.95f else 0.35f), CircleShape).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button) { a.perform(if (recording) StopRecording else StartRecording) }
            .semantics { contentDescription = if (recording) "Stop recording" else "Start recording" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size).alpha(if (enabled || recording) 1f else 0.4f).background(Palette.tally, RoundedCornerShape(corner)))
        if (waiting) CircularProgressIndicator(Modifier.size(82.dp), color = Palette.tally, strokeWidth = 4.dp)
    }
}

@Composable
private fun FlashButton(s: ConsoleState, a: ConsoleActions) = RoundIcon(
    if (s.camera.flashOn) Icons.FlashOn else Icons.Flash, if (s.camera.flashOn) "Turn light off" else "Turn light on", { a.perform(SetFlash(!s.camera.flashOn)) },
    Modifier.size(54.dp), enabled = s.online && s.camera.ready && s.camera.capabilities.hasFlash && SetFlash::class !in s.busy, active = s.camera.flashOn,
)

/** Camera switch while idle, pause and resume while recording. */
@Composable
private fun SideButton(s: ConsoleState, a: ConsoleActions) = when (s.phase) {
    RecordingPhase.RECORDING -> RoundIcon(Icons.Pause, "Pause recording", { a.perform(PauseRecording) }, Modifier.size(54.dp), enabled = s.online && PauseRecording::class !in s.busy)
    RecordingPhase.PAUSED -> RoundIcon(Icons.Play, "Resume recording", { a.perform(ResumeRecording) }, Modifier.size(54.dp), enabled = s.online && ResumeRecording::class !in s.busy, active = true)
    else -> RoundIcon(Icons.SwitchCamera, "Switch camera", { a.perform(SwitchCamera) }, Modifier.size(54.dp), enabled = s.online && s.camera.ready && s.camera.capabilities.canSwitchCamera && s.phase == RecordingPhase.IDLE && SwitchCamera::class !in s.busy)
}

@Composable
private fun ToolButton(t: Tool, on: Boolean, size: Int, onClick: () -> Unit) = RoundIcon(t.icon, t.label, onClick, Modifier.size(size.dp), active = on)

@Composable
private fun EmptyPrompter(onScripts: () -> Unit) {
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("No script yet", style = MaterialTheme.typography.titleMedium)
        QuietButton("Choose or write a script", onScripts, icon = Icons.Script)
    }
}

// -------------------------------------------------------------------- tool panels

@Composable
private fun ToolContent(t: Tool, s: ConsoleState, a: ConsoleActions) {
    val c = s.camera
    val caps = c.capabilities
    val on = s.online && c.ready
    when (t) {
        Tool.ZOOM -> {
            // Equal finger movement means an equal change of framing, so the scale is logarithmic.
            val span = ln(caps.maxZoom / caps.minZoom)
            fun position(z: Float) = if (span > 0) ln(z / caps.minZoom) / span else 0f
            LabeledSlider("Zoom", position(c.zoom), 0f..(if (span > 0) 1f else 0f), { a.slide(SetZoom(ratio(it, caps.minZoom, caps.maxZoom))) }, enabled = on) { "%.1f×".format(ratio(it, caps.minZoom, caps.maxZoom)) }
            val steps = listOf(0.5f, 1f, 2f, 5f).filter { it in caps.minZoom..caps.maxZoom }
            if (steps.size > 1) Segmented(steps.map { it to "${if (it < 1f) "0.5" else it.toInt()}×" }, steps.firstOrNull { kotlin.math.abs(it - c.zoom) < 0.05f }, { a.slide(SetZoom(it)) }, enabled = on)
        }
        Tool.EXPOSURE -> {
            if (caps.maxExposureIndex > caps.minExposureIndex) LabeledSlider(
                "Exposure", c.exposureIndex.toFloat(), caps.minExposureIndex.toFloat()..caps.maxExposureIndex.toFloat(), { a.slide(SetExposure(Math.round(it), c.exposureLocked)) }, enabled = on,
            ) { "%+.1f EV".format(Math.round(it) * caps.exposureStep) } else Hint("This camera has no exposure adjustment.")
            ToggleRow("Lock exposure", c.exposureLocked, { a.perform(SetExposure(c.exposureIndex, it)) }, enabled = on && caps.canLockExposure, detail = if (caps.canLockExposure) "Keeps the brightness while you move" else "Not supported by this camera")
        }
        Tool.FOCUS -> {
            val modes = listOf(FocusMode.AUTO to "Auto", FocusMode.LOCK to "Lock", FocusMode.MANUAL to "Manual").filter { it.first in caps.focusModes }
            Segmented(modes, c.focusMode.takeIf { it != FocusMode.POINT } ?: FocusMode.AUTO, { a.perform(SetFocus(it, distance = c.focusDistance)) }, enabled = on)
            if (c.focusMode == FocusMode.MANUAL) LabeledSlider("Distance", c.focusDistance, 0f..1f, { a.slide(SetFocus(FocusMode.MANUAL, distance = it)) }, enabled = on) { if (it < 0.02f) "Far" else if (it > 0.98f) "Closest" else "${(it * 100).toInt()} %" }
            Hint(if (FocusMode.POINT in caps.focusModes) "Tap the picture to focus on a point." else "This camera has a fixed focus.")
        }
        Tool.FORMAT -> {
            val idle = s.phase == RecordingPhase.IDLE
            Segmented(caps.resolutions.map { it to it.label }, c.resolution, { a.perform(SetResolution(it)) }, enabled = on && idle)
            Segmented(caps.frameRates[c.resolution].orEmpty().map { it to "$it fps" }, c.fps, { a.perform(SetFps(it)) }, enabled = on && idle)
            Hint(if (idle) "Only formats this camera supports together with the live monitor are listed." else "Stop the recording to change the format.")
        }
        Tool.PROMPTER -> PrompterTools(s, a)
    }
}

private fun ratio(position: Float, min: Float, max: Float) = (min * (max / min).pow(position)).coerceIn(min, max)

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.dim)

@Composable
private fun PrompterTools(s: ConsoleState, a: ConsoleActions) {
    val c = s.control
    val style = s.style
    Segmented(listOf(PromptMode.VOICE to "Voice", PromptMode.AUTO to "Auto", PromptMode.MANUAL to "Manual"), c.mode, { a.perform(SetPromptMode(it)) }, enabled = s.online)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        RoundIcon(if (c.running) Icons.Pause else Icons.Play, if (c.running) "Pause teleprompter" else "Start teleprompter", { a.perform(if (c.running) PauseTeleprompter else ResumeTeleprompter) }, enabled = s.online && c.mode != PromptMode.MANUAL, active = c.running && c.mode != PromptMode.MANUAL)
        RoundIcon(Icons.Top, "Back to the start", { a.moveTo(0) })
        RoundIcon(if (style.visible) Icons.Eye else Icons.EyeOff, if (style.visible) "Hide text" else "Show text", { a.style(style.copy(visible = !style.visible)) }, active = style.visible)
        RoundIcon(Icons.Script, "Scripts", a.scripts)
    }
    if (c.mode == PromptMode.AUTO) LabeledSlider("Speed", c.wordsPerMinute.toFloat(), AutoScroller.MIN_WPM.toFloat()..AutoScroller.MAX_WPM.toFloat(), { a.slide(UpdateScrollSpeed(it.toInt())) }, enabled = s.online) { "${it.toInt()} words/min" }
    PrompterLook(style, a.style)
}

/** Look of the text. Set separately on each phone, because they are read from different distances. */
@Composable
fun PrompterLook(style: PrompterStyle, onChange: (PrompterStyle) -> Unit) {
    LabeledSlider("Text size", style.fontSize, 16f..64f, { onChange(style.copy(fontSize = it)) }) { "${it.toInt()}" }
    LabeledSlider("Text opacity", style.textOpacity, 0.3f..1f, { onChange(style.copy(textOpacity = it)) }) { "${(it * 100).toInt()} %" }
    LabeledSlider("Background", style.plateOpacity, 0f..1f, { onChange(style.copy(plateOpacity = it)) }) { "${(it * 100).toInt()} %" }
    Segmented(listOf(PromptPosition.TOP to "Top", PromptPosition.CENTER to "Middle", PromptPosition.BOTTOM to "Bottom"), style.position, { onChange(style.copy(position = it)) })
    ToggleRow("Mirror text", style.mirrored, { onChange(style.copy(mirrored = it)) }, detail = "For teleprompter glass")
}
