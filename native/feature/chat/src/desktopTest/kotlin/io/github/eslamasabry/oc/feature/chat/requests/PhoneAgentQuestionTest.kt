package io.github.eslamasabry.oc.feature.chat.requests

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.FormId
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.domain.GatewayFactory
import io.github.eslamasabry.oc.core.domain.GatewayPair
import io.github.eslamasabry.oc.core.domain.GatewaySpec
import io.github.eslamasabry.oc.core.domain.ProbeResult
import io.github.eslamasabry.oc.core.domain.ProbeTarget
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.FormAnswer
import io.github.eslamasabry.oc.core.model.FormField
import io.github.eslamasabry.oc.core.model.FormFieldType
import io.github.eslamasabry.oc.core.model.FormOption
import io.github.eslamasabry.oc.core.model.FormSpec
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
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
import io.github.eslamasabry.oc.feature.chat.forms.ChatFormSlot
import io.github.eslamasabry.oc.feature.chat.forms.ChatForms
import io.github.eslamasabry.oc.feature.chat.forms.ChatFormsModel
import io.github.eslamasabry.oc.feature.chat.forms.FormDraftStorage
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.KitChatEnvironment
import java.io.File
import javax.imageio.ImageIO
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Built-in phone OpenCode 2 question flow at 360 dp: one prompt at a time, recommended choice first and marked,
 * unselected initially, own words with trimmed nonblank text, earlier answer retained, and exact keyed payload.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class PhoneAgentQuestionTest {
    private val ref = ConversationRef(ProfileId("phone-this"), SessionId("ses_phone_1"))

    private val profile =
        ServerProfile(
            ref.profileId,
            "This phone",
            BackendKind.OpenCode2,
            ServerOrigin("http", "127.0.0.1", 4098),
            ProfileTrust(null, null),
            false,
            null,
        )

    private class ScriptedFormGateway(
        private val base: FakeServerGateway,
        var listed: List<FormSpec>,
    ) : ServerGateway by base {
        val replies = mutableListOf<Triple<SessionId, FormId, FormAnswer>>()

        override suspend fun pendingForms(): Outcome<ImmutableList<FormSpec>> = listed.toImmutableList().ok()

        override suspend fun sessionForms(session: SessionId): Outcome<ImmutableList<FormSpec>> =
            listed.filter { it.sessionId == session }.toImmutableList().ok()

        override suspend fun replyForm(session: SessionId, form: FormId, answer: FormAnswer): Outcome<Unit> {
            replies += Triple(session, form, answer)
            listed = listed.filterNot { it.id == form }
            base.events.emit(GatewayEvent.FormSettled(session, form, answered = true))
            return Unit.ok()
        }

        override suspend fun cancelForm(session: SessionId, form: FormId): Outcome<Unit> {
            listed = listed.filterNot { it.id == form }
            base.events.emit(GatewayEvent.FormSettled(session, form, answered = false))
            return Unit.ok()
        }
    }

    private class MemoryDraftStorage : FormDraftStorage {
        private val saved = HashMap<Pair<ProfileId, String>, Map<String, String>>()

        override suspend fun read(profile: ProfileId, identity: String): Outcome<Map<String, String>> =
            (saved[profile to identity] ?: emptyMap()).ok()

        override suspend fun write(
            profile: ProfileId,
            identity: String,
            values: Map<String, String>,
        ): Outcome<Unit> {
            saved[profile to identity] = values
            return Unit.ok()
        }
    }

    private class Harness(
        val gateway: ScriptedFormGateway,
        val model: ChatFormsModel,
        val advance: (Long) -> Unit,
        val closeAll: () -> Unit,
    )

    private fun harness(form: FormSpec): Harness {
        val rootJob = SupervisorJob()
        val dispatcher = UnconfinedTestDispatcher()
        val dispatchers = TestDispatchers(dispatcher)
        val appScope = AppCoroutineScope(rootJob + dispatcher)
        val clock = TestClock()
        val base = FakeServerGateway(listOf(Session(ref.sessionId)))
        base.capabilities.value = ServerCapabilities(forms = true)
        base.events.connect()
        val gateway = ScriptedFormGateway(base, listOf(form))
        val registry =
            ConnectionRegistry(
                setOf(
                    object : GatewayFactory {
                        override val backend = BackendKind.OpenCode2

                        override suspend fun probe(target: ProbeTarget): Outcome<ProbeResult> =
                            Outcome.Failed(Failure.Network(NetworkWhy.Refused))

                        override suspend fun connect(spec: GatewaySpec) =
                            Outcome.Ok(GatewayPair(gateway, FakeOperationsGateway()))
                    },
                ),
                { p, pair, scope ->
                    object : ConnectionGraph, ChatGraphAccessors, TranscriptAccessors {
                        override val profile = p
                        override val scope = scope
                        override val session = ConnectionSession(p, pair.live, scope)
                        override val chatDelivery =
                            ConnectionDelivery(pair.live, p, scope, clock, emptySet(), dispatchers)
                        override val chatRequests = ConnectionRequests(pair.live, scope, dispatchers, clock)
                        override val chatGateway = pair.live
                        override val chatOperations = pair.operations
                        override val transcriptEngine = TranscriptEngine(pair.live, dispatchers, clock, scope)
                    }
                },
                appScope,
                dispatchers,
            )
        appScope.launch { registry.open(profile) }
        val model = ChatForms(registry, setOf(MemoryDraftStorage())).open(ref)
        dispatcher.scheduler.runCurrent()
        return Harness(
            gateway = gateway,
            model = model,
            advance = { ms ->
                dispatcher.scheduler.advanceTimeBy(ms)
                dispatcher.scheduler.runCurrent()
            },
            closeAll = {
                model.close()
                dispatcher.scheduler.runCurrent()
                rootJob.cancel()
            },
        )
    }

    private fun KitUiTest.mount(model: ChatFormsModel) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY)) {
                KitTheme(
                    appearance =
                        KitAppearance(mode = AppearanceMode.Dark, style = Style.Solid, motion = MotionLevel.Off),
                    platform = DesktopKitPlatform(),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    KitChatEnvironment(Redactor()).Provide {
                        Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                            KitSheetHost {
                                val state by model.state.collectAsState()
                                ChatFormSlot(state, model, onOpenLink = {})
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun KitUiTest.picture(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(out, "$name.png"))
    }

    private fun field(json: String): FormField {
        val raw = Json.parseToJsonElement(json).jsonObject
        return FormField(
            key = raw["key"]?.jsonPrimitive?.content ?: "",
            type = FormFieldType(raw["type"]?.jsonPrimitive?.content ?: "string"),
            title = raw["title"]?.jsonPrimitive?.content,
            description = null,
            required = raw["required"]?.jsonPrimitive?.content == "true",
            options = emptyList<FormOption>().toImmutableList(),
            raw = raw,
        )
    }

    private fun bundledPhoneQuestion(): FormSpec =
        FormSpec(
            id = FormId("frm_phone_q1"),
            sessionId = ref.sessionId,
            title = "Find and fix a bug",
            metadata = JsonObject(mapOf("kind" to JsonPrimitive("question"))),
            fields =
                listOf(
                    field(
                        """
                        {"key":"playback_issues","type":"string","required":true,
                         "title":"What playback issues are you seeing?",
                         "options":[
                           {"value":"buffering_freezes","label":"Frequent buffering pauses or stream freezes"},
                           {"value":"choppy_stuttering",
                            "label":"(Recommended) Choppy or stuttering motion (dropped frames)"},
                           {"value":"slow_startup","label":"Slow channel startup or laggy zapping"},
                           {"value":"av_sync","label":"Audio/video out of sync or audio drops"},
                           {"value":"visual_glitches",
                            "label":"Visual glitches (black/green screen, stretching, rotation flicker)"}
                         ]}
                        """,
                    ),
                    field(
                        """
                        {"key":"ui_glitches","type":"string","required":true,
                         "title":"What UI glitches or bugs are you hitting?",
                         "options":[
                           {"value":"unresponsive_taps",
                            "label":"Unresponsive taps, focus jumps, or glitchy player controls"},
                           {"value":"laggy_scrolling",
                            "label":"(Recommended) Laggy scrolling or logos/posters flickering or not loading"},
                           {"value":"brief_freezes",
                            "label":"Brief freezes when opening Home, Browse, Series, or Search"},
                           {"value":"crashes_layout","label":"Crashes, broken screens, or layout bugs"}
                         ]}
                        """,
                    ),
                ).toImmutableList(),
        )

    @Test
    fun `B-CHAT-072 bundled phone question shows one prompt at a time and sends exact keyed answers`() =
        kitUiTest(WIDTH, HEIGHT) {
            val h = harness(bundledPhoneQuestion())
            try {
                mount(h.model)
                onNodeWithText("Answer").performClick()
                waitForIdle()

                // Question 1 only; Question 2 stays hidden until Question 1 is answered.
                onNodeWithText(Q1_PROMPT).assertIsDisplayed()
                onAllNodesWithText(Q2_PROMPT).assertCountEquals(0)
                onNodeWithText("Question 1 of 2").assertIsDisplayed()
                onNodeWithText(Q1_REC).assertIsDisplayed().assertIsNotSelected()
                onNodeWithText(Q1_OTHER).assertIsDisplayed().assertIsNotSelected()
                onNodeWithText("Recommended").assertIsDisplayed()
                onNodeWithText("Something else").assertIsDisplayed()

                val recTop = onNodeWithText(Q1_REC).getUnclippedBoundsInRoot().top
                val otherTop = onNodeWithText(Q1_OTHER).getUnclippedBoundsInRoot().top
                assertTrue(recTop < otherTop, "recommended choice must sit above other choices")

                // Unanswered required step blocks Next.
                onNodeWithText("Next").assertIsNotEnabled()
                picture("phone-question-1")

                // Tap recommended choice -> advances immediately to Question 2.
                onNodeWithText(Q1_REC).performClick()
                waitForIdle()

                onAllNodesWithText(Q1_PROMPT).assertCountEquals(0)
                onNodeWithText(Q2_PROMPT).assertIsDisplayed()
                onNodeWithText("Question 2 of 2").assertIsDisplayed()
                onNodeWithText(Q2_REC).assertIsDisplayed().assertIsNotSelected()
                onNodeWithText(Q2_OTHER).assertIsDisplayed().assertIsNotSelected()
                onNodeWithText("Recommended").assertIsDisplayed()
                onNodeWithText("Something else").assertIsDisplayed()

                val q2RecTop = onNodeWithText(Q2_REC).getUnclippedBoundsInRoot().top
                val q2OtherTop = onNodeWithText(Q2_OTHER).getUnclippedBoundsInRoot().top
                assertTrue(q2RecTop < q2OtherTop, "second question puts its recommendation first too")
                picture("phone-question-2")

                // Back keeps Question 1's answer selected and Next returns to Question 2.
                onNodeWithText("Back").performClick()
                waitForIdle()
                onNodeWithText(Q1_PROMPT).assertIsDisplayed()
                onNodeWithText(Q1_REC).assertIsSelected()
                onNodeWithText("Next").assertIsEnabled().performClick()
                waitForIdle()
                onNodeWithText(Q2_PROMPT).assertIsDisplayed()

                // Own words: blank text cannot submit; trimmed nonblank custom text submits the keyed payload.
                onNodeWithText("Something else").performClick()
                waitForIdle()
                val ownField = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("kit-form-ui_glitches-own")))
                ownField.performTextReplacement("   ")
                waitForIdle()
                onNodeWithText("Send answers").assertIsNotEnabled()

                ownField.performTextReplacement("  $CUSTOM_ANSWER  ")
                waitForIdle()
                onNodeWithText("Send answers").assertIsEnabled().performClick()
                waitForIdle()
                h.advance(4_000)

                val (session, formId, answer) = h.gateway.replies.single()
                assertEquals(ref.sessionId, session)
                assertEquals(FormId("frm_phone_q1"), formId)
                assertEquals<Map<String, JsonElement>>(
                    mapOf(
                        "playback_issues" to JsonPrimitive("choppy_stuttering"),
                        "ui_glitches" to JsonPrimitive(CUSTOM_ANSWER),
                    ),
                    answer.values,
                )
            } finally {
                h.closeAll()
            }
        }

    @Test
    fun `B-CHAT-072 question without recommendation preserves supplied order and shows no mark`() =
        kitUiTest(WIDTH, HEIGHT) {
            val form =
                FormSpec(
                    id = FormId("frm_no_rec"),
                    sessionId = ref.sessionId,
                    title = "Pick branch",
                    metadata = JsonObject(mapOf("kind" to JsonPrimitive("question"))),
                    fields =
                        listOf(
                            field(
                                """
                                {"key":"branch","type":"string","required":true,"title":"Which branch should I use?",
                                 "options":[
                                   {"value":"main","label":"Main branch"},
                                   {"value":"release","label":"Release branch"}
                                 ]}
                                """,
                            ),
                        ).toImmutableList(),
                )
            val h = harness(form)
            try {
                mount(h.model)
                onNodeWithText("Answer").performClick()
                waitForIdle()
                onNodeWithText("Which branch should I use?").assertIsDisplayed()
                val mainTop = onNodeWithText("Main branch").getUnclippedBoundsInRoot().top
                val releaseTop = onNodeWithText("Release branch").getUnclippedBoundsInRoot().top
                assertTrue(mainTop < releaseTop, "without a recommendation supplied order is preserved")
                onAllNodesWithText("Recommended").assertCountEquals(0)
            } finally {
                h.closeAll()
            }
        }

    @Test
    fun `B-CHAT-072 ordinary non-question form keeps all visible fields together`() =
        kitUiTest(WIDTH, HEIGHT) {
            val form =
                FormSpec(
                    id = FormId("frm_ordinary"),
                    sessionId = ref.sessionId,
                    title = "Deploy settings",
                    metadata = null,
                    fields =
                        listOf(
                            field(
                                """
                                {"key":"env","type":"string","required":true,"title":"Environment",
                                 "options":[{"value":"prod","label":"Production"}]}
                                """,
                            ),
                            field("""{"key":"note","type":"string","title":"Release note","maxLength":60}"""),
                        ).toImmutableList(),
                )
            val h = harness(form)
            try {
                mount(h.model)
                onNodeWithText("Answer").performClick()
                waitForIdle()
                onNodeWithText("Environment").assertIsDisplayed()
                onNodeWithText("Release note").assertIsDisplayed()
                onAllNodesWithText("Next").assertCountEquals(0)
            } finally {
                h.closeAll()
            }
        }

    private val out: File = File("build/renders").also(File::mkdirs)

    private companion object {
        const val WIDTH = 945 // 360 dp
        const val HEIGHT = 2100 // 800 dp
        const val DENSITY = 2.625f
        const val Q1_PROMPT = "What playback issues are you seeing?"
        const val Q1_REC = "Choppy or stuttering motion (dropped frames)"
        const val Q1_OTHER = "Frequent buffering pauses or stream freezes"
        const val Q2_PROMPT = "What UI glitches or bugs are you hitting?"
        const val Q2_REC = "Laggy scrolling or logos/posters flickering or not loading"
        const val Q2_OTHER = "Unresponsive taps, focus jumps, or glitchy player controls"
        const val CUSTOM_ANSWER = "The list flickers while scrolling"
    }
}
