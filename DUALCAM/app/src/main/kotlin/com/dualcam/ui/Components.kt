package com.dualcam.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/** Translucent dark surface with a hairline border, used for everything that lies over a picture. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(20.dp)) = clip(shape).background(Palette.glass).border(1.dp, Palette.line, shape)

@Composable
fun RoundIcon(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, active: Boolean = false, tint: Color = if (active) Palette.amber else Palette.text) {
    Box(
        modifier.size(48.dp).glass(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.alpha(if (enabled) 1f else 0.38f),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = tint) }
}

@Composable
fun Chip(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, dot: Color? = null, onClick: (() -> Unit)? = null) {
    Row(
        modifier.glass(CircleShape).let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
            .defaultMinSize(minHeight = 34.dp).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        dot?.let { Box(Modifier.size(8.dp).background(it, CircleShape)) }
        icon?.let { Icon(it, null, Modifier.size(16.dp), tint = Palette.text) }
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) =
    Button(onClick, modifier.heightIn(min = 50.dp), enabled = enabled, shape = CircleShape, contentPadding = PaddingValues(horizontal = 24.dp)) { ButtonContent(text, icon) }

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, danger: Boolean = false) =
    OutlinedButton(
        onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = CircleShape, border = BorderStroke(1.dp, Color(0x33FFFFFF)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (danger) Color(0xFFFF8A82) else Palette.text), contentPadding = PaddingValues(horizontal = 20.dp),
    ) { ButtonContent(text, icon) }

@Composable
private fun ButtonContent(text: String, icon: ImageVector?) {
    icon?.let { Icon(it, null, Modifier.size(19.dp)); Spacer(Modifier.width(9.dp)) }
    Text(text, style = MaterialTheme.typography.labelLarge, color = LocalContentColor.current, textAlign = TextAlign.Center)
}

@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(modifier.fillMaxWidth().clip(CircleShape).background(Color(0x14FFFFFF)).padding(3.dp).selectableGroup().alpha(if (enabled) 1f else 0.45f)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier.weight(1f).clip(CircleShape).background(if (on) Palette.text else Color.Transparent)
                    .selectable(on, enabled = enabled, role = Role.RadioButton) { if (!on) onSelect(value) }.heightIn(min = 42.dp).padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) Palette.ink else Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * Slider with a caption and its value. While a finger is on it the finger decides; otherwise it
 * shows [value], which for camera settings is what the camera reported.
 */
@Composable
fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, onFinished: () -> Unit = {}, format: (Float) -> String) {
    var held by remember { mutableStateOf(false) }
    var local by remember { mutableFloatStateOf(value) }
    LaunchedEffect(value, held) { if (!held) { delay(if (local == value) 0 else 250); local = value } }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.dim)
            Text(format(local), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
        }
        Slider(
            value = local.coerceIn(range), onValueChange = { held = true; local = it; onChange(it) }, onValueChangeFinished = { held = false; onFinished() },
            valueRange = range, enabled = enabled && range.endInclusive > range.start,
            modifier = Modifier.semantics { contentDescription = label },
            colors = SliderDefaults.colors(thumbColor = Palette.text, activeTrackColor = Palette.amber, inactiveTrackColor = Color(0x2EFFFFFF)),
        )
    }
}

@Composable
fun ToggleRow(title: String, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, detail: String? = null, enabled: Boolean = true) {
    Row(
        modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 52.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.dim) }
        }
        Switch(on, null, enabled = enabled, colors = SwitchDefaults.colors(checkedThumbColor = Palette.ink, checkedTrackColor = Palette.amber, uncheckedTrackColor = Palette.raised, uncheckedBorderColor = Color(0xFF4A4D55)))
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(Palette.charcoal).border(1.dp, Palette.line, MaterialTheme.shapes.large).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        content()
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RoundIcon(Icons.Back, "Back", onBack)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

/** Shows short messages one after the other near the bottom of the screen. */
@Composable
fun Toasts(messages: Flow<String>, modifier: Modifier = Modifier) {
    var text by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(messages) {
        messages.collectLatest {
            text = it
            shown = true
            delay(2_200L + it.length * 35)
            shown = false
        }
    }
    AnimatedVisibility(shown, modifier.windowInsetsPadding(WindowInsets.safeDrawing), enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
        Text(
            text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 20.dp).widthIn(max = 460.dp).glass(RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

fun timecode(ms: Long): String {
    val s = ms / 1000
    return "%02d:%02d:%02d".format(java.util.Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
}

fun fileSize(bytes: Long): String = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${bytes / 1_000_000} MB"
