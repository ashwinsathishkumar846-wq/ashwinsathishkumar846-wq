package com.dualcam.core.text

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Fuzzy word similarity in 0..1, tuned for recogniser mistakes rather than typing mistakes. */
object Similarity {

    fun of(a: String, b: String): Float {
        if (a == b) return 1f
        if (a.isEmpty() || b.isEmpty()) return 0f
        val longest = max(a.length, b.length)
        val shortest = min(a.length, b.length)
        // Very short words have no redundancy: "in" and "on" are different words.
        if (longest <= 2) return 0f
        if (abs(a.length - b.length) > longest / 2) return 0f

        val edit = 1f - editDistance(a, b).toFloat() / longest
        // Inflections and partial results: "record" / "recording", "camera" / "cameras".
        val prefix = a.commonPrefixWith(b).length
        val stem = if (shortest >= 4 && prefix == shortest) 0.72f + 0.25f * shortest / longest else 0f
        val key = if (shortest >= 4 && soundKey(a) == soundKey(b)) 0.8f else 0f
        return max(edit, max(stem, key))
    }

    /** Optimal string alignment distance (insert, delete, substitute, transpose). */
    fun editDistance(a: String, b: String): Int {
        var prev2 = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = min(v, prev2[j - 2] + 1)
                cur[j] = v
            }
            val t = prev2; prev2 = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** Consonant skeleton with common sound-alikes merged. Only meaningful for Latin text. */
    internal fun soundKey(w: String): String {
        val s = w.replace("ph", "f").replace("ght", "t").replace("ck", "k").replace("wh", "w").replace("kn", "n")
        val out = StringBuilder()
        s.forEachIndexed { i, c ->
            val m = when (c) {
                'a', 'e', 'i', 'o', 'u', 'y', 'h' -> if (i == 0) 'a' else return@forEachIndexed
                'c', 'q' -> 'k'
                'z' -> 's'
                else -> c
            }
            if (out.isEmpty() || out.last() != m) out.append(m)
        }
        return out.toString()
    }
}
