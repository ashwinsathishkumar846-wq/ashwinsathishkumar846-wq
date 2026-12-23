package com.dualcam.core.prompter

/** Turns a speed in words per minute into whole-word steps without accumulating rounding error. */
class AutoScroller {
    private var carry = 0.0
    private var lastMs = -1L

    fun reset() { carry = 0.0; lastMs = -1L }

    /** Words to advance since the previous call. */
    fun advance(nowMs: Long, wordsPerMinute: Int): Int {
        val last = lastMs
        lastMs = nowMs
        if (last < 0) return 0
        // A long gap means the app was suspended. Do not leap ahead.
        val dt = (nowMs - last).coerceIn(0, 1000)
        carry += dt * wordsPerMinute / 60_000.0
        val whole = carry.toInt()
        carry -= whole
        return whole
    }

    companion object {
        const val MIN_WPM = 40
        const val MAX_WPM = 320
        const val DEFAULT_WPM = 140
    }
}
