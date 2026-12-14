package io.github.eslamasabry.oc.engine.requests

import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.AppLog
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.WireTag
import io.github.eslamasabry.oc.core.common.failed
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.common.pace.Pacer
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.events.RunOutcome
import io.github.eslamasabry.oc.core.model.transcript.MessageErrorKind
import io.github.eslamasabry.oc.core.model.PendingQuestion
import io.github.eslamasabry.oc.core.model.PermissionReply
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.engine.requests.consent.AlwaysAllowInvitation
import io.github.eslamasabry.oc.engine.requests.consent.ConsentScope
import io.github.eslamasabry.oc.engine.requests.consent.OfferDecision
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Requests that wait on the person, for one live connection (plan 09 §5.1; slice 2: permissions and
 * questions).
 *
 * - [pending] is every waiting request of the connection, oldest first; [forSession] is the one
 *   card a chat shows.
 * - [answer] starts the [HELD_ANSWER] hold and returns at once; [undo] works inside the hold only;
 *   a second answer is refused ([RefusalReason.AlreadyAnswered]); [flushHeld] (leaving the chat)
 *   and [close] send held answers now.
 * - Exactly one reply per request (B-CHAT-074): every phase change is one atomic claim on
 *   [pending], and every caller of [answerNow] (a notification action) shares the one in-flight
 *   write (B-AGENT-031).
 * - Asks are never replayed: every Connected refetches, and [RequestsTimers.REREAD] re-reads while
 *   the person can act. A refetch never resurrects a request that settled while it was in flight
 *   (B-PROTO-048).
 * - N-40: the location-wide list covers only the pinned (or the server's default) folder. An open
 *   chat ([watchSession]) is also read by its own session, and its asks leave only when that
 *   session's own list no longer has them, so a chat in another folder never loses its card to a
 *   reread of the pinned folder.
 *   A watched turn that runs with no activity for [QUIET_RUN_AFTER] is re-read too.
 * - Legacy questions have no per-session read: an open chat takes its own questions from the
 *   connection's list and reconciles only that chat's cards; reads that overlap share one call.
 *
 * Structure changes (add, remove, the settled ledger) run on the engine's serial lane; phase
 * changes are atomic updates from any thread. The connection graph owns [scope] and cancels it on
 * disconnect, after [close].
 */
public class RequestsEngine(
    private val port: RequestsPort,
    private val scope: CoroutineScope,
    dispatchers: AppDispatchers,
    private val clock: Clock,
    pacer: Pacer,
    private val holdWindow: Duration = HELD_ANSWER,
) {
    private val lane = dispatchers.serial("requests")
    private val log = AppLog.tagged("requests")
    private val state = MutableStateFlow(NoRequests)
    private val tokens = AtomicLong(0)
    /** Serial-lane only: a claim waiting for transport is not yet a dispatched reply. */
    private val dispatched = mutableSetOf<AnswerPhase.Sending>()

    private data class Invitation(
        val request: PermissionRequest,
        val owner: AlwaysAllowInvitation,
    ) {
        val consent: ConsentScope
            get() =
                ConsentScope(
                    request.sessionId.raw,
                    request.permission,
                    request.patterns,
                    request.always,
                )
    }

    private val offered = MutableStateFlow<Map<RequestId, Invitation>>(emptyMap())
    private val confirmedInvitations = MutableStateFlow<Map<RequestId, Invitation>>(emptyMap())
    /** Only the exact third displayed, distinct ask owns an invitation for this connection. */
    public val invitationOffers: Flow<Set<RequestId>> =
        offered.map { it.keys }.distinctUntilChanged()

    public fun isInvited(id: RequestId): Boolean {
        val invite = offered.value[id] ?: return false
        val pending =
            state.value.firstOrNull { it.id == id } as? PendingRequest.Permission ?: return false
        return pending.phase == AnswerPhase.Waiting &&
            pending.request == invite.request &&
            port.capabilities.value.persistentPermissionGrants &&
            pending.request.canAlwaysAllow
    }

    /** Called by the same connection owner that resolves automatic approval, before its sweep. */
    public suspend fun observeInvitations(
        owner: AlwaysAllowInvitation?,
        automatic: (SessionId) -> Boolean,
    ) {
        withContext(lane) {
            val current = state.value.filterIsInstance<PendingRequest.Permission>()
            offered.update { all ->
                all.filter { (id, invite) ->
                    current.any {
                        it.id == id && it.request == invite.request && !automatic(it.sessionId)
                    }
                }
            }
            if (owner == null) {
                offered.value = emptyMap()
                return@withContext
            }
            for (entry in current) {
                if (
                    entry.phase != AnswerPhase.Waiting ||
                        entry.firstShownAtMs == null ||
                        !entry.request.canAlwaysAllow ||
                        automatic(entry.sessionId)
                )
                    continue
                val invite = Invitation(entry.request, owner)
                val status =
                    owner.observe(
                        invite.consent,
                        entry.id.raw,
                        port.capabilities.value.persistentPermissionGrants,
                        autoApproving = false,
                    )
                val exact =
                    state.value.firstOrNull { it.id == entry.id } as? PendingRequest.Permission
                if (
                    status.offerAlwaysAllow &&
                        exact != null &&
                        exact.request == entry.request &&
                        exact.phase == AnswerPhase.Waiting &&
                        !automatic(entry.sessionId)
                ) {
                    offered.update { it + (entry.id to invite) }
                } else if (!status.storageAvailable || status.decision != OfferDecision.Offered) {
                    offered.update { it - entry.id }
                }
            }
        }
    }

    /** Keep asking changes only this consent record; it never answers the permission request. */
    public suspend fun keepAsking(id: RequestId): Outcome<Unit> =
        withContext(lane) {
            val invite =
                offered.value[id]
                    ?: return@withContext Failure.Refused(RefusalReason.StaleScope).failed()
            if (!isInvited(id))
                return@withContext Failure.Refused(RefusalReason.StaleScope).failed()
            val status = invite.owner.status(invite.consent)
            if (!status.storageAvailable || status.decision != OfferDecision.Offered)
                return@withContext Failure.Refused(RefusalReason.StaleScope).failed()
            if (!isInvited(id))
                return@withContext Failure.Refused(RefusalReason.StaleScope).failed()
            val saved = invite.owner.recordDecision(invite.consent, accepted = false)
            if (!saved.storageAvailable) return@withContext Failure.StorageRefused().failed()
            offered.update { it - id }
            Unit.ok()
        }

    /** The invitation's confirmation uses the ordinary held, exactly-once permission reply path. */
    public suspend fun acceptInvitation(id: RequestId): Outcome<Unit> =
        withContext(lane) {
            val invite =
                offered.value[id]
                    ?: return@withContext Failure.Refused(RefusalReason.StaleScope).failed()
            if (!isInvited(id))
                return@withContext Failure.Refused(RefusalReason.StaleScope).failed()
            val status = invite.owner.status(invite.consent)
            if (!status.storageAvailable || status.decision != OfferDecision.Offered)
                return@withContext Failure.Refused(RefusalReason.StaleScope).failed()
            if (!isInvited(id))
                return@withContext Failure.Refused(RefusalReason.StaleScope).failed()
            confirmedInvitations.update { it + (id to invite) }
            answer(
                    id,
                    RequestAnswer.Permission(PermissionReply.Always),
                    PendingRequest.Permission(invite.request),
                )
                .also {
                    if (it is Outcome.Failed) confirmedInvitations.update { all -> all - id }
                }
        }

    // Lane-confined bookkeeping.
    private var seq = 0L

    private data class PendingRead(
        val epoch: Long,
        val result: CompletableDeferred<Outcome<Unit>> = CompletableDeferred(),
    )

    /** One legacy question list read, shared by every reader of the same [epoch]. */
    private class QuestionRead(
        val epoch: Long,
        /** [seq] when the read left: asks added or changed later are newer than its list. */
        val start: Long,
        val result: CompletableDeferred<Outcome<ImmutableList<PendingQuestion>>> = CompletableDeferred(),
    )

    private var readEpoch = 0L
    private var pendingRead: PendingRead? = null
    private var questionRead: QuestionRead? = null
    private val addedAt = HashMap<RequestId, Long>()
    private val settled = LinkedHashSet<RequestId>()

    /**
     * First display on this phone, by request id (survives a refetch that drops and re-adds the
     * request).
     */
    private val firstShown = MutableStateFlow<Map<RequestId, Long>>(emptyMap())

    /** Lane-only: open chats, by how many screens hold each. */
    private val watched = HashMap<SessionId, Int>()

    /** Running watched turns and when each last showed activity (any thread). */
    private val runs = MutableStateFlow<Map<SessionId, Long>>(emptyMap())

    /** Every waiting request of this connection, oldest first. */
    public val pending: StateFlow<ImmutableList<PendingRequest>> = state.asStateFlow()

    init {
        scope.launch(lane) {
            // Pending-list snapshots cover the current project; other-project attention has its own
            // owner.
            port.events.project.collect { envelope ->
                when (val event = envelope.event) {
                    GatewayEvent.Connected -> {
                        readEpoch++
                        scope.launch(lane) { refresh() }
                    }
                    is GatewayEvent.PermissionAsked ->
                        upsert(PendingRequest.Permission(event.request))
                    is GatewayEvent.PermissionSettled -> remove(event.requestId)
                    // E06-S01: a question answered elsewhere leaves within the event, not at the
                    // next reread (~40 s); a new one gets its card at once.
                    is GatewayEvent.QuestionAsked ->
                        if (port.capabilities.value.legacyQuestionRequests)
                            upsert(PendingRequest.Question(event.question))
                    is GatewayEvent.QuestionSettled -> remove(event.requestId)
                    is GatewayEvent.RunEnded -> if (stopsAsks(event.outcome)) retireSession(event.sessionId)
                    else -> Unit
                }
            }
        }
        scope.launch(lane) {
            // An open chat outside the pinned folder still gets its own asks live (N-40). The
            // project collector may deliver the same event too; upsert and remove are idempotent.
            port.events.all.collect { envelope ->
                when (val event = envelope.event) {
                    is GatewayEvent.PermissionAsked ->
                        if (event.request.sessionId in watched)
                            upsert(PendingRequest.Permission(event.request))
                    is GatewayEvent.PermissionSettled ->
                        if (event.sessionId in watched) remove(event.requestId)
                    is GatewayEvent.QuestionAsked ->
                        if (
                            event.question.sessionId in watched &&
                                port.capabilities.value.legacyQuestionRequests
                        )
                            upsert(PendingRequest.Question(event.question))
                    is GatewayEvent.QuestionSettled ->
                        if (event.sessionId in watched) remove(event.requestId)
                    is GatewayEvent.RunEnded ->
                        if (event.sessionId in watched && stopsAsks(event.outcome))
                            retireSession(event.sessionId)
                    else -> Unit
                }
            }
        }
        scope.launch(lane) { pacer.ticks(RequestsTimers.REREAD).collect { refresh() } }
        scope.launch(lane) { pacer.ticks(RequestsTimers.QUIET_RUN).collect { quietCheck() } }
    }

    /**
     * A chat for [session] opened ([open]) or closed. The first open reads that session's asks
     * (permissions and legacy questions) at once: an ask the server emitted before this phone
     * subscribed still gets its card. A second screen on the same chat reads nothing.
     */
    public fun watchSession(session: SessionId, open: Boolean) {
        scope.launch(lane) {
            val previous = watched[session] ?: 0
            val next = (previous + if (open) 1 else -1).coerceAtLeast(0)
            if (next == 0) {
                watched.remove(session)
                runs.update { it - session }
            } else watched[session] = next
            if (open && previous == 0) refreshSession(session)
        }
    }

    /**
     * The open chat's transcript changed: [running] says whether its turn still runs. A running
     * turn that stays quiet for [QUIET_RUN_AFTER] is re-read (an ask lost on the stream looks
     * exactly like a long tool).
     */
    public fun runActivity(session: SessionId, running: Boolean) {
        val now = now()
        runs.update { if (running) it + (session to now) else it - session }
    }

    /**
     * Reads one session's waiting asks and reconciles only that session's cards: its permissions
     * where the server has permission requests, its legacy questions where it has those. A failed
     * read keeps that kind's cards; a read that outlives its connection epoch changes nothing.
     */
    public suspend fun refreshSession(session: SessionId): Outcome<Unit> =
        withContext(lane) {
            val caps = port.capabilities.value
            val epoch = readEpoch
            val permissions =
                if (caps.permissionRequests) refreshSessionPermissions(session, epoch) else Unit.ok()
            val questions =
                if (caps.legacyQuestionRequests && readEpoch == epoch)
                    refreshSessionQuestions(session, epoch)
                else Unit.ok()
            if (readEpoch != epoch) Failure.Refused(RefusalReason.StaleScope).failed()
            else (permissions as? Outcome.Failed) ?: questions
        }

    private suspend fun refreshSessionPermissions(session: SessionId, epoch: Long): Outcome<Unit> {
        val start = seq
        val read = port.sessionPermissions(session)
        if (readEpoch == epoch && read is Outcome.Ok) {
            reconcilePermissions(
                read.value,
                mapOf(session to read.value),
                locationRead = false,
                start = start,
            )
        }
        return (read as? Outcome.Failed) ?: Unit.ok()
    }

    /** The connection's question list, applied to [session]'s cards only. */
    private suspend fun refreshSessionQuestions(session: SessionId, epoch: Long): Outcome<Unit> {
        val read = readQuestions(epoch)
        val listed = read.result.await()
        if (readEpoch == epoch && listed is Outcome.Ok) {
            val mine = listed.value.filter { it.sessionId == session }
            reconcile(mine.map { PendingRequest.Question(it) }, read.start) {
                it is PendingRequest.Question && it.sessionId == session
            }
        }
        return (listed as? Outcome.Failed) ?: Unit.ok()
    }

    /**
     * Lane only. Joins a question read of this [epoch] already in flight, or starts one: chats
     * opened together and the connection's reread make one call.
     */
    private suspend fun readQuestions(epoch: Long): QuestionRead {
        questionRead
            ?.takeIf { it.epoch == epoch }
            ?.let {
                it.result.await()
                return it
            }
        val mine = QuestionRead(epoch, seq)
        questionRead = mine
        try {
            mine.result.complete(port.pendingQuestions())
        } finally {
            if (!mine.result.isCompleted)
                mine.result.complete(Failure.Refused(RefusalReason.StaleScope).failed())
            if (questionRead === mine) questionRead = null
        }
        return mine
    }

    private suspend fun quietCheck() {
        val now = now()
        val quiet = QUIET_RUN_AFTER.inWholeMilliseconds
        for ((session, last) in runs.value) {
            if (session !in watched || now - last < quiet) continue
            // A card already waits: the turn is quiet because it waits on the person.
            if (state.value.any { it.sessionId == session && it.phase == AnswerPhase.Waiting })
                continue
            runs.update { if (session in it) it + (session to now) else it }
            refreshSession(session)
        }
    }

    /**
     * The card one chat shows and how many more wait (plan 09 §5.1 "one card at a time, oldest
     * first").
     */
    public fun forSession(session: SessionId): Flow<SessionRequests> =
        state.map { SessionRequests.of(it, session) }.distinctUntilChanged()

    /**
     * The card for [id] is on screen: its age counts from the first time (reopening does not
     * restart it).
     */
    public fun markShown(id: RequestId) {
        val now = clock.now().toEpochMilliseconds()
        var at = now
        firstShown.update { ledger ->
            at = ledger[id] ?: now
            if (id in ledger) ledger else (ledger + (id to now)).trimmed()
        }
        state.update { list ->
            list.mapEntry(id) { if (it.firstShownAtMs == null) it.withShown(at) else it }
        }
    }

    /**
     * The person answered on the card: held for [HELD_ANSWER], then sent once. Refused when the
     * request is not waiting (a second answer, or one already settled), when the answer does not
     * fit the request, or when Always allow is asked where the server keeps no grants or the
     * request offers none. [expectedRequest] is the immutable request the person or automatic
     * policy actually reviewed, not only a reused wire id.
     */
    public fun answer(
        id: RequestId,
        answer: RequestAnswer,
        expectedRequest: PendingRequest? = null,
    ): Outcome<Unit> {
        val until = clock.now().toEpochMilliseconds() + holdWindow.inWholeMilliseconds
        val token = tokens.incrementAndFetch()
        var refusal: Failure? = null
        state.update { list ->
            val entry = list.firstOrNull { it.id == id }
            refusal =
                when {
                    expectedRequest != null &&
                        (entry == null ||
                            expectedRequest.id != id ||
                            !entry.sameIncarnation(expectedRequest)) ->
                        Failure.Refused(RefusalReason.StaleScope)
                    entry == null || entry.phase != AnswerPhase.Waiting ->
                        Failure.Refused(RefusalReason.AlreadyAnswered)
                    else -> admissible(entry, answer)
                }
            if (refusal != null) list
            else list.mapEntry(id) { it.withPhase(AnswerPhase.Held(answer, until, token)) }
        }
        refusal?.let {
            return it.failed()
        }
        scope.launch(lane) {
            delay(holdWindow)
            val held = phaseOf(id) as? AnswerPhase.Held
            if (held?.token == token) send(id, held)
        }
        return Unit.ok()
    }

    /** True only while this captured request still has the same immutable contents. */
    public fun isCurrent(request: PendingRequest): Boolean =
        state.value.firstOrNull { it.id == request.id }?.sameIncarnation(request) == true

    /** Takes a held answer back; true when there was one. Nothing is sent. */
    public fun undo(id: RequestId, expectedRequest: PendingRequest? = null): Boolean {
        var undone = false
        state.update { list ->
            undone = false
            list.mapEntry(id) { entry ->
                if (
                    entry.phase is AnswerPhase.Held &&
                        (expectedRequest == null || entry.sameIncarnation(expectedRequest))
                )
                    entry.withPhase(AnswerPhase.Waiting).also { undone = true }
                else entry
            }
        }
        if (undone) confirmedInvitations.update { it - id }
        return undone
    }

    /**
     * An answer that must leave now (a notification action): the first decision wins. A held answer
     * is sent now instead of [answer]; a write already out is awaited, never repeated; a request
     * already gone is Ok (B-PROTO-074).
     */
    public suspend fun answerNow(
        id: RequestId,
        answer: RequestAnswer,
        expectedRequest: PendingRequest? = null,
    ): Outcome<Unit> {
        while (true) {
            val entry = state.value.firstOrNull { it.id == id } ?: return Unit.ok()
            if (
                expectedRequest != null &&
                    (expectedRequest.id != id || !entry.sameIncarnation(expectedRequest))
            )
                return Failure.Refused(RefusalReason.StaleScope).failed()
            when (val phase = entry.phase) {
                is AnswerPhase.Sending -> return phase.result.await()
                is AnswerPhase.Sent -> return Unit.ok()
                // The run was stopped: a late answer (a notification action) runs nothing.
                AnswerPhase.NoLongerNeeded ->
                    return Failure.Refused(RefusalReason.StaleScope).failed()
                is AnswerPhase.Held ->
                    send(id, phase, expectedRequest)?.let {
                        return it
                    }
                AnswerPhase.Waiting,
                is AnswerPhase.NotAccepted -> {
                    admissible(entry, answer)?.let {
                        return it.failed()
                    }
                    claimAndWrite(id, phase, answer, expectedRequest ?: entry)?.let {
                        return it
                    }
                }
            }
        }
    }

    /** Try again after "Not accepted": the same answer, sent once more. */
    public suspend fun retry(
        id: RequestId,
        expectedRequest: PendingRequest? = null,
    ): Outcome<Unit> {
        val phase =
            phaseOf(id) as? AnswerPhase.NotAccepted
                ?: return Failure.Refused(RefusalReason.AlreadyAnswered).failed()
        return claimAndWrite(id, phase, phase.answer, expectedRequest)
            ?: Failure.Refused(RefusalReason.AlreadyAnswered).failed()
    }

    /**
     * Acknowledged Stop retires only the asks captured before that interrupt. A late answer to one
     * of them must not run a command after the person stopped the turn. A newer request that reuses
     * an id belongs to its own turn, and an already-dispatched reply keeps its real receipt. Call
     * only after the server accepted Stop; a failed or uncertain interrupt changes nothing.
     *
     * E06-S03: a retired card says "No longer needed" ([AnswerPhase.NoLongerNeeded]) for
     * [RETIRED_SHOWN] and then leaves; it never keeps saying it needs a decision.
     */
    public suspend fun discardStopped(captured: List<PendingRequest>): Unit =
        withContext(lane) {
            retire { entry -> captured.any { it.id == entry.id && entry.sameIncarnation(it) } }
        }

    /**
     * The server ended [session]'s run without finishing it (Stop from anywhere: another device, a
     * notification, the web, or the server itself): its asks can no longer be answered.
     */
    private fun retireSession(session: SessionId) {
        retire { it.sessionId == session }
    }

    /** Lane only. Marks matching asks [AnswerPhase.NoLongerNeeded], then removes them. */
    private fun retire(which: (PendingRequest) -> Boolean) {
        val retired = mutableListOf<PendingRequest>()
        state.update { current ->
            retired.clear()
            current
                .map { entry ->
                    if (which(entry) && retirable(entry))
                        entry.withPhase(AnswerPhase.NoLongerNeeded).also { retired += it }
                    else entry
                }
                .toImmutableList()
        }
        if (retired.isEmpty()) return
        // The atomic phase change above wins against answer()/answerNow() claims; their delayed
        // jobs check the captured phase and send nothing once it changed. Remember settlement
        // before a reread can bring an old server snapshot back.
        retired.forEach { entry ->
            settled.add(entry.id)
            offered.update { it - entry.id }
            confirmedInvitations.update { it - entry.id }
        }
        while (settled.size > SETTLED_KEPT) settled.remove(settled.first())
        scope.launch(lane) {
            delay(RETIRED_SHOWN)
            retired.forEach { entry ->
                val now = state.value.firstOrNull { it.id == entry.id }
                if (now != null && now.phase == AnswerPhase.NoLongerNeeded && now.sameIncarnation(entry))
                    remove(entry.id)
            }
        }
    }

    /**
     * Waiting, held, refused and not-yet-dispatched answers retire; a reply already on the wire
     * keeps its real receipt, and a sent one leaves on its own.
     */
    private fun retirable(entry: PendingRequest): Boolean =
        when (val phase = entry.phase) {
            AnswerPhase.Waiting,
            is AnswerPhase.Held,
            is AnswerPhase.NotAccepted -> true
            is AnswerPhase.Sending -> dispatched.none { it === phase }
            is AnswerPhase.Sent,
            AnswerPhase.NoLongerNeeded -> false
        }

    /** A run that ends like this leaves nothing waiting on the person. */
    private fun stopsAsks(outcome: RunOutcome): Boolean =
        outcome is RunOutcome.Interrupted ||
            (outcome is RunOutcome.Failed && outcome.kind == MessageErrorKind.Aborted)

    /** Leaving the chat: its held answers go now (plan 09 §5.1). */
    public suspend fun flushHeld(session: SessionId) {
        flush { it.sessionId == session }
    }

    /**
     * The connection is going away: held answers are sent, not lost (Flutter
     * `DelayedAnswers.dispose`).
     */
    public suspend fun close() {
        flush { true }
    }

    /**
     * Re-reads what waits on the server and reconciles: new asks join at the end, asks no longer
     * listed leave (a held answer to one is dropped: it was answered elsewhere), an in-flight write
     * keeps its request. A failed read keeps what is known for that kind and is returned.
     */
    public suspend fun refresh(): Outcome<Unit> =
        withContext(lane) {
            val epoch = readEpoch
            pendingRead
                ?.takeIf { it.epoch == epoch }
                ?.let {
                    return@withContext it.result.await()
                }
            val mine = PendingRead(epoch)
            pendingRead = mine
            try {
                readPending(epoch).also { mine.result.complete(it) }
            } finally {
                if (!mine.result.isCompleted)
                    mine.result.complete(Failure.Refused(RefusalReason.StaleScope).failed())
                if (pendingRead === mine) pendingRead = null
            }
        }

    private suspend fun readPending(epoch: Long): Outcome<Unit> {
        val caps = port.capabilities.value
        val start = seq
        val permissions = if (caps.permissionRequests) port.pendingPermissions() else null
        val bySession = LinkedHashMap<SessionId, List<PermissionRequest>>()
        var sessionFailure: Outcome.Failed? = null
        if (caps.permissionRequests) {
            for (session in watched.keys.toList()) {
                when (val read = port.sessionPermissions(session)) {
                    is Outcome.Ok -> bySession[session] = read.value
                    is Outcome.Failed -> sessionFailure = sessionFailure ?: read
                }
            }
        }
        val located = (permissions as? Outcome.Ok)?.value.orEmpty()
        val questionList = if (caps.legacyQuestionRequests) readQuestions(epoch) else null
        val questions = questionList?.result?.await()
        if (readEpoch != epoch) return Failure.Refused(RefusalReason.StaleScope).failed()
        if (permissions is Outcome.Ok || bySession.isNotEmpty()) {
            reconcilePermissions(
                located + bySession.values.flatten(),
                bySession,
                locationRead = permissions is Outcome.Ok,
                start = start,
            )
        }
        if (questions is Outcome.Ok) {
            // A shared read that left before this reread began answers for its own start.
            val since = minOf(start, questionList?.start ?: start)
            reconcile(questions.value.map { PendingRequest.Question(it) }, since) {
                it is PendingRequest.Question
            }
        }
        return (permissions as? Outcome.Failed)
            ?: sessionFailure
            ?: (questions as? Outcome.Failed)
            ?: Unit.ok()
    }

    // ---- writes

    private suspend fun flush(which: (PendingRequest) -> Boolean) {
        val held = state.value.filter { which(it) && it.phase is AnswerPhase.Held }
        coroutineScope {
            held.forEach { entry ->
                launch { (entry.phase as? AnswerPhase.Held)?.let { send(entry.id, it) } }
            }
        }
    }

    /** Sends a held answer if [held] is still its phase; null when someone else moved it first. */
    private suspend fun send(
        id: RequestId,
        held: AnswerPhase.Held,
        expectedRequest: PendingRequest? = null,
    ): Outcome<Unit>? = claimAndWrite(id, held, held.answer, expectedRequest)

    /**
     * Claims and captures the entry together; the connection owns the write, callers only await its
     * result.
     */
    private suspend fun claimAndWrite(
        id: RequestId,
        expected: AnswerPhase,
        answer: RequestAnswer,
        expectedRequest: PendingRequest? = null,
    ): Outcome<Unit>? {
        val reviewed =
            expectedRequest ?: state.value.firstOrNull { it.id == id } ?: return Unit.ok()
        val sending =
            AnswerPhase.Sending(answer, clock.now().toEpochMilliseconds(), CompletableDeferred())
        var claimed: PendingRequest? = null
        var refusal: Failure? = null
        state.update { list ->
            claimed = null
            refusal = null
            list.mapEntry(id) { entry ->
                if (reviewed.id != id || !entry.sameIncarnation(reviewed)) {
                    refusal = Failure.Refused(RefusalReason.StaleScope)
                    entry
                } else if (entry.phase !== expected) entry
                else {
                    val invalid = admissible(entry, answer)
                    refusal = invalid
                    if (invalid != null) entry.withPhase(AnswerPhase.NotAccepted(answer, invalid))
                    else entry.withPhase(sending).also { claimed = it }
                }
            }
        }
        refusal?.let {
            return it.failed()
        }
        val entry = claimed ?: return null
        val write =
            scope.launch(lane) {
                // Settlement can remove a claimed entry before this job starts or while the
                // transport wakes.
                try {
                    val written =
                        if (phaseOf(id) !== sending) Unit.ok()
                        else {
                            val transport = port.awaitActionTransport()
                            when {
                                phaseOf(id) !== sending -> Unit.ok()
                                transport is Outcome.Failed -> transport
                                else -> reply(entry, answer)
                            }
                        }
                    sending.result.complete(settleWrite(entry, sending, written))
                } finally {
                    dispatched.remove(sending)
                }
            }
        // Also runs if the connection was cancelled before the job could start. Never replay an
        // uncertain write.
        write.invokeOnCompletion { cause ->
            if (cause != null) {
                val failure = Failure.Refused(RefusalReason.DispatchUncertain)
                state.update { list ->
                    list.mapEntry(id) {
                        if (it.phase === sending)
                            it.withPhase(AnswerPhase.NotAccepted(answer, failure))
                        else it
                    }
                }
                sending.result.complete(if (phaseOf(id) == null) Unit.ok() else failure.failed())
            }
        }
        return sending.result.await()
    }

    private suspend fun reply(entry: PendingRequest, answer: RequestAnswer): Outcome<Unit> {
        return when (answer) {
            is RequestAnswer.Permission -> {
                val invite =
                    (confirmedInvitations.value[entry.id] ?: offered.value[entry.id])?.takeIf {
                        answer.reply == PermissionReply.Always
                    }
                if (invite != null) {
                    val consent = invite.owner.status(invite.consent)
                    val current =
                        state.value.firstOrNull { it.id == entry.id } as? PendingRequest.Permission
                    if (
                        current == null ||
                            current.request != invite.request ||
                            current.phase !== entry.phase ||
                            !consent.storageAvailable ||
                            consent.decision != OfferDecision.Offered
                    )
                        return Failure.Refused(RefusalReason.StaleScope).failed()
                }
                if (!markDispatched(entry)) return Unit.ok()
                val result =
                    port.replyPermission(entry.sessionId, entry.id, answer.reply, answer.note)
                // Only the actual successful transport acknowledgement records acceptance. A 404,
                // vanished request, cancelled graph or failed/uncertain write never does.
                if (result is Outcome.Ok && invite != null) {
                    invite.owner.recordDecision(invite.consent, accepted = true)
                    offered.update { it - entry.id }
                    confirmedInvitations.update { it - entry.id }
                }
                result
            }
            is RequestAnswer.Question ->
                if (markDispatched(entry))
                    port.answerQuestion(entry.sessionId, entry.id, answer.answers)
                else Unit.ok()
            RequestAnswer.Decline ->
                if (!markDispatched(entry)) Unit.ok()
                else
                    when (entry) {
                        is PendingRequest.Permission ->
                            port.replyPermission(
                                entry.sessionId,
                                entry.id,
                                PermissionReply.Reject,
                                null,
                            )
                        is PendingRequest.Question -> port.rejectQuestion(entry.sessionId, entry.id)
                    }
        }
    }

    /** Called on the lane immediately before transport dispatch, after any suspending checks. */
    private fun markDispatched(entry: PendingRequest): Boolean {
        val sending = entry.phase as? AnswerPhase.Sending ?: return false
        if (phaseOf(entry.id) !== sending) return false
        dispatched += sending
        return true
    }

    private suspend fun settleWrite(
        entry: PendingRequest,
        sending: AnswerPhase.Sending,
        written: Outcome<Unit>,
    ): Outcome<Unit> {
        val id = entry.id
        // A replacement may reuse the wire id; the old decision owns only its captured phase.
        if (phaseOf(id) !== sending) return Unit.ok()
        if (written is Outcome.Ok) {
            var sent: AnswerPhase.Sent? = null
            state.update { list ->
                list.mapEntry(id) {
                    if (it.phase === sending)
                        it.withPhase(AnswerPhase.Sent(sending.answer, now()).also { s -> sent = s })
                    else it
                }
            }
            // N-53: the server took the answer; the card says so for a moment and then leaves, instead of waiting
            // (up to the next reread, ~40 s on OpenCode 2.2) for an event the server may never send.
            sent?.let { shown ->
                scope.launch(lane) {
                    kotlinx.coroutines.delay(SENT_SHOWN_MS)
                    if (phaseOf(id) === shown) remove(id)
                }
            }
            return written
        }
        val failure = (written as Outcome.Failed).failure
        // The server timed the ask out (404 naming this request): the card leaves with no error
        // (B-CHAT-076).
        // Anything else is checked against the server's own list: an ask resolved meanwhile shows
        // no error (B-PROTO-048).
        val resolved =
            timedOut(failure, entry) || stillListed(entry) == false || phaseOf(id) == null
        if (phaseOf(id) !== sending) return Unit.ok()
        if (resolved) {
            withContext(lane) { if (phaseOf(id) === sending) remove(id) }
            return Unit.ok()
        }
        log.w { "a reply was not accepted (${failure::class.simpleName})" }
        state.update { list ->
            list.mapEntry(id) {
                if (it.phase === sending)
                    it.withPhase(AnswerPhase.NotAccepted(sending.answer, failure))
                else it
            }
        }
        return written
    }

    private fun timedOut(failure: Failure, entry: PendingRequest): Boolean {
        val requestTag =
            when (entry) {
                is PendingRequest.Permission -> "PermissionNotFoundError"
                is PendingRequest.Question -> "QuestionNotFoundError"
            }
        return failure is Failure.NotFound &&
            failure.tag?.raw == requestTag &&
            (failure.requestId == null || failure.requestId == entry.id)
    }

    /** Null when the list could not be read. */
    private suspend fun stillListed(entry: PendingRequest): Boolean? =
        when (entry) {
            is PendingRequest.Permission ->
                (port.sessionPermissions(entry.sessionId) as? Outcome.Ok)?.value?.any {
                    it.id == entry.id
                }
            is PendingRequest.Question ->
                (port.pendingQuestions() as? Outcome.Ok)?.value?.any { it.id == entry.id }
        }

    private fun admissible(entry: PendingRequest, answer: RequestAnswer): Failure? =
        when (entry) {
            is PendingRequest.Permission ->
                when {
                    answer is RequestAnswer.Question -> Failure.Unexpected()
                    answer is RequestAnswer.Permission &&
                        answer.reply == PermissionReply.Always &&
                        !(port.capabilities.value.persistentPermissionGrants &&
                            entry.request.canAlwaysAllow) ->
                        Failure.Unavailable(FeatureId("persistentPermissionGrants"))
                    else -> null
                }
            is PendingRequest.Question ->
                when {
                    answer is RequestAnswer.Permission -> Failure.Unexpected()
                    answer is RequestAnswer.Question && !validQuestionAnswer(entry, answer) ->
                        Failure.Rejected(status = null, tag = WireTag("QUESTION_INVALID_ANSWER"))
                    else -> null
                }
        }

    /**
     * Validate wire-ready answers too: notifications and other callers do not pass through the
     * sheet.
     */
    private fun validQuestionAnswer(
        entry: PendingRequest.Question,
        answer: RequestAnswer.Question,
    ): Boolean {
        val prompts = entry.question.prompts
        if (answer.answers.size != prompts.size) return false
        return prompts.indices.all { index ->
            val prompt = prompts[index]
            val values = answer.answers[index]
            val offered = prompt.choices.map { it.label }
            (prompt.optional || values.isNotEmpty()) &&
                (prompt.multiple || values.size <= 1) &&
                values.none { it.isBlank() } &&
                values.distinct().size == values.size &&
                (prompt.custom || values.all { it in offered })
        }
    }

    // ---- structure (lane only)

    private fun upsert(request: PendingRequest) {
        settled.remove(request.id)
        val previous = state.value.firstOrNull { it.id == request.id }
        val changed = previous != null && !previous.sameContents(request)
        state.update { list ->
            if (list.any { it.id == request.id }) {
                list.mapEntry(request.id) { it.withData(request) }
            } else {
                (list + request.withShown(firstShown.value[request.id])).toImmutableList()
            }
        }
        if (request.id !in addedAt || changed) addedAt[request.id] = ++seq
    }

    private fun remove(id: RequestId) {
        settled.add(id)
        while (settled.size > SETTLED_KEPT) settled.remove(settled.first())
        addedAt.remove(id)
        offered.update { it - id }
        confirmedInvitations.update { it - id }
        state.update { list -> list.filterNot { it.id == id }.toImmutableList() }
    }

    /**
     * Permissions only: [listed] joins (once, oldest first). An ask of an open chat leaves only
     * when [bySession] holds a read of its own session that no longer lists it: the location-wide
     * list does not cover chats in other folders (N-40). Any other ask leaves when a successful
     * [locationRead] no longer lists it, as before.
     */
    private fun reconcilePermissions(
        listed: List<PermissionRequest>,
        bySession: Map<SessionId, List<PermissionRequest>>,
        locationRead: Boolean,
        start: Long,
    ) {
        val unique = listed.distinctBy { it.id }
        val ids = unique.mapTo(HashSet()) { it.id }
        state.value.filterIsInstance<PendingRequest.Permission>().forEach { entry ->
            val authoritative =
                entry.sessionId in bySession || (locationRead && entry.sessionId !in watched)
            val keep =
                entry.id in ids ||
                    !authoritative ||
                    entry.phase is AnswerPhase.Sending ||
                    (addedAt[entry.id] ?: 0L) > start
            if (!keep) remove(entry.id)
        }
        unique.forEach { request ->
            if (request.id !in settled && (addedAt[request.id] ?: 0L) <= start)
                upsert(PendingRequest.Permission(request))
        }
    }

    private fun reconcile(
        listed: List<PendingRequest>,
        start: Long,
        ofKind: (PendingRequest) -> Boolean,
    ) {
        val ids = listed.mapTo(HashSet()) { it.id }
        state.value.filter(ofKind).forEach { entry ->
            val keep =
                entry.id in ids ||
                    entry.phase is AnswerPhase.Sending ||
                    (addedAt[entry.id] ?: 0L) > start
            if (!keep) remove(entry.id)
        }
        listed.forEach { request ->
            if (request.id !in settled && (addedAt[request.id] ?: 0L) <= start) upsert(request)
        }
    }

    private fun phaseOf(id: RequestId): AnswerPhase? =
        state.value.firstOrNull { it.id == id }?.phase

    private fun now(): Long = clock.now().toEpochMilliseconds()

    private fun Map<RequestId, Long>.trimmed(): Map<RequestId, Long> =
        if (size <= SHOWN_KEPT) this
        else entries.drop(size - SHOWN_KEPT).associate { it.key to it.value }

    private companion object {
        /** Settled ids remembered so a stale refetch cannot bring them back. */
        const val SETTLED_KEPT = 256

        /** N-53: how long an answered card shows its answer before it leaves. */
        const val SENT_SHOWN_MS: Long = 1_200

        /** Dart keeps 64 first-seen times per connection. */
        const val SHOWN_KEPT = 64
    }
}

/**
 * Flutter `turnStallRereadEvery`: a watched turn quiet this long is re-read for a lost ask (N-40).
 */
public val QUIET_RUN_AFTER: Duration = 15.seconds

private inline fun ImmutableList<PendingRequest>.mapEntry(
    id: RequestId,
    transform: (PendingRequest) -> PendingRequest,
): ImmutableList<PendingRequest> =
    if (none { it.id == id }) this
    else map { if (it.id == id) transform(it) else it }.toImmutableList()

internal fun PendingRequest.withPhase(phase: AnswerPhase): PendingRequest =
    when (this) {
        is PendingRequest.Permission -> copy(phase = phase)
        is PendingRequest.Question -> copy(phase = phase)
    }

private fun PendingRequest.withShown(at: Long?): PendingRequest =
    when (this) {
        is PendingRequest.Permission -> copy(firstShownAtMs = at)
        is PendingRequest.Question -> copy(firstShownAtMs = at)
    }

/** An equivalent snapshot preserves the decision; replacement content requires a fresh decision. */
private fun PendingRequest.withData(fresh: PendingRequest): PendingRequest =
    if (sameContents(fresh)) this else fresh.withShown(firstShownAtMs)

private fun PendingRequest.sameContents(other: PendingRequest): Boolean =
    when {
        this is PendingRequest.Permission && other is PendingRequest.Permission ->
            request == other.request
        this is PendingRequest.Question && other is PendingRequest.Question ->
            question == other.question
        else -> false
    }

/**
 * Equal hydration snapshots preserve the raw object; settlement then re-addition creates a new
 * incarnation.
 */
private fun PendingRequest.sameIncarnation(other: PendingRequest): Boolean =
    when {
        this is PendingRequest.Permission && other is PendingRequest.Permission ->
            request === other.request
        this is PendingRequest.Question && other is PendingRequest.Question ->
            question === other.question
        else -> false
    }
