package com.dualcam.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.TrackingStatus
import com.dualcam.core.protocol.Command
import com.dualcam.core.protocol.PromptControl
import com.dualcam.core.protocol.ResumeTeleprompter
import com.dualcam.core.protocol.SetPromptMode
import com.dualcam.core.speech.SpeechEngineState
import com.dualcam.speech.VoiceFollower
import com.dualcam.speech.VoiceStatus
import com.dualcam.ui.Chip
import com.dualcam.ui.Palette
import com.dualcam.ui.PrimaryButton
import com.dualcam.ui.QuietButton
import com.dualcam.ui.glass

@Composable
fun VoicePanel(follower: VoiceFollower, control: PromptControl, otherListens: Boolean, otherName: String, canControl: Boolean, perform: (Command) -> Unit, onModels: () -> Unit) {
    val engine by follower.state.collectAsStateWithLifecycle(SpeechEngineState.Idle)
    val voice by follower.voice.collectAsStateWithLifecycle()
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { follower.retry() }
    VoicePanel(
        engine, voice, control, otherListens, otherName,
        onTurnOn = if (canControl) ({ perform(if (control.mode == PromptMode.VOICE) ResumeTeleprompter else SetPromptMode(PromptMode.VOICE)) }) else null,
        onManual = if (canControl) ({ perform(SetPromptMode(PromptMode.MANUAL)) }) else null,
        onModels, { microphone.launch(Manifest.permission.RECORD_AUDIO) }, follower::retry,
    )
}

/** Always says whether the text follows the voice, and if not, why and what to do about it. */
@Composable
fun VoicePanel(
    engine: SpeechEngineState, voice: VoiceStatus, control: PromptControl, otherListens: Boolean, otherName: String,
    onTurnOn: (() -> Unit)?, onManual: (() -> Unit)?, onModels: () -> Unit, onAllow: () -> Unit, onRetry: () -> Unit,
) {
    val grey = Color(0x66FFFFFF)
    val on = control.mode == PromptMode.VOICE && control.running
    val listening = engine is SpeechEngineState.Listening
    val (text, color) = when {
        control.mode != PromptMode.VOICE -> "Voice is off. Tap to turn on" to grey
        !control.running -> "Voice is paused. Tap to continue" to grey
        !listening && otherListens -> "$otherName is listening" to Palette.good
        engine is SpeechEngineState.Failed -> "Voice does not work yet" to Palette.tally
        !listening -> "Preparing voice" to Palette.amber
        voice.tracking == TrackingStatus.FOLLOWING -> "Following you" to Palette.good
        voice.tracking == TrackingStatus.FINISHED -> "End of script" to Palette.good
        voice.heard.isEmpty() -> "Listening. Read aloud" to Palette.good
        else -> "Looking for your place" to Palette.amber
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Chip(text, dot = color, onClick = if (on) null else onTurnOn)
        // Seeing the recognised words tells the user at once whether the microphone and language are right.
        if (on && listening && voice.heard.isNotEmpty()) {
            Text(voice.heard, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Palette.dim, maxLines = 1, overflow = TextOverflow.StartEllipsis)
        }
    }
    if (on && !otherListens && engine is SpeechEngineState.Failed) {
        Column(Modifier.padding(top = 8.dp).fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(engine.detail, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (engine.reason) {
                    SpeechEngineState.Reason.MODEL_MISSING, SpeechEngineState.Reason.MODEL_INVALID -> PrimaryButton("Voice models", onModels)
                    SpeechEngineState.Reason.PERMISSION -> PrimaryButton("Allow microphone", onAllow)
                    else -> PrimaryButton("Try again", onRetry)
                }
                onManual?.let { QuietButton("Scroll by hand", it) }
            }
        }
    }
}
