package com.dualcam.speech

import android.os.SystemClock
import com.dualcam.core.prompter.CursorSource
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.PromptCursor
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.ScriptTracker
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.prompter.TrackingStatus
import com.dualcam.core.protocol.PromptControl
import com.dualcam.core.protocol.VoiceListening
import com.dualcam.core.speech.SpeechEngineState
import com.dualcam.core.speech.SpeechHints
import com.dualcam.core.speech.SpeechRecognitionEngine
import com.dualcam.core.text.ScriptIndex
import com.dualcam.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** @property heard the last words the recogniser understood. Shown on this phone only, never stored or sent. */
data class VoiceStatus(val tracking: TrackingStatus = TrackingStatus.WAITING, val confidence: Float = 0f, val heard: String = "") {
    override fun toString() = "VoiceStatus($tracking, $confidence)" // never log speech
}

/** Listens with the microphone of this phone and moves the text with the speaker. Used by both roles. */
class VoiceFollower(
    private val speech: SpeechRecognitionEngine,
    private val models: ModelRepository,
    private val settings: SettingsRepository,
    private val prompter: SharedPrompter,
    private val role: DeviceRole,
    private val control: StateFlow<PromptControl>,
    /** False while this phone must not use its microphone, for example because the other one listens. */
    private val allowed: Flow<Boolean>,
    private val onMove: (PromptCursor) -> Unit,
) {
    private val _voice = MutableStateFlow(VoiceStatus())
    val voice: StateFlow<VoiceStatus> = _voice.asStateFlow()
    private val attempt = MutableStateFlow(0)
    private val lastFollowed = MutableStateFlow(0L)
    /** True while the engine works for this follower. It is shared with the other role. */
    private val started = MutableStateFlow(false)

    val state: Flow<SpeechEngineState> = combine(speech.state, started) { s, mine -> if (mine) s else SpeechEngineState.Idle }.distinctUntilChanged()

    /**
     * What the other phone needs to know. "Following" ends when nothing matched for a while,
     * because the speaker may be standing next to the other phone.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val report: Flow<VoiceListening> = combine(state.map { it is SpeechEngineState.Listening }.distinctUntilChanged(), lastFollowed, ::Pair)
        .transformLatest { (listening, _) ->
            emit(VoiceListening(listening, listening))
            if (listening) { delay(USELESS_AFTER_MS); emit(VoiceListening(active = true, following = false)) }
        }.distinctUntilChanged()

    /** Runs until it is cancelled. */
    suspend fun run(): Unit = coroutineScope {
        launch { follow() }
        launch { listen() }
    }

    /** Call after the microphone permission was granted, or to try again. */
    fun retry() { attempt.update { it + 1 } }

    /** Turns recogniser output into positions. One tracker per script version. */
    private suspend fun follow() {
        prompter.state.map { it.script to it.index }.distinctUntilChanged { a, b -> a.first == b.first }.collectLatest { (_, index) ->
            _voice.value = VoiceStatus()
            if (index.isEmpty) return@collectLatest
            val tracker = ScriptTracker(index)
            var known: PromptCursor? = null
            speech.hypotheses.collect { h ->
                if (!started.value) return@collect
                val now = prompter.state.value.cursor
                // Someone else moved the text: continue listening from there.
                if (now != known && !(now.source == CursorSource.VOICE && now.device == role) || known == null) tracker.moveTo(now.tokenIndex)
                known = now
                val update = withContext(Dispatchers.Default) { tracker.onSpeech(h.text, h.isFinal) }
                _voice.update { VoiceStatus(update.status, update.confidence, h.text.split(' ').takeLast(7).joinToString(" ").ifBlank { it.heard }) }
                if (update.moved) lastFollowed.value = SystemClock.elapsedRealtime()
                if (!update.moved || control.value.mode != PromptMode.VOICE || prompter.state.value.cursor != now) return@collect
                prompter.move(update.word, CursorSource.VOICE, update.confidence)?.let {
                    known = it
                    onMove(it)
                }
            }
        }
    }

    private data class Wanted(val text: String, val language: String, val model: SpeechModel?, val hints: Boolean, val attempt: Int)

    /** Listens only while it is allowed, voice mode is running and there is a script. */
    private suspend fun listen() {
        val script = prompter.state.map { it.script }.distinctUntilChanged()
        try {
            combine(allowed.combine(attempt, ::Pair), control, script, settings.settings, models.states) { (ok, attempt), c, s, prefs, _ ->
                if (!ok || c.mode != PromptMode.VOICE || !c.running || s == null || s.text.isBlank()) null
                else Wanted(s.text, s.language, models.installedFor(s.language), prefs.scriptHints, attempt)
            }.distinctUntilChanged().collectLatest { w ->
                if (w == null) {
                    stop()
                    return@collectLatest
                }
                val phrases = if (w.hints) withContext(Dispatchers.Default) { SpeechHints.phrases(ScriptIndex.build(w.text), w.language) } else emptyList()
                started.value = true
                speech.start(w.language, phrases, besideCamera = role == DeviceRole.PRIMARY)
                // Another app may hold the microphone for a while.
                speech.state.collectLatest { st ->
                    if (st is SpeechEngineState.Failed && st.reason == SpeechEngineState.Reason.MICROPHONE_UNAVAILABLE) {
                        delay(8_000)
                        speech.start(w.language, phrases, besideCamera = role == DeviceRole.PRIMARY)
                    }
                }
            }
        } finally {
            stop()
        }
    }

    private fun stop() {
        if (started.value) speech.stop() // otherwise the engine may be working for the other role
        started.value = false
    }

    private companion object { const val USELESS_AFTER_MS = 8_000L }
}
