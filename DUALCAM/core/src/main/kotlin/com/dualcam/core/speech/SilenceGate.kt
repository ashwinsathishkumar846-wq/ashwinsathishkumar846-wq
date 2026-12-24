package com.dualcam.core.speech

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Decides which audio blocks are worth decoding. Decoding silence costs as much battery as
 * decoding speech, so after [hangoverBlocks] quiet blocks the recogniser is left idle until the
 * level rises again. [preRollBlocks] keeps the start of the next word.
 *
 * The threshold follows the room's noise floor, so it works in a quiet studio and outdoors.
 */
class SilenceGate(
    private val hangoverBlocks: Int,
    private val preRollBlocks: Int,
) {
    private var noise = 0.004f
    private var quiet = 0
    private val held = ArrayDeque<ShortArray>()

    var isOpen = true
        private set
    var level = 0f
        private set

    /** Returns the blocks to decode now: none while idle, the pre-roll plus [block] on wake-up. */
    fun offer(block: ShortArray, length: Int = block.size): List<ShortArray> {
        val rms = rms(block, length)
        level = min(1f, sqrt(rms) * 1.8f)
        // Falls quickly to a new quiet level, rises slowly so that speech does not lift it.
        noise = if (rms < noise) noise * 0.7f + rms * 0.3f else min(0.03f, noise * 1.003f + 1e-6f)
        val speech = rms > max(FLOOR, noise * 2.2f)
        quiet = if (speech) 0 else quiet + 1

        val copy = block.copyOf(length)
        if (speech && !isOpen) {
            isOpen = true
            val out = held.toList() + copy
            held.clear()
            return out
        }
        if (isOpen && quiet > hangoverBlocks) isOpen = false
        if (isOpen) return listOf(copy)
        held.addLast(copy)
        while (held.size > preRollBlocks) held.removeFirst()
        return emptyList()
    }

    private companion object {
        /** Phones without automatic gain deliver speech from two metres away at a level of about 0.001. */
        const val FLOOR = 0.0006f
    }

    private fun rms(b: ShortArray, n: Int): Float {
        if (n == 0) return 0f
        var sum = 0.0
        for (i in 0 until n) { val v = b[i] / 32768.0; sum += v * v }
        return sqrt(sum / n).toFloat()
    }
}
