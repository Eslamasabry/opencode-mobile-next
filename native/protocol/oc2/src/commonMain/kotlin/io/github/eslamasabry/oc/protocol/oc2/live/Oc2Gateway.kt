package io.github.eslamasabry.oc.protocol.oc2.live

import io.github.eslamasabry.oc.core.common.*
import io.github.eslamasabry.oc.core.common.ids.*
import io.github.eslamasabry.oc.core.domain.*
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.*
import io.github.eslamasabry.oc.core.model.*
import io.github.eslamasabry.oc.core.model.transcript.*
import io.github.eslamasabry.oc.core.net.*
import io.github.eslamasabry.oc.core.net.gate.NetworkGate
import io.github.eslamasabry.oc.core.net.stream.*
import io.github.eslamasabry.oc.core.security.AddressRules
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.protocol.oc2.adapter.*
import io.github.eslamasabry.oc.protocol.oc2.events.*
import io.github.eslamasabry.oc.protocol.oc2.send.Oc2ClientIds
import io.github.eslamasabry.oc.protocol.oc2.send.Oc2PromptSend
import io.github.eslamasabry.oc.protocol.oc2.wire.*
import io.ktor.client.request.*
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.collections.immutable.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Every mutation makes exactly one request. An uncertain prompt receipt is never replayed. */
internal class Oc2Gateway(
    internal val net: NetClient,
    internal val origin: ServerOrigin,
    private val credentials: ConnectionCredentials,
    private val clock: Clock,
    private val redactor: Redactor,
    initialLocation: ServerLocation = ServerLocation.Default,
    random: Random = Random.Default,
    initialDialect: Oc2Dialect? = null,
    private val requireDispatchAdmission: Boolean = false,
) :
    ServerGateway,
    ServerOperationsGateway,
    TerminalCommandGateway,
    CorrelatedPromptGateway,
    SessionSelectionGateway,
    StagedRevertGateway,
    SessionReadStateGateway,
    FencedSessionReadStateGateway,
    FencedSlashCommandGateway,
    FencedNewSessionPromptGateway,
    PromptRunIdentityGateway,
    LocatedFileGateway,
    LocatedVcsGateway,
    LocatedManagedShellGateway,
    WebSearchGateway,
    SessionPermissionModeGateway,
    SessionTransferGateway,
    SessionNotesGateway,
    SetupInspectionGateway,
    LibraryGateway,
    SessionDispatchAdmissionGateway,
    SessionTransferImportGateway,
    SessionSkillGateway,
    SessionNoteGateway,
    McpRemovalGateway,
    IntegrationCredentialGateway,
    IntegrationCommandGateway,
    IntegrationAuthRecoveryGateway,
    ApiRouteGateway,
    SessionCreationGateway,
    WorktreeInspectionGateway,
    ConfigurationGateway,
    BoundedHistoryGateway,
    RunRecoveryGateway {
    // AGENT-2: worktree inspection reads (WorktreeInspectionGateway). Its MCP calls are served once
    // by PROTO's Oc2Library and SEC-2's integrations below.
    private val inspection = Oc2WorktreeInspection(this)

    // STATE: the safe setup summary of the current location (beside PROTO's pinned inspector
    // below).
    override suspend fun inspectSetup(): Outcome<SetupInspection> =
        Oc2SetupSnapshot.read(this, redactor)

    private val transfer by lazy {
        Oc2SessionTransfer(this, { location.value }) { feature ->
            val caps = capabilities as MutableStateFlow<ServerCapabilities>
            caps.value =
                when (feature) {
                    "sessionNotes" -> caps.value.copy(sessionNotes = false)
                    else -> caps.value.copy(sessionImportExport = false)
                }
        }
    }

    override suspend fun exportSession(session: SessionId, sanitize: Boolean): Outcome<ByteArray> =
        transfer.exportSession(session, sanitize)

    override suspend fun importSession(body: JsonObject): Outcome<Session> =
        transfer.importSession(body)

    override suspend fun loadSessionNote(session: SessionId): Outcome<String?> =
        transfer.loadSessionNote(session)

    override suspend fun saveSessionNote(
        session: SessionId,
        text: String,
    ): Outcome<SessionNoteSaveResult> = transfer.saveSessionNote(session, text)

    override suspend fun removeSessionNote(session: SessionId): Outcome<Unit> =
        transfer.removeSessionNote(session)

    override fun setupInspection(location: ServerLocation): SetupInspector =
        Oc2SetupInspection(this, redactor, location)

    private val signIns by lazy { Oc2ProviderSignIn(this, { location.value }, redactor) }

    @kotlin.concurrent.Volatile private var automationsDisabled: Boolean = false
    @kotlin.concurrent.Volatile private var lastHealthyVersion: String? = null

    private val automations by lazy {
        Oc2Automations(this, redactor) {
            automationsDisabled = true
            mutableCapabilities.update { it.copy(serverAutomations = false) }
        }
    }

    override suspend fun listAutomations(
        sessionId: SessionId?,
        directory: String?,
    ): Outcome<ImmutableList<ServerAutomation>> =
        if (automationsDisabled) unavailable("serverAutomations")
        else automations.list(sessionId, directory)

    override suspend fun automation(id: String): Outcome<ServerAutomation> =
        if (automationsDisabled) unavailable("serverAutomations") else automations.get(id)

    override suspend fun pauseAutomation(id: String): Outcome<ServerAutomation> =
        if (automationsDisabled) unavailable("serverAutomations") else automations.pause(id)

    override suspend fun resumeAutomation(id: String): Outcome<ServerAutomation> =
        if (automationsDisabled) unavailable("serverAutomations") else automations.resume(id)

    override suspend fun deleteAutomation(id: String): Outcome<Unit> =
        if (automationsDisabled) unavailable("serverAutomations") else automations.delete(id)

    override suspend fun integrations(): Outcome<ImmutableList<IntegrationInfo>> =
        signIns.integrations()

    override suspend fun connectIntegrationKey(
        id: String,
        key: String,
        label: String?,
    ): Outcome<Unit> = signIns.connectIntegrationKey(id, key, label)

    override suspend fun disconnectIntegration(integration: IntegrationInfo): Outcome<Unit> =
        signIns.disconnectIntegration(integration)

    override suspend fun startIntegrationOAuth(
        id: String,
        methodId: String,
        inputs: ImmutableMap<String, String>,
        label: String?,
    ): Outcome<IntegrationAuthLaunch> = signIns.startIntegrationOAuth(id, methodId, inputs, label)

    override suspend fun integrationOAuthStatus(attemptId: String): Outcome<IntegrationAuthStatus> =
        signIns.integrationOAuthStatus(attemptId)

    override suspend fun completeIntegrationOAuth(attemptId: String, code: String?): Outcome<Unit> =
        signIns.completeIntegrationOAuth(attemptId, code)

    override suspend fun cancelIntegrationOAuth(attemptId: String): Outcome<Unit> =
        signIns.cancelIntegrationOAuth(attemptId)

    private var skillsSupported = true

    private fun library() = Oc2Library(this, location.value, redactor)

    override suspend fun plugins(): Outcome<ImmutableList<LibraryPlugin>> = library().plugins()

    override suspend fun skills(): Outcome<ImmutableList<SkillInfo>> = library().skills()

    override suspend fun mcpServers(): Outcome<ImmutableList<McpServerInfo>> =
        library().mcpServers()

    override suspend fun disconnectMcp(name: String): Outcome<Unit> = library().disconnectMcp(name)

    override suspend fun connectMcp(name: String): Outcome<Unit> = library().connectMcp(name)

    override suspend fun addMcpServer(draft: McpServerDraft, scope: McpConfigScope): Outcome<Unit> =
        library().addMcpServer(draft, scope)

    override suspend fun activateSkill(
        session: SessionId,
        skillId: String,
        resume: Boolean,
    ): Outcome<Unit> {
        if (!skillsSupported) return Failure.Unavailable(FeatureId("sessionSkills")).failed()
        val result = library().activateSkill(session, skillId, resume)
        if (result is Outcome.Failed && result.failure is Failure.Unavailable)
            skillsSupported = false
        return result
    }

    private fun terminals() =
        Oc2Terminals(this, location.value) { id, cursor, at -> connectTerminalAt(id, cursor, at) }

    override suspend fun listTerminals(): Outcome<ImmutableList<TerminalProcess>> =
        terminals().listTerminals()

    override suspend fun createTerminal(title: String?): Outcome<TerminalProcess> =
        terminals().createTerminal(title)

    override suspend fun createCommandTerminal(
        command: String,
        arguments: List<String>,
        title: String,
    ): Outcome<TerminalProcess> = terminals().createCommandTerminal(command, arguments, title)

    override suspend fun rerunTerminalCommand(
        ended: TerminalProcess,
        location: ServerLocation,
    ): Outcome<TerminalProcess> = terminals().rerunTerminalCommand(ended, location)

    override suspend fun renameTerminal(id: String, title: String): Outcome<Unit> =
        terminals().renameTerminal(id, title)

    override suspend fun resizeTerminal(id: String, rows: Int, cols: Int): Outcome<Unit> =
        terminals().resizeTerminal(id, rows, cols)

    override suspend fun removeTerminal(id: String): Outcome<Unit> = terminals().removeTerminal(id)

    override suspend fun connectTerminal(id: String, cursor: Long?): Outcome<TerminalChannel> {
        val opened = terminals().connectTerminal(id, cursor)
        if (opened !is Outcome.Ok) return opened
        val channel = opened.value
        // A screen that closes its channel releases the gateway's hold on it too, so reconnects
        // do not accumulate closed sockets; closing the gateway closes every open channel.
        val tracked =
            object : TerminalChannel by channel {
                override suspend fun close() {
                    terminalLane.withLock { terminalChannels.remove(this) }
                    channel.close()
                }
            }
        val admitted =
            terminalLane.withLock {
                if (closed) false
                else {
                    terminalChannels.add(tracked)
                    true
                }
            }
        if (!admitted) {
            channel.close()
            return Failure.Refused(RefusalReason.StaleScope).failed()
        }
        return tracked.ok()
    }

    internal fun terminalRedact(value: String): String = redactor.redact(value)

    internal fun terminalRegisterSecret(value: String) {
        redactor.registerSecret(value)
    }

    internal val terminalNet: NetClient
        get() = net

    internal val terminalOrigin: ServerOrigin
        get() = origin

    internal val terminalAuthHeaders: Map<String, String>
        get() = auth?.let { mapOf(HttpHeaders.Authorization to it) } ?: emptyMap()

    internal val terminalClock: Clock
        get() = clock

    internal var terminalScope: kotlinx.coroutines.CoroutineScope? = null
        private set

    internal var terminalDispatchers: AppDispatchers? = null
        private set

    private data class DispatchAdmission(
        val enter: suspend (SessionId) -> Outcome<Unit>,
        val settle: (SessionId) -> Unit,
    )

    private val dispatchAdmission = MutableStateFlow<DispatchAdmission?>(null)

    private val log = AppLog.tagged("oc2")

    private fun diagKind(f: Failure): String =
        when (f) {
            is Failure.Server -> "Server.${f.status}.${f.tag?.raw?.take(32)}"
            is Failure.Rejected -> "Rejected.${f.status}.${f.tag?.raw?.take(32)}"
            is Failure.Refused -> "Refused.${f.reason.name}"
            is Failure.Network -> "Network.${f.why.name}"
            is Failure.NotFound -> "NotFound.${f.tag?.raw?.take(40)}"
            is Failure.Conflict -> "Conflict.${f.tag?.raw?.take(40)}"
            else -> f::class.simpleName ?: "Failure"
        }

    override fun setSessionDispatchAdmission(
        admit: suspend (SessionId) -> Outcome<Unit>,
        settled: (SessionId) -> Unit,
    ) {
        dispatchAdmission.value = DispatchAdmission(admit, settled)
    }

    private suspend fun <T> admitted(
        session: SessionId,
        action: suspend () -> Outcome<T>,
    ): Outcome<T> {
        // The phone-server owner installs its admission right after the graph goes live; a send
        // in that gap waits briefly for it instead of failing.
        val admission =
            dispatchAdmission.value
                ?: if (requireDispatchAdmission)
                    withTimeoutOrNull(ADMISSION_WAIT_MS) {
                        dispatchAdmission.filterNotNull().first()
                    } ?: return Failure.Refused(RefusalReason.ConsentMissing).failed()
                else return action()
        val enterStart = clock.now()
        val accepted = admission.enter(session)
        val enterMs = (clock.now() - enterStart).inWholeMilliseconds
        if (enterMs > 5_000) log.w { "the phone dispatch admission took ${enterMs}ms" }
        if (accepted is Outcome.Failed) {
            val kind = accepted.failure::class.simpleName
            log.w { "the phone's dispatch admission refused a request before it left ($kind)" }
            return accepted
        }
        return try {
            action()
        } finally {
            admission.settle(session)
        }
    }

    private val worktrees = Oc2Worktrees(this)

    override suspend fun listProjects(): Outcome<ImmutableList<WorkspaceProject>> =
        worktrees.projects()

    override suspend fun currentProject(): Outcome<WorkspaceProject?> = worktrees.current()

    /** E03-S02: Flutter ops_projects.dart renameProject (`PATCH /api/project/{id}`). */
    override suspend fun renameProject(
        projectId: String,
        projectDirectory: String,
        name: String,
    ): Outcome<WorkspaceProject> =
        worktrees.rename(projectId, projectDirectory, name, clock.now().toEpochMilliseconds())

    /**
     * B-164: "Always allowed actions" (Flutter ops_sessions.dart listSavedPermissions): the current project's saved
     * grants, so a 2.1.4 always-allow rule stays visible and removable after the update.
     */
    override suspend fun savedPermissions(): Outcome<ImmutableList<SavedPermission>> = savedGrants()

    /** B-164: Flutter ops_sessions.dart removeSavedPermission (`DELETE /api/permission/saved/{id}`). */
    override suspend fun removeSavedPermission(id: String): Outcome<Unit> = revokeGrant(id)

    /** Flutter ops_sessions.dart: OpenCode 2 makes no share link (`sessionShare` is off). */
    override suspend fun shareSession(id: SessionId): Outcome<String?> = unavailable("sessionShare")

    override suspend fun unshareSession(id: SessionId): Outcome<Unit> = unavailable("sessionShare")

    override suspend fun listProjectDirectories(
        projectId: String
    ): Outcome<ImmutableList<ProjectDirectoryInfo>> = worktrees.directories(projectId)

    override suspend fun listWorktrees(
        projectDirectory: String,
        projectId: String?,
    ): Outcome<ImmutableList<WorktreeInfo>> = worktrees.list(projectDirectory, projectId)

    override suspend fun removeWorktree(
        projectDirectory: String,
        directory: String,
    ): Outcome<Unit> = worktrees.remove(projectDirectory, directory)

    private val ids = Oc2ClientIds(clock, random)
    private val dialect = MutableStateFlow(initialDialect)
    private val negotiation = Mutex()

    override fun createPromptMessageId(): MessageId = MessageId(ids.message())

    /**
     * B-PROTO-028 (Flutter `Api2Gateway.serverRunsTools`): true when the person approves this
     * session automatically. Such a session gets its original rules back before each send, so the
     * server runs what its own rules allow without waiting for this phone; asks and denials still
     * apply.
     */
    var serverRunsTools: (SessionId) -> Boolean = { false }

    /**
     * Re-installs the session's permission layer now (automatic approval switched on or off
     * mid-reply).
     */
    override suspend fun syncSessionPermissions(session: SessionId): Outcome<Unit> =
        preparePermissions(session)

    override fun setAutomaticApprovalResolver(resolver: (SessionId) -> Boolean) {
        serverRunsTools = resolver
    }

    // N-30: the stable line (2.0.4+) archives and deletes a conversation (PATCH {archived}, DELETE); the beta did not.
    private val mutableCapabilities =
        MutableStateFlow(if (initialDialect == Oc2Dialect.Stable) Capabilities.stableWrites() else Capabilities)
    override val capabilities: StateFlow<ServerCapabilities> = mutableCapabilities.asStateFlow()
    override val location = MutableStateFlow(initialLocation)
    private val status = MutableStateFlow<StreamStatus>(StreamStatus.Connecting)
    private val connects = MutableStateFlow(0)
    private val envelopes = MutableSharedFlow<GatewayEnvelope>()
    private var loop: EventStreamLoop? = null
    private var stream: Job? = null
    @kotlin.concurrent.Volatile private var closed: Boolean = false
    internal val terminalClosed: Boolean get() = closed
    private val terminalChannels = mutableSetOf<TerminalChannel>()
    private val terminalLane = Mutex()

    init {
        credentials.secret?.let(redactor::registerSecret)
    }

    internal val auth =
        credentials.secret?.let {
            val token =
                Base64.encode("${credentials.username ?: "opencode"}:$it".encodeToByteArray())
            redactor.registerSecret(token)
            "Basic $token"
        }
    override val events: GatewayEvents =
        object : GatewayEvents {
            override val status = this@Oc2Gateway.status
            override val connects = this@Oc2Gateway.connects
            override val all: Flow<GatewayEnvelope> = envelopes
            override val project: Flow<GatewayEnvelope> = envelopes.filter { e ->
                val here = location.value
                val source = e.location
                source == null ||
                    (here.directory == null && here.workspace == null) ||
                    (source.directory == here.directory && source.workspace == here.workspace)
            }

            override fun retryNow() {
                loop?.retryNow()
            }
        }

    private val runLane = Mutex()
    private val runRevisions = mutableMapOf<SessionId, Long>()
    private fun observeRun(event: GatewayEvent) {
        val id = when (event) {
            is GatewayEvent.RunStarted -> event.sessionId
            is GatewayEvent.RunRetrying -> event.sessionId
            is GatewayEvent.RunEnded -> event.sessionId
            is GatewayEvent.PartDelta -> event.sessionId
            is GatewayEvent.PartUpserted -> SessionId(event.part.sessionId)
            else -> return
        }
        runRevisions[id] = (runRevisions[id] ?: 0L) + 1
        while (runRevisions.size > 512) runRevisions.remove(runRevisions.keys.first())
    }

    @kotlin.concurrent.Volatile private var locationRevision = 0L
    private val catalogEvidence = CatalogModelEvidenceStore()
    override val scopeRevision: Long
        get() = (locationRevision shl 32) + connects.value

    override fun setLocation(location: ServerLocation) {
        val changed = this.location.value != location
        this.location.value = location
        if (changed) {
            locationRevision++
            catalogEvidence.invalidate()
        }
    }

    internal fun start(
        spec: GatewaySpec,
        dispatchers: AppDispatchers,
        network: NetworkStatus = UnknownNetworkStatus,
        streamConnector: SseConnector? = null,
    ) {
        terminalScope = spec.scope
        terminalDispatchers = dispatchers
        val connector = streamConnector ?: KtorSseConnector(net.http) { request("/event", HttpMethod.Get) }
        val live =
            EventStreamLoop(
                connector,
                StreamPlan(
                    BackoffPolicy(500, 16_000, true, null, stallTimeoutMs = 45_000),
                    AddressRules.classify(origin.host),
                ),
                NetworkGate(network),
                clock,
                Random.Default,
                StreamInputs(
                    visibility = spec.visibility,
                    reconnectAllowed = spec.reconnectAllowed,
                    onEnd = ::streamEnded,
                ),
            )
        loop = live
        stream =
            spec.scope.launch(dispatchers.default) {
                val adapter = Oc2EventAdapter { clock.now().toEpochMilliseconds() }
                val projection = Oc2CoreProjection(redactor::details)
                live.signals().collect { signal ->
                    when (signal) {
                        is StreamSignal.Status -> {
                            status.value = signal.status
                            if (signal.status == StreamStatus.Connected) {
                                onStreamConnected()
                                envelopes.emit(
                                    GatewayEnvelope(
                                        GatewayEvent.Connected,
                                        null,
                                        clock.now().toEpochMilliseconds(),
                                    )
                                )
                            }
                        }
                        is StreamSignal.Frame -> {
                            val wire = Oc2Envelope.parse(signal.frame.data)
                            val place =
                                wire.location?.let {
                                    EventLocation(it.directory, it.project?.id, it.workspaceID)
                                }
                            for (event in adapter.adapt(wire)) {
                                val core = projection.toCore(event)
                                runLane.withLock {
                                    observeRun(core)
                                    envelopes.emit(GatewayEnvelope(core, place, clock.now().toEpochMilliseconds()))
                                }
                            }
                        }
                    }
                }
            }
    }

    private fun onStreamConnected() {
        lastConnectedAtMs = clock.now().toEpochMilliseconds()
        val reconnected = connects.value > 0
        connects.value += 1
        catalogEvidence.invalidate()
        if (!reconnected || !automationsDisabled) return
        automationsDisabled = false
        if (
            dialect.value == Oc2Dialect.Stable &&
                Oc2Dialect.supportsAutomations(lastHealthyVersion)
        ) {
            mutableCapabilities.update { it.copy(serverAutomations = true) }
        }
    }

    private fun HttpRequestBuilder.request(
        path: String,
        verb: HttpMethod,
        query: Map<String, String?> = emptyMap(),
    ) {
        method = verb
        url(origin.toString() + "/api" + path)
        for ((key, value) in query) if (value != null) url.parameters.append(key, value)
        auth?.let { header(HttpHeaders.Authorization, it) }
    }

    internal suspend fun json(
        path: String,
        verb: HttpMethod = HttpMethod.Get,
        body: JsonObject? = null,
        query: Map<String, String?> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): Outcome<JsonElement> {
        if (dialect.value == null) {
            when (val health = health()) {
                is Outcome.Failed -> return health
                is Outcome.Ok ->
                    if (!health.value.healthy) return Failure.UnreadableReply().failed()
            }
        }
        val settled = dialect.value ?: return Failure.UnreadableReply().failed()
        val route = settled.route(path, verb, body, query)
        // dialect.dart Api2RemovedInStable: fail clearly, nothing is sent.
        route.removed?.let {
            return Failure.Unavailable(FeatureId(it)).failed()
        }
        return rawJson(route.path, route.method, route.body, route.query, headers).map {
            settled.response(verb, path, it)
        }
    }

    /** Complete response bytes; dialect is already settled before this read-only download. */
    internal suspend fun rawBytes(
        path: String,
        query: Map<String, String?> = emptyMap(),
    ): Outcome<ByteArray> {
        if (dialect.value == null) {
            val health = health()
            if (health is Outcome.Failed) return health
        }
        val settled = dialect.value ?: return Failure.UnreadableReply().failed()
        val route = settled.route(path, HttpMethod.Get, null, query)
        // dialect.dart Api2RemovedInStable: fail clearly, nothing is sent.
        route.removed?.let {
            return Failure.Unavailable(FeatureId(it)).failed()
        }
        return net.exchange(
            { request(route.path, route.method, route.query) },
            readFailure = ::readFailure,
        ) { reply ->
            boundedBody(reply, MAX_TRANSFER_BYTES)
        }.flatMap { bytes -> bytes?.ok() ?: Failure.UnreadableReply().failed() }
    }

    private suspend fun rawJson(
        path: String,
        verb: HttpMethod = HttpMethod.Get,
        body: JsonObject? = null,
        query: Map<String, String?> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): Outcome<JsonElement> {
        val response =
            net.exchange(
                {
                    request(path, verb, query)
                    headers.forEach { (name, value) -> header(name, value) }
                    header(HttpHeaders.Accept, "application/json")
                    if (body != null) {
                        contentType(ContentType.Application.Json)
                        setBody(body.toString())
                    }
                },
                readFailure = ::readFailure,
            ) { reply ->
                if (reply.status == HttpStatusCode.NoContent) {
                    "null"
                } else {
                    boundedBody(reply, MAX_JSON_BYTES)?.decodeToString()
                }
            }
        return when (response) {
            is Outcome.Failed -> {
                val failure = response.failure
                if (
                    auth == null &&
                        failure is Failure.SignIn &&
                        failure.why == SignInWhy.PasswordRejected
                )
                    Failure.SignIn(SignInWhy.PasswordMissing, failure.details).failed()
                else response
            }
            is Outcome.Ok ->
                response.value?.let(Oc2Wire::parse)?.ok() ?: Failure.UnreadableReply().failed()
        }
    }

    /**
     * Only symbolic tags and documented bounded fields survive error envelopes; server prose is
     * discarded.
     */
    private suspend fun readFailure(reply: io.ktor.client.statement.HttpResponse): Failure? {
        val status = reply.status.value
        val fallback = StatusMapping.failureFor(status, auth != null)
        if (status == 401 || status == 403) return fallback
        val bytes = boundedBody(reply, MAX_ERROR_BYTES) ?: return fallback
        val obj = Oc2Wire.parse(bytes.decodeToString()) as? JsonObject ?: return fallback
        val text = obj.str("_tag") ?: obj.str("code")
        val tag =
            text
                ?.takeIf { it.length <= 100 && it.all { c -> c.isLetterOrDigit() || c == '_' } }
                ?.let(::WireTag)
        val extras =
            buildMap<String, String> {
                    (obj["maxBytes"] as? JsonPrimitive)
                        ?.intOrNull
                        ?.takeIf { it > 0 }
                        ?.let { put("maxBytes", it.toString()) }
                }
                .toImmutableMap()
        return when (fallback) {
            is Failure.NotFound -> fallback.copy(tag = tag)
            is Failure.Conflict -> fallback.copy(tag = tag)
            is Failure.Server -> fallback.copy(tag = tag)
            is Failure.Rejected -> fallback.copy(tag = tag, extras = WireExtras(extras))
            is Failure.Busy ->
                fallback.copy(
                    tag = tag,
                    kind =
                        when (tag?.raw) {
                            "service_starting" -> BusyKind.Starting
                            "service_stopping" -> BusyKind.Stopping
                            "service_failed" -> BusyKind.Failed
                            else -> fallback.kind
                        },
                )
            else -> fallback
        }
    }

    private fun data(element: JsonElement): JsonElement =
        (element as? JsonObject)?.get("data") ?: element

    private fun entries(element: JsonElement): List<JsonElement> =
        (data(element) as? JsonArray)?.toList() ?: emptyList()

    private fun pageEntries(element: JsonElement): List<JsonElement>? =
        when (val value = data(element)) {
            is JsonArray -> value.toList()
            is JsonObject -> (value["items"] as? JsonArray)?.toList()
            else -> null
        }

    private fun cursor(element: JsonElement): String? =
        (element as? JsonObject)?.obj("cursor")?.str("next")
            ?: (element as? JsonObject)?.str("next")
            ?: (element as? JsonObject)?.str("nextCursor")

    private suspend fun <T> read(
        path: String,
        verb: HttpMethod = HttpMethod.Get,
        body: JsonObject? = null,
        query: Map<String, String?> = emptyMap(),
        decode: (JsonElement) -> T?,
    ): Outcome<T> =
        when (val result = json(path, verb, body, query)) {
            is Outcome.Failed -> result
            is Outcome.Ok -> decode(result.value)?.ok() ?: Failure.UnreadableReply().failed()
        }

    private suspend fun unit(
        path: String,
        verb: HttpMethod,
        body: JsonObject? = null,
    ): Outcome<Unit> = json(path, verb, body).map {}

    /** B-STATE-113: only mobile.note crosses the protocol boundary, in the captured location. */
    override suspend fun loadSessionNote(
        session: SessionId,
        location: ServerLocation,
    ): Outcome<String?> {
        val result =
            noteRequest("/session/${sid(session)}/instructions/entries", HttpMethod.Get, location)
        if (result is Outcome.Failed) return result
        val rows =
            ((result as Outcome.Ok).value as? JsonObject)?.get("data") as? JsonArray
                ?: return Failure.UnreadableReply().failed()
        val owned =
            rows.filterIsInstance<JsonObject>().filter { it["key"] == JsonPrimitive("mobile.note") }
        if (owned.isEmpty()) return Outcome.Ok(null)
        val value = owned.singleOrNull()?.get("value") as? JsonPrimitive
        return if (value?.isString == true) Outcome.Ok(value.content)
        else Failure.UnreadableReply().failed()
    }

    override suspend fun saveSessionNote(
        session: SessionId,
        location: ServerLocation,
        value: String?,
        beforeSend: () -> Boolean,
    ): Outcome<Unit> {
        if (value != null && JsonPrimitive(value).toString().encodeToByteArray().size > 8192)
            return Failure.Rejected(413).failed()
        // Negotiate before the final admission check; a wake must not redirect this mutation.
        if (dialect.value == null) {
            val ready = health()
            if (ready is Outcome.Failed) return ready
        }
        if (!beforeSend()) return Failure.Refused(RefusalReason.StaleScope).failed()
        return noteRequest(
                "/session/${sid(session)}/instructions/entries/mobile.note",
                if (value == null) HttpMethod.Delete else HttpMethod.Put,
                location,
                value?.let { buildJsonObject { put("value", it) } },
            )
            .map {}
    }

    private suspend fun noteRequest(
        path: String,
        method: HttpMethod,
        at: ServerLocation,
        body: JsonObject? = null,
    ): Outcome<JsonElement> {
        val result = json(path, method, body, locationQuery(at))
        val failure = (result as? Outcome.Failed)?.failure
        val unsupported =
            (failure is Failure.NotFound && failure.tag?.raw != "SessionNotFoundError") ||
                (failure is Failure.Rejected && failure.status in listOf(405, 501)) ||
                (failure is Failure.Server && failure.status == 501)
        if (unsupported) {
            (capabilities as MutableStateFlow<ServerCapabilities>).update {
                it.copy(sessionNotes = false)
            }
            return Failure.Unavailable(FeatureId("sessionNotes")).failed()
        }
        return result
    }

    @kotlin.concurrent.Volatile private var skillsAvailable = true

    override val sessionSkillsAvailable: Boolean
        get() = skillsAvailable

    override suspend fun sessionSkills(): Outcome<ImmutableList<SkillInfo>> =
        Oc2SessionSkills.list(this, locationQuery())

    override suspend fun activateSessionSkill(
        session: SessionId,
        skillId: String,
        resume: Boolean,
        beforeSend: () -> Boolean,
    ): Outcome<Unit> {
        if (!skillsAvailable) return Failure.Unavailable(FeatureId("sessionSkills")).failed()
        // Resolve the dialect before admission: a wake cannot redirect a skill into a changed
        // location.
        if (dialect.value == null) {
            val ready = health()
            if (ready is Outcome.Failed) return ready
        }
        if (!beforeSend()) return Failure.Refused(RefusalReason.StaleScope).failed()
        val result = Oc2SessionSkills.activate(this, session, skillId, resume)
        if (Oc2SessionSkills.unsupported(result)) {
            skillsAvailable = false
            return Failure.Unavailable(FeatureId("sessionSkills")).failed()
        }
        return result
    }

    private fun sid(id: SessionId): String = id.raw.encodeURLPathPart()

    override suspend fun health(): Outcome<Health> = negotiation.withLock {
        val known = dialect.value
        var fromInfo = known == Oc2Dialect.Stable
        var response = rawJson(if (fromInfo) "/info" else "/health")
        // Only a clean read-only 404 may try the stable facts endpoint. Mutations are never
        // retried.
        if (known == null && response is Outcome.Failed && response.failure is Failure.NotFound) {
            fromInfo = true
            response = rawJson("/info")
        }
        // B-PROTO-021 (Flutter unexpectedHealthShapeTag): an answer that is not an OpenCode 2
        // health shape (no
        // version, an OpenCode 1 version, an HTML page) is the re-detection signal, not a plain
        // unreadable reply.
        val mismatch = Failure.Incompatible(IncompatibleKind.ProtocolMismatch)
        when (val result = response) {
            is Outcome.Failed ->
                if (result.failure is Failure.UnreadableReply) mismatch.failed() else result
            is Outcome.Ok -> {
                val obj = data(result.value) as? JsonObject ?: return@withLock mismatch.failed()
                val version = obj.str("version")
                val detected = Oc2Dialect.ofVersion(version) ?: return@withLock mismatch.failed()
                if (fromInfo && detected != Oc2Dialect.Stable) return@withLock mismatch.failed()
                val healthy =
                    if (fromInfo) true
                    else
                        (obj["healthy"] as? JsonPrimitive)?.booleanOrNull
                            ?: return@withLock mismatch.failed()
                // A changed generation is not silently installed under an already pinned
                // connection.
                if (known != null && known != detected) return@withLock mismatch.failed()
                if (healthy) {
                    dialect.value = detected
                    lastHealthyVersion = version
                    if (detected == Oc2Dialect.Stable) {
                        automationsDisabled = false
                        val hasAutomations = Oc2Dialect.supportsAutomations(version)
                        mutableCapabilities.update {
                            it.stableWrites().copy(serverAutomations = hasAutomations)
                        }
                    }
                }
                Health(healthy, version).ok()
            }
        }
    }

    /**
     * The add-server probe verdict (Flutter `probeServerConnection`, row B-PROTO-094): a healthy
     * answer connects with its version; an unhealthy one fails as `Busy(Failed)` without any v1
     * fallback; a 503 while booting is `Busy(Starting)`; 401 keeps its password verdict. Only when
     * no OpenCode 2 health answer exists (404, or a 200 that is not the v2 health JSON) is the
     * OpenCode 1 route read, and a real v1 server is `Incompatible(LegacyOpenCode1)`, never read as
     * v2.
     */
    internal suspend fun probe(): Outcome<Health> =
        when (val result = health()) {
            is Outcome.Ok ->
                if (result.value.healthy) result else Failure.Busy(BusyKind.Failed).failed()
            is Outcome.Failed -> {
                val failure = result.failure
                when {
                    failure is Failure.Busy && failure.kind == BusyKind.Overloaded ->
                        Failure.Busy(BusyKind.Starting).failed()
                    failure is Failure.NotFound ||
                        failure is Failure.UnreadableReply ||
                        (failure is Failure.Incompatible &&
                            failure.kind == IncompatibleKind.ProtocolMismatch) ->
                        if (isLegacyServer())
                            Failure.Incompatible(IncompatibleKind.LegacyOpenCode1).failed()
                        else result
                    else -> result
                }
            }
        }

    /**
     * `GET /global/health` (no `/api` prefix): an OpenCode 1 server answers `{healthy: true,
     * version}` there.
     */
    private suspend fun isLegacyServer(): Boolean {
        val response =
            net.exchange({
                method = HttpMethod.Get
                url("$origin/global/health")
                header(HttpHeaders.Accept, "application/json")
                auth?.let { header(HttpHeaders.Authorization, it) }
            }) { reply ->
                boundedBody(reply, MAX_ERROR_BYTES)?.decodeToString()
            }
        val obj =
            (response as? Outcome.Ok)?.value?.let { Oc2Wire.parse(it) } as? JsonObject
                ?: return false
        return (obj["healthy"] as? JsonPrimitive)?.booleanOrNull == true &&
            obj.str("version") != null
    }

    override suspend fun inspectionProject(location: ServerLocation): Outcome<WorkspaceProject?> =
        inspection.inspectionProject(location)

    override suspend fun inspectionWorktrees(
        projectId: String
    ): Outcome<ImmutableList<WorktreeInfo>> = inspection.inspectionWorktrees(projectId)

    override suspend fun inspectionChanges(
        location: ServerLocation
    ): Outcome<ImmutableList<VersionControlFile>> = inspection.inspectionChanges(location)

    override suspend fun inspectionSessions(
        cursor: String?,
        limit: Int,
        includeArchived: Boolean,
    ): Outcome<ServerPage<Session>> = inspection.inspectionSessions(cursor, limit, includeArchived)

    override suspend fun sessionPage(cursor: String?, limit: Int): Outcome<ServerPage<Session>> =
        read(
            "/session",
            query =
                // B-242: the size goes with every cursor. A page asked for by cursor alone comes back as 50 rows
                // (OpenCode 2.1.1 and 2.2.6), which the short-page rule below read as the end of the list.
                if (cursor != null) mapOf("cursor" to cursor, "limit" to limit.toString())
                else
                    mapOf(
                        "limit" to limit.toString(),
                        "order" to "desc",
                        "directory" to location.value.directory,
                        "workspace" to location.value.workspace,
                    ),
        ) { root ->
            val rows = pageEntries(root) ?: return@read null
            val decoded = rows.mapNotNull { sessionValue(data(it)) }
            // A page where nothing decodes is a changed wire shape, not a list; one odd row among good ones is
            // counted (never silently lost) and the rest is kept.
            if (rows.isNotEmpty() && decoded.isEmpty()) return@read null
            ServerPage(
                decoded.toImmutableList(),
                // The cursor is the server's own word that older rows exist: a page shorter than asked for is not
                // the end (a server may cut a page short), only an empty page or no cursor is.
                cursor(root)?.takeIf { it.isNotEmpty() && rows.isNotEmpty() },
                unreadable = rows.size - decoded.size,
            )
        }

    /**
     * Flutter `listGlobalSessions` (ops_projects.dart): `GET /session` with no directory or workspace, roots only
     * (`parentID=null`), newest first, the server's own title search; a page by cursor sends the cursor alone.
     * Archived rows are dropped here unless asked for; the continuation is kept either way.
     */
    override suspend fun listGlobalSessions(
        search: String?,
        includeArchived: Boolean,
        cursor: String?,
        limit: Int,
    ): Outcome<ServerPage<GlobalSessionResult>> =
        Oc2SearchUsage.searchSessions(this, search, cursor, limit, includeArchived)
            ?: unavailable("globalSessionSearch")

    override suspend fun createSession(spec: NewSession): Outcome<Session> =
        read(
            "/session",
            HttpMethod.Post,
            buildJsonObject {
                spec.title?.let { put("title", it) }
                val place = spec.location ?: location.value
                if (place.directory != null)
                    put(
                        "location",
                        buildJsonObject {
                            put("directory", place.directory)
                            place.workspace?.let { put("workspaceID", it) }
                        },
                    )
            },
        ) {
            sessionValue(data(it))
        }

    override fun newSessionCreationId(): SessionId = SessionId(ids.session())

    override suspend fun createSessionWithId(
        id: SessionId,
        location: ServerLocation,
    ): Outcome<SessionId> {
        if (!id.raw.startsWith("ses_") || !Oc2ClientIds.isClientId(id.raw))
            return Failure.Rejected(400).failed()
        return when (
            val answer =
                json(
                    "/session",
                    HttpMethod.Post,
                    buildJsonObject {
                        put("id", id.raw)
                        if (location.directory != null || location.workspace != null)
                            put(
                                "location",
                                buildJsonObject {
                                    location.directory?.let { put("directory", it) }
                                    location.workspace?.let { put("workspaceID", it) }
                                },
                            )
                    },
                )
        ) {
            is Outcome.Failed -> answer
            is Outcome.Ok -> {
                val admitted = sessionValue(data(answer.value))?.id
                if (admitted == id) admitted.ok() else Failure.UnreadableReply().failed()
            }
        }
    }

    override suspend fun lookupCreatedSession(id: SessionId): Outcome<Boolean> {
        if (!id.raw.startsWith("ses_") || !Oc2ClientIds.isClientId(id.raw))
            return Failure.Rejected(400).failed()
        return when (val found = session(id)) {
            is Outcome.Ok -> (found.value.id == id).ok()
            is Outcome.Failed -> if (found.failure is Failure.NotFound) false.ok() else found
        }
    }

    override suspend fun session(id: SessionId): Outcome<Session> =
        read("/session/${sid(id)}") { sessionValue(data(it)) }

    // Model and agent are persistent session state (stable 2.2.5: POST /session/{id}/model and
    // /agent). A refused default is reported as its typed failure, never silently dropped; the
    // readback returns what the server actually latched.
    override suspend fun createSelectedSession(defaults: SessionSelection): Outcome<Session> {
        val created =
            when (val result = createSession(NewSession())) {
                is Outcome.Failed -> return result
                is Outcome.Ok -> result.value
            }
        val model = defaults.model
        if (model != null) {
            val modelResult = setSessionModel(created.id, model, defaults.variant)
            if (modelResult is Outcome.Failed) return modelResult
        }
        val agent = defaults.agent?.takeIf { it.isNotEmpty() }
        if (agent != null) {
            val agentResult = setSessionAgent(created.id, agent)
            if (agentResult is Outcome.Failed) return agentResult
        }
        return session(created.id)
    }

    override suspend fun setSessionModel(
        session: SessionId,
        model: ModelRef,
        variant: String,
    ): Outcome<Unit> =
        unit(
            "/session/${sid(session)}/model",
            HttpMethod.Post,
            Oc2SessionSelection.modelBody(
                model,
                variant,
                catalogEvidence.current(scopeRevision, location.value, closed),
            ),
        )

    override suspend fun setSessionAgent(session: SessionId, agent: String): Outcome<Unit> =
        unit(
            "/session/${sid(session)}/agent",
            HttpMethod.Post,
            buildJsonObject { put("agent", agent) },
        )

    /**
     * The sub-agent sessions [id] started: `GET /session?parentID=<id>` (Flutter `listSessionChildren`, protocol
     * notes §4.2), one page of at most [SubAgents.MAX_CHILDREN]. No location filter: `parentID` already names the
     * family, and a child keeps working in its parent's folder whichever folder the app shows. Forks also carry
     * `parentID`; their `fork` field keeps them out. A row that does not decode is skipped, not the whole list.
     */
    override suspend fun sessionChildren(id: SessionId): Outcome<ImmutableList<Session>> =
        childRows(id).map { rows -> rows.map { it.first }.toImmutableList() }

    /** [sessionChildren] with each child's state: running from `/session/active`, else its last run's `outcome`. */
    override suspend fun subAgents(parent: SessionId): Outcome<ImmutableList<SubAgent>> =
        when (val rows = childRows(parent)) {
            is Outcome.Failed -> rows
            is Outcome.Ok -> {
                val ended =
                    rows.value
                        .mapNotNull { (session, outcome) -> endedState(outcome)?.let { session.id to it } }
                        .toMap()
                SubAgents.withStates(this, parent, rows.value.map { it.first }, ended).ok()
            }
        }

    private suspend fun childRows(parent: SessionId): Outcome<List<Pair<Session, Oc2SessionOutcome?>>> {
        if (parent.raw.isBlank()) return Failure.Rejected(null).failed()
        return read(
            "/session",
            query =
                mapOf(
                    "parentID" to parent.raw,
                    "limit" to SubAgents.MAX_CHILDREN.toString(),
                    "order" to "desc",
                ),
        ) { root ->
            val rows = pageEntries(root) ?: return@read null
            rows.mapNotNull { row ->
                val wire = Oc2Session.fromJson(data(row) as? JsonObject ?: return@mapNotNull null)
                    ?: return@mapNotNull null
                val session = sessionValue(data(row)) ?: return@mapNotNull null
                if (session.parentId != parent || session.forkOf != null) return@mapNotNull null
                session to wire.outcome
            }
        }
    }

    private fun endedState(outcome: Oc2SessionOutcome?): SubAgentState? =
        when (outcome) {
            Oc2SessionOutcome.Succeeded -> SubAgentState.Done
            Oc2SessionOutcome.Failed -> SubAgentState.Failed
            Oc2SessionOutcome.Interrupted -> SubAgentState.Stopped
            Oc2SessionOutcome.Unknown,
            null -> null
        }

    /** The visible Fork action uses the server's own boundary contract; an anchored copy excludes its anchor. */
    override suspend fun forkSession(id: SessionId, from: MessageId?): Outcome<SessionId> {
        if (id.raw.isEmpty() || from?.raw?.isEmpty() == true) return Failure.Rejected(null).failed()
        return read(
            "/session/${sid(id)}/fork",
            HttpMethod.Post,
            buildJsonObject {
                putJsonObject("boundary") {
                    if (from == null) put("type", "through")
                    else {
                        put("type", "before")
                        put("messageID", from.raw)
                    }
                }
            },
        ) { root -> sessionValue(data(root))?.id }.also { forked ->
            // Flutter ops_sessions: give the copy a plain name, best effort; the server's stamp stays otherwise.
            val copy = (forked as? Outcome.Ok)?.value ?: return@also
            val original = (session(id) as? Outcome.Ok)?.value?.title
            forkedTitle(original)?.let { renameSession(copy, it) }
        }
    }

    /** Dart `forkedSessionTitle`: null for an unreadable or placeholder title, so the copy keeps the server's. */
    private fun forkedTitle(original: String?): String? {
        var title = original?.trim().orEmpty()
        val lower = title.lowercase()
        FORK_TITLE_MARKERS.map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull()?.let { at ->
            title = title.substring(0, at).replace(Regex("""[\s…]*(?:\.\.\.)?[\s…]*$"""), "").trim()
        }
        if (title.isEmpty() || FORK_PLACEHOLDER_TITLE.matches(title)) return null
        return "Copy of $title"
    }

    override suspend fun renameSession(id: SessionId, title: String): Outcome<Unit> =
        unit("/session/${sid(id)}/rename", HttpMethod.Post, buildJsonObject { put("title", title) })

    override suspend fun viewSession(session: SessionId, idleMs: Long): Outcome<Unit> =
        viewSession(session, idleMs) { true }

    override suspend fun viewSession(
        session: SessionId,
        idleMs: Long,
        beforeSend: () -> Boolean,
    ): Outcome<Unit> {
        val at = location.value
        if (idleMs <= 0 || !beforeSend()) return Failure.Refused(RefusalReason.StaleScope).failed()
        if (dialect.value == null) {
            when (val checked = health()) {
                is Outcome.Failed -> return checked
                is Outcome.Ok ->
                    if (!checked.value.healthy) return Failure.UnreadableReply().failed()
            }
        }
        if (location.value != at || !beforeSend())
            return Failure.Refused(RefusalReason.StaleScope).failed()
        return json(
                "/session/${session.raw.encodeURLPathPart()}/view",
                HttpMethod.Post,
                buildJsonObject { put("idle", idleMs) },
                locationQuery(at),
            )
            .map { Unit }
    }

    override suspend fun deleteSession(id: SessionId): Outcome<Unit> =
        unit("/session/${sid(id)}", HttpMethod.Delete)

    /**
     * N-41: one short shell in [parent] (`POST /api/shell`, located there): `mkdir -p` the folder, `git init` unless
     * it is a repository already; then the shell's own status until it exits, at most 30 s. Exit 0 is the folder.
     */
    override suspend fun makeProjectFolder(parent: String, name: String): Outcome<String> {
        val folder = name.trim()
        if (!safeFolder(parent, folder)) return Failure.Rejected(null).failed()
        val quoted = shellWord(folder)
        val command = "mkdir -p -- $quoted && cd -- $quoted && { [ -d .git ] || git init -q; }"
        return when (val exit = shellIn(parent, command, timeoutMs = 30_000)) {
            // A shell that outlives its 30 s says Denied, as before.
            is Outcome.Failed -> if (exit.failure is Failure.TimedOut) Failure.Folder(FolderProblem.Denied).failed() else exit
            is Outcome.Ok ->
                if (exit.value == 0) Outcome.Ok(parent.trimEnd('/') + "/" + folder)
                else Failure.Folder(FolderProblem.Denied).failed()
        }
    }

    /**
     * B-182: `git clone -- <url> <name>` in [parent], through the same located shell as [makeProjectFolder]; answers
     * the new folder's path. The address and the name are single shell words; an address starting with `-` or holding
     * a control character never runs. A clone that fails is [Failure.Rejected] without Git's text (it can echo the
     * address).
     */
    override suspend fun cloneRepository(parent: String, url: String, name: String): Outcome<String> {
        val folder = name.trim()
        val address = url.trim()
        if (
            !safeFolder(parent, folder) || address.isEmpty() || address.startsWith("-") ||
                address.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }
        )
            return Failure.Rejected(null).failed()
        val command = "git clone -q -- ${shellWord(address)} ${shellWord(folder)}"
        return when (val exit = shellIn(parent, command, timeoutMs = CLONE_TIMEOUT_MS)) {
            is Outcome.Failed -> exit
            is Outcome.Ok ->
                if (exit.value == 0) Outcome.Ok(parent.trimEnd('/') + "/" + folder) else Failure.Rejected(null).failed()
        }
    }

    private fun safeFolder(parent: String, folder: String): Boolean =
        parent.isNotBlank() && parent.startsWith("/") && folder.isNotEmpty() && folder != "." && folder != ".." &&
            folder.none { it == '/' || it == '\\' || it == '\u0000' || it == '\n' }

    private fun shellWord(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * One short shell in [parent] (`POST /api/shell`, located there), then its own status every 500 ms until it exits,
     * at most [timeoutMs]; answers the exit code, -1 when it gave none. Its copy is dropped once it exits.
     */
    private suspend fun shellIn(parent: String, command: String, timeoutMs: Int): Outcome<Int> {
        val query = mapOf("location[directory]" to parent)
        val started =
            json(
                "/shell",
                HttpMethod.Post,
                buildJsonObject {
                    put("command", command)
                    put("cwd", parent)
                    put("timeout", timeoutMs)
                },
                query,
            )
        val id =
            when (started) {
                is Outcome.Failed -> return started
                is Outcome.Ok -> (data(started.value) as? JsonObject)?.str("id") ?: return Failure.UnreadableReply().failed()
            }
        repeat(timeoutMs / 500) {
            kotlinx.coroutines.delay(500)
            val read = json("/shell/${id.encodeURLPathPart()}", query = query)
            if (read is Outcome.Failed) return read
            val shell = data((read as Outcome.Ok).value) as? JsonObject ?: return Failure.UnreadableReply().failed()
            if (shell.str("status") != "running") {
                json("/shell/${id.encodeURLPathPart()}", HttpMethod.Delete, query = query)
                return Outcome.Ok((shell["exit"] as? JsonPrimitive)?.intOrNull ?: -1)
            }
        }
        return Failure.TimedOut().failed()
    }

    /** N-30: the stable line archives through the session's own update (`archived: true`). */
    override suspend fun archiveSession(id: SessionId): Outcome<Unit> =
        if (dialect.value != Oc2Dialect.Stable) unavailable("sessionArchive")
        else unit("/session/${sid(id)}", HttpMethod.Patch, buildJsonObject { put("archived", true) })

    override suspend fun reconcileRuns(sessions: Set<SessionId>): Outcome<ImmutableMap<SessionId, SessionStatus>> {
        val at = scopeRevision
        val place = location.value
        val revisions = runLane.withLock { sessions.associateWith { runRevisions[it] } }
        val read = sessionStatuses()
        if (read is Outcome.Failed) return read
        val statuses = (read as Outcome.Ok).value
        for (id in sessions) {
            if (statuses[id] == SessionStatus.Busy || statuses[id] == SessionStatus.Retry) continue
            val details = session(id)
            if (details is Outcome.Failed) return details
            val history = readHistoryAtStagedBoundary(
                this, id, boundary = (details as Outcome.Ok).value.stagedRevert?.messageId, limit = 100,
                isCurrent = { at == scopeRevision && !closed },
            )
            if (history is Outcome.Failed) return history
            runLane.withLock {
                if (at != scopeRevision || revisions[id] != runRevisions[id] || closed)
                    return Failure.Refused(RefusalReason.StaleScope).failed()
                envelopes.emit(GatewayEnvelope(
                    GatewayEvent.RunEnded(id, RunOutcome.Idle, (history as Outcome.Ok).value.items),
                    EventLocation(place.directory, null, place.workspace), clock.now().toEpochMilliseconds(),
                ))
            }
        }
        return read
    }

    override fun reconnectAfterRunCheck() { loop?.connectionFailed() }

    private val linkEnds = LinkEndNotes()
    override val linkKind: BackendKind = BackendKind.OpenCode2
    override val lastLinkEnd: StateFlow<LinkEndReason?> = linkEnds.last

    override fun noteLinkEnd(reason: LinkEndReason) {
        linkEnds.note(reason)
    }

    /** One try of the event stream ended: it names itself (owner 2026-12-06). */
    private fun streamEnded(end: StreamEnd) {
        val cause = LinkEndReason.causeOf(end.failure, end.error)
        val at = clock.now().toEpochMilliseconds()
        noteLinkEnd(LinkEndReason.stream(linkKind, end.stalled, end.tookMs, cause, at))
    }

    override suspend fun sessionStatuses(): Outcome<ImmutableMap<SessionId, SessionStatus>> =
        read("/session/active") { root ->
            val obj = data(root) as? JsonObject ?: return@read null
            val output = mutableMapOf<SessionId, SessionStatus>()
            for ((key, value) in obj) {
                if (
                    key.isBlank() ||
                        key.length > 256 ||
                        key.any { it.isWhitespace() } ||
                        (value as? JsonObject)?.str("type") != "running"
                )
                    return@read null
                output[SessionId(key)] = SessionStatus.Busy
            }
            output.toImmutableMap()
        }

    override suspend fun lastPromptIdentity(session: SessionId): Outcome<PromptRunIdentity?> =
        messagePage(session, limit = 100).map { lastPromptIdentity(it.items) }

    override suspend fun messagePage(
        id: SessionId,
        cursor: String?,
        limit: Int,
    ): Outcome<ServerPage<MessageWithParts>> =
        // The ordinary transcript keeps the connection's normal read and typed failures; only agent-card recovery
        // takes the bounded path below (Flutter keeps the two apart too).
        read(
            "/session/${sid(id)}/message",
            query =
                // B-242: as for conversations, a cursor alone brings a 50-row page, which the short-page rule
                // below read as the start of the conversation: a long one stopped at its newest 150 messages.
                if (cursor != null) mapOf("cursor" to cursor, "limit" to limit.toString())
                else mapOf("limit" to limit.toString(), "order" to "desc"),
        ) { root ->
            val rows = pageEntries(root) ?: return@read null
            val history = Oc2History(redactor)
            val messages =
                rows.reversed().filterNot { history.isTurnEnd(data(it)) }.map {
                    history.message(id.raw, data(it)) ?: return@read null
                }
            ServerPage(
                messages.toImmutableList(),
                cursor(root)?.takeIf { it.isNotEmpty() && rows.size >= limit },
            )
        }

    override suspend fun boundedHistoryPage(
        session: SessionId,
        cursor: String?,
        limit: Int,
    ): Outcome<BoundedHistoryPage> {
        if (limit !in 1..50) return Failure.Rejected(null).failed()
        return historyPage(session, cursor, limit, 1024 * 1024, 10_000)
    }

    /** Flutter gen_ui_history.dart / gen_ui_history_http.dart: validate before dispatch and fence the answer. */
    private suspend fun historyPage(
        session: SessionId,
        cursor: String?,
        limit: Int,
        byteLimit: Int,
        timeoutMs: Long,
    ): Outcome<BoundedHistoryPage> {
        if (closed || session.raw.isEmpty() || session.raw.length > 512 || limit < 1 ||
            (cursor != null && (cursor.isEmpty() || cursor.length > 4096))) {
            return Failure.Rejected(null).failed()
        }
        val at = location.value
        val path = "/session/${sid(session)}/message"
        // Session routes are globally identified, so no location query is attached. Retain the requested limit on
        // continuation pages too: a cursor is opaque, and must never silently enlarge the bounded recovery page.
        val query = mapOf("limit" to limit.toString()) +
            if (cursor != null) mapOf("cursor" to cursor) else mapOf("order" to "desc")
        val reply = boundedHistoryJson(path, query, byteLimit, timeoutMs)
        if (closed || location.value != at) return Failure.Refused(RefusalReason.StaleScope).failed()
        return reply.flatMap { root ->
            val rows = pageEntries(root) ?: return@flatMap Failure.UnreadableReply().failed()
            if (rows.size > limit) return@flatMap Failure.UnreadableReply().failed()
            val history = Oc2History(redactor)
            val seen = HashSet<String>()
            val messages = rows.reversed().filterNot { history.isTurnEnd(data(it)) }.map { row ->
                val wire = data(row) as? JsonObject ?: return@flatMap Failure.UnreadableReply().failed()
                if ("sessionID" in wire && wire.str("sessionID") != session.raw) {
                    return@flatMap Failure.UnreadableReply().failed()
                }
                val message = history.message(session.raw, wire) ?: return@flatMap Failure.UnreadableReply().failed()
                if (message.info.id.isEmpty() || !seen.add(message.info.id)) return@flatMap Failure.UnreadableReply().failed()
                message
            }
            val next = cursor(root)
            if (next != null && (next.isEmpty() || next.length > 4096 || next == cursor)) {
                return@flatMap Failure.UnreadableReply().failed()
            }
            BoundedHistoryPage(messages.toImmutableList(), next?.takeIf { rows.size >= limit }, rows.size == limit).ok()
        }
    }

    /** Stream within the budget before JSON decoding. Timeout cancels the actual request, including a stalled body. */
    private suspend fun boundedHistoryJson(
        path: String,
        query: Map<String, String?>,
        byteLimit: Int,
        timeoutMs: Long,
    ): Outcome<JsonElement> = withTimeoutOrNull(timeoutMs) {
        if (dialect.value == null) {
            when (val health = health()) {
                is Outcome.Failed -> return@withTimeoutOrNull health
                is Outcome.Ok -> if (!health.value.healthy) return@withTimeoutOrNull Failure.UnreadableReply().failed()
            }
        }
        val settled = dialect.value ?: return@withTimeoutOrNull Failure.UnreadableReply().failed()
        val route = settled.route(path, HttpMethod.Get, null, query)
        route.removed?.let { return@withTimeoutOrNull Failure.Unavailable(FeatureId(it)).failed() }
        net.exchange({
            request(route.path, route.method, route.query)
            header(HttpHeaders.Accept, "application/json")
        }) { response ->
            if (response.status != HttpStatusCode.OK ||
                (response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0L) > byteLimit) {
                return@exchange Failure.UnreadableReply().failed()
            }
            val bytes = boundedBody(response, byteLimit) ?: return@exchange Failure.UnreadableReply().failed()
            attempt({ Failure.UnreadableReply() }) {
                val text = bytes.decodeToString(throwOnInvalidSequence = true)
                Oc2Wire.parse(text)?.let { settled.response(HttpMethod.Get, path, it) }
                    ?: return@attempt null
            }.flatMap { value -> value?.ok() ?: Failure.UnreadableReply().failed() }
        }.flatMap { it }
    } ?: Failure.TimedOut().failed()

    /**
     * The body up to [byteLimit] bytes, read in 8 KiB pieces, or null when the body is longer: an over-limit
     * body is never held whole, whatever its Content-Length says. MEM-01: a declared length within the limit is read
     * straight into one array of that size, so the usual body is not held twice (pieces, then their join); only
     * bytes past the declared length go through the pieces.
     */
    private suspend fun boundedBody(response: HttpResponse, byteLimit: Int): ByteArray? {
        val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0L
        val channel = response.bodyAsChannel()
        if (declared > byteLimit) {
            channel.cancel(null)
            return null
        }
        val head = ByteArray(declared.coerceAtLeast(0L).toInt())
        val read = readInto(channel, head)
        return if (read < head.size) head.copyOf(read) else restOfBody(channel, head, byteLimit)
    }

    /** Fills [target] from [channel]; the count read, short of its size only when the body ended first. */
    private suspend fun readInto(channel: ByteReadChannel, target: ByteArray): Int {
        var size = 0
        while (size < target.size) {
            val count = channel.readAvailable(target, size, target.size - size)
            if (count < 0) break
            size += count
        }
        return size
    }

    /** What follows a body's declared [head] (normally nothing), up to [byteLimit] bytes in all, or null past it. */
    private suspend fun restOfBody(channel: ByteReadChannel, head: ByteArray, byteLimit: Int): ByteArray? {
        val chunks = ArrayList<ByteArray>()
        if (head.isNotEmpty()) chunks += head
        val buffer = ByteArray(8192)
        var size = head.size
        var overflow = false
        while (!overflow) {
            val count = channel.readAvailable(buffer, 0, buffer.size)
            if (count < 0) break
            if (count > byteLimit - size) {
                overflow = true
            } else if (count > 0) {
                chunks += buffer.copyOf(count)
                size += count
            }
        }
        if (overflow) {
            channel.cancel(null)
            return null
        }
        // One piece (the declared body, or a short one) is the whole body already.
        return chunks.singleOrNull() ?: joined(chunks, size)
    }

    private fun joined(chunks: List<ByteArray>, size: Int): ByteArray {
        val bytes = ByteArray(size)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(bytes, offset)
            offset += chunk.size
        }
        return bytes
    }

    override suspend fun prompt(
        session: SessionId,
        prompt: OutgoingPrompt,
        commandId: String?,
    ): Outcome<PromptAdmission> =
        sendPrompt(
            session,
            prompt,
            prompt.clientMessageId?.raw ?: commandId ?: createPromptMessageId().raw,
        ) {
            true
        }

    override suspend fun promptWithMessageId(
        session: SessionId,
        messageId: MessageId,
        prompt: OutgoingPrompt,
        beforeSend: () -> Boolean,
    ): Outcome<PromptAdmission> = sendPrompt(session, prompt, messageId.raw, beforeSend)

    override suspend fun promptNewSessionWithMessageId(
        session: SessionId,
        messageId: MessageId,
        prompt: OutgoingPrompt,
        beforeSend: () -> Boolean,
    ): Outcome<PromptAdmission> = sendPrompt(session, prompt, messageId.raw, beforeSend)

    private suspend fun sendPrompt(
        session: SessionId,
        prompt: OutgoingPrompt,
        clientId: String,
        beforeSend: () -> Boolean,
    ): Outcome<PromptAdmission> {
        if (prompt.delivery == PromptDelivery.Queue)
            return Failure.Unavailable(FeatureId("queue")).failed()
        return admitted(session) { sendPreparedPrompt(session, prompt, clientId, beforeSend) }
    }

    private suspend fun sendPreparedPrompt(
        session: SessionId,
        prompt: OutgoingPrompt,
        clientId: String,
        beforeSend: () -> Boolean,
    ): Outcome<PromptAdmission> {
        val prepareStart = clock.now()
        val prepared = preparePermissions(session)
        val prepareMs = (clock.now() - prepareStart).inWholeMilliseconds
        if (prepared is Outcome.Failed) {
            // B-063: nothing was posted; the delivery engine reads this as "not sent" because
            // [beforeSend] never ran. The kind names the failed step for Report a problem.
            val kind = prepared.failure::class.simpleName
            log.w { "prompt not sent: the session's permission layer could not be prepared ($kind)" }
            return prepared
        }
        if (!beforeSend()) return Failure.Refused(RefusalReason.StaleScope).failed()
        val postStart = clock.now()
        val posted =
            json("/session/${sid(session)}/prompt", HttpMethod.Post, Oc2PromptSend.body(prompt, clientId))
        // B-063: a refused prompt names its kind and the server's tag (never text, ids or
        // addresses), e.g. LocationNotFoundError when the project's folder is gone.
        if (posted is Outcome.Failed) {
            val postMs = (clock.now() - postStart).inWholeMilliseconds
            log.w { "prompt answered ${diagKind(posted.failure)} after ${postMs}ms (prepared in ${prepareMs}ms)" }
        }
        return when (val result = posted) {
            is Outcome.Failed ->
                if (
                    ((result.failure as? Failure.Refused)?.reason ==
                        RefusalReason.DispatchUncertain ||
                        result.failure is Failure.UnreadableReply)
                )
                    PromptAdmission.Uncertain.ok()
                else result
            is Outcome.Ok -> {
                val receipt = (data(result.value) as? JsonObject)?.let { Oc2InboxItem.fromJson(it) }
                if (
                    receipt != null &&
                        Oc2PromptSend.receiptConfirms(receipt, session.raw, clientId) &&
                        receipt.sessionID == session.raw
                )
                    PromptAdmission.Confirmed(receipt.id).ok()
                else PromptAdmission.Uncertain.ok()
            }
        }
    }

    /**
     * Codex chat-header BLOCKER 1 (Flutter `_prepareSessionDispatch`): before a prompt, command or
     * shell can run, the session's permission layer turns every allow into an ask ("Ask first": no
     * tool runs without a card), and it is read back. A failed or unconfirmed install sends
     * nothing. A staged revert refuses too (the server would commit it on admission).
     */
    private suspend fun preparePermissions(session: SessionId): Outcome<Unit> {
        val path = "/session/${sid(session)}"
        val read = json(path)
        if (read is Outcome.Failed) return read
        val policy =
            Oc2PermissionPolicy.fromSession((read as Outcome.Ok).value, session.raw)
                ?: return Failure.Refused(RefusalReason.ConsentMissing).failed()
        if (policy.reverted) return Failure.Refused(RefusalReason.UndoUnresolved).failed()
        val agentData =
            when (val agent = policy.agent) {
                null ->
                    when (val list = json("/agent", query = locationQuery())) {
                        is Outcome.Failed -> return list
                        is Outcome.Ok -> Oc2PermissionPolicy.defaultAgent(list.value)
                    }
                else ->
                    when (val one = readAgent(agent)) {
                        is Outcome.Failed -> return one
                        is Outcome.Ok -> data(one.value) as? JsonObject
                    }
            } ?: return Failure.Refused(RefusalReason.ConsentMissing).failed()
        val update =
            policy.updateForAgent(agentData, serverRuns = serverRunsTools(session))
                ?: return Failure.Refused(RefusalReason.ConsentMissing).failed()
        if (policy.confirms(update)) return Outcome.Ok(Unit)
        val patched = json(path, HttpMethod.Patch, update)
        if (patched is Outcome.Failed) return patched
        // A successful PATCH alone does not establish the mode: it is read back before anything can
        // run.
        val back = json(path)
        if (back is Outcome.Failed) return back
        val confirmed = Oc2PermissionPolicy.fromSession((back as Outcome.Ok).value, session.raw)
        if (confirmed == null || confirmed.agent != policy.agent || !confirmed.confirms(update))
            return Failure.Refused(RefusalReason.ConsentMissing).failed()
        if (confirmed.reverted) return Failure.Refused(RefusalReason.UndoUnresolved).failed()
        return Outcome.Ok(Unit)
    }

    /**
     * The server answers 404 for an existing agent for a moment after an idle restart; a short
     * retry rides it. B-111: on a phone the server boots slowly after an idle stop or an app
     * update, so while the event stream has not connected yet, or connected less than
     * [AGENT_BOOT_WINDOW_MS] ago, the retry backs off up to [AGENT_BOOT_BUDGET_MS] in all. Any
     * other time a missing agent is real and fails after the short retry. Only a not-found is
     * retried; the last answer is returned as it is (the caller then sends nothing).
     */
    private suspend fun readAgent(agent: String): Outcome<JsonElement> {
        val booting = agentBootWindowOpen()
        var attempt = 0
        var waited = 0L
        while (true) {
            val result = json("/agent/${agent.encodeURLPathPart()}", query = locationQuery())
            if (result !is Outcome.Failed || result.failure !is Failure.NotFound) return result
            val pause =
                if (booting) (AGENT_BOOT_RETRY_MS shl attempt).coerceAtMost(AGENT_BOOT_MAX_STEP_MS)
                else AGENT_BOOT_RETRY_MS
            val limit = if (booting) AGENT_BOOT_BUDGET_MS else AGENT_BOOT_RETRY_MS * 2
            if (waited + pause > limit) return result
            attempt++
            waited += pause
            kotlinx.coroutines.delay(pause)
        }
    }

    /** The epoch-ms of the event stream's latest connect; null before the first. */
    @kotlin.concurrent.Volatile internal var lastConnectedAtMs: Long? = null

    private fun agentBootWindowOpen(): Boolean {
        val at = lastConnectedAtMs ?: return true
        return clock.now().toEpochMilliseconds() - at < AGENT_BOOT_WINDOW_MS
    }

    override suspend fun stop(session: SessionId, resume: Boolean): Outcome<StopResult> =
        when (
            val result =
                json(
                    "/session/${sid(session)}/interrupt",
                    HttpMethod.Post,
                    query = if (resume) mapOf("continue" to "true") else emptyMap(),
                )
        ) {
            is Outcome.Failed ->
                if (
                    (result.failure as? Failure.Refused)?.reason ==
                        RefusalReason.DispatchUncertain || result.failure is Failure.UnreadableReply
                )
                    StopResult.Uncertain.ok()
                else result
            is Outcome.Ok ->
                when ((result.value as? JsonObject)?.get("interrupted")) {
                    JsonPrimitive(true) -> StopResult.Stopped.ok()
                    JsonPrimitive(false) -> StopResult.NothingRunning.ok()
                    else -> StopResult.Uncertain.ok()
                }
        }

    /**
     * `POST /session/{id}/shell {command}`: v2 runs it as the session's own agent (Flutter api2).
     */
    override suspend fun shell(
        session: SessionId,
        command: String,
        agent: String,
        model: ModelSelection?,
    ): Outcome<Unit> {
        return admitted(session) { sendPreparedShell(session, command) }
    }

    private suspend fun sendPreparedShell(session: SessionId, command: String): Outcome<Unit> {
        val prepared = preparePermissions(session)
        if (prepared is Outcome.Failed) return prepared
        return unit(
            "/session/${sid(session)}/shell",
            HttpMethod.Post,
            buildJsonObject { put("command", command) },
        )
    }

    /**
     * `POST /session/{id}/command {command, text}` (Flutter `Api2Gateway.slashCommand`). The model
     * is session state on v2, so it never rides the body.
     */
    override suspend fun slashCommand(
        session: SessionId,
        command: String,
        args: String,
        model: ModelSelection?,
    ): Outcome<Unit> = slashCommandFenced(session, command, args) { true }

    override suspend fun slashCommandFenced(
        session: SessionId,
        command: String,
        args: String,
        beforeSend: () -> Boolean,
    ): Outcome<Unit> {
        if (!beforeSend()) return Failure.Refused(RefusalReason.StaleScope).failed()
        return admitted(session) { sendPreparedCommand(session, command, args, beforeSend) }
    }

    private suspend fun sendPreparedCommand(
        session: SessionId,
        command: String,
        args: String,
        beforeSend: () -> Boolean,
    ): Outcome<Unit> {
        val at = location.value
        val prepared = preparePermissions(session)
        if (prepared is Outcome.Failed) return prepared
        // Preparation negotiates the dialect and may suspend for policy installation/readback.
        // The destination and the caller's admission must still be the captured ones afterwards.
        if (location.value != at || !beforeSend())
            return Failure.Refused(RefusalReason.StaleScope).failed()
        return unit(
            "/session/${sid(session)}/command",
            HttpMethod.Post,
            buildJsonObject {
                put("command", command.removePrefix("/"))
                put("text", args)
            },
        )
    }

    /** `GET /command`: the server's own slash commands, name order (Flutter chat_commands.dart). */
    override suspend fun commands(): Outcome<ImmutableList<CommandInfo>> =
        read("/command", query = locationQuery()) { root ->
            entries(root)
                .mapNotNull { value ->
                    val obj = value as? JsonObject ?: return@mapNotNull null
                    val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    CommandInfo(name, obj.str("description"), obj.str("agent"), false)
                }
                .sortedBy { it.name }
                .toImmutableList()
        }

    // Migration 40: the native Tools and Providers pages use the same location-bound contracts as
    // Flutter. Mass merge: skills, the MCP list and connect/disconnect/add, and the sign-in methods
    // are
    // implemented once above (PROTO's Oc2ProviderSignIn and Oc2Library; mcpResources by SEC-2's
    // Oc2Integrations). Migration 40 adds what only it provides.
    private val libraryOps = Oc2LibraryOps(this, redactor)

    override suspend fun references() = libraryOps.references()

    override suspend fun removeMcpServer(name: String) = libraryOps.removeMcpServer(name)

    override suspend fun renameCredential(id: String, label: String) =
        libraryOps.renameCredential(id, label)

    override suspend fun activateCredential(id: String) = libraryOps.activateCredential(id)

    override suspend fun removeCredential(id: String) = libraryOps.removeCredential(id)

    override suspend fun startIntegrationCommand(
        integrationId: String,
        methodId: String,
        label: String?,
    ) = libraryOps.startIntegrationCommand(integrationId, methodId, label)

    override suspend fun integrationCommandStatus(integrationId: String, attemptId: String) =
        libraryOps.integrationCommandStatus(integrationId, attemptId)

    override suspend fun cancelIntegrationCommand(integrationId: String, attemptId: String) =
        libraryOps.cancelIntegrationCommand(integrationId, attemptId)

    override fun restoreIntegrationAuthAttempt(
        integrationId: String,
        attemptId: String,
        command: Boolean,
        directory: String?,
        workspace: String?,
    ) =
        libraryOps.restoreIntegrationAuthAttempt(
            integrationId,
            attemptId,
            command,
            directory,
            workspace,
        )

    override val sessionSkillsSupported: Boolean
        get() = libraryOps.sessionSkillsSupported

    override suspend fun activateSessionSkill(
        session: SessionId,
        skillId: String,
        resume: Boolean,
    ) = libraryOps.activateSessionSkill(session, skillId, resume)

    override suspend fun todos(id: SessionId): Outcome<ImmutableList<Todo>> =
        unavailable("sessionTodos")

    override suspend fun diff(id: SessionId): Outcome<ImmutableList<FileDiff>> =
        unavailable("sessionDiff")

    // ---- Staged revert (P12-REVIEW; lib/api2/gateway_operations/ops_sessions.dart, protocol notes
    // "Revert") ----
    // POST .../revert/stage {messageID, files} → {"data": Revert}; POST .../revert/clear (stable:
    // DELETE
    // .../revert) and POST .../revert/commit, both 204, 409 SessionBusyError while running. One
    // request each.

    override suspend fun sessionRevertPrompt(
        session: SessionId,
        message: MessageId,
    ): Outcome<String?> =
        when (
            val read = json("/session/${sid(session)}/message/${message.raw.encodeURLPathPart()}")
        ) {
            is Outcome.Failed -> read
            is Outcome.Ok -> {
                val row = Oc2History(redactor).message(session.raw, data(read.value))
                if (row == null || row.info.id != message.raw || row.info.role != Role.User) {
                    Outcome.Ok(null)
                } else {
                    val text =
                        row.parts
                            .filter { it.type == PartType.Text && !it.synthetic }
                            .joinToString("\n") { it.text }
                    Outcome.Ok(
                        text.ifEmpty {
                            row.parts
                                .filter { it.type == PartType.File }
                                .mapNotNull { it.filename?.takeIf(String::isNotEmpty) }
                                .joinToString(", ")
                        }
                    )
                }
            }
        }

    override suspend fun stageSessionRevert(
        session: SessionId,
        message: MessageId,
        applyFiles: Boolean,
    ): Outcome<SessionRevert> =
        read(
            "/session/${sid(session)}/revert/stage",
            HttpMethod.Post,
            buildJsonObject {
                put("messageID", message.raw)
                put("files", applyFiles)
            },
        ) { root ->
            Oc2SessionRevert.fromJson(data(root))?.let(::revertOf)
        }

    override suspend fun clearSessionRevert(session: SessionId): Outcome<Unit> =
        unit("/session/${sid(session)}/revert/clear", HttpMethod.Post)

    override suspend fun commitSessionRevert(session: SessionId): Outcome<Unit> =
        unit("/session/${sid(session)}/revert/commit", HttpMethod.Post)

    private fun revertOf(wire: Oc2SessionRevert): SessionRevert =
        SessionRevert(
            MessageId(wire.messageID),
            wire.partID?.let(::PartId),
            wire.snapshot,
            wire.files
                ?.mapNotNull { file ->
                    val path =
                        (file["file"] ?: file["path"])
                            ?.let { (it as? JsonPrimitive)?.contentOrNull }
                            ?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    fun text(key: String) =
                        (file[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    fun count(key: String) =
                        (file[key] as? JsonPrimitive)
                            ?.takeIf { !it.isString }
                            ?.intOrNull
                            ?.takeIf { it >= 0 }
                    FileDiff(
                        path,
                        text("before"),
                        text("after"),
                        text("patch"),
                        count("additions"),
                        count("deletions"),
                        text("status"),
                    )
                }
                ?.toImmutableList(),
        )

    override suspend fun inbox(session: SessionId): Outcome<ImmutableList<InboxItem>> =
        Oc2Inbox.list(this, session)

    override suspend fun cancelInboxItem(session: SessionId, item: InboxItemId): Outcome<Unit> =
        Oc2Inbox.cancel(this, session, item)

    override suspend fun setInboxDelivery(
        session: SessionId,
        item: InboxItemId,
        delivery: InboxDelivery,
    ): Outcome<Unit> = Oc2Inbox.delivery(this, session, item, delivery)

    override suspend fun pendingPermissions(): Outcome<ImmutableList<PermissionRequest>> =
        read("/permission/request", query = locationQuery(), decode = ::decodePermissions)

    /**
     * N-40: the location-wide list covers only the pinned (or default) folder; a chat in another
     * folder is read by its own session.
     */
    override suspend fun sessionPermissions(
        session: SessionId
    ): Outcome<ImmutableList<PermissionRequest>> =
        read("/session/${sid(session)}/permission", decode = ::decodePermissions)

    /** Decode through the same projection as live `permission.asked`, so both agree on identity. */
    private fun decodePermissions(root: JsonElement): ImmutableList<PermissionRequest>? {
        val rows = data(root) as? JsonArray ?: return null
        val projection = Oc2CoreProjection(redactor::details)
        return rows
            .map { row ->
                val wire =
                    (row as? JsonObject)?.let { Oc2PermissionRequest.fromJson(it) } ?: return null
                if (wire.sessionID.isNullOrBlank()) return null
                (projection.toCore(Oc2Adapted.PermissionAsked(wire, wire.source?.id))
                        as GatewayEvent.PermissionAsked)
                    .request
            }
            .toImmutableList()
    }

    override suspend fun replyPermission(
        session: SessionId,
        request: RequestId,
        reply: PermissionReply,
        message: String?,
    ): Outcome<Unit> =
        unit(
            "/session/${sid(session)}/permission/${request.raw.encodeURLPathPart()}/reply",
            HttpMethod.Post,
            buildJsonObject {
                put(
                    "reply",
                    when (reply) {
                        PermissionReply.Once -> "once"
                        PermissionReply.Always -> "always"
                        PermissionReply.Reject -> "reject"
                    },
                )
                // The reply has no field for the person's words: the message says they are the user's (Oc2DenyNote).
                message?.trim()?.takeIf { it.isNotEmpty() && reply == PermissionReply.Reject }?.let {
                    put("message", io.github.eslamasabry.oc.protocol.oc2.adapter.Oc2DenyNote.message(it))
                }
            },
        )

    override suspend fun pendingForms(): Outcome<ImmutableList<FormSpec>> =
        read("/form/request", query = locationQuery(), decode = ::decodeForms)

    override suspend fun sessionForms(session: SessionId): Outcome<ImmutableList<FormSpec>> =
        read("/session/${sid(session)}/form", decode = ::decodeForms)

    /** Decode through the same projection as live form events, so schema identities agree. */
    private fun decodeForms(root: JsonElement): ImmutableList<FormSpec>? {
        val rows = data(root) as? JsonArray ?: return null
        val projection = Oc2CoreProjection(redactor::details)
        return rows
            .map { value ->
                val wire = (value as? JsonObject)?.let { Oc2FormInfo.fromJson(it) } ?: return null
                if (wire.id.isBlank() || wire.sessionID.isBlank()) return null
                (projection.toCore(Oc2Adapted.FormCreated(wire)) as GatewayEvent.FormCreated).form
            }
            .toImmutableList()
    }

    override suspend fun formState(session: SessionId, form: FormId): Outcome<FormState> =
        read("/session/${sid(session)}/form/${form.raw.encodeURLPathPart()}/state") { root ->
            val raw = data(root) as? JsonObject ?: return@read null
            val wire = Oc2FormState.fromJson(raw)
            FormState(
                status =
                    when (wire.status) {
                        Oc2FormStatus.Pending -> FormStatus.Pending
                        Oc2FormStatus.Answered -> FormStatus.Answered
                        Oc2FormStatus.Cancelled -> FormStatus.Cancelled
                        Oc2FormStatus.Unknown -> FormStatus.Unknown
                    },
                answer = wire.answer,
            )
        }

    override suspend fun replyForm(
        session: SessionId,
        form: FormId,
        answer: FormAnswer,
    ): Outcome<Unit> =
        unit(
            "/session/${sid(session)}/form/${form.raw.encodeURLPathPart()}/reply",
            HttpMethod.Post,
            buildJsonObject { put("answer", JsonObject(answer.values)) },
        )

    override suspend fun cancelForm(session: SessionId, form: FormId): Outcome<Unit> =
        unit(
            "/session/${sid(session)}/form/${form.raw.encodeURLPathPart()}/cancel",
            HttpMethod.Post,
        )

    /**
     * Each service panel keeps its own location; it never moves the connection's shared project.
     */
    override fun managedShellsAt(location: ServerLocation): ManagedShellGateway =
        Oc2ManagedShells(this, location)

    /**
     * Flutter api2 `loadBackgroundWorkSupport`: OpenCode 2 moves a running reply's sub-agents and shell commands to
     * the background (stable 2.x and beta both serve `POST /session/{id}/background`). Without this the interface
     * default (Unavailable) hid "Keep chatting while it runs" on every OpenCode 2 conversation.
     */
    override suspend fun backgroundWorkSupport(): Outcome<BackgroundWorkSupport> =
        BackgroundWorkSupport.SubagentsAndShells.ok()

    /**
     * `POST /session/{id}/background` in the active location → 204. The server only acknowledges the request (an
     * idle conversation is a no-op), so the answer is [BackgroundWorkResult.Requested]; the chat reads the
     * conversation again.
     */
    override suspend fun backgroundSession(session: SessionId): Outcome<BackgroundWorkResult> =
        json("/session/${sid(session)}/background", HttpMethod.Post, query = locationQuery()).map {
            BackgroundWorkResult.Requested
        }

    /**
     * B-PROTO-179: `POST /session/{id}/compact` in the active location with an empty body (the server picks the
     * model and steers the compaction in by default). A 2xx means accepted, not finished: the compaction events
     * make the chat read the conversation again. The compact body has no model field, so a chosen [model] and none
     * ([compactSessionWithServerModel]) send the same request.
     */
    override suspend fun compactSession(id: SessionId, model: ModelRef): Outcome<Unit> =
        compactSessionWithServerModel(id)

    override suspend fun compactSessionWithServerModel(id: SessionId): Outcome<Unit> =
        json("/session/${sid(id)}/compact", HttpMethod.Post, JsonObject(emptyMap()), locationQuery()).map {}

    override suspend fun startManagedShell(
        command: String,
        directory: String,
        ownerToken: String,
    ): Outcome<ManagedShell> =
        managedShellsAt(location.value).startManagedShell(command, directory, ownerToken)

    override suspend fun runningShells(): Outcome<ManagedShellList> =
        managedShellsAt(location.value).runningShells()

    override suspend fun managedShell(id: String): Outcome<ManagedShell?> =
        managedShellsAt(location.value).managedShell(id)

    override suspend fun managedShellOutput(
        id: String,
        cursor: Long,
        limit: Int,
    ): Outcome<ManagedShellOutput> =
        managedShellsAt(location.value).managedShellOutput(id, cursor, limit)

    override suspend fun stopManagedShell(id: String): Outcome<Unit> =
        managedShellsAt(location.value).stopManagedShell(id)

    override suspend fun setManagedShellTimeout(
        id: String,
        timeout: kotlin.time.Duration?,
    ): Outcome<ManagedShell> = managedShellsAt(location.value).setManagedShellTimeout(id, timeout)

    override suspend fun managedShellServerIdentity(): Outcome<String?> =
        managedShellsAt(location.value).managedShellServerIdentity()

    override suspend fun initializeGitRepository(): Outcome<Unit> =
        Oc2HostTools(this, location.value).initializeGit()

    override suspend fun createWorktree(
        projectDirectory: String,
        name: String?,
    ): Outcome<WorktreeInfo> =
        Oc2HostTools(this, location.value).createWorktree(projectDirectory, name)

    override suspend fun terminalShellSettings(): Outcome<TerminalShellSettings> =
        Oc2HostTools(this, location.value).shellSettings()

    override suspend fun selectTerminalShell(value: String): Outcome<Unit> =
        Oc2HostTools(this, location.value).selectShell(value)

    // AGENT-2: the setup review's raw config sources (SetupInspectionGateway, one interface).
    override suspend fun setupConfigSources(): Outcome<JsonObject> = readSetupSources(redactor)

    internal fun locationQuery(at: ServerLocation = location.value): Map<String, String?> =
        mapOf(
            "location[directory]" to at.directory,
            "location[workspace]" to at.workspace,
        )

    // SEC-2's integration reads. The sign-in and MCP overrides above (PROTO: Oc2ProviderSignIn,
    // Oc2Library) are the
    // one implementation of those methods; SEC-2 alone adds the MCP resource list.
    private val integrationOps = Oc2Integrations(this, { location.value }, redactor)

    override suspend fun mcpResources(): Outcome<ImmutableList<McpResourceInfo>> =
        integrationOps.mcpResources()

    override suspend fun providers(): Outcome<ProvidersResponse> {
        val scope = locationQuery()
        val providerReply = json("/provider", query = scope)
        if (providerReply is Outcome.Failed) return providerReply
        val providerJson = (providerReply as Outcome.Ok).value
        redactor.registerAnswerCredentials(providerJson)
        val providerPayload = data(providerJson)
        // Older provider inventories include their models and an explicit connected list. An empty
        // connected list is authoritative, never a reason to offer the catalog's models.
        if (
            providerPayload is JsonObject &&
                ("all" in providerPayload || "providers" in providerPayload)
        )
            return Oc2ProviderInventory.parse(providerPayload) ?: Failure.UnreadableReply().failed()
        val modelReply = json("/model", query = scope)
        if (modelReply is Outcome.Failed) return modelReply
        val defaultReply = json("/model/default", query = scope)
        if (defaultReply is Outcome.Failed) return defaultReply
        val modelJson = (modelReply as Outcome.Ok).value
        val defaultJson = (defaultReply as Outcome.Ok).value
        redactor.registerAnswerCredentials(providerJson)
        val providerRows =
            data(providerJson) as? JsonArray ?: return Failure.UnreadableReply().failed()
        val modelRows = data(modelJson) as? JsonArray ?: return Failure.UnreadableReply().failed()
        val models = modelRows.map {
            (it as? JsonObject)?.let { obj -> Oc2ModelInfo.fromJson(obj) }
                ?: return Failure.UnreadableReply().failed()
        }
        val names = LinkedHashMap<String, String>()
        for (row in providerRows) {
            val provider =
                (row as? JsonObject)?.let { Oc2ProviderInfo.fromJson(it) }
                    ?: return Failure.UnreadableReply().failed()
            names[provider.id] = provider.name ?: provider.id
        }
        for (model in models) model.providerID?.let { if (!names.containsKey(it)) names[it] = it }
        val providers =
            names
                .map { (id, name) ->
                    val listed = models.filter { it.providerID == id }
                    ProviderInfo(
                        id,
                        name,
                        listed
                            .filter { it.enabled }
                            .map { Oc2SessionSelection.catalogModelId(it) }
                            .toImmutableList(),
                        listed
                            .associate { Oc2SessionSelection.catalogModelId(it) to it.raw }
                            .toImmutableMap(),
                    )
                }
                .toImmutableList()
        val default = (data(defaultJson) as? JsonObject)?.let { Oc2ModelInfo.fromJson(it) }
        return ProvidersResponse(
                providers,
                providers,
                default?.providerID,
                default?.let { Oc2SessionSelection.catalogModelId(it) },
            )
            .ok()
    }

    // The public provider inventory suffices; never request config/provider (which contains API
    // keys).
    override suspend fun configuredProviders(): Outcome<ProvidersResponse> = providers()

    override suspend fun configurationPreview(
        location: ServerLocation
    ): Outcome<ConfigurationPreview> =
        read(
            "/config",
            query = locationQuery(location),
            decode = Oc2ConfigurationPreview(redactor)::read,
        )

    override suspend fun agents(): Outcome<ImmutableList<AgentInfo>> =
        read("/agent", query = locationQuery()) { root ->
            entries(root)
                .mapNotNull { value ->
                    val obj = value as? JsonObject ?: return@mapNotNull null
                    obj.str("name")?.let { AgentInfo(it, obj.str("mode"), obj.str("color"), null) }
                }
                .toImmutableList()
        }

    /**
     * Safe catalog rows only (GET /provider + /model + /agent, all confirmed 200); no raw provider
     * config is kept.
     */
    override suspend fun catalog(): Outcome<CatalogSnapshot> {
        val atScope = scopeRevision
        val atLocation = location.value
        val loadSeq = catalogEvidence.beginLoad(atScope, atLocation)
        val scope = locationQuery(atLocation)
        val providerReply = json("/provider", query = scope)
        if (providerReply is Outcome.Failed) return providerReply
        val modelReply = json("/model", query = scope)
        if (modelReply is Outcome.Failed) return modelReply
        val agentReply = json("/agent", query = scope)
        if (agentReply is Outcome.Failed) return agentReply
        val providerJson = (providerReply as Outcome.Ok).value
        val modelJson = (modelReply as Outcome.Ok).value
        val agentJson = (agentReply as Outcome.Ok).value
        redactor.registerAnswerCredentials(providerJson)
        val providerRows =
            data(providerJson) as? JsonArray ?: return Failure.UnreadableReply().failed()
        val modelRows = data(modelJson) as? JsonArray ?: return Failure.UnreadableReply().failed()
        val agentRows = data(agentJson) as? JsonArray ?: return Failure.UnreadableReply().failed()
        val providers = LinkedHashMap<String, CatalogProvider>()
        for (row in providerRows) {
            val provider =
                (row as? JsonObject)?.let { Oc2ProviderInfo.fromJson(it) }
                    ?: return Failure.UnreadableReply().failed()
            providers.getOrPut(provider.id) { Oc2SessionSelection.catalogProvider(provider) }
        }
        val models = mutableListOf<CatalogModel>()
        for (row in modelRows) {
            val model =
                (row as? JsonObject)?.let { Oc2ModelInfo.fromJson(it) }
                    ?: return Failure.UnreadableReply().failed()
            // Defensive against catalog skew: a provider seen only on models is still listed.
            model.providerID?.let { providers.getOrPut(it) { CatalogProvider(it, it, true, null) } }
            models += Oc2SessionSelection.catalogModel(model)
        }
        val agents = mutableListOf<CatalogAgent>()
        for (row in agentRows) {
            val agent =
                (row as? JsonObject)?.let { Oc2AgentInfo.fromJson(it) }
                    ?: return Failure.UnreadableReply().failed()
            agents += Oc2SessionSelection.catalogAgent(agent)
        }
        catalogEvidence.publish(loadSeq, models, scopeRevision, location.value, closed)
        return CatalogSnapshot(
                providers.values.toImmutableList(),
                models.toImmutableList(),
                agents.toImmutableList(),
            )
            .ok()
    }

    /**
     * GET /model/default only; there is no confirmed default-agent endpoint, so the agent stays
     * null.
     */
    override suspend fun chatDefaults(): Outcome<ChatDefaults> {
        val reply = json("/model/default", query = locationQuery())
        if (reply is Outcome.Failed) return reply
        val raw = data((reply as Outcome.Ok).value)
        if (raw == JsonNull) return ChatDefaults(null, null).ok()
        val info =
            (raw as? JsonObject)?.let { Oc2ModelInfo.fromJson(it) }
                ?: return Failure.UnreadableReply().failed()
        val ref =
            Oc2SessionSelection.defaultModelRef(info) ?: return Failure.UnreadableReply().failed()
        return ChatDefaults(ref, null).ok()
    }

    /**
     * GET /fs/list (lib/api2/client.dart fsList): `{path, type}` entries, folders with a trailing
     * `/`.
     */
    override suspend fun listFiles(path: String): Outcome<ImmutableList<FileNode>> =
        listFiles(path, location.value)

    /**
     * The files of one conversation's folder: every request carries [at], never the shared
     * location.
     */
    override fun filesAt(location: ServerLocation): FileGateway =
        object : FileGateway {
            override suspend fun listFiles(path: String) = listFiles(path, location)

            override suspend fun fileContent(path: String) = fileContent(path, location)

            override suspend fun findFile(query: String) = findFile(query, location)

            override suspend fun findText(pattern: String) = this@Oc2Gateway.findText(pattern)
        }

    private suspend fun listFiles(
        path: String,
        at: ServerLocation,
    ): Outcome<ImmutableList<FileNode>> =
        read("/fs/list", query = locationQuery(at) + ("path" to path.ifEmpty { "." })) { reply ->
            entries(reply)
                .map { entry ->
                    val obj = entry as? JsonObject ?: return@read null
                    val raw = obj.str("path") ?: return@read null
                    val normal = raw.removeSuffix("/")
                    FileNode(
                        name = normal.substringAfterLast('/'),
                        path = normal,
                        isDir = obj.str("type") == "directory" || raw.endsWith("/"),
                    )
                }
                .toImmutableList()
        }

    /**
     * GET /fs/read/<path> (raw bytes, no JSON envelope). Text only when the bytes are strict UTF-8
     * without a NUL in the first 8 KiB; anything else stays exact as base64 (B-MEDIA-001).
     */
    override suspend fun fileContent(path: String): Outcome<FileContent> =
        fileContent(path, location.value)

    private suspend fun fileContent(path: String, at: ServerLocation): Outcome<FileContent> {
        val downloaded =
            when (
                val reply =
                    rawFile(
                        "/fs/read/" + path.split('/').joinToString("/") { it.encodeURLPathPart() },
                        at,
                    )
            ) {
                is Outcome.Failed -> return reply
                is Outcome.Ok -> reply.value
            }
        val (bytes, mime) = downloaded
        // Bigger than the viewer reads: refused with the plain "too big" answer. A whole large file
        // held as bytes and then as base64 text ran the phone out of memory.
        val tooBig = bytes === TOO_BIG || bytes.size > MAX_FILE_BYTES
        val sniff = minOf(bytes.size, 8192)
        var binary = false
        for (i in 0 until sniff) if (bytes[i] == 0.toByte()) binary = true
        val text =
            if (binary || tooBig) null
            else
                try {
                    bytes.decodeToString(throwOnInvalidSequence = true)
                } catch (_: CharacterCodingException) {
                    null
                }
        return when {
            tooBig -> Failure.Media(MediaProblem.FileTooBig).failed()
            text != null -> FileContent(text, "text", null, mime).ok()
            else -> FileContent(Base64.encode(bytes), "binary", "base64", mime).ok()
        }
    }

    /** `GET /fs/find?query=&type=file` (Flutter `Api2Gateway.findFile`): project-relative paths. */
    override suspend fun findFile(query: String): Outcome<ImmutableList<String>> =
        findFile(query, location.value)

    private suspend fun findFile(
        query: String,
        at: ServerLocation,
    ): Outcome<ImmutableList<String>> =
        read(
            "/fs/find",
            query = locationQuery(at) + mapOf("query" to query, "type" to "file"),
        ) { root ->
            entries(root)
                .mapNotNull { value ->
                    val obj = value as? JsonObject ?: return@mapNotNull null
                    obj.str("path")?.takeIf { obj.str("type") != "directory" }
                }
                .toImmutableList()
        }

    override suspend fun versionControlHealth(): Outcome<VersionControlHealth> =
        versionControlHealthAt(location.value)

    /**
     * `GET /vcs` (Vcs.Info). A real 2.2.6 server answers `{provider:"git", branch:{current?, default?}}` for a
     * repository (`current` is absent on a detached HEAD) and `{branch:{}}` otherwise. It also answers `{branch:{}}`
     * for a repository on the first reads of a folder it has not looked at yet (it finds Git a moment later), so
     * only `provider: "git"` is an answer: anything else is Unknown, never "not a repository". The changed files
     * come from `GET /vcs/status` (Vcs.FileStatus `{file, additions, deletions, status}`), optional as in Flutter's
     * `loadVersionControlHealth` (ops_dev.dart).
     */
    override suspend fun versionControlHealthAt(location: ServerLocation): Outcome<VersionControlHealth> {
        val health =
            read("/vcs", query = locationQuery(location)) { root ->
                val info =
                    ((root as? JsonObject)?.let { it["data"] ?: it } as? JsonObject) ?: return@read null
                val branch = info["branch"] as? JsonObject
                VersionControlHealth(
                    branch = branch?.str("current")?.trim()?.takeIf { it.isNotEmpty() },
                    defaultBranch = branch?.str("default")?.trim()?.takeIf { it.isNotEmpty() },
                    changes = persistentListOf(),
                    setupState =
                        if (info.str("provider") == "git") VersionControlSetupState.Git
                        else VersionControlSetupState.Unknown,
                )
            }
        if (health !is Outcome.Ok || health.value.setupState != VersionControlSetupState.Git) return health
        val changes =
            (json("/vcs/status", query = locationQuery(location)) as? Outcome.Ok)?.value?.let { root ->
                (((root as? JsonObject)?.get("data") ?: root) as? JsonArray)?.mapNotNull { row ->
                    val obj = row as? JsonObject ?: return@mapNotNull null
                    fun count(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: 0
                    VersionControlFile(
                        obj.str("file")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null,
                        obj.str("status").orEmpty(),
                        count("additions"),
                        count("deletions"),
                    )
                }
            }
        return Outcome.Ok(health.value.copy(changes = changes.orEmpty().toImmutableList()))
    }

    /**
     * `GET /vcs/diff?mode=working` (protocol notes "VCS"): the folder's uncommitted changes vs
     * HEAD, `{file, patch, additions, deletions, status}` per file, for the conversation's own
     * [location].
     */
    override suspend fun workingTreeAt(location: ServerLocation): Outcome<ImmutableList<FileDiff>> =
        read("/vcs/diff", query = locationQuery(location) + ("mode" to "working")) { root ->
            entries(root)
                .mapNotNull { value ->
                    val obj = value as? JsonObject ?: return@mapNotNull null
                    val path =
                        (obj.str("file") ?: obj.str("path"))?.takeIf { it.isNotEmpty() }
                            ?: return@mapNotNull null
                    fun count(key: String) =
                        (obj[key] as? JsonPrimitive)
                            ?.takeIf { !it.isString }
                            ?.intOrNull
                            ?.takeIf { it >= 0 }
                    FileDiff(
                        path,
                        null,
                        null,
                        obj.str("patch"),
                        count("additions"),
                        count("deletions"),
                        obj.str("status"),
                    )
                }
                .toImmutableList()
        }

    /** OpenCode 2 has no workspace text search (capability textSearch stays false, as in Dart). */
    override suspend fun findText(pattern: String): Outcome<ImmutableList<FindMatch>> =
        unavailable("textSearch")

    /** Raw file download preserves the server MIME type alongside its complete response bytes. */
    private suspend fun rawFile(
        path: String,
        at: ServerLocation,
    ): Outcome<Pair<ByteArray, String?>> {
        if (dialect.value == null) {
            when (val checked = health()) {
                is Outcome.Failed -> return checked
                is Outcome.Ok ->
                    if (!checked.value.healthy) return Failure.UnreadableReply().failed()
            }
        }
        val settled = dialect.value ?: return Failure.UnreadableReply().failed()
        val route = settled.route(path, HttpMethod.Get, null, locationQuery(at))
        route.removed?.let {
            return Failure.Unavailable(FeatureId(it)).failed()
        }
        val response =
            net.exchange(
                { request(route.path, route.method, route.query) },
                readFailure = ::readFailure,
            ) { reply ->
                val declared = reply.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0L
                // Over the cap by its own header: the body is never read ([TOO_BIG] stands for it). A header
                // that lies small gets the same answer once the bounded read itself crosses the cap.
                val body =
                    if (declared > MAX_FILE_BYTES) TOO_BIG
                    else boundedBody(reply, MAX_FILE_BYTES) ?: TOO_BIG
                body to reply.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()
            }
        if (response is Outcome.Failed) {
            val failure = response.failure
            if (
                auth == null &&
                    failure is Failure.SignIn &&
                    failure.why == SignInWhy.PasswordRejected
            ) {
                return Failure.SignIn(SignInWhy.PasswordMissing, failure.details).failed()
            }
        }
        return response
    }

    /**
     * An optional `/api` route with its own origin and Basic credentials (no location query: its
     * routes name their session) (the active-context inspector, session export/import). Any status
     * is an answer; a mutation is one request and never retried.
     */
    override suspend fun apiRoute(
        method: String,
        path: String,
        jsonBody: String?,
    ): Outcome<ApiRouteReply> {
        val verb = HttpMethod.parse(method.uppercase())
        return net.exchangeAnswer({
            request(path, verb)
            header(HttpHeaders.Accept, "application/json")
            if (jsonBody != null) {
                contentType(ContentType.Application.Json)
                setBody(jsonBody)
            }
        }) { reply ->
            val bytes = boundedBody(reply, MAX_JSON_BYTES)
            if (bytes == null) null
            else ApiRouteReply(reply.status.value, bytes.decodeToString().takeIf { it.isNotEmpty() })
        }.flatMap { answer -> answer?.ok() ?: Failure.UnreadableReply().failed() }
    }

    // ---- Stable-line features and operations (new files Oc2Operations / Oc2WebSearch /
    // Oc2HistoryMigration /
    // Oc2Terminal; Flutter lib/api2/gateway_operations). Each delegates; the request shapes live
    // there.

    override suspend fun webSearchProviders(): Outcome<ImmutableList<WebSearchProvider>> =
        searchProviders()

    override suspend fun searchWeb(query: String, providerId: String): Outcome<WebSearchResponse> =
        search(query, providerId)

    /**
     * B-PROTO-063: `GET /experimental/migration/v1`; null when the server has nothing to report.
     */
    suspend fun historyMigrationStatus(): Outcome<HistoryMigrationStatus?> =
        historyMigrationStatusRead()

    override suspend fun close() {
        closed = true
        catalogEvidence.invalidate()
        val channels = terminalLane.withLock {
            terminalScope = null
            terminalDispatchers = null
            terminalChannels.toList().also { terminalChannels.clear() }
        }
        try {
            channels.forEach { channel -> channel.close() }
            stream?.cancelAndJoin()
        } finally {
            stream = null
            net.close()
        }
    }

    /** Flutter ops_extras: source ids are retained; location is explicit and never a query. */
    override suspend fun importSessionDocument(body: JsonObject): Outcome<Session> {
        if (!capabilities.value.sessionImportExport) return unavailable("sessionImportExport")
        val info =
            body["info"] as? JsonObject
                ?: return Failure.Refused(RefusalReason.InvalidAddress).failed()
        val id = info.str("id") ?: return Failure.Refused(RefusalReason.InvalidAddress).failed()
        val target =
            body["location"] as? JsonObject
                ?: return Failure.Refused(RefusalReason.InvalidAddress).failed()
        val directory =
            target.str("directory")?.takeIf { it.isNotBlank() }
                ?: return Failure.Refused(RefusalReason.InvalidAddress).failed()
        val workspace = target.str("workspaceID")
        val response = json("/session/import", HttpMethod.Post, body)
        if (response is Outcome.Failed) {
            val f = response.failure
            val status =
                when (f) {
                    is Failure.Server -> f.status
                    is Failure.Rejected -> f.status
                    else -> null
                }
            if (
                status == 405 ||
                    status == 501 ||
                    (f is Failure.NotFound && f.tag?.raw != "SessionNotFoundError")
            ) {
                mutableCapabilities.update { it.copy(sessionImportExport = false) }
                return unavailable("sessionImportExport")
            }
            return response
        }
        val imported =
            sessionValue(data((response as Outcome.Ok).value))
                ?: return Failure.UnreadableReply().failed()
        if (
            imported.id.raw != id ||
                imported.directory != directory ||
                imported.workspaceId?.raw != workspace
        ) {
            return Failure.UnreadableReply().failed()
        }
        return imported.ok()
    }

    /** A fork names its source (`fork.sessionID`); a fork without one still is a fork of its `parentID`. */
    private fun forkOf(wire: Oc2Session): SessionId? =
        wire.fork?.let { fork -> (fork.sessionID?.takeIf { it.isNotEmpty() } ?: wire.parentID)?.let(::SessionId) }

    internal fun sessionValue(value: JsonElement): Session? {
        val wire = Oc2Session.fromJson(value as? JsonObject ?: return null) ?: return null
        return Session(
            SessionId(wire.id),
            title = wire.title,
            projectId = wire.projectID?.let(::ProjectId),
            parentId = wire.parentID?.let(::SessionId),
            directory = wire.location?.directory,
            workspaceId = wire.location?.workspaceID?.let(::WorkspaceId),
            path = wire.subpath,
            reverted = wire.reverted,
            stagedRevert = wire.revert?.let(::revertOf),
            forkOf = forkOf(wire),
            lastRunOutcome = runOutcomeOf(wire.outcome),
            time =
                SessionTime(
                    wire.time.created,
                    wire.time.updated,
                    wire.time.archived,
                    wire.time.idle,
                    wire.time.viewed,
                ),
            agent = wire.agent,
            model = wire.model?.let { "${it.providerID}/${it.id}" },
            // A session read knows the truth even when model/agent are absent: that IS the
            // server's actual default (modelKnown/agentKnown true, variant sentinel normalized).
            selection = Oc2SessionSelection.selection(wire.model, wire.agent),
        )
    }

    companion object {
        /** The largest file the viewer reads whole; more is refused, never held in memory. */
        const val MAX_FILE_BYTES: Int = 16 * 1024 * 1024

        /** Error envelopes and legacy health probes never need more than 64 KiB. */
        private const val MAX_ERROR_BYTES: Int = 64 * 1024

        /** Generous cap for API JSON responses to stop runaway replies from causing OOM. */
        private const val MAX_JSON_BYTES: Int = 32 * 1024 * 1024

        /** Generous cap for raw session export downloads while preventing unbounded allocations. */
        private const val MAX_TRANSFER_BYTES: Int = 32 * 1024 * 1024

        /** Stands for a body that was not read because it declared more than [MAX_FILE_BYTES]. */
        private val TOO_BIG = ByteArray(0)

        val Capabilities =
            ServerCapabilities(
                scheduledPrompts =
                    true, // Flutter api2 parity (gateway_mappers.dart): schedules run client-side
                // over the normal session API
                phoneTeamExecution = false,
                genUi = false,
                sessionAddressHandoff = false,
                agentHandoffFiles = false,
                setupConfigRead = true,
                setupConfigWrite = false,
                setupMcpInventory = true,
                setupAssistantSession = false,
                clientPromptMessageID = true,
                commandReceipts = true,
                agentAccount = false,
                hostAgentProviders = false,
                hostAgentPermissionActions = false,
                promptAttachments = true,
                promptImagesOnly = false,
                promptEchoTextOnly = false,
                subagentReplies = true,
                // Children are sessions listed by `GET /session?parentID=` (Flutter ops_sessions.dart
                // listSessionChildren); forks are kept out by their `fork` field.
                subagentSessions = true,
                promptAgentMentions = true,
                promptSteering = true,
                offlinePromptQueue = true,
                fileBrowsing = true,
                terminal = true,
                conversationShell = true,
                projectManagement = true,
                // listGlobalSessions: the unscoped root list (Flutter ops_projects.dart), so the home and All
                // conversations read every project.
                globalSessionSearch = true,
                sessionDiff = false,
                sessionFork = true,
                sessionCompact = true,
                persistentPermissionGrants = false,
                permissionRequests = true,
                savedPermissionList = true,
                messageCompletionEndsRun = false,
                sessionRevert = true,
                sessionImportExport = true,
                sessionNotes = true,
                serverCatalog = true,
                sessionModelProviderSwitching = true,
                agentSelection = true,
                slashCommands = true,
                profileAttentionPolling = false,
                managedWorkspaces = false,
                workspaceWarp = false,
                sessionSteal = false,
                consoleOrganizations = false,
                mcpOAuth = false,
                mcpChatConnect = true,
                mcpChatOAuth = false,
                mcpChatToolRefresh = false,
                mcpConfigWrites = false,
                mcpRuntimeAdds = true,
                mcpRuntimeRemovals = true,
                integrationCredentials = true,
                integrationCommandAuth = true,
                pluginInventory = true,
                webSearch = true,
                sessionShare = false,
                sessionArchive = false,
                sessionDelete = false,
                sessionTodos = false,
                messageDelete = false,
                workspaceSymbols = false,
                textSearch = false,
                languageServiceStatus = false,
                formatterStatus = false,
                toolInventory = false,
                experimentalCapabilities = false,
                shellSettings = true,
                developmentServices = true,
                remoteUpgrade = false,
                clientDiagnostics = false,
                gitInit = true,
                providerRuntimeRefresh = false,
                configuredProviderFallback = false,
                globalEventStream = true,
                worktreeReset = false,
                worktreeCreate = true,
                worktreeBrowsing = false,
                worktreeInspection = true,
                legacyQuestionRequests = false,
                forms = true,
                inbox = true,
                cliSessionResume =
                    true, // Flutter api2: opencode2 --session resumes by id (P12-BUILD-AGENTS)
                projectsAreGitRepositories = false,
                remoteShell = false,
                claudeAgent = false,
                projectFolderCreation = true,
            )
    }
}

/** B-182: a clone may fetch a large repository; the shell is stopped after this. */
private const val CLONE_TIMEOUT_MS = 300_000

private const val AGENT_BOOT_RETRY_MS = 500L
private const val AGENT_BOOT_MAX_STEP_MS = 4_000L
private const val AGENT_BOOT_BUDGET_MS = 20_000L
private const val AGENT_BOOT_WINDOW_MS = 60_000L
private const val ADMISSION_WAIT_MS = 5_000L

private val FORK_TITLE_MARKERS = listOf("<tool_call", "</tool_call", "<tool_use", "<function", "</function", "<|")

private val FORK_PLACEHOLDER_TITLE =
    Regex(
        """^(?:(?:New|Child)\s+session|Fork(?:ed)?(?:\s+session)?)?\s*[-:–]?\s*""" +
            """\d{4}-\d{2}-\d{2}T[\d:.]+(?:Z|[+-]\d{2}:?\d{2})?$""",
        RegexOption.IGNORE_CASE,
    )

/** N-30: what the stable line adds to the capabilities: archive and delete. */
private fun ServerCapabilities.stableWrites(): ServerCapabilities = copy(sessionArchive = true, sessionDelete = true)
