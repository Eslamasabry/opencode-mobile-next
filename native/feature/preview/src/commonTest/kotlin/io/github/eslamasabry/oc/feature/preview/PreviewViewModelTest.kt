package io.github.eslamasabry.oc.feature.preview

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.model.PromptAttachment
import io.github.eslamasabry.oc.core.security.ApprovedLink
import io.github.eslamasabry.oc.core.security.ExternalLinkOpener
import io.github.eslamasabry.oc.core.security.ExternalLinkPolicy
import io.github.eslamasabry.oc.core.security.LinkDecision
import io.github.eslamasabry.oc.core.security.LinkOrigin
import io.github.eslamasabry.oc.feature.preview.presentation.BrowserTicket
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewBrowser
import io.github.eslamasabry.oc.engine.connection.SavedServer
import io.github.eslamasabry.oc.engine.connection.ServerConnections
import io.github.eslamasabry.oc.feature.preview.presentation.DevPreviewTarget
import io.github.eslamasabry.oc.feature.preview.presentation.DevPreviewViewModel
import io.github.eslamasabry.oc.feature.preview.presentation.PagePhase
import io.github.eslamasabry.oc.feature.preview.presentation.PortRow
import io.github.eslamasabry.oc.feature.preview.presentation.PortsViewModel
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewBlock
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewHosts
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewNotice
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewSent
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewTools
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import io.github.eslamasabry.oc.ui.routes.PreviewPort
import io.github.eslamasabry.oc.ui.routes.PreviewRoute
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class PreviewViewModelTest {
    private val remote = SavedServer(ProfileId("remote"), "Box", "https://box.tail.ts.net:4096", connected = true)
    private val phone = SavedServer(ProfileId("phone"), "Phone", "http://127.0.0.1:4096", connected = false)
    private val ref = ConversationRef(ProfileId("phone"), SessionId("s"))

    private class Connections(vararg saved: SavedServer) : ServerConnections {
        override val servers = MutableStateFlow<ImmutableList<SavedServer>>(persistentListOf(*saved))
        override val busy = MutableStateFlow(false)

        override suspend fun save(name: String, address: String, username: String, password: String, allowCleartext: Boolean) =
            error("not used")

        override suspend fun connect(id: ProfileId): Outcome<Unit> = error("not used")

        override suspend fun createConversation(profile: ProfileId?): Outcome<ConversationRef> = error("not used")

        override suspend fun remove(id: ProfileId): Outcome<Unit> = error("not used")
    }

    private class Navigator : AppNavigator {
        override val top = MutableStateFlow<AppRoute?>(null)
        var backs = 0

        override fun open(route: AppRoute) {
            top.value = route
        }

        override fun openChat(ref: ConversationRef, focusComposer: Boolean) = Unit

        override fun land() = Unit

        override fun replaceRoot(root: AppRoute) = Unit

        override fun back() {
            backs++
        }
    }

    private class Opener(var result: Outcome<Unit> = Outcome.Ok(Unit)) : ExternalLinkOpener {
        val opened = mutableListOf<ApprovedLink>()

        override fun open(link: ApprovedLink): Outcome<Unit> {
            opened += link
            return result
        }
    }

    /** The same mapping the app wiring makes: the real ExternalLinkPolicy, then the opener. */
    private class PolicyBrowser(private val opener: Opener) : PreviewBrowser {
        private val policy = ExternalLinkPolicy()

        override fun check(url: String, appAuthored: Boolean): BrowserTicket =
            when (val d = policy.check(url, if (appAuthored) LinkOrigin.AppAuthored else LinkOrigin.ServerContent)) {
                is LinkDecision.Open -> BrowserTicket.Open(d.link)
                is LinkDecision.AskFirst -> BrowserTicket.AskFirst(d.shownHost, d.link)
                is LinkDecision.Refuse -> BrowserTicket.Refused
            }

        override fun open(token: Any): Boolean = opener.open(token as ApprovedLink) is Outcome.Ok
    }

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun reset() = Dispatchers.resetMain()

    private data class RecordedSend(
        val text: String,
        val attachments: ImmutableList<PromptAttachment>,
    )

    private class FakeTools(
        var canAskValue: Boolean = true,
        var canAttachValue: Boolean = true,
        var deliveryValue: PreviewSent = PreviewSent.Now,
        var sendResult: Outcome<PreviewSent> = Outcome.Ok(PreviewSent.Now),
        var gate: CompletableDeferred<Unit>? = null,
    ) : PreviewTools {
        val sends = mutableListOf<RecordedSend>()

        override fun canAsk(ref: ConversationRef): Boolean = canAskValue

        override fun canAttach(ref: ConversationRef): Boolean = canAttachValue

        override fun canReadLogs(ref: ConversationRef?): Boolean = false

        override fun delivery(ref: ConversationRef): PreviewSent = deliveryValue

        override suspend fun send(
            ref: ConversationRef,
            text: String,
            allowRestart: Boolean,
            attachments: ImmutableList<PromptAttachment>,
        ): Outcome<PreviewSent> {
            gate?.await()
            sends += RecordedSend(text, attachments)
            return sendResult
        }

        override suspend fun readLogs(ref: ConversationRef?, port: Int): Outcome<String> =
            Outcome.Failed(Failure.Unavailable(FeatureId("devServerLog")))
    }

    private fun page(route: PreviewRoute.Page, vararg saved: SavedServer, opener: Opener = Opener()) =
        DevPreviewViewModel(route, Connections(*saved), Navigator(), PolicyBrowser(opener))

    private fun pageWithTools(
        route: PreviewRoute.Page,
        connections: Connections,
        tools: PreviewTools,
    ): DevPreviewViewModel =
        DevPreviewViewModel(route, connections, Navigator(), PolicyBrowser(Opener()), tools = tools)

    @Test
    fun `B-CHAT-027 the page opens the conversation's server, else the connected one`() {
        val own = page(PreviewRoute.Page(5173, ref = ref), remote, phone)
        assertEquals(DevPreviewTarget.Phone("http://127.0.0.1:5173/"), own.state.value.target)
        val connected = page(PreviewRoute.Page(5173), phone, remote)
        assertEquals(DevPreviewTarget.Remote("http://box.tail.ts.net:5173/", "box.tail.ts.net"), connected.state.value.target)
        assertEquals("box.tail.ts.net", connected.state.value.remoteHost)
        assertEquals("http://127.0.0.1:5173/", own.state.value.shown)
    }

    @Test
    fun `B-CHAT-147 a phone agent's conversation previews the phone's own address, not 'connect a server'`() {
        // The phone agents' helper is saved as a profile but never listed as a server (walk F-024).
        val helperRef = ConversationRef(ProfileId("phone-agents"), SessionId("s"))
        val hosts = PreviewHosts { if (it == ProfileId("phone-agents")) "http://127.0.0.1:4096" else null }
        val view =
            DevPreviewViewModel(PreviewRoute.Page(8000, ref = helperRef), Connections(phone), Navigator(), PolicyBrowser(Opener()), hosts = hosts)
        assertNull(view.state.value.blocked)
        assertEquals(DevPreviewTarget.Phone("http://127.0.0.1:8000/"), view.state.value.target)
        val ports = PortsViewModel(PreviewRoute.Ports.from(helperRef, emptyList()), Connections(phone), Navigator(), hosts)
        assertNull(ports.state.value.blocked)
        // Without the phone's answer the helper has no address: that is the refusal the person saw.
        val none = DevPreviewViewModel(PreviewRoute.Page(8000, ref = helperRef), Connections(phone), Navigator(), PolicyBrowser(Opener()))
        assertEquals(PreviewBlock.NoServer, none.state.value.blocked)
    }

    @Test
    fun `B-CHAT-025 a mentioned link opens at its own path and query, not at the root`() {
        val nav = Navigator()
        val ports = PortsViewModel(PreviewRoute.Ports.from(ref, listOf("open http://localhost:5173/app?mode=demo")), Connections(phone), nav)
        ports.open(ports.state.value.rows.single().let { PreviewPort(it.port, it.https, it.path) })
        val opened = nav.top.value as PreviewRoute.Page
        assertEquals("/app?mode=demo", opened.path)
        assertEquals(DevPreviewTarget.Phone("http://127.0.0.1:5173/app?mode=demo"), page(opened, phone).state.value.target)
    }

    @Test
    fun `B-CHAT-027 with no server the page is blocked with a reason and offers nothing to load`() {
        val vm = page(PreviewRoute.Page(3000))
        assertEquals(PreviewBlock.NoServer, vm.state.value.blocked)
        assertNull(vm.state.value.origin)
        assertNull(vm.pageEgress)
    }

    @Test
    fun `B-SEC-058 the address bar only follows addresses the preview may load`() {
        val vm = page(PreviewRoute.Page(5173, ref = ref), phone)
        vm.pageAddress("http://127.0.0.1:5173/inner")
        assertEquals("http://127.0.0.1:5173/inner", vm.state.value.shown)
        vm.pageAddress("https://evil.example/")
        assertEquals("http://127.0.0.1:5173/inner", vm.state.value.shown)
        assertTrue(vm.pageEgress!!.mayLoad("http://127.0.0.1:5173/x"))
    }

    @Test
    fun `B-SEC-058 Open in browser opens the app's own address through the link policy`() {
        val opener = Opener()
        val vm = page(PreviewRoute.Page(5173, ref = ref), phone, opener = opener)
        vm.openInBrowser()
        assertEquals(listOf("http://127.0.0.1:5173/"), opener.opened.map { it.uri })
        assertEquals(LinkOrigin.AppAuthored, opener.opened.single().origin)
    }

    @Test
    fun `B-SEC-058 a page's link to elsewhere never loads and asks before the browser opens it`() {
        val opener = Opener()
        val vm = page(PreviewRoute.Page(5173, ref = ref), phone, opener = opener)
        vm.pageLeave("https://docs.example.com/guide")
        assertEquals("docs.example.com", vm.state.value.leaveHost)
        assertTrue(opener.opened.isEmpty())
        vm.cancelLeave()
        assertNull(vm.state.value.leaveHost)
        assertTrue(opener.opened.isEmpty())
        vm.pageLeave("https://docs.example.com/guide")
        vm.confirmLeave()
        assertEquals(listOf("https://docs.example.com/guide"), opener.opened.map { it.uri })
        assertEquals(LinkOrigin.ServerContent, opener.opened.single().origin)
    }

    @Test
    fun `B-SEC-058 an unsafe link is refused plainly and a failed browser says so`() {
        val opener = Opener(Outcome.Failed(Failure.Device()))
        val vm = page(PreviewRoute.Page(5173, ref = ref), phone, opener = opener)
        vm.pageLeave("intent://evil#Intent;end")
        assertEquals(PreviewNotice.LinkBlocked, vm.state.value.notice)
        assertNull(vm.state.value.leaveHost)
        vm.noticeShown()
        vm.openInBrowser()
        assertEquals(PreviewNotice.OpenFailed, vm.state.value.notice)
    }

    @Test
    fun `B-CHAT-027 the page reports loading, ready and not answering`() {
        val vm = page(PreviewRoute.Page(5173, ref = ref), phone)
        assertEquals(PagePhase.Loading, vm.state.value.phase)
        vm.pagePhase(PagePhase.Failed)
        assertEquals(PagePhase.Failed, vm.state.value.phase)
        vm.pagePhase(PagePhase.Ready)
        vm.pageCanGoBack(true)
        assertEquals(PagePhase.Ready, vm.state.value.phase)
        assertTrue(vm.state.value.canGoBack)
    }

    @Test
    fun `B-CHAT-026 the ports page lists mentioned ports with where they open and opens one`() {
        val nav = Navigator()
        val route = PreviewRoute.Ports(ref, listOf(PreviewPort(5173), PreviewPort(8443, https = true)))
        val onPhone = PortsViewModel(route, Connections(phone, remote), nav)
        assertEquals(listOf(PortRow(5173, false, null), PortRow(8443, true, null)), onPhone.state.value.rows)
        val onRemote = PortsViewModel(PreviewRoute.Ports(null, route.mentioned), Connections(remote), nav)
        assertEquals("box.tail.ts.net", onRemote.state.value.rows.first().host)
        onPhone.open(PreviewPort(8443, https = true))
        assertEquals(PreviewRoute.Page(8443, https = true, ref = ref), nav.top.value)
    }

    @Test
    fun `B-CHAT-025 a typed port opens only when it is a real port`() {
        val nav = Navigator()
        val vm = PortsViewModel(PreviewRoute.Ports(null), Connections(remote), nav)
        listOf("", "0", "65536", "80a", "123456", "-1").forEach {
            vm.openTyped(it)
            assertTrue(vm.state.value.invalidPort, it)
        }
        assertNull(nav.top.value)
        vm.openTyped(" 3000 ")
        assertEquals(PreviewRoute.Page(3000), nav.top.value)
        assertEquals(false, vm.state.value.invalidPort)
    }

    @Test
    fun `B-CHAT-027 the ports page says when there is no server to point at`() {
        val vm = PortsViewModel(PreviewRoute.Ports(null, listOf(PreviewPort(3000))), Connections(), Navigator())
        assertEquals(PreviewBlock.NoServer, vm.state.value.blocked)
    }

    @Test
    fun `B-CHAT-580 drawing is offered only where the conversation takes pictures`() {
        val canAttach = pageWithTools(PreviewRoute.Page(5173, ref = ref), Connections(phone), FakeTools())
        assertTrue(canAttach.state.value.canDraw)

        val noAttach =
            pageWithTools(
                PreviewRoute.Page(5173, ref = ref),
                Connections(phone),
                FakeTools(canAttachValue = false),
            )
        assertFalse(noAttach.state.value.canDraw)

        val noAsk =
            pageWithTools(
                PreviewRoute.Page(5173, ref = ref),
                Connections(phone),
                FakeTools(canAskValue = false, canAttachValue = true),
            )
        assertFalse(noAsk.state.value.canDraw)

        val noRef = pageWithTools(PreviewRoute.Page(5173), Connections(phone), FakeTools())
        assertFalse(noRef.state.value.canDraw)
    }

    @Test
    fun `B-CHAT-581 a finished drawing is attached and sent with the words`() {
        val tools = FakeTools()
        val vm = pageWithTools(PreviewRoute.Page(5173, ref = ref), Connections(phone), tools)
        val raw = byteArrayOf(1, 2, 3)
        val drawn = byteArrayOf(4, 5, 6, 7)

        vm.pictureTaken(raw)
        assertContentEquals(raw, vm.state.value.markup?.bytes)

        vm.pictureDrawn(drawn)
        assertNull(vm.state.value.markup)
        assertContentEquals(drawn, vm.state.value.attached?.bytes)

        vm.ask("")
        vm.ask("   ")
        assertTrue(tools.sends.isEmpty())
        assertContentEquals(drawn, vm.state.value.attached?.bytes)

        vm.ask("fix this")
        assertEquals(1, tools.sends.size)
        val first = tools.sends.single()
        assertEquals("fix this", first.text)
        assertEquals(
            listOf(
                PromptAttachment(
                    mime = "image/png",
                    filename = "preview-5173.png",
                    url = "data:image/png;base64,${Base64.encode(drawn)}",
                )
            ),
            first.attachments,
        )
        assertNull(vm.state.value.attached)
        assertEquals(1L, vm.state.value.askClear)

        vm.ask("plain words")
        assertEquals(2, tools.sends.size)
        assertTrue(tools.sends[1].attachments.isEmpty())
    }

    @Test
    fun `B-CHAT-582 a failed send keeps the picture`() {
        val tools = FakeTools(sendResult = Outcome.Failed(Failure.Device()))
        val vm = pageWithTools(PreviewRoute.Page(5173, ref = ref), Connections(phone), tools)
        val drawn = byteArrayOf(9, 8, 7)
        vm.pictureTaken(drawn)
        vm.pictureDrawn(drawn)

        vm.ask("fix this")
        assertEquals(PreviewNotice.AskFailed, vm.state.value.notice)
        assertContentEquals(drawn, vm.state.value.attached?.bytes)
        assertEquals(0L, vm.state.value.askClear)

        // Two-tap restart confirmation keeps the picture too.
        tools.deliveryValue = PreviewSent.RestartsTurn
        tools.sendResult = Outcome.Ok(PreviewSent.RestartsTurn)
        vm.ask("fix this")
        assertEquals(PreviewSent.RestartsTurn, vm.state.value.delivery)
        assertContentEquals(drawn, vm.state.value.attached?.bytes)

        // While asking, picture changes are ignored.
        val gate = CompletableDeferred<Unit>()
        tools.gate = gate
        vm.ask("fix this")
        assertTrue(vm.state.value.asking)
        vm.pictureTaken(byteArrayOf(1, 1))
        vm.pictureDrawn(byteArrayOf(2, 2))
        vm.removePicture()
        assertNull(vm.state.value.markup)
        assertContentEquals(drawn, vm.state.value.attached?.bytes)
        gate.complete(Unit)
        assertNull(vm.state.value.attached)
    }

    @Test
    fun `B-CHAT-583 closing the editor keeps the earlier picture and Remove drops it`() {
        val vm = pageWithTools(PreviewRoute.Page(5173, ref = ref), Connections(phone), FakeTools())
        val first = byteArrayOf(1, 2)
        val second = byteArrayOf(3, 4)
        val third = byteArrayOf(5, 6)

        vm.pictureTaken(first)
        vm.pictureDrawn(first)
        assertContentEquals(first, vm.state.value.attached?.bytes)

        vm.pictureTaken(second)
        assertContentEquals(second, vm.state.value.markup?.bytes)
        vm.pictureDrawn(null)
        assertNull(vm.state.value.markup)
        assertContentEquals(first, vm.state.value.attached?.bytes)

        vm.pictureTaken(third)
        vm.pictureDrawn(third)
        assertContentEquals(third, vm.state.value.attached?.bytes)

        vm.removePicture()
        assertNull(vm.state.value.attached)
    }

    @Test
    fun `B-CHAT-584 a failed capture says so`() {
        val vm = pageWithTools(PreviewRoute.Page(5173, ref = ref), Connections(phone), FakeTools())
        vm.pictureTaken(null)
        assertEquals(PreviewNotice.CaptureFailed, vm.state.value.notice)
        assertNull(vm.state.value.markup)

        vm.noticeShown()
        vm.pictureTaken(ByteArray(0))
        assertEquals(PreviewNotice.CaptureFailed, vm.state.value.notice)
        assertNull(vm.state.value.markup)
    }

    @Test
    fun `B-CHAT-585 a retired server drops the picture`() {
        val connections = Connections(phone)
        val vm = pageWithTools(PreviewRoute.Page(5173, ref = ref), connections, FakeTools())
        val first = byteArrayOf(1, 2)
        val open = byteArrayOf(3, 4)
        vm.pictureTaken(first)
        vm.pictureDrawn(first)
        vm.pictureTaken(open)
        assertTrue(vm.state.value.canDraw)

        connections.servers.value = persistentListOf(phone.copy(address = "http://127.0.0.1:4097"))
        assertNull(vm.state.value.markup)
        assertNull(vm.state.value.attached)
        assertFalse(vm.state.value.canDraw)
    }
}
