package com.dualcam.core

import com.dualcam.core.prompter.ScriptTracker
import com.dualcam.core.speech.SilenceGate
import com.dualcam.core.speech.SpeechHints
import com.dualcam.core.text.ScriptIndex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * End to end with the real offline recogniser: audio file -> silence gate -> Vosk -> tracker.
 * Needs DUALCAM_VOSK_MODEL (unpacked model) and DUALCAM_SPEECH_WAV (16 kHz mono recording of the
 * passage below). Skipped when they are not set. docs/TEST_REPORT.md shows how to create them.
 */
class VoskFollowingTest {
    private val script = ScriptIndex.build(
        "Welcome to our studio. Today I want to show you how one person can record a professional video without any help. " +
            "First, place the main phone on a tripod and point it at the scene. Then hold the second phone in your hand. " +
            "The second phone shows exactly what the camera sees. You can change the zoom, the exposure and the focus without walking back and forth. " +
            "When you are ready, press the red button and start talking. The teleprompter listens to your voice and follows every word. " +
            "If you pause to think, the text waits for you. If you skip a sentence, it catches up within a few words. " +
            "When you are finished, press the red button again. The video is saved on the main phone in full quality. " +
            "Nothing is uploaded and no internet connection is needed. Thank you for watching, and see you in the next video.",
    )

    @Test fun `follows a real recording with free recognition`() = follow(null)

    @Test fun `follows a real recording with the script as a hint`() =
        follow(Json.encodeToString(SpeechHints.phrases(script, "en-US") + "[unk]"))

    /** The recording contains an ad-lib, a three second pause and two skipped sentences. */
    private fun follow(grammar: String?) {
        val model = System.getenv("DUALCAM_VOSK_MODEL"); val wav = System.getenv("DUALCAM_SPEECH_WAV")
        assumeTrue("No model or recording configured", model != null && wav != null && File(model).isDirectory && File(wav).isFile)
        val pcm = File(wav!!).readBytes().let { b -> ShortArray((b.size - 44) / 2).also { ByteBuffer.wrap(b, 44, b.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) } }

        val gate = SilenceGate(hangoverBlocks = 12, preRollBlocks = 4)
        val tracker = ScriptTracker(script)
        val timeline = ArrayList<Pair<Double, Int>>()
        var decoded = 0; var maxStepMs = 0L
        fun feed(json: String, key: String, final: Boolean, at: Double) {
            val text = Json.parseToJsonElement(json).jsonObject[key]!!.jsonPrimitive.content
            if (text.isEmpty() && !final) return
            val u = tracker.onSpeech(text, final)
            if (u.moved) timeline += at to u.word
            if (final) println("%5.1fs  word %3d  %.2f %-9s | %s".format(at, u.word, u.confidence, u.status, text))
        }
        Model(model).use { m ->
            (if (grammar == null) Recognizer(m, 16000f) else Recognizer(m, 16000f, grammar)).use { r ->
                val block = 1600
                for (start in 0 until pcm.size - block step block) {
                    val t0 = System.nanoTime()
                    for (b in gate.offer(pcm.copyOfRange(start, start + block))) {
                        decoded++
                        if (r.acceptWaveForm(b, b.size)) feed(r.result, "text", true, start / 16000.0) else feed(r.partialResult, "partial", false, start / 16000.0)
                    }
                    maxStepMs = maxOf(maxStepMs, (System.nanoTime() - t0) / 1_000_000)
                }
                feed(r.finalResult, "text", true, pcm.size / 16000.0)
            }
        }
        val total = pcm.size / 1600
        println("decoded $decoded of $total blocks, slowest 100 ms block took $maxStepMs ms")

        fun firstWord(s: String) = script.sentences.first { script.sentenceText(it.index).startsWith(s) }.firstWord
        fun at(seconds: Double) = timeline.lastOrNull { it.first <= seconds }?.second ?: 0
        val adLibStart = System.getenv("DUALCAM_ADLIB_AT").toDouble(); val adLibEnd = System.getenv("DUALCAM_ADLIB_END").toDouble()
        val ready = firstWord("When you are ready")
        assertTrue("at ${at(adLibStart + 0.5)} before the ad-lib, expected about $ready", abs(at(adLibStart + 0.5) - ready) <= 2)
        assertEquals("the ad-lib and the pause must not move the text", at(adLibStart + 1.0), at(adLibEnd))
        val pause = firstWord("If you pause")
        val caught = timeline.first { it.second >= pause }.first - adLibEnd
        println("caught up with the skipped sentences after %.1f s".format(caught))
        assertTrue("caught up after $caught s", caught < 3.5)
        assertTrue("finished at ${tracker.word} of ${script.words.size}", script.words.size - tracker.word <= 1)
        assertTrue("never goes backwards here", timeline.zipWithNext().all { (a, b) -> b.second >= a.second })
    }
}
