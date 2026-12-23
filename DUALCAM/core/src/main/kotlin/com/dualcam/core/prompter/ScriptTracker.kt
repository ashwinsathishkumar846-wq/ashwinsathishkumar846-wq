package com.dualcam.core.prompter

import com.dualcam.core.text.MatchToken
import com.dualcam.core.text.ScriptIndex
import com.dualcam.core.text.Similarity
import com.dualcam.core.text.TextNormalizer
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class TrackingStatus {
    /** Nothing has been matched yet. */
    WAITING,
    /** The speaker is on script. */
    FOLLOWING,
    /** Recent words did not match. The last reliable position is kept. */
    HOLDING,
    /** Many words in a row did not match, so the whole script is being searched. */
    SEARCHING,
    /** The last word of the script has been spoken. */
    FINISHED,
}

/**
 * @property word index of the next written word to be spoken; equals the word count when finished.
 * @property moved true when this update changed [word].
 */
data class TrackingUpdate(
    val word: Int,
    val confidence: Float,
    val status: TrackingStatus,
    val moved: Boolean,
)

data class TrackerConfig(
    val windowWords: Int = 12,
    val lookBehind: Int = 90,
    val lookAhead: Int = 80,
    val localReach: Int = 6,
    val nearReach: Int = 45,
    val minSimilarity: Float = 0.7f,
    /** Unmatched words in a row before the whole script is searched. */
    val lostAfterWords: Int = 8,
)

/**
 * Follows a speaker through a script from noisy recogniser output.
 *
 * Each update aligns the last few spoken words with a bounded region of the script using a local
 * alignment with affine gaps (so skipping one word is cheap and skipping a sentence costs little
 * more). Every possible end position is then scored against a prior that prefers staying close to
 * the last reliable position. A move is only accepted when the evidence fits its size:
 *
 *  - up to [TrackerConfig.localReach] words ahead: a couple of matching words;
 *  - a skipped sentence or two: several matching words, a clear winner and confirmation;
 *  - anywhere else, or backwards: a long run of *newly spoken* matching words, confirmed while
 *    the speaker keeps advancing through that part of the script.
 *
 * Anything weaker leaves the position untouched, which is what keeps the prompter still during
 * pauses, ad-libs, repeated phrases and recognition errors.
 *
 * Not thread safe: confine it to one coroutine.
 */
class ScriptTracker(
    private val script: ScriptIndex,
    private val config: TrackerConfig = TrackerConfig(),
) {
    private val tokens: List<MatchToken> = script.tokens
    private val weights: FloatArray = tokenWeights(tokens)

    private val committed = ArrayDeque<String>()
    private var committedTotal = 0
    private var partial: List<String> = emptyList()
    /** Leading words of the open utterance that belong to the position before a re-anchor. */
    private var ignoreInUtterance = 0

    /** Next token expected to be spoken. */
    private var cursor = 0
    /** Global index of the first spoken word not yet used as evidence for the current position. */
    private var freshFrom = 0
    private var lastWindow: List<String> = emptyList()
    private var lastTotal = 0
    private var lastMatchTotal = 0
    private var pending: Pending? = null
    private var confidence = 0f
    private var everMatched = false

    private class Pending(val kind: Move, val cursor: Int, val total: Int, val confirmations: Int)
    private enum class Move { STAY, LOCAL, NEAR, FAR, BACK }

    val word: Int get() = wordOf(cursor)

    /** Re-anchors after a manual correction. Words spoken before this call are forgotten. */
    fun moveTo(word: Int) {
        cursor = script.firstToken(word.coerceIn(0, script.words.size))
        committed.clear()
        ignoreInUtterance += partial.size
        partial = emptyList()
        freshFrom = committedTotal
        lastMatchTotal = committedTotal
        lastWindow = emptyList()
        lastTotal = committedTotal
        pending = null
        everMatched = false
        confidence = 0f
    }

    /**
     * @param text the recogniser's current text for the open utterance (not just the new words)
     * @param isFinal true when the utterance is closed and the next one starts from scratch
     */
    fun onSpeech(text: String, isFinal: Boolean): TrackingUpdate {
        val spoken = TextNormalizer.words(text).filter { it !in fillers }
        val fresh = if (spoken.size > ignoreInUtterance) spoken.subList(ignoreInUtterance, spoken.size) else emptyList()
        if (isFinal) {
            fresh.forEach(committed::addLast)
            committedTotal += fresh.size
            while (committed.size > config.windowWords * 2) committed.removeFirst()
            partial = emptyList()
            ignoreInUtterance = 0
        } else {
            partial = fresh
        }

        val total = committedTotal + partial.size
        val newWords = (total - lastTotal).coerceIn(1, 12)
        val window = (committed + partial).takeLast(config.windowWords)
        if (script.isEmpty || window.isEmpty() || (window == lastWindow && total == lastTotal)) return snapshot(false)
        lastWindow = window
        lastTotal = total
        freshFrom = min(freshFrom, total)
        lastMatchTotal = min(lastMatchTotal, total)

        val lost = total - lastMatchTotal >= config.lostAfterWords
        val lo = if (lost) 0 else max(0, cursor - config.lookBehind)
        val hi = if (lost) tokens.size else min(tokens.size, cursor + config.lookAhead)
        val candidate = align(window, lo, hi, total)
        val moved = candidate != null && consider(candidate, total, newWords)
        if (candidate == null) confidence *= decay(newWords)
        return snapshot(moved)
    }

    private fun snapshot(moved: Boolean): TrackingUpdate {
        val unmatched = lastTotal - lastMatchTotal
        val status = when {
            script.isEmpty || !everMatched && unmatched < config.lostAfterWords -> TrackingStatus.WAITING
            cursor >= tokens.size -> TrackingStatus.FINISHED
            unmatched >= config.lostAfterWords -> TrackingStatus.SEARCHING
            unmatched >= 3 -> TrackingStatus.HOLDING
            else -> TrackingStatus.FOLLOWING
        }
        return TrackingUpdate(word, confidence.coerceIn(0f, 1f), status, moved)
    }

    private fun wordOf(token: Int): Int = if (token >= tokens.size) script.words.size else tokens[token].word

    // ---------------------------------------------------------------- decision

    private class Candidate(
        val next: Int,          // cursor if accepted
        val matches: Int,       // matched words in the tail run
        val freshMatches: Int,  // ... that were spoken since the last accepted move
        val weight: Float,      // summed informativeness of all matches
        val freshWeight: Float, // ... and of the newly spoken ones
        val density: Float,     // matched share of the words spanned by the tail run
        val margin: Float,      // lead over the best different position
        val endIsFresh: Boolean,
    )

    private fun decay(words: Int) = 0.85f.pow(words)

    private fun consider(c: Candidate, total: Int, newWords: Int): Boolean {
        val distance = c.next - cursor
        val strength = (0.45f * c.density + 0.4f * min(1f, c.weight / 3f) + 0.15f * (c.margin / 1.2f).coerceIn(0f, 1f))
        val kind = when {
            distance in -config.localReach..0 -> Move.STAY
            distance in 1..config.localReach -> Move.LOCAL
            distance in 1..config.nearReach -> Move.NEAR
            distance > 0 -> Move.FAR
            else -> Move.BACK
        }
        val enough = c.endIsFresh && when (kind) {
            Move.STAY -> c.matches >= 2
            // Newly spoken words must carry the move; "the" after an ad-lib is not enough. One word
            // suffices when it directly continues what was matched before.
            Move.LOCAL -> c.freshMatches >= 2 && c.freshWeight >= 0.9f && c.density >= 0.6f ||
                c.density >= 0.7f && (distance <= 2 && c.freshWeight >= (if (c.density > 0.95f) 0.3f else 0.55f) || distance <= 4 && c.freshWeight >= 0.8f)
            Move.NEAR -> c.matches >= 3 && c.freshMatches >= 2 && c.weight >= 2.1f && c.margin >= 0.45f && c.density >= 0.6f
            Move.FAR -> c.freshMatches >= 5 && c.weight >= 3.6f && c.margin >= 0.9f && c.density >= 0.7f
            Move.BACK -> c.freshMatches >= 5 && c.weight >= 3.6f && c.margin >= 0.7f && c.density >= 0.8f
        }
        if (!enough) {
            confidence *= decay(newWords)
            return false
        }
        confidence = confidence * 0.4f + 0.6f * strength
        if (kind == Move.STAY) {
            // Re-reading the last few words: on script, but nothing to move.
            // These words are used up: they must not support a later jump as well.
            pending = null
            lastMatchTotal = total
            freshFrom = total
            return false
        }

        val needed = when (kind) {
            Move.LOCAL -> 1
            Move.NEAR -> if (c.matches >= 5 && c.margin >= 1.2f) 1 else 2
            else -> 2
        }
        val previous = pending
        val confirms = previous != null && previous.kind == kind && total > previous.total &&
            c.next > previous.cursor && c.next - previous.cursor <= (total - previous.total) + 3
        val confirmations = if (confirms) previous!!.confirmations + 1 else 1
        if (confirmations < needed) {
            // Same words again (a revised partial) must not count as a second confirmation.
            if (previous == null || previous.kind != kind || total > previous.total) {
                pending = Pending(kind, c.next, total, confirmations)
            }
            return false
        }
        pending = null
        cursor = c.next
        freshFrom = total
        lastMatchTotal = total
        everMatched = true
        return true
    }

    // ---------------------------------------------------------------- alignment

    private val fromStart: Byte = 0
    private val fromMatch: Byte = 1
    private val fromScriptGap: Byte = 2
    private val fromSpokenGap: Byte = 3

    private fun align(spoken: List<String>, lo: Int, hi: Int, total: Int): Candidate? {
        val rows = spoken.size
        val cols = hi - lo
        if (cols <= 0) return null
        val width = cols + 1
        val none = -1e6f
        // m: ends in a match; x: ends skipping script words; y: ends skipping spoken words.
        val m = FloatArray((rows + 1) * width) { none }
        val x = FloatArray((rows + 1) * width) { none }
        val y = FloatArray((rows + 1) * width) { none }
        val mFrom = ByteArray((rows + 1) * width)
        val xFrom = ByteArray((rows + 1) * width)
        val yFrom = ByteArray((rows + 1) * width)

        for (i in 1..rows) {
            val w = spoken[i - 1]
            for (j in 1..cols) {
                val at = i * width + j
                val diag = at - width - 1
                val left = at - 1
                val up = at - width
                val t = lo + j - 1

                val sim = Similarity.of(w, tokens[t].text)
                if (sim >= config.minSimilarity) {
                    var best = 0f; var from = fromStart
                    if (m[diag] > best) { best = m[diag]; from = fromMatch }
                    if (x[diag] > best) { best = x[diag]; from = fromScriptGap }
                    if (y[diag] > best) { best = y[diag]; from = fromSpokenGap }
                    m[at] = best + weights[t] * sim * sim
                    mFrom[at] = from
                }
                // Skipping a written word. Numbers and symbols are free: they are often read differently.
                val open = if (tokens[t].skippable) 0.05f else 0.45f
                val extend = if (tokens[t].skippable) 0f else 0.05f
                if (m[left] - open >= x[left] - extend) { x[at] = m[left] - open; xFrom[at] = fromMatch }
                else { x[at] = x[left] - extend; xFrom[at] = fromScriptGap }
                if (y[left] - open > x[at]) { x[at] = y[left] - open; xFrom[at] = fromSpokenGap }
                // An extra or misheard spoken word.
                if (m[up] - 0.35f >= y[up] - 0.3f) { y[at] = m[up] - 0.35f; yFrom[at] = fromMatch }
                else { y[at] = y[up] - 0.3f; yFrom[at] = fromSpokenGap }
            }
        }

        // A position must be supported by one of the three most recent words.
        var bestScore = 0f; var bestRow = 0; var bestCol = 0
        val endScore = FloatArray(width) { none }
        for (j in 1..cols) {
            for (i in max(1, rows - 2)..rows) {
                val s = m[i * width + j] - 0.35f * (rows - i) - prior(lo + j - cursor)
                if (s > endScore[j]) endScore[j] = s
                if (s > bestScore) { bestScore = s; bestRow = i; bestCol = j }
            }
        }
        if (bestCol == 0) return null
        var rival = 0f
        for (j in 1..cols) if (abs(j - bestCol) > 3 && endScore[j] > rival) rival = endScore[j]

        // Walk back through the tail run: the contiguous stretch that supports the end position.
        val firstGlobal = total - rows
        var i = bestRow; var j = bestCol
        var state = fromMatch
        var matches = 0; var fresh = 0; var weight = 0f; var freshWeight = 0f; var firstRow = bestRow
        var prevRow = bestRow; var prevCol = bestCol
        while (i > 0 && j > 0) {
            val at = i * width + j
            when (state) {
                fromMatch -> {
                    if (prevCol - j > 4 || prevRow - i > 3) break
                    matches++
                    weight += weights[lo + j - 1]
                    if (firstGlobal + i - 1 >= freshFrom) { fresh++; freshWeight += weights[lo + j - 1] }
                    firstRow = i; prevRow = i; prevCol = j
                    state = mFrom[at]
                    i--; j--
                    if (state == fromStart) break
                }
                fromScriptGap -> { state = xFrom[at]; j-- }
                else -> { state = yFrom[at]; i-- }
            }
        }
        return Candidate(
            next = lo + bestCol,
            matches = matches,
            freshMatches = fresh,
            weight = weight,
            freshWeight = freshWeight,
            density = matches.toFloat() / (rows - firstRow + 1),
            margin = bestScore - rival,
            endIsFresh = firstGlobal + bestRow - 1 >= freshFrom,
        )
    }

    /** Cost of believing the speaker moved by [distance] words. Continuing is free. */
    private fun prior(distance: Int): Float = when {
        distance in 0..config.localReach -> 0.02f * distance
        distance > 0 -> 0.12f + 0.35f * ln(distance.toFloat() / config.localReach)
        else -> 0.25f + 0.4f * ln(1f - distance)
    }

    companion object {
        /** Hesitations that some models transcribe. They never carry position information. */
        private val fillers = setOf("um", "uh", "uhm", "umm", "hmm", "mm", "er", "erm", "huh", "ah")

        /** Long, rare words identify a position much better than "the" or "and". */
        private fun tokenWeights(tokens: List<MatchToken>): FloatArray {
            val counts = HashMap<String, Int>()
            tokens.forEach { counts.merge(it.text, 1, Int::plus) }
            return FloatArray(tokens.size) { i ->
                val t = tokens[i].text
                val cp = t.codePointAt(0)
                val byLength = when {
                    TextNormalizer.isUnspacedScript(cp) -> 0.6f
                    t.length <= 2 -> 0.45f
                    t.length == 3 -> 0.65f
                    t.length == 4 -> 0.85f
                    else -> 1f
                }
                byLength / (1f + 0.25f * ln(counts.getValue(t).toFloat()))
            }
        }
    }
}
