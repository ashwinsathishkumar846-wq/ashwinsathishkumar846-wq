package com.dualcam.speech

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import com.dualcam.core.speech.SilenceGate
import com.dualcam.core.speech.SpeechEngineState
import com.dualcam.core.speech.SpeechHypothesis
import com.dualcam.core.speech.SpeechRecognitionEngine
import com.dualcam.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/** Offline recognition with Vosk. Audio is processed in memory only: never stored, sent or logged. */
@Singleton
class VoskEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
    private val models: ModelRepository,
) : SpeechRecognitionEngine {
    private val _state = MutableStateFlow<SpeechEngineState>(SpeechEngineState.Idle)
    override val state: StateFlow<SpeechEngineState> = _state.asStateFlow()
    private val _hypotheses = MutableSharedFlow<SpeechHypothesis>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val hypotheses: Flow<SpeechHypothesis> = _hypotheses.asSharedFlow()
    private val _level = MutableStateFlow(0f)
    override val level: StateFlow<Float> = _level.asStateFlow()

    private val thread = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO); r.run() }, "speech")
    }.asCoroutineDispatcher()
    private var job: Job? = null

    // Loading takes a second or two, so the last model stays in memory. Used on the speech thread only.
    private var loaded: Pair<String, Model>? = null

    override fun start(language: String, expectedPhrases: List<String>, besideCamera: Boolean) {
        val previous = job
        previous?.cancel()
        _state.value = SpeechEngineState.Preparing
        job = scope.launch(thread) {
            previous?.join()
            _state.value = SpeechEngineState.Preparing
            val failure = try {
                listen(language, expectedPhrases, besideCamera)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) { // includes UnsatisfiedLinkError from the native library
                SpeechEngineState.Failed(SpeechEngineState.Reason.INTERNAL, "Voice recognition stopped unexpectedly.")
            }
            _level.value = 0f
            _state.value = failure
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        _level.value = 0f
        _state.value = SpeechEngineState.Idle
    }

    private fun model(path: String): Model {
        loaded?.let { (p, m) -> if (p == path) return m else m.close() }
        loaded = null
        LibVosk.setLogLevel(LogLevel.WARNINGS) // the info level would print the script's words
        return Model(path).also { loaded = path to it }
    }

    @SuppressLint("MissingPermission") // checked in the first line
    private suspend fun listen(language: String, phrases: List<String>, besideCamera: Boolean): SpeechEngineState.Failed {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return SpeechEngineState.Failed(SpeechEngineState.Reason.PERMISSION, "Microphone access is needed to follow your voice.")
        }
        val dir = models.directory(language)
            ?: return SpeechEngineState.Failed(SpeechEngineState.Reason.MODEL_MISSING, "Download the ${ModelCatalog.label(language)} voice model first.")
        val model = try {
            model(dir.path)
        } catch (_: java.io.IOException) {
            return SpeechEngineState.Failed(SpeechEngineState.Reason.MODEL_INVALID, "The voice model is damaged. Delete it and download it again.")
        }
        val recognizer = if (phrases.isEmpty()) Recognizer(model, RATE.toFloat())
        else Recognizer(model, RATE.toFloat(), Json.encodeToString(phrases + "[unk]"))
        try {
            var failures = 0
            while (true) {
                val started = SystemClock.elapsedRealtime()
                capture(recognizer, besideCamera)
                // The microphone was taken away or failed. Another app may hold it for a moment.
                if (SystemClock.elapsedRealtime() - started > 5_000) failures = 0
                if (++failures > 5) return SpeechEngineState.Failed(SpeechEngineState.Reason.MICROPHONE_UNAVAILABLE, "The microphone is being used by another app.")
                _state.value = SpeechEngineState.Preparing
                delay(400L * failures)
            }
        } finally {
            recognizer.close()
        }
    }

    /** Reads the microphone until it fails or the coroutine is cancelled. */
    @SuppressLint("MissingPermission")
    private suspend fun capture(recognizer: Recognizer, besideCamera: Boolean) {
        val input = openMicrophone(besideCamera) ?: return
        try {
            _state.value = SpeechEngineState.Listening
            val gate = SilenceGate(hangoverBlocks = 12, preRollBlocks = 4)
            val block = ShortArray(BLOCK)
            while (currentCoroutineContext().isActive) {
                var filled = 0
                while (filled < BLOCK) {
                    val n = input.read(block, filled, BLOCK - filled)
                    if (n <= 0) return
                    filled += n
                }
                for (b in gate.offer(block)) {
                    if (recognizer.acceptWaveForm(b, b.size)) emit(recognizer.result, "text", true) else emit(recognizer.partialResult, "partial", false)
                }
                _level.value = gate.level
            }
        } finally {
            input.close()
        }
    }

    /** Samples at 16 kHz, mono. */
    interface PcmInput {
        fun read(into: ShortArray, offset: Int, count: Int): Int
        fun close()
    }

    /** Replaced by a recording in the instrumented test. */
    @VisibleForTesting internal var openMicrophone: (besideCamera: Boolean) -> PcmInput? = ::microphone

    @SuppressLint("MissingPermission")
    private fun microphone(besideCamera: Boolean): PcmInput? {
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return null
        // The recorder uses CAMCORDER. Asking for the same source lets Android feed both from one input.
        val source = if (besideCamera) MediaRecorder.AudioSource.CAMCORDER else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val record = AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, BLOCK * 2 * 8))
        if (record.state == AudioRecord.STATE_INITIALIZED) runCatching { record.startRecording() }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            return null
        }
        return object : PcmInput {
            override fun read(into: ShortArray, offset: Int, count: Int) = record.read(into, offset, count)
            override fun close() {
                runCatching { record.stop() }
                record.release()
            }
        }
    }

    private var lastPartial = ""

    private fun emit(json: String, key: String, final: Boolean) {
        val text = runCatching { Json.parseToJsonElement(json).jsonObject[key]?.jsonPrimitive?.content }.getOrNull().orEmpty()
        if (!final && text == lastPartial) return
        lastPartial = if (final) "" else text
        if (text.isNotEmpty() || final) _hypotheses.tryEmit(SpeechHypothesis(text, final, SystemClock.elapsedRealtime()))
    }

    private companion object {
        const val RATE = 16_000
        const val BLOCK = RATE / 10
    }
}
