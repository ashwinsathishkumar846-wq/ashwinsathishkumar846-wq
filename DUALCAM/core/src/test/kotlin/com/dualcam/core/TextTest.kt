package com.dualcam.core

import com.dualcam.core.text.ScriptIndex
import com.dualcam.core.text.Similarity
import com.dualcam.core.text.SpokenForms
import com.dualcam.core.text.TextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTest {
    @Test fun `case punctuation and accents are ignored`() {
        assertEquals(listOf("dont", "stop", "naive", "cafe"), TextNormalizer.words("Don’t STOP… naïve, café!"))
        assertEquals(TextNormalizer.words("don't"), TextNormalizer.words("Don’t"))
    }

    @Test fun `hyphenated words are split like recognisers do`() =
        assertEquals(listOf("voice", "following", "camera"), TextNormalizer.words("voice-following camera"))

    @Test fun `indic vowel signs survive`() {
        assertEquals("हिन्दी", TextNormalizer.word("हिन्दी"))
        assertTrue(TextNormalizer.word("की") != TextNormalizer.word("का"))
    }

    @Test fun `unspaced scripts are split into characters`() =
        assertEquals(listOf("你", "好", "世", "界"), TextNormalizer.words("你好，世界。"))

    @Test fun `recogniser markers are dropped`() = assertEquals(listOf("hello", "there"), TextNormalizer.words("hello [unk] there"))

    @Test fun `numbers become spoken words`() {
        assertEquals("twenty five dollars", SpokenForms.expand("$25").joinToString(" "))
        assertEquals("twenty twenty six", SpokenForms.expand("2026").joinToString(" "))
        assertEquals("forty percent", SpokenForms.expand("40%").joinToString(" "))
        assertEquals("three point five", SpokenForms.expand("3.5").joinToString(" "))
        assertEquals("twenty first", SpokenForms.expand("21st").joinToString(" "))
        assertEquals("one million two hundred thousand", SpokenForms.expand("1,200,000").joinToString(" "))
        assertEquals("nineteen oh five", SpokenForms.expand("1905").joinToString(" "))
    }

    @Test fun `sentences respect abbreviations decimals and domains`() {
        val s = ScriptIndex.build("Dr. Rao paid 3.5 dollars at dualcam.app today. \"Really?\" she asked.\nYes! J. Smith agreed")
        assertEquals(
            listOf("Dr. Rao paid 3.5 dollars at dualcam.app today.", "Really?\"", "she asked.", "Yes!", "J. Smith agreed"),
            s.sentences.indices.map(s::sentenceText),
        )
    }

    @Test fun `every word belongs to exactly one sentence and offsets are exact`() {
        val text = "Hello world.  This is\n\nDUALCAM — 2 phones, 1 script! नमस्ते दुनिया। 你好。"
        val s = ScriptIndex.build(text)
        s.sentences.forEach { sen -> (sen.firstWord until sen.endWord).forEach { assertEquals(sen.index, s.words[it].sentence) } }
        assertEquals(s.words.size, s.sentences.sumOf { it.endWord - it.firstWord })
        assertEquals("DUALCAM", s.words[4].let { text.substring(it.start, it.end) })
        assertTrue(s.tokens.zipWithNext().all { (a, b) -> a.word <= b.word })
    }

    @Test fun `empty and symbol only scripts are safe`() {
        for (t in listOf("", "   \n", "...!?", "— – $ %")) assertTrue(t, ScriptIndex.build(t).isEmpty)
    }

    @Test fun `similarity accepts recogniser slips and rejects different words`() {
        fun ok(a: String, b: String) = assertTrue("$a~$b ${Similarity.of(a, b)}", Similarity.of(a, b) >= 0.7f)
        fun no(a: String, b: String) = assertTrue("$a!~$b ${Similarity.of(a, b)}", Similarity.of(a, b) < 0.7f)
        ok("camera", "cameras"); ok("record", "recording"); ok("teleprompter", "telepromter"); ok("synchronise", "synchronize"); ok("their", "there")
        no("in", "on"); no("cat", "dog"); no("camera", "command"); no("start", "stop"); no("the", "a")
    }
}
