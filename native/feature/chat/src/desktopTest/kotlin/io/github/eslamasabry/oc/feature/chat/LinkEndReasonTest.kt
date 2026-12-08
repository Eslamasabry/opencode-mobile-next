package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppLog
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.LogEntry
import io.github.eslamasabry.oc.core.common.LogSink
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.Severity
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.GatewayFactory
import io.github.eslamasabry.oc.core.domain.GatewayPair
import io.github.eslamasabry.oc.core.domain.GatewaySpec
import io.github.eslamasabry.oc.core.domain.LinkAsk
import io.github.eslamasabry.oc.core.domain.LinkEndNotes
import io.github.eslamasabry.oc.core.domain.LinkEndReason
import io.github.eslamasabry.oc.core.domain.LinkEndWho
import io.github.eslamasabry.oc.core.domain.ProbeResult
import io.github.eslamasabry.oc.core.domain.ProbeTarget
import io.github.eslamasabry.oc.core.domain.RunRecoveryGateway
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerPage
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.model.SessionTime
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.security.RedactingWriter
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.core.testing.FakeOperationsGateway
import io.github.eslamasabry.oc.core.testing.FakeServerGateway
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.connection.ConnectionSession
import io.github.eslamasabry.oc.engine.delivery.ConnectionDelivery
import io.github.eslamasabry.oc.engine.requests.ConnectionRequests
import io.github.eslamasabry.oc.engine.transcript.TranscriptAccessors
import io.github.eslamasabry.oc.engine.transcript.TranscriptEngine
import io.github.eslamasabry.oc.core.model.StreamStatus
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatStatusKind
import io.github.eslamasabry.oc.feature.chat.presentation.ChatStatusUi
import io.github.eslamasabry.oc.feature.chat.rb.o42.ChatScene
import io.github.eslamasabry.oc.feature.chat.ui.ConnectionDetailsSheet
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.oc.feature.chat.world.GraphChatWorld
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.text.DateFormat
import java.util.Date
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Owner's phone, 2026-12-06 14:15: the chat said only "Reconnecting" and its connection details named no reason while
 * the link dropped every three seconds. The details now keep the last reason under a Details fold, closed at first:
 * a plain sentence, the technical line and the time; a failed history read writes its own warn line. 360 dp, text 1.0
 * and 1.3, read by the visible words.
 */
@OptIn(ExperimentalTestApi::class)
class LinkEndReasonTest {
    /** The page as the test left it, for a person to look at (build/renders, pulled after the check run). */
    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    private fun KitUiTest.shows(words: String): Boolean =
        onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /**
     * The connection details sheet for [line], opened as the line's ⋯ opens it (closed, then shown). A test that opens
     * the fold draws with [motion] on, as a person has it: with motion off the fold opens in one frame by design, which
     * the frame recorder reads as a jump of every row above it (as SendFailedButtonsTest says).
     */
    private fun details(
        line: ChatStatusUi,
        motion: MotionLevel = MotionLevel.Off,
        check: KitUiTest.(scale: Float) -> Unit,
    ) {
        for (scale in listOf(1f, 1.3f))
            kitUiTest(360, 800) {
                val scene = ChatScene()
                var shown by mutableStateOf(false)
                setContent {
                    E20Scene(scale = scale, motion = motion) {
                        KitSheetHost(Modifier.fillMaxSize()) {
                            ConnectionDetailsSheet(shown, line, scene.actions, onDismiss = { shown = false })
                        }
                    }
                }
                waitForIdle()
                shown = true
                waitForIdle()
                check(scale)
            }
    }

    @Test
    fun `B-NET-007 the connection details say why the link ended under a Details fold, closed at first`() =
        details(DROPPED.copy(linkEnd = REASON), MotionLevel.Calm) { scale ->
            assertTrue(shows("Details"), "the fold is there at $scale")
            assertTrue(!shows(SENTENCE), "the fold starts closed at $scale")
            onNode(hasTestTag("kit-details-toggle"), useUnmergedTree = true).performClick()
            waitForIdle()
            // "00-" sorts first, so the render pull's cap keeps both scales.
            savePicture("00-after-link-end-details-open-360-text-$scale")
            assertTrue(shows(SENTENCE), "the plain sentence at $scale")
            assertTrue(shows("ask=status-check"), "the technical line at $scale")
            assertTrue(shows("who=app decision"), "who ended it at $scale")
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(AT))
            assertTrue(shows("This happened at $time"), "the time at $scale")
        }

    @Test
    fun `B-NET-008 with no reason the connection details have no Details fold`() =
        details(DROPPED) { scale ->
            savePicture("00-before-link-end-no-details-360-text-$scale")
            assertTrue(!shows("Details"), "no fold without a reason at $scale")
            assertTrue(
                onAllNodes(hasTestTag("kit-details-fold"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
                "no fold drawn at $scale",
            )
        }

    /** The helper answers the history read with [failure] once, then with the history; it keeps its link's reasons. */
    private class FailingHistory(val base: FakeServerGateway, var failure: Failure?) :
        ServerGateway by base, RunRecoveryGateway {
        private val notes = LinkEndNotes()

        override suspend fun messagePage(
            id: SessionId,
            cursor: String?,
            limit: Int,
        ): Outcome<ServerPage<MessageWithParts>> {
            val now = failure ?: return base.messagePage(id, cursor, limit)
            failure = null
            return Outcome.Failed(now)
        }

        override suspend fun reconcileRuns(sessions: Set<SessionId>): Outcome<ImmutableMap<SessionId, SessionStatus>> =
            Outcome.Ok(persistentMapOf())

        override fun reconnectAfterRunCheck() = Unit

        override val linkKind = BackendKind.OpenCode2
        override val lastLinkEnd = notes.last

        override fun noteLinkEnd(reason: LinkEndReason) = notes.note(reason)
    }

    private fun TestScope.registry(gateway: ServerGateway): ConnectionRegistry {
        val dispatchers = TestDispatchers(StandardTestDispatcher(testScheduler))
        val clock = TestClock()
        return ConnectionRegistry(
            setOf(
                object : GatewayFactory {
                    override val backend = BackendKind.OpenCode2

                    override suspend fun probe(target: ProbeTarget): Outcome<ProbeResult> =
                        Outcome.Failed(Failure.Network(NetworkWhy.Refused))

                    override suspend fun connect(spec: GatewaySpec) =
                        Outcome.Ok(GatewayPair(gateway, FakeOperationsGateway()))
                }
            ),
            { p, pair, scope ->
                object : ConnectionGraph, ChatGraphAccessors, TranscriptAccessors {
                    override val profile = p
                    override val scope = scope
                    override val session = ConnectionSession(p, pair.live, scope)
                    override val chatDelivery = ConnectionDelivery(pair.live, p, scope, clock, emptySet(), dispatchers)
                    override val chatRequests = ConnectionRequests(pair.live, scope, dispatchers, clock)
                    override val chatGateway = pair.live
                    override val chatOperations = pair.operations
                    override val transcriptEngine = TranscriptEngine(pair.live, dispatchers, clock, scope)
                }
            },
            AppCoroutineScope(backgroundScope.coroutineContext),
            dispatchers,
        )
    }

    @Test
    fun `B-NET-009 a failed history read writes one warn line and the connection keeps it`() = runTest {
        val entries = mutableListOf<LogEntry>()
        val sink =
            object : LogSink {
                override fun write(entry: LogEntry) {
                    entries += entry
                }
            }
        AppLog.install(RedactingWriter(Redactor(), listOf(sink)), Severity.Debug)
        val ref = ConversationRef(ProfileId("laptop"), SessionId("s"))
        val profile =
            ServerProfile(
                ref.profileId, "Laptop", BackendKind.OpenCode2, ServerOrigin("http", "127.0.0.1", 4096),
                ProfileTrust(null, null), false, null,
            )
        val gateway =
            FailingHistory(
                FakeServerGateway(listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20)))),
                Failure.Server(502),
            )
        val registry = registry(gateway)
        registry.open(profile)
        val world = GraphChatWorld(ref, registry)
        world.attach()
        runCurrent()
        val net = entries.filter { it.tag == "net" }
        assertEquals(1, net.size, "one line for one failed read: $net")
        assertEquals(Severity.Warn, net.single().severity)
        val line = net.single().message
        for (part in listOf("link=opencode2", "ask=history", "got=Server 502", "took=", "who=server"))
            assertTrue(part in line, "'$part' in: $line")
        assertTrue("127.0.0.1" !in line && "4096" !in line, "no address in: $line")
        assertEquals(LinkAsk.History, gateway.lastLinkEnd.value?.ask, "the connection keeps the reason")
        world.detach()
    }

    /**
     * The real path the sheet reads: a link ends on the connection (its gateway notes why, as Oc2Gateway does when a
     * stream try ends, and its stream says Reconnecting), the chat world and the presenter carry it, and the
     * connection line the details sheet opens from holds the reason. With no reason the line is today's line.
     */
    @Test
    fun `B-NET-010 a link that ends reaches the chat's connection line through the presenter`() = runTest {
        // Its own root writer: AppLog keeps lines written before an install and hands them to the next one.
        val entries = mutableListOf<LogEntry>()
        val sink =
            object : LogSink {
                override fun write(entry: LogEntry) {
                    entries += entry
                }
            }
        AppLog.install(RedactingWriter(Redactor(), listOf(sink)), Severity.Debug)
        val ref = ConversationRef(ProfileId("laptop"), SessionId("s"))
        val profile =
            ServerProfile(
                ref.profileId, "Laptop", BackendKind.OpenCode2, ServerOrigin("http", "127.0.0.1", 4096),
                ProfileTrust(null, null), false, null,
            )
        val sessions = listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20)))
        val gateway = FailingHistory(FakeServerGateway(sessions), failure = null)
        val registry = registry(gateway)
        registry.open(profile)
        val world = GraphChatWorld(ref, registry)
        world.attach()
        runCurrent()
        val presenter = ChatPresenter(world, RecordingNavigator(), Immediate)
        val states = presenter.states(backgroundScope, StandardTestDispatcher(testScheduler), SharingStarted.Eagerly)
        gateway.base.events.status.value = StreamStatus.Reconnecting(1, null)
        runCurrent()
        val before = presenter.current().status
        assertEquals(ChatStatusKind.Connecting, before?.kind, "the link is down: $before")
        assertEquals(null, before?.linkEnd, "no reason yet: today's line")
        gateway.noteLinkEnd(LinkEndReason.stream(BackendKind.OpenCode2, true, 45_000, null, AT))
        runCurrent()
        for (line in listOf(presenter.current().status, states.value.status)) {
            assertEquals(ChatStatusKind.Connecting, line?.kind, "the same line: $line")
            assertEquals(LinkEndWho.AppTimeout, line?.linkEnd?.who, "the line carries why the link ended: $line")
            assertEquals(LinkAsk.Events, line?.linkEnd?.ask)
        }
        assertEquals(1, entries.count { it.tag == "net" }, "the end wrote its one line: $entries")
        world.detach()
    }

    private companion object {
        /** 2026-12-06 14:12:03 UTC, the owner's second "isn't answering". */
        const val AT = 1_796_566_323_000L
        val DROPPED = ChatStatusUi("offline", ChatStatusKind.Offline, retryInSeconds = 5, canRestartAgent = true)
        val REASON =
            LinkEndReason(
                BackendKind.OpenCode2, LinkAsk.StatusCheck, "no answer in 10000ms", 10_000, LinkEndWho.AppDecision, AT,
            )
        const val SENTENCE = "The status check failed after 10 s, so the app reconnected."
    }
}
