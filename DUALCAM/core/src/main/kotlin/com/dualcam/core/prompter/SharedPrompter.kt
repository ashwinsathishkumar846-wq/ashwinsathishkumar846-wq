package com.dualcam.core.prompter

import com.dualcam.core.text.ScriptIndex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** The active script. [version] grows with every activation or edit on either phone. */
@Serializable
data class ScriptPayload(
    val scriptId: String,
    val version: Long,
    val title: String,
    val language: String,
    val text: String,
    val editedBy: DeviceRole = DeviceRole.PRIMARY,
) {
    override fun toString() = "ScriptPayload(id=$scriptId, version=$version, chars=${text.length})" // never log the text

    /** Total order used to decide which script is active. */
    fun isNewerThan(other: ScriptPayload?): Boolean = other == null ||
        compareValuesBy(this, other, { it.version }, { if (it.editedBy == DeviceRole.PRIMARY) 1 else 0 }) > 0

    fun sameAs(id: String?, v: Long?) = scriptId == id && version == v
}

@Serializable
enum class PromptMode { VOICE, AUTO, MANUAL }

/**
 * One phone's copy of the shared teleprompter: the active script and the position in it.
 * Pure state plus merge rules. Networking and rendering live elsewhere.
 */
class SharedPrompter(
    private val role: DeviceRole,
    private val clock: () -> Long = System::currentTimeMillis,
    /** How long a manual correction stays in charge before voice or auto-scroll may continue. */
    private val manualHoldMs: Long = 1200,
) {
    data class State(
        val script: ScriptPayload? = null,
        val index: ScriptIndex = ScriptIndex.EMPTY,
        val cursor: PromptCursor = PromptCursor("", 0),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var manualUntil = 0L

    /** Makes a script active on this phone and returns the payload to send to the other one. */
    @Synchronized
    fun activate(scriptId: String, title: String, language: String, text: String): ScriptPayload {
        // Based on the time, so that after both phones were used separately the latest choice wins.
        val version = maxOf((_state.value.script?.version ?: 0) + 1, clock())
        val payload = ScriptPayload(scriptId, version, title, language, text, role)
        install(payload)
        return payload
    }

    /** Applies a script from the other phone. Returns false when ours is newer or the same. */
    @Synchronized
    fun receive(payload: ScriptPayload): Boolean {
        if (!payload.isNewerThan(_state.value.script)) return false
        install(payload)
        return true
    }

    private fun install(payload: ScriptPayload) {
        val old = _state.value
        val index = ScriptIndex.build(payload.text)
        // Editing the active script keeps the reading position as closely as possible.
        val start = if (old.script?.scriptId == payload.scriptId) old.cursor.tokenIndex.coerceIn(0, index.words.size) else 0
        _state.value = State(
            payload, index,
            PromptCursor(payload.scriptId, payload.version, tokenIndex = start, sentenceIndex = index.sentenceOfWord(start), timestampMs = clock()),
        )
        manualUntil = 0
    }

    /** Merges a position from the other phone. Returns true when it was newer and is now shown. */
    @Synchronized
    fun receive(cursor: PromptCursor): Boolean {
        val s = _state.value
        if (cursor.scriptId != s.script?.scriptId || cursor.scriptVersion != s.script.version) return false
        if (cursor.tokenIndex !in 0..s.index.words.size || cursor <= s.cursor) return false
        if (cursor.source == CursorSource.MANUAL) manualUntil = clock() + manualHoldMs
        _state.value = s.copy(cursor = cursor.copy(sentenceIndex = s.index.sentenceOfWord(cursor.tokenIndex)))
        return true
    }

    /**
     * Moves the position on this phone. Returns the cursor to send, or null when the move is not
     * allowed right now (a manual correction is still in charge) or changes nothing.
     */
    @Synchronized
    fun move(word: Int, source: CursorSource, confidence: Float = 1f): PromptCursor? {
        val s = _state.value
        val script = s.script ?: return null
        if (s.index.isEmpty) return null
        val now = clock()
        if (source != CursorSource.MANUAL && now < manualUntil) return null
        val target = word.coerceIn(0, s.index.words.size)
        val mine = s.cursor.sameOwner(source, role)
        if (target == s.cursor.tokenIndex && (mine || source != CursorSource.MANUAL)) {
            if (source == CursorSource.MANUAL) manualUntil = now + manualHoldMs
            return null
        }
        val next = PromptCursor(
            scriptId = script.scriptId,
            scriptVersion = script.version,
            epoch = if (mine) s.cursor.epoch else s.cursor.epoch + 1,
            source = source,
            device = role,
            seq = if (mine) s.cursor.seq + 1 else 0,
            tokenIndex = target,
            sentenceIndex = s.index.sentenceOfWord(target),
            timestampMs = now,
            confidence = confidence,
        )
        if (source == CursorSource.MANUAL) manualUntil = now + manualHoldMs
        _state.value = s.copy(cursor = next)
        return next
    }

    @get:Synchronized
    val manualInCharge: Boolean get() = clock() < manualUntil
}
