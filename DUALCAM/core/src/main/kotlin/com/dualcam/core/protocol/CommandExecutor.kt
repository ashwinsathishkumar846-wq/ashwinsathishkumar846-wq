package com.dualcam.core.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

sealed interface CommandResult {
    /** The camera confirmed the change. [note] is set when the result differs from the request. */
    data class Done(val note: String? = null) : CommandResult
    data class Failed(val code: ErrorCode, val message: String) : CommandResult
}

/**
 * Primary side: runs each command id at most once. A repeated id waits for, or receives again,
 * the result of the first run, so a duplicated START_RECORDING can never start two recordings.
 */
class CommandExecutor(
    private val remember: Int = 512,
    private val timeoutMs: Long = 20_000,
    private val run: suspend (Command) -> CommandResult,
) {
    private val results = object : LinkedHashMap<String, CompletableDeferred<Ack>>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CompletableDeferred<Ack>>) = size > remember
    }

    suspend fun execute(id: String, command: Command): Ack {
        var mine = false
        val result = synchronized(results) {
            results[id] ?: CompletableDeferred<Ack>().also { results[id] = it; mine = true }
        }
        if (!mine) return result.await()

        val ack = try {
            val invalid = ProtocolCodec.validate(command)
            if (invalid != null) Ack(id, invalid)
            else when (val r = withTimeoutOrNull(timeoutMs) { run(command) }) {
                is CommandResult.Done -> Ack(id, note = r.note)
                is CommandResult.Failed -> Ack(id, CommandError(r.code, r.message))
                null -> Ack(id, CommandError(ErrorCode.TIMEOUT, "The camera did not respond in time."))
            }
        } catch (e: CancellationException) {
            result.complete(Ack(id, CommandError(ErrorCode.INTERNAL, "The command was cancelled.")))
            throw e
        } catch (_: Exception) {
            Ack(id, CommandError(ErrorCode.INTERNAL, "The camera could not carry out this command."))
        }
        result.complete(ack)
        return ack
    }
}

/** Secondary side: matches acknowledgements with the commands that are waiting for them. */
class PendingCommands(private val timeoutMs: Long = 20_000) {
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Ack>>()

    /** Sends through [send] and suspends until the primary reports the real outcome. */
    suspend fun await(id: String, send: () -> Boolean): Ack {
        val d = CompletableDeferred<Ack>()
        waiting[id] = d
        try {
            if (!send()) return notConnected(id)
            return withTimeoutOrNull(timeoutMs) { d.await() }
                ?: Ack(id, CommandError(ErrorCode.TIMEOUT, "No confirmation from the primary phone."))
        } finally {
            waiting.remove(id)
        }
    }

    fun onAck(ack: Ack) { waiting.remove(ack.commandId)?.complete(ack) }

    /** The outcome is unknown after a disconnect; the snapshot after reconnecting tells the truth. */
    fun failAll() { waiting.keys.toList().forEach { id -> waiting.remove(id)?.complete(notConnected(id)) } }

    private fun notConnected(id: String) = Ack(id, CommandError(ErrorCode.NOT_CONNECTED, "Not connected to the primary phone."))
}
