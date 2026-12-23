package com.dualcam.core.text

/** One written word of the script. [index] is the token index exchanged between the phones. */
data class ScriptWord(val index: Int, val sentence: Int, val start: Int, val end: Int)

/** One sentence. Offsets point into [ScriptIndex.text]; words are [firstWord] until [endWord]. */
data class ScriptSentence(val index: Int, val start: Int, val end: Int, val firstWord: Int, val endWord: Int)

/** A normalised word used for matching. A written word such as "2024" can produce several. */
data class MatchToken(val text: String, val word: Int, val skippable: Boolean)

/**
 * Immutable, deterministic index of a script. Both phones build it from the same text with the
 * same code, so a token index means the same word on both screens and the text itself never has
 * to be sent again.
 */
class ScriptIndex private constructor(
    val text: String,
    val words: List<ScriptWord>,
    val sentences: List<ScriptSentence>,
    val tokens: List<MatchToken>,
) {
    private val firstTokenOfWord = IntArray(words.size + 1) { tokens.size }.also { arr ->
        for (i in tokens.indices.reversed()) arr[tokens[i].word] = i
    }

    val isEmpty: Boolean get() = words.isEmpty()

    fun sentenceText(i: Int): String = text.substring(sentences[i].start, sentences[i].end)

    fun sentenceOfWord(word: Int): Int = if (isEmpty) 0 else words[word.coerceIn(0, words.lastIndex)].sentence

    fun firstToken(word: Int): Int = if (isEmpty) 0 else firstTokenOfWord[word.coerceIn(0, words.size)]

    /** Fraction of the script that lies before [word], in 0..1. */
    fun progress(word: Int): Float = if (words.size <= 1) 0f else (word.toFloat() / words.lastIndex).coerceIn(0f, 1f)

    companion object {
        val EMPTY = ScriptIndex("", emptyList(), emptyList(), emptyList())

        private const val TERMINATORS = ".!?…。！？।॥؟۔"
        private const val CLOSERS = "\"'”’»)]」』"
        private val abbreviations = setOf(
            "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc", "eg", "ie", "no", "inc", "ltd", "co", "approx", "dept", "fig",
        )

        fun build(text: String): ScriptIndex {
            val spans = WordSplitter.split(text)
            if (spans.isEmpty()) return ScriptIndex(text, emptyList(), emptyList(), emptyList())

            val words = ArrayList<ScriptWord>(spans.size)
            val tokens = ArrayList<MatchToken>(spans.size)
            val sentences = ArrayList<ScriptSentence>()
            var sentenceFirst = 0

            fun closeSentence(lastWord: Int, end: Int) {
                sentences += ScriptSentence(sentences.size, words[sentenceFirst].start, end, sentenceFirst, lastWord + 1)
                sentenceFirst = lastWord + 1
            }

            spans.forEachIndexed { i, span ->
                val raw = text.substring(span.start, span.end)
                words += ScriptWord(i, sentences.size, span.start, span.end)
                val expanded = SpokenForms.expand(raw)
                val skippable = expanded.size > 1 || expanded.any { t -> t.any(Char::isDigit) }
                expanded.forEach { tokens += MatchToken(it, i, skippable) }

                val gapEnd = if (i + 1 < spans.size) spans[i + 1].start else text.length
                val end = sentenceEnd(text, span, gapEnd)
                if (end >= 0 || i == spans.lastIndex) {
                    closeSentence(i, if (end >= 0) end else trimmedEnd(text, span.end, gapEnd))
                }
            }
            return ScriptIndex(text, words, sentences, tokens)
        }

        /** End offset of the sentence if one finishes in the gap after [span], otherwise -1. */
        private fun sentenceEnd(text: String, span: WordSplitter.Span, gapEnd: Int): Int {
            var i = span.end
            while (i < gapEnd) {
                val c = text[i]
                if (c == '\n') return trimmedEnd(text, span.end, i)
                if (c in TERMINATORS) {
                    if (c == '.' && !endsAtFullStop(text, span, i, gapEnd)) { i++; continue }
                    var end = i + 1
                    while (end < gapEnd && (text[end] in TERMINATORS || text[end] in CLOSERS)) end++
                    return end
                }
                i++
            }
            return -1
        }

        private fun endsAtFullStop(text: String, span: WordSplitter.Span, dot: Int, gapEnd: Int): Boolean {
            if (dot + 1 < gapEnd && !text[dot + 1].isWhitespace() && text[dot + 1] !in CLOSERS && text[dot + 1] !in TERMINATORS) return false
            if (dot + 1 == gapEnd && gapEnd < text.length) return false // "dualcam.app"
            if (dot != span.end) return true
            val word = text.substring(span.start, span.end)
            if (word.length == 1 && word[0].isUpperCase() && word != "I") return false // initials
            return word.lowercase() !in abbreviations
        }

        private fun trimmedEnd(text: String, from: Int, to: Int): Int {
            var end = to
            while (end > from && text[end - 1].isWhitespace()) end--
            return end
        }
    }
}
