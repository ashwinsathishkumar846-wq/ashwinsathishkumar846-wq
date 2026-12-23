package com.dualcam.core.prompter

import kotlinx.serialization.Serializable

@Serializable
enum class DeviceRole { PRIMARY, SECONDARY }

/** What moved the teleprompter. */
@Serializable
enum class CursorSource { INITIAL, AUTO, VOICE, MANUAL }

/**
 * Shared teleprompter position.
 *
 * Ownership rule: both phones keep the *greatest* cursor they have seen. The order is
 *  1. [scriptVersion]: positions in an older script never apply;
 *  2. [epoch]: taking control starts a new epoch, so the newest takeover wins;
 *  3. [source]: if both phones take over at the same moment, a hand on the screen beats voice,
 *     and voice beats auto-scroll;
 *  4. [device]: a remaining tie goes to the primary;
 *  5. [seq]: within one owner's epoch, the latest position.
 *
 * The order is total and does not depend on arrival order or on clocks, so the phones always
 * converge and never overwrite each other in a loop.
 */
@Serializable
data class PromptCursor(
    val scriptId: String,
    val scriptVersion: Long,
    val epoch: Long = 0,
    val source: CursorSource = CursorSource.INITIAL,
    val device: DeviceRole = DeviceRole.PRIMARY,
    val seq: Long = 0,
    /** Next word to be spoken; equals the word count once the script is finished. */
    val tokenIndex: Int = 0,
    val sentenceIndex: Int = 0,
    val timestampMs: Long = 0,
    val confidence: Float = 1f,
) : Comparable<PromptCursor> {
    override fun compareTo(other: PromptCursor): Int = compareValuesBy(
        this, other, { it.scriptVersion }, { it.epoch }, { it.source.ordinal }, { if (it.device == DeviceRole.PRIMARY) 1 else 0 }, { it.seq },
    )

    fun sameOwner(source: CursorSource, device: DeviceRole) = this.source == source && this.device == device
}
