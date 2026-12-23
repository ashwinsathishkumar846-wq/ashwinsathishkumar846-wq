package com.dualcam.core.text

import java.text.Normalizer
import java.util.Locale

/**
 * Turns written or recognised words into comparable forms.
 *
 * Script text and recogniser output go through exactly the same code, so the matcher only ever
 * compares like with like: "Don’t," and "dont" both become "dont".
 */
object TextNormalizer {

    /** Case, accent and punctuation insensitive form of a single word. May be empty. */
    fun word(raw: String): String {
        if (raw.isEmpty()) return ""
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFKD).lowercase(Locale.ROOT)
        val out = StringBuilder(decomposed.length)
        var lastBase = 0
        var i = 0
        while (i < decomposed.length) {
            val cp = decomposed.codePointAt(i)
            i += Character.charCount(cp)
            when (Character.getType(cp).toByte()) {
                // Accents are noise in Latin, Greek, Cyrillic and Arabic text, but in Indic and
                // Thai scripts combining marks are vowels and must survive.
                Character.NON_SPACING_MARK -> if (!stripsMarks(lastBase)) out.appendCodePoint(cp)
                Character.COMBINING_SPACING_MARK -> out.appendCodePoint(cp)
                else -> if (Character.isLetterOrDigit(cp)) {
                    lastBase = cp
                    out.appendCodePoint(cp)
                }
            }
        }
        return Normalizer.normalize(out, Normalizer.Form.NFC)
    }

    private fun stripsMarks(base: Int): Boolean {
        if (base == 0) return true
        return when (Character.UnicodeScript.of(base)) {
            Character.UnicodeScript.LATIN,
            Character.UnicodeScript.GREEK,
            Character.UnicodeScript.CYRILLIC,
            Character.UnicodeScript.ARABIC,
            Character.UnicodeScript.HEBREW -> true
            else -> false
        }
    }

    /** Scripts written without spaces: every character is its own token. */
    fun isUnspacedScript(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.THAI,
        Character.UnicodeScript.LAO,
        Character.UnicodeScript.KHMER,
        Character.UnicodeScript.MYANMAR -> true
        else -> false
    }

    /**
     * Splits free text into normalised words, using the same rules as [ScriptIndex]. Used for
     * recogniser output. Bracketed recogniser markers such as "[unk]" are dropped.
     */
    fun words(text: String): List<String> {
        val out = ArrayList<String>()
        for (span in WordSplitter.split(text)) {
            val raw = text.substring(span.start, span.end)
            if (isMarker(text, span)) continue
            out += SpokenForms.expand(raw)
        }
        return out
    }

    private fun isMarker(text: String, span: WordSplitter.Span): Boolean =
        span.start > 0 && span.end < text.length &&
            (text[span.start - 1] == '[' && text[span.end] == ']' ||
                text[span.start - 1] == '<' && text[span.end] == '>')
}

/** Finds word boundaries in raw text without modifying it, so offsets stay valid for display. */
object WordSplitter {
    data class Span(val start: Int, val end: Int)

    fun split(text: String): List<Span> {
        val spans = ArrayList<Span>()
        var start = -1
        var i = 0
        fun close(end: Int) {
            if (start >= 0) spans += Span(start, end)
            start = -1
        }
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val next = i + Character.charCount(cp)
            when {
                TextNormalizer.isUnspacedScript(cp) && Character.isLetterOrDigit(cp) -> {
                    close(i)
                    var end = next
                    while (end < text.length && isMark(text.codePointAt(end))) {
                        end += Character.charCount(text.codePointAt(end))
                    }
                    spans += Span(i, end)
                    i = end
                    continue
                }
                Character.isLetterOrDigit(cp) || cp == '$'.code || cp == '€'.code || cp == '£'.code || cp == '₹'.code ->
                    if (start < 0) start = i
                isMark(cp) || cp == '%'.code -> Unit // stays attached to the open word
                cp == '&'.code -> { close(i); spans += Span(i, next) }
                isInnerJoiner(text, i, next) -> Unit
                else -> close(i)
            }
            i = next
        }
        close(text.length)
        return spans.filter { s -> SpokenForms.expand(text.substring(s.start, s.end)).isNotEmpty() }
    }

    private fun isMark(cp: Int): Boolean {
        val t = Character.getType(cp).toByte()
        return t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK || t == Character.ENCLOSING_MARK
    }

    /** Apostrophes inside words, and separators inside numbers, do not end a word. */
    private fun isInnerJoiner(text: String, i: Int, next: Int): Boolean {
        if (i == 0 || next >= text.length) return false
        val c = text[i]
        val prev = text[i - 1]
        val following = text[next]
        return when (c) {
            '\'', '’', 'ʼ' -> prev.isLetterOrDigit() && following.isLetterOrDigit()
            '.', ',' -> prev.isDigit() && following.isDigit()
            else -> false
        }
    }
}
