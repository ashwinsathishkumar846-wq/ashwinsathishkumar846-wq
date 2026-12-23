package com.dualcam.core.speech

import com.dualcam.core.text.ScriptIndex
import com.dualcam.core.text.SpokenForms
import java.util.Locale

/**
 * Derives the phrases a recogniser should expect from the script. Unlike the matcher's
 * normalisation this keeps the spelling recognisers have in their vocabulary: accents and
 * apostrophes stay, case and punctuation go, numbers are written as English words.
 */
object SpeechHints {
    fun phrases(script: ScriptIndex, language: String): List<String> {
        val locale = Locale.forLanguageTag(language)
        val english = locale.language == "en"
        return script.sentences.map { s ->
            (s.firstWord until s.endWord).flatMap { i ->
                val raw = script.words[i].let { script.text.substring(it.start, it.end) }
                if (raw.any { it.isDigit() } || raw == "&") {
                    if (english) SpokenForms.expand(raw) else emptyList()
                } else {
                    listOf(raw.replace('’', '\'').replace('ʼ', '\'').lowercase(locale).trim('%', '$', '€', '£', '₹'))
                }
            }.filter { it.isNotEmpty() }.joinToString(" ")
        }.filter { it.isNotEmpty() }.distinct()
    }
}
