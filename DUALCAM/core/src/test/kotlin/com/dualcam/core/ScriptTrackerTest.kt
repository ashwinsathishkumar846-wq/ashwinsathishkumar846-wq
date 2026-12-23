package com.dualcam.core

import com.dualcam.core.prompter.ScriptTracker
import com.dualcam.core.prompter.TrackingStatus
import com.dualcam.core.text.ScriptIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class ScriptTrackerTest {
    private val text = """
        Welcome to DUALCAM, the camera system that lets one person record like a full crew. Today I want to show you how it works.
        First, place the main phone on a tripod and point it at the scene. Then hold the second phone in your hand.
        The second phone shows exactly what the main camera sees. You can change the zoom, the exposure and the focus without walking back and forth.
        When you are ready, press the red button and start talking. The teleprompter listens to your voice and follows every word.
        If you pause to think, the text waits for you. If you skip a sentence, it catches up within a few words.
        Welcome to DUALCAM is also what you see when the application opens for the first time.
        When you are finished, press the red button again. The video is saved on the main phone in full quality.
        Nothing is uploaded and no internet connection is needed. Thank you for watching, and see you in the next video.
    """.trimIndent()
    private val script = ScriptIndex.build(text)
    private fun wordsOf(from: Int, to: Int) = (from until to).map { script.words[it].let { w -> text.substring(w.start, w.end) } }
    private fun sentence(i: Int) = script.sentences[i]
    private fun tracker(at: Int = 0) = ScriptTracker(script).apply { if (at > 0) moveTo(at) }

    /** Speaks words the way a streaming recogniser reports them: growing partials, then a final. */
    private fun ScriptTracker.speak(words: List<String>, onEach: (Int) -> Unit = {}): Int {
        for (i in words.indices) { onSpeech(words.take(i + 1).joinToString(" "), false); onEach(i) }
        onSpeech(words.joinToString(" "), true)
        return word
    }
    private fun ScriptTracker.speak(s: String) = speak(s.split(" "))

    @Test fun `follows a clean reading word by word`() {
        val t = tracker()
        var worst = 0
        for (s in script.sentences) t.speak(wordsOf(s.firstWord, s.endWord)) { i -> worst = maxOf(worst, abs(t.word - (s.firstWord + i + 1))) }
        assertEquals(script.words.size, t.word)
        assertTrue("worst lag $worst", worst <= 3)
        assertEquals(TrackingStatus.FINISHED, t.onSpeech("goodbye", false).status)
    }

    @Test fun `confidence is high on script and falls off script`() {
        val t = tracker()
        t.speak(wordsOf(0, 14))
        val on = t.onSpeech(wordsOf(14, 18).joinToString(" "), true).confidence
        val off = t.onSpeech("my dog ate seven purple bananas on tuesday morning", true).confidence
        assertTrue("on=$on", on > 0.7f)
        assertTrue("off=$off", off < 0.35f)
    }

    @Test fun `a pause or a repeated result does not move the text`() {
        val t = tracker()
        val at = t.speak(wordsOf(0, 10))
        repeat(50) { assertFalse(t.onSpeech("", it % 7 == 0).moved) }
        assertEquals(at, t.word)
    }

    @Test fun `ad libs do not move the text`() {
        val t = tracker()
        val at = t.speak(wordsOf(0, sentence(1).endWord))
        t.speak("oh by the way my neighbour just started drilling into the wall so please ignore that noise it will be over soon i hope")
        assertEquals(at, t.word)
        assertEquals(TrackingStatus.SEARCHING, t.onSpeech("sorry about that", true).status)
        val next = sentence(2)
        t.speak(wordsOf(next.firstWord, next.firstWord + 7))
        assertEquals(next.firstWord + 7, t.word)
    }

    @Test fun `common words alone never cause a jump`() {
        val t = tracker()
        val at = t.speak(wordsOf(0, sentence(1).endWord))
        t.speak("and the to and the the to you and the")
        assertTrue("moved from $at to ${t.word}", t.word - at in 0..2)
    }

    @Test fun `repeating a phrase does not jump to its other occurrence`() {
        // "press the red button" and "When you are" occur twice in the script.
        val first = script.sentences.first { script.sentenceText(it.index).startsWith("When you are ready") }
        val second = script.sentences.first { script.sentenceText(it.index).startsWith("When you are finished") }
        val t = tracker(first.firstWord)
        t.speak("when you are ready press the red button")
        t.speak("press the red button")
        t.speak("press the red button")
        assertTrue("moved to ${t.word}, expected ${first.firstWord}..${first.endWord}", t.word in first.firstWord..first.endWord)

        val u = tracker(second.firstWord)
        u.speak("when you are finished press the red button")
        u.speak("press the red button")
        assertTrue("moved to ${u.word}, expected ${second.firstWord}..${second.endWord}", u.word in second.firstWord..second.endWord)
    }

    @Test fun `duplicate opening phrase keeps the nearer occurrence`() {
        val later = script.sentences.last { script.sentenceText(it.index).startsWith("Welcome to DUALCAM") }
        val t = tracker(later.firstWord)
        t.speak("welcome to dual cam is also what")
        assertTrue(t.word in later.firstWord + 4..later.endWord)
        val start = tracker()
        start.speak("welcome to dual cam")
        assertTrue(start.word <= 4)
    }

    @Test fun `skipped words are bridged`() {
        val t = tracker()
        val w = wordsOf(0, 30).filterIndexed { i, _ -> i % 5 != 3 }
        t.speak(w)
        assertTrue("at ${t.word}", t.word in 29..30)
    }

    @Test fun `a skipped sentence is caught up within a few words`() {
        val t = tracker()
        t.speak(wordsOf(0, sentence(1).endWord))
        val target = sentence(3)
        var caughtAt = -1
        t.speak(wordsOf(target.firstWord, target.endWord)) { i -> if (caughtAt < 0 && t.word >= target.firstWord) caughtAt = i + 1 }
        assertEquals(target.endWord, t.word)
        assertTrue("caught up after $caughtAt words", caughtAt in 1..6)
    }

    @Test fun `a distant jump is found once the speaker is clearly there`() {
        val t = tracker()
        t.speak(wordsOf(0, sentence(1).endWord))
        val target = script.sentences.first { script.sentenceText(it.index).startsWith("Nothing is uploaded") }
        t.speak(wordsOf(target.firstWord, target.endWord) + wordsOf(target.endWord, target.endWord + 5))
        assertTrue("at ${t.word}", t.word >= target.endWord)
    }

    @Test fun `going back to an earlier paragraph is followed after enough evidence`() {
        val from = script.sentences.first { script.sentenceText(it.index).startsWith("If you pause") }
        val back = script.sentences.first { script.sentenceText(it.index).startsWith("The second phone shows") }
        val t = tracker(from.firstWord)
        t.speak(wordsOf(from.firstWord, from.endWord))
        val before = t.word
        t.speak(wordsOf(back.firstWord, back.firstWord + 3))
        assertEquals("too little evidence to go back", before, t.word)
        t.speak(wordsOf(back.firstWord + 3, back.endWord))
        assertEquals(back.endWord, t.word)
    }

    @Test fun `manual correction wins over words spoken before it`() {
        val t = tracker()
        t.onSpeech(wordsOf(0, 12).joinToString(" "), false)
        val target = sentence(5).firstWord
        t.moveTo(target)
        assertEquals(target, t.word)
        // The open utterance still contains the old words.
        t.onSpeech((wordsOf(0, 12) + wordsOf(target, target + 3)).joinToString(" "), false)
        assertEquals(target + 3, t.word)
    }

    @Test fun `numbers in the script match spoken numbers`() {
        val s = ScriptIndex.build("In 2026 we sold 1,200 cameras for $25 each. That is 40% more than before.")
        val t = ScriptTracker(s)
        t.onSpeech("in twenty twenty six we sold twelve hundred cameras for twenty five dollars each", true)
        assertEquals(s.sentences[1].firstWord, t.word)
        t.onSpeech("that is forty percent more than before", true)
        assertEquals(s.words.size, t.word)
    }

    @Test fun `works for hindi and chinese`() {
        val hi = ScriptIndex.build("नमस्ते और स्वागत है। आज हम कैमरा के बारे में बात करेंगे। यह बहुत आसान है।")
        val t = ScriptTracker(hi)
        t.onSpeech("नमस्ते और स्वागत है आज हम कैमरा", false)
        assertEquals(7, t.word)
        val zh = ScriptIndex.build("大家好，欢迎使用双机摄像。今天我们介绍提词器。")
        val z = ScriptTracker(zh)
        z.onSpeech("大家 好 欢迎 使用 双 机", false)
        assertEquals(9, z.word)
    }

    /** Statistical test: many simulated readings through an unreliable recogniser. */
    @Test fun `keeps following with realistic recognition errors`() {
        for ((rate, maxLost) in listOf(0.10 to 0.02, 0.20 to 0.06, 0.30 to 0.15)) {
            var samples = 0; var lost = 0; var wrongJumps = 0; var finished = 0
            val runs = 60
            repeat(runs) { seed ->
                val r = Random(seed)
                val t = tracker()
                val noise = listOf("a", "is", "it", "uh", "ship", "candle", "were", "than", "they", "main", "video")
                for (s in script.sentences) {
                    val heard = ArrayList<String>()
                    for (i in s.firstWord until s.endWord) {
                        val w = wordsOf(i, i + 1)[0]
                        val x = r.nextDouble()
                        when {
                            x < rate * 0.35 -> Unit                                   // deletion
                            x < rate * 0.75 -> heard += noise[r.nextInt(noise.size)]  // substitution
                            x < rate -> { heard += noise[r.nextInt(noise.size)]; heard += w } // insertion
                            else -> heard += w
                        }
                        val before = t.word
                        t.onSpeech(heard.joinToString(" "), false)
                        samples++
                        if (abs(t.word - (i + 1)) > 6) lost++
                        if (abs(t.word - (i + 1)) > 12 && t.word != before) wrongJumps++
                    }
                    t.onSpeech(heard.joinToString(" "), true)
                }
                if (script.words.size - t.word <= 4) finished++
            }
            println("word error rate ${(rate * 100).toInt()}%: off by more than 6 words in ${"%.2f".format(100.0 * lost / samples)}% of updates, wrong jumps $wrongJumps of $samples, finished $finished/$runs")
            assertTrue("rate=$rate lost=${lost.toDouble() / samples}", lost.toDouble() / samples <= maxLost)
            assertTrue("rate=$rate wrong jumps=$wrongJumps", wrongJumps <= samples / 1000)
            assertTrue("rate=$rate finished=$finished", finished >= runs * 9 / 10)
        }
    }

    @Test fun `an update on a long script is fast enough for every partial result`() {
        val long = ScriptIndex.build(List(60) { text }.joinToString("\n"))
        val t = ScriptTracker(long)
        repeat(30) { t.onSpeech("completely unrelated words that match nothing here number $it", true) }
        val start = System.nanoTime()
        repeat(50) { t.onSpeech("still nothing useful to find in that text $it", false) }
        val ms = (System.nanoTime() - start) / 50e6
        println("full search over ${long.words.size} words: ${"%.1f".format(ms)} ms")
        assertTrue("$ms ms", ms < 60)
    }
}
