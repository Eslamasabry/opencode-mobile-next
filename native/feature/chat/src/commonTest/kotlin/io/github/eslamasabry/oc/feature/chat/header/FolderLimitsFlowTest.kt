package io.github.eslamasabry.oc.feature.chat.header

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.PendingQuestion
import io.github.eslamasabry.oc.core.model.PermissionReply
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.core.testing.FakeGatewayEvents
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.core.testing.TestPacer
import io.github.eslamasabry.oc.engine.requests.RequestsEngine
import io.github.eslamasabry.oc.engine.requests.RequestsPort
import io.github.eslamasabry.oc.engine.requests.consent.ApprovalMode
import io.github.eslamasabry.oc.engine.requests.consent.FolderLimits
import io.github.eslamasabry.oc.engine.requests.consent.HoldReason
import io.github.eslamasabry.oc.engine.requests.consent.SessionApproval
import io.github.eslamasabry.oc.feature.chat.Immediate
import io.github.eslamasabry.oc.feature.chat.Ref
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalCodec
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalPort
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalPresenter
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalStore
import io.github.eslamasabry.oc.feature.chat.header.approval.AutoApprovalHolds
import io.github.eslamasabry.oc.feature.chat.header.approval.FolderLimitsCodec
import io.github.eslamasabry.oc.feature.chat.requests.presentation.ChatRequestsModel
import io.github.eslamasabry.oc.feature.chat.requests.presentation.RequestCardUi
import io.github.eslamasabry.oc.feature.chat.requests.presentation.RequestPlace
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The approvals store with the folder limits, in memory (the style of [MemoryApprovalStore]). */
class FolderLimitsStore : ApprovalStore {
    val raw = HashMap<String, String>()
    override val revision = MutableStateFlow(0L)

    override fun settings(profile: ProfileId): Map<String, SessionApproval> =
        ApprovalCodec.decode(raw[ApprovalCodec.key(profile)])

    override suspend fun set(profile: ProfileId, session: String, setting: SessionApproval?): Outcome<Unit> {
        val next = settings(profile).toMutableMap()
        if (setting == null) next.remove(session) else next[session] = setting
        raw[ApprovalCodec.key(profile)] = ApprovalCodec.encode(next)
        revision.value += 1
        return Outcome.Ok(Unit)
    }

    override fun limits(profile: ProfileId): FolderLimits =
        FolderLimitsCodec.decode(raw[FolderLimitsCodec.key(profile)])

    override suspend fun setLimits(profile: ProfileId, limits: FolderLimits): Outcome<Unit> {
        raw[FolderLimitsCodec.key(profile)] = FolderLimitsCodec.encode(limits)
        revision.value += 1
        return Outcome.Ok(Unit)
    }
}

/** The connection's waiting asks and each session's folder (the style of [FakeApprovalPort]). */
class FolderLimitsPort : ApprovalPort {
    override val waiting = MutableStateFlow<List<PermissionRequest>>(emptyList())
    val allowed = mutableListOf<String>()
    val folders = HashMap<SessionId, String>()

    override suspend fun allowOnce(id: RequestId): Outcome<Unit> {
        allowed += id.raw
        waiting.value = waiting.value.filterNot { it.id == id }
        return Outcome.Ok(Unit)
    }

    override fun folderOf(session: SessionId): String? = folders[session]
}

private fun folderAsk(id: String, permission: String, pattern: String): PermissionRequest =
    PermissionRequest(
        RequestId(id), Ref.sessionId, permission, persistentListOf(pattern), JsonObject(emptyMap()), persistentListOf(),
        null, false, null,
    )

private fun fileAsk(id: String, path: String): PermissionRequest = folderAsk(id, "edit", path)

private fun shellAsk(id: String, command: String): PermissionRequest = folderAsk(id, "bash", command)

@OptIn(ExperimentalCoroutinesApi::class)
class FolderLimitsFlowTest {
    private val store = FolderLimitsStore()
    private val port = FolderLimitsPort().apply { folders[Ref.sessionId] = "/work/app" }
    private val caps: StateFlow<ServerCapabilities> = MutableStateFlow(ServerCapabilities(permissionRequests = true))
    private val p = ApprovalPresenter(Ref, store, caps, port, Immediate, TestClock())

    @BeforeTest
    @AfterTest
    fun forget() {
        AutoApprovalHolds.retain(emptySet())
    }

    @Test
    fun `B-AGENT-327 with Auto on an edit inside the folder is approved and one outside waits for the person`() =
        runTest(UnconfinedTestDispatcher()) {
            store.set(Ref.profileId, Ref.sessionId.raw, SessionApproval(ApprovalMode.AutoOnce))
            p.states(backgroundScope, SharingStarted.Eagerly)
            port.waiting.value = listOf(fileAsk("inside", "src/main.kt"), fileAsk("outside", "/etc/hosts"))
            assertEquals(listOf("inside"), port.allowed)
            assertEquals(HoldReason.Outside("/etc/hosts"), AutoApprovalHolds.of(Ref.profileId, RequestId("outside")))
            assertEquals(listOf("outside"), port.waiting.value.map { it.id.raw }, "held, not answered and not failed")
        }

    @Test
    fun `B-AGENT-327 the outside ask that waits is answered once the setting changes to Approve too`() =
        runTest(UnconfinedTestDispatcher()) {
            store.set(Ref.profileId, Ref.sessionId.raw, SessionApproval(ApprovalMode.AutoOnce))
            p.states(backgroundScope, SharingStarted.Eagerly)
            port.waiting.value = listOf(fileAsk("outside", "../other/secret.txt"), shellAsk("shell", "ls -la"))
            assertTrue(port.allowed.isEmpty())
            assertEquals(false, p.current().approveOutside)
            p.chooseOutside(approve = true)
            assertEquals(FolderLimits(approveOutside = true), store.limits(Ref.profileId))
            assertEquals(true, p.current().approveOutside)
            assertEquals(listOf("outside", "shell"), port.allowed)
            assertNull(AutoApprovalHolds.of(Ref.profileId, RequestId("outside")), "the hold is lifted with the answer")
        }

    @Test
    fun `B-AGENT-327 a tool the person listed waits even with Approve too`() =
        runTest(UnconfinedTestDispatcher()) {
            store.set(Ref.profileId, Ref.sessionId.raw, SessionApproval(ApprovalMode.AutoOnce))
            store.setLimits(Ref.profileId, FolderLimits(approveOutside = true))
            p.states(backgroundScope, SharingStarted.Eagerly)
            p.addAskTool("gh")
            assertEquals(listOf("gh"), p.current().askTools)
            port.waiting.value = listOf(shellAsk("pr", "gh pr create"), shellAsk("ls", "ls /"))
            assertEquals(listOf("ls"), port.allowed)
            assertEquals(HoldReason.ListedTool("gh"), AutoApprovalHolds.of(Ref.profileId, RequestId("pr")))
            p.removeAskTool("gh")
            assertEquals(listOf("ls", "pr"), port.allowed)
        }

    @Test
    fun `B-AGENT-328 the limits survive encode and decode under their own key and corrupt text reads as Ask me`() {
        assertEquals("oc.autoApproveLimits.p1", FolderLimitsCodec.key(ProfileId("p1")))
        val limits = FolderLimits(approveOutside = true, tools = listOf("gh", "rm"))
        val text = FolderLimitsCodec.encode(limits)
        assertEquals("""{"version":1,"outside":"approve","tools":["gh","rm"]}""", text)
        assertEquals(limits, FolderLimitsCodec.decode(text))
        assertEquals(FolderLimits(), FolderLimitsCodec.decode(FolderLimitsCodec.encode(FolderLimits())))
        assertEquals(FolderLimits(), FolderLimitsCodec.decode("{not json"))
        assertEquals(FolderLimits(), FolderLimitsCodec.decode(null))
        assertEquals(FolderLimits(), FolderLimitsCodec.decode("""{"version":1,"outside":"sometimes","tools":"gh"}"""))
        assertEquals(FolderLimits(), FolderLimitsCodec.decode("[1,2]"))
    }

    @Test
    fun `B-AGENT-328 saving the folder limits leaves the approval modes key as it was`() =
        runTest(UnconfinedTestDispatcher()) {
            store.set(Ref.profileId, Ref.sessionId.raw, SessionApproval(ApprovalMode.AutoOnce))
            val before = store.raw[ApprovalCodec.key(Ref.profileId)]
            p.chooseOutside(approve = true)
            assertEquals(before, store.raw[ApprovalCodec.key(Ref.profileId)])
            val saved = store.raw["oc.autoApproveLimits.p1"]
            assertEquals(FolderLimits(approveOutside = true), FolderLimitsCodec.decode(saved))
        }

    @Test
    fun `B-AGENT-330 a held ask's card carries the outside path and an ask that is not held is unchanged`() =
        runTest {
            val requests = Requests()
            val dispatchers = TestDispatchers(StandardTestDispatcher(testScheduler))
            val engine = RequestsEngine(requests, backgroundScope, dispatchers, TestClock(), TestPacer())
            val model =
                ChatRequestsModel(
                    engine, Ref.sessionId, requests.capabilities, MutableStateFlow(RequestPlace("app", "/work/app")),
                    backgroundScope, profile = Ref.profileId,
                )
            runCurrent()
            AutoApprovalHolds.put(Ref.profileId, RequestId("out"), HoldReason.Outside("/etc/hosts"))
            val asks = listOf(fileAsk("out", "/etc/hosts"), fileAsk("in", "src/main.kt"))
            requests.permissions = asks
            asks.forEach { requests.events.emit(GatewayEvent.PermissionAsked(it)) }
            runCurrent()
            val cards = model.state.value.cards.map { assertIs<RequestCardUi.Permission>(it) }.associateBy { it.id.raw }
            assertEquals(HoldReason.Outside("/etc/hosts"), cards.getValue("out").hold)
            assertNull(cards.getValue("in").hold)
        }

    private class Requests : RequestsPort {
        override val events = FakeGatewayEvents()
        override val capabilities = MutableStateFlow(ServerCapabilities(permissionRequests = true))
        var permissions: List<PermissionRequest> = emptyList()

        override suspend fun awaitActionTransport(): Outcome<Unit> = Unit.ok()

        override suspend fun pendingPermissions(): Outcome<ImmutableList<PermissionRequest>> =
            permissions.toImmutableList().ok()

        override suspend fun pendingQuestions(): Outcome<ImmutableList<PendingQuestion>> =
            persistentListOf<PendingQuestion>().ok()

        override suspend fun replyPermission(
            session: SessionId,
            request: RequestId,
            reply: PermissionReply,
            note: String?,
        ) = Unit.ok()

        override suspend fun answerQuestion(
            session: SessionId,
            request: RequestId,
            answers: ImmutableList<ImmutableList<String>>,
        ) = Unit.ok()

        override suspend fun rejectQuestion(session: SessionId, request: RequestId) = Unit.ok()
    }
}
