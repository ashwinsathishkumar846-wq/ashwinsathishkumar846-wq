package com.dualcam

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.PromptCursor
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.protocol.PromptControl
import com.dualcam.core.protocol.VoiceListening
import com.dualcam.core.speech.SpeechEngineState
import com.dualcam.core.speech.SpeechHypothesis
import com.dualcam.core.speech.SpeechRecognitionEngine
import com.dualcam.data.SettingsRepository
import com.dualcam.speech.ModelRepository
import com.dualcam.speech.VoiceFollower
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Choosing the model, starting the microphone and moving the text, with a scripted recogniser. */
@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class VoiceFollowerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val job = Job()
    private val scope = CoroutineScope(Dispatchers.Default + job)
    private val models by lazy { ModelRepository(context, scope) }
    private val settings by lazy { SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") }) }

    private class Fake : SpeechRecognitionEngine {
        override val state = MutableStateFlow<SpeechEngineState>(SpeechEngineState.Idle)
        override val hypotheses = MutableSharedFlow<SpeechHypothesis>()
        override val level = MutableStateFlow(0f)
        var besideCamera: Boolean? = null
        override fun start(language: String, expectedPhrases: List<String>, besideCamera: Boolean) { this.besideCamera = besideCamera; state.value = SpeechEngineState.Listening }
        override fun stop() { state.value = SpeechEngineState.Idle }
        suspend fun say(text: String) = hypotheses.emit(SpeechHypothesis(text, false, 0))
    }

    @After fun end() = runBlocking { job.cancelAndJoin() }

    private fun install(name: String) = File(context.filesDir, "speech-models/$name").mkdirs()

    @Test fun `an English US script is followed with the English India model`() {
        assertNull(models.directory("en-US"))
        install("vosk-model-small-en-in-0.4")
        assertEquals("vosk-model-small-en-in-0.4", models.directory("en-US")?.name)
        assertEquals("new scripts use what is installed", "en-IN", models.languageForNewScript("en-US"))
        assertEquals("en-IN", models.languageForNewScript("fr"))
        assertNull("another language is not a replacement", models.directory("fr"))
        install("vosk-model-small-en-us-0.15")
        assertEquals("the exact model wins", "vosk-model-small-en-us-0.15", models.directory("en-US")?.name)
    }

    @Test fun `the primary follows the voice until the secondary does`() = runBlocking {
        val engine = Fake()
        val prompter = SharedPrompter(DeviceRole.PRIMARY)
        prompter.activate("a", "Intro", "en-US", "Welcome to our studio. Today I want to show you how one person can record a professional video.")
        val control = MutableStateFlow(PromptControl(PromptMode.MANUAL))
        val secondary = MutableStateFlow(false)
        val sent = ArrayList<PromptCursor>()
        val follower = VoiceFollower(engine, models, settings, prompter, DeviceRole.PRIMARY, control, kotlinx.coroutines.flow.flow { secondary.collect { emit(!it) } }) { sent += it }
        val reports = MutableStateFlow(VoiceListening(true, true))
        scope.launch { follower.run() }
        scope.launch { follower.report.collect { reports.value = it } }
        withTimeout(5_000) { reports.first { !it.active } }

        control.value = PromptControl(PromptMode.VOICE)
        withTimeout(5_000) { engine.state.first { it is SpeechEngineState.Listening } }
        assertEquals(true, engine.besideCamera)
        withTimeout(5_000) { reports.first { it.active && it.following } }
        engine.say("welcome to our studio today i")
        withTimeout(5_000) { prompter.state.first { it.cursor.tokenIndex == 6 } }
        withTimeout(5_000) { while (sent.lastOrNull()?.tokenIndex != 6) delay(10) }
        withTimeout(5_000) { follower.voice.first { it.heard == "welcome to our studio today i" } }

        withTimeout(15_000) { reports.first { it.active && !it.following } } // nothing more was understood

        secondary.value = true
        withTimeout(5_000) { engine.state.first { it is SpeechEngineState.Idle } }
        withTimeout(5_000) { reports.first { !it.active } }
        secondary.value = false
        withTimeout(5_000) { engine.state.first { it is SpeechEngineState.Listening } }
        control.value = control.value.copy(running = false)
        withTimeout(5_000) { engine.state.first { it is SpeechEngineState.Idle } }
        assertTrue(sent.size == 1)
    }
}
