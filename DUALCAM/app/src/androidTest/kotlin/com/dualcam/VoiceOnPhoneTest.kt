package com.dualcam

import android.Manifest
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dualcam.core.camera.RecordingPhase
import com.dualcam.core.prompter.PromptMode
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.protocol.PauseTeleprompter
import com.dualcam.core.protocol.SetPromptMode
import com.dualcam.core.protocol.StartRecording
import com.dualcam.core.protocol.StopRecording
import com.dualcam.primary.PrimaryService
import com.dualcam.speech.VoskEngine
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The reported case in the running app: a script marked English (US), only the English (India)
 * model installed, record pressed, and the script read aloud. Everything is real except the
 * microphone, which plays a recording. Skipped unless the model and files/reading.wav are present.
 */
@RunWith(AndroidJUnit4::class)
class VoiceOnPhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    /** Short, because an emulator without acceleration decodes speech 25 times slower than it is spoken. */
    private val text = "Welcome to our studio. Today I want to show you how one person can record a professional video without any help."

    private val access by lazy { EntryPointAccessors.fromApplication(context, DebugAccess::class.java) }
    @Volatile private var at = 0
    private val id = "voice-${System.nanoTime()}" // the script of an earlier run is restored at the start

    /** Replaces the microphone by the recording, which starts when [ready] turns true. [pauseMs] leaves a slow emulator time for the camera. */
    private fun playInsteadOfMicrophone(pauseMs: Long = 0, ready: () -> Boolean) {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).forEach { ui.grantRuntimePermission(context.packageName, it) }
        val wav = File(context.filesDir, "reading.wav")
        assumeTrue("model and recording are installed", wav.isFile && File(context.filesDir, "speech-models").list().orEmpty().toList() == listOf("vosk-model-small-en-in-0.4"))
        val pcm = wav.readBytes().let { b -> check(ByteBuffer.wrap(b, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int == 16_000) { "16 kHz expected" }; ShortArray((b.size - 44) / 2).also { ByteBuffer.wrap(b, 44, b.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) } }
        access.engine().openMicrophone = {
            object : VoskEngine.PcmInput {
                override fun read(into: ShortArray, offset: Int, count: Int): Int {
                    if (at == 0 && !ready() || at + count > pcm.size) { Thread.sleep(20); into.fill(0, offset, offset + count) }
                    else { Thread.sleep(pauseMs); pcm.copyInto(into, offset, at, at + count); at += count }
                    return count
                }
                override fun close() = Unit
            }
        }
    }

    private suspend fun follow(prompter: SharedPrompter) {
        val words = prompter.state.value.index.words.size
        val seen = ArrayList<Int>()
        try {
            withTimeout(400_000) { prompter.state.first { p -> seen += p.cursor.tokenIndex; p.cursor.tokenIndex >= words - 3 } }
        } finally {
            Log.i("E2E", "positions $seen of $words, audio at ${at / 16000} s, engine ${access.engine().state.value}")
        }
        assertTrue("the text moves step by step: $seen", seen.distinct().size > 8)
    }

    @Test fun textFollowsOnTheController() {
        playInsteadOfMicrophone { true }
        val secondary = access.secondary()
        runBlocking {
            try {
                secondary.useScript(id, "Voice", "en-US", text)
                withTimeout(60_000) { secondary.prompter.state.first { it.script?.scriptId == id } }
                secondary.setVisible(true)
                follow(secondary.prompter)
            } finally {
                secondary.setVisible(false)
            }
        }
    }

    @Test fun textFollowsWhileRecording() {
        val primary = access.primary()
        fun phase() = primary.camera.recording.value.phase
        playInsteadOfMicrophone(pauseMs = 1_500) { phase() == RecordingPhase.RECORDING }
        ActivityScenario.launch(MainActivity::class.java).use {
            it.onActivity { a -> PrimaryService.start(a) }
            runBlocking {
                try {
                    withTimeout(120_000) { primary.camera.status.first { s -> s.ready } }
                    Log.i("E2E", "camera ready")
                    primary.useScript(id, "Voice", "en-US", text)
                    primary.execute(SetPromptMode(PromptMode.VOICE))
                    primary.execute(PauseTeleprompter) // pressing record must start it again
                    val started = primary.execute(StartRecording)
                    Log.i("E2E", "record: $started, running ${primary.control.value.running}, ${phase()}")
                    follow(primary.prompter)
                } catch (e: Throwable) {
                    Log.i("E2E", "failed: $e; ${primary.control.value}, ${primary.prompter.state.value.cursor.tokenIndex}, audio $at, engine ${access.engine().state.value}, ${phase()}")
                    throw e
                } finally {
                    primary.execute(StopRecording)
                    PrimaryService.stop(context)
                }
            }
        }
    }
}
