package io.github.eslamasabry.oc.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPhase
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatUi
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.toImmutableList

/**
 * B-CHAT-981..984: some models type their question tool call into the reply as text. The chat draws a settled reply
 * holding such a call as question cards whose options answer with a tap, and leaves every other reply as it was.
 */
@OptIn(ExperimentalTestApi::class)
class LeakedQuestionScreenTest {
    private val family1 =
        "chat screen's known first-frame mount finding, baseline family 1; seen with no card drawn, not the card"

    private val family26 =
        "chat screen's known first-frame mount finding, baseline family 26; the newest reply, not the card"

    private val footerMount =
        setOf(Allow.first("#chat-turn-footer", family1), Allow.jump("#chat-turn-footer", family1))

    private val olderTurnMount =
        setOf(Allow.first("Ok.", family26), Allow.jump("#chat-turn-footer", family1))

    @Test
    fun `B-CHAT-981 a leaked question shows header, question, options and descriptions, no markup`() =
        kitUiTest(WIDTH, HEIGHT, allow = footerMount) {
            show(FakeChatWorld(), leakedTurn(MARKUP))
            picture("b-chat-981-leaked-question")
            for (text in listOf("Antes.") + CARD) onNodeWithText(text, useUnmergedTree = true).assertExists()
            assertNone("SQML")
            assertNone("\"questions\"")
        }

    @Test
    fun `B-CHAT-981 the leaked question fits at 360 dp with text 1_3`() =
        kitUiTest(NARROW_WIDTH, NARROW_HEIGHT, allow = footerMount) {
            show(FakeChatWorld(), leakedTurn(MARKUP), Density(NARROW_DENSITY, LARGE_TEXT))
            picture("b-chat-981-leaked-question-360dp-text13")
            for (text in CARD) onNodeWithText(text, useUnmergedTree = true).assertExists()
            assertNone("SQML")
        }

    @Test
    fun `B-CHAT-982 tapping an option sends its label alone, once`() =
        kitUiTest(WIDTH, HEIGHT, allow = footerMount) {
            val world = FakeChatWorld()
            show(world, leakedTurn(MARKUP))
            onNodeWithText("Sim", useUnmergedTree = true).performClick()
            waitForIdle()
            assertEquals(listOf("sendAgain Sim"), world.sent())
        }

    @Test
    fun `B-CHAT-982 in an older turn the options are listed and a tap sends nothing`() =
        kitUiTest(WIDTH, HEIGHT, allow = olderTurnMount) {
            val world = FakeChatWorld()
            val newer: List<TranscriptRow> =
                listOf(footer("m3"), block("m3", "m4", "x4", 0, "Ok."), prompt("m3", "later"))
            show(world, newer + leakedTurn(MARKUP))
            picture("b-chat-982-leaked-question-older-turn")
            for (text in CARD) onNodeWithText(text, useUnmergedTree = true).assertExists()
            assertNone("SQML")
            onNodeWithText("Sim", useUnmergedTree = true).performClick()
            waitForIdle()
            assertEquals(emptyList<String>(), world.sent())
        }

    @Test
    fun `B-CHAT-983 a broken payload stays text`() =
        kitUiTest(WIDTH, HEIGHT, allow = footerMount) {
            show(FakeChatWorld(), leakedTurn(MARKUP.substringBefore("\"options\": [") + "\"options\": ["))
            onNodeWithText("Antes.", useUnmergedTree = true).assertExists()
            val raw = onAllNodesWithText("SQML", substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            assertTrue(raw.isNotEmpty(), "the cut payload must stay the reply's text")
            onNodeWithText("Gravar agora", useUnmergedTree = true).assertDoesNotExist()
        }

    @Test
    fun `B-CHAT-984 an ordinary message with angle brackets or JSON is untouched`() =
        kitUiTest(WIDTH, HEIGHT, allow = footerMount) {
            val text = """Use <div> and [{"label": "x"}] here"""
            show(FakeChatWorld(), listOf(footer("m1"), block("m1", "m2", "x2", 0, text), prompt("m1", "how?")))
            onNodeWithText(text, useUnmergedTree = true).assertExists()
            onNodeWithText("x", useUnmergedTree = true).assertDoesNotExist()
        }

    /** The reply's text part as the engine hands it over: its prose and its markup in two rows of one part. */
    private fun leakedTurn(markup: String): List<TranscriptRow> =
        listOf(
            footer("m1"),
            block("m1", "m2", "x2", MARKUP_START, markup),
            block("m1", "m2", "x2", 0, "Antes."),
            prompt("m1", "grave o GDD"),
        )

    private fun FakeChatWorld.sent(): List<String> = calls.filter { it.startsWith("send") }

    private fun KitUiTest.assertNone(text: String) {
        val nodes = onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(nodes.isEmpty(), "no drawn text may contain $text")
    }

    private fun KitUiTest.show(world: FakeChatWorld, newestFirst: List<TranscriptRow>, density: Density? = null) {
        val rows = newestFirst.toImmutableList()
        val state = ChatUi.loading(Ref).copy(title = "Native chat", phase = ChatPhase.Live, rows = rows)
        val actions = ChatPresenter(world, RecordingNavigator(), Immediate)
        setContent {
            val current = density ?: LocalDensity.current
            CompositionLocalProvider(LocalDensity provides current) {
                KitTheme(
                    platform = DesktopKitPlatform(),
                    appearance = KitAppearance(motion = MotionLevel.Off),
                    stillFrame = true,
                    localeTag = "en",
                ) {
                    CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                        ChatScreen(state, actions, composer)
                    }
                }
            }
        }
        waitForIdle()
    }

    /** Written for a person to look at (the render pull copies `build/renders/`); asserts nothing. */
    private fun KitUiTest.picture(name: String) {
        val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(out, "$name.png"))
    }

    private val out: File = File("build/renders").also(File::mkdirs)

    private val composer =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                KitText("Composer slot", modifier)
            }
        }

    private companion object {
        const val WIDTH = 1024
        const val HEIGHT = 1400
        const val NARROW_DENSITY = 2f
        const val NARROW_WIDTH = 720
        const val NARROW_HEIGHT = 1800
        const val LARGE_TEXT = 1.3f

        /** What the card shows: the header, the question, each option's label and description. */
        val CARD: List<String> = listOf("Gravar GDD", "Posso gravar o GDD?", "Sim", "Gravar agora", "Nao", "Ainda nao")

        /** "Antes." and the blank line after it. */
        const val MARKUP_START = 8

        /** The issue's leaked call: a question tool call typed into the reply as text. */
        const val MARKUP: String =
            "<|SQML| invoke>\n" +
                "<|SQML| parameter name=\"questions\">" +
                "[{\"header\": \"Gravar GDD\", \"question\": \"Posso gravar o GDD?\", \"options\": " +
                "[{\"label\": \"Sim\", \"description\": \"Gravar agora\"}, " +
                "{\"label\": \"Nao\", \"description\": \"Ainda nao\"}]}]\n" +
                "</|SQML| parameter>\n" +
                "</|SQML| invoke>"
    }
}
