package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.attempt
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoTransport

/**
 * AGENTS-08: the tail of an idle resume once the phone helper was stopped by the idle policy. The helper is started
 * once, asked for a real hello on the loopback socket, and only then is the idle receipt completed.
 */
internal class IdleHelperHandshake(
    private val now: () -> Long,
    private val pause: suspend (Long) -> Unit,
    private val budgetMs: Long = HelperAnswerWait.BUDGET_MS,
    private val stepMs: Long = HelperAnswerWait.STEP_MS,
) {
    /** One handshake socket: [hello] throws when the helper does not answer; [close] runs for every opened socket. */
    interface Socket {
        suspend fun hello()

        suspend fun close()
    }

    /** The idle-stopped helper: [start] launches it (once); [open] makes a fresh socket for each attempt. */
    class Helper(val start: suspend () -> Outcome<Unit>, val open: () -> Socket)

    /**
     * Starts [helper] (none when only the server was stopped), waits for its hello, and completes the idle receipt
     * with [complete] only while [stillCurrent] holds (the same foreground, owner and generation).
     */
    suspend fun <T> resume(
        helper: Helper?,
        stillCurrent: suspend () -> Boolean,
        complete: suspend () -> Outcome<T>,
    ): Outcome<T> {
        val ready = if (helper == null) Outcome.Ok(Unit) else started(helper)
        return when {
            ready is Outcome.Failed -> ready
            !stillCurrent() -> stale()
            else -> complete()
        }
    }

    private suspend fun started(helper: Helper): Outcome<Unit> =
        when (val started = helper.start()) {
            is Outcome.Failed -> started
            is Outcome.Ok -> once(helper.open)
        }

    private suspend fun once(open: () -> Socket): Outcome<Unit> {
        val socket = open()
        return try {
            attempt(::classifyRuntime) { socket.hello() }
        } finally {
            socket.close()
        }
    }

    private fun stale(): Outcome.Failed = Outcome.Failed(Failure.Runtime(RuntimeProblem.RecoveryUnavailable))
}

/** A [PaseoTransport] as one handshake socket: its connect is the hello. */
internal class PaseoHelloSocket(private val transport: PaseoTransport) : IdleHelperHandshake.Socket {
    override suspend fun hello() {
        transport.connect()
    }

    override suspend fun close() {
        transport.close()
    }
}
