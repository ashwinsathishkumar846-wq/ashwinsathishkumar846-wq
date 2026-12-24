package com.dualcam.core.speech

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Recogniser output. [text] is the whole open utterance so far, not only the new words. */
data class SpeechHypothesis(val text: String, val isFinal: Boolean, val timestampMs: Long) {
    override fun toString() = "SpeechHypothesis(chars=${text.length}, final=$isFinal)" // never log speech
}

sealed interface SpeechEngineState {
    data object Idle : SpeechEngineState
    data object Preparing : SpeechEngineState
    data object Listening : SpeechEngineState
    data class Failed(val reason: Reason, val detail: String) : SpeechEngineState

    enum class Reason { MODEL_MISSING, MODEL_INVALID, MICROPHONE_UNAVAILABLE, PERMISSION, INTERNAL }
}

/**
 * Offline streaming speech recogniser. The teleprompter only depends on this interface, so the
 * provider can be replaced without touching tracking or synchronisation.
 */
interface SpeechRecognitionEngine {
    val state: StateFlow<SpeechEngineState>
    val hypotheses: Flow<SpeechHypothesis>
    /** Microphone level in 0..1 for the UI. */
    val level: StateFlow<Float>

    /**
     * Loads the model for [language] and starts listening. Failures are reported through [state].
     *
     * @param expectedPhrases sentences the speaker is likely to say (see [SpeechHints]). Engines
     * that support it use them to recognise the script far more reliably; others ignore them.
     * @param besideCamera true on the phone that also records, so that both share one microphone setup
     */
    fun start(language: String, expectedPhrases: List<String> = emptyList(), besideCamera: Boolean = false)
    fun stop()
}
