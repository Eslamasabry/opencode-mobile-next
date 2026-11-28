package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.engine.transcript.state.NoticeKind
import io.github.eslamasabry.oc.engine.transcript.state.WorkState
import io.github.eslamasabry.oc.feature.chat.ui.ChatListWords
import io.github.eslamasabry.oc.feature.chat.ui.ChatTranscriptList
import io.github.eslamasabry.oc.feature.chat.ui.ChatTranscriptWords
import io.github.eslamasabry.oc.feature.chat.world.PendingFile
import io.github.eslamasabry.oc.feature.chat.world.PendingSend
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.code.KitStandaloneRedaction
import io.github.eslamasabry.oc.ui.kitchat.stream.KitMotionLevel
import io.github.eslamasabry.oc.ui.kitchat.stream.rememberRevealRegistry
import io.github.eslamasabry.oc.ui.kitchat.transcript.rememberTranscriptListState
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.collections.immutable.persistentListOf

private val transcriptWords =
    object : ChatTranscriptWords {
        override val jumpToLatest: String = "Jump to latest"

        override fun workLine(calls: Int, failed: Int, state: WorkState): String = "$calls steps"

        override fun notice(kind: NoticeKind): String = "Notice"

        override fun footer(failed: Boolean): String = "More"

        override fun thought(firstLine: String): String = firstLine
    }

private val heldListWords =
    ChatListWords(
        messageActions = "Message actions",
        working = "Working",
        stopping = "Stopping",
        sending = "Sending",
        notSent = "Not sent",
        unconfirmed = "Not confirmed",
        tryAgain = "Try again",
        sendFailure = { "Not connected to the server right now." },
    )

/** The same words with the reason a server gives when it refuses a message. */
private val refusedListWords =
    ChatListWords(
        messageActions = "Message actions",
        working = "Working",
        stopping = "Stopping",
        sending = "Sending",
        notSent = "Not sent",
        unconfirmed = "Not confirmed",
        tryAgain = "Try again",
        sendFailure = { "The server refused the message." },
    )

private const val MESSAGE = "Please run the checkout suite and post the failing trace."
private val FILES = listOf(PendingFile("trace-log.txt", "text/plain", null))

/**
 * B-500 360 dp renders (light & dark, text 1.0 & 1.3) of the offline outbox bubble: before (a failed offline send) and
 * after (held for the connection), and each state the held message can show: waiting for an undo, saved with
 * automatic sending off, delivery unconfirmed (alone, and with the question its Send again asks first), and an
 * online refusal. Plus visible copy and action checks. Writes PNGs to
 * `native/feature/chat/build/renders/offline-outbox-keep-message/`.
 */
@OptIn(ExperimentalTestApi::class)
class OfflineOutboxRenders {
    private val out: File = File("build/renders/offline-outbox-keep-message").also(File::mkdirs)

    /** What a tap on the bubble's actions named; -1 when none. */
    private class Taps(var sent: Long = -1L, var cancelled: Long = -1L)

    /** One picture: the bubble, the name its file carries, its words, and where its taps are noted. */
    private class Scene(
        val bubble: PendingSend,
        val state: String,
        val words: ChatListWords = heldListWords,
        val taps: Taps? = null,
    )

    private fun bubble(localId: Long, state: PendingState, failure: Failure? = null): PendingSend =
        PendingSend(localId = localId, text = MESSAGE, state = state, failure = failure, files = FILES)

    private val before =
        Scene(bubble(1L, PendingState.Failed, Failure.Network(NetworkWhy.Offline)), "before")

    private val after = Scene(bubble(2L, PendingState.WaitingForConnection), "after")

    private val undo = Scene(bubble(3L, PendingState.WaitingForUndo), "undo")

    private val savedOff = Scene(bubble(4L, PendingState.SavedAutomaticOff), "saved-off")

    /** What a restart shows for a send that may have arrived: no record the waiting-sends page could resend. */
    private val unconfirmed = Scene(bubble(5L, PendingState.Unconfirmed), "unconfirmed")

    private val refused =
        Scene(bubble(6L, PendingState.Failed, Failure.Rejected(status = 400)), "refused", refusedListWords)

    private val themes = listOf(AppearanceMode.Light, AppearanceMode.Dark)
    private val scales = listOf(1.0f, 1.3f)

    private fun fileName(state: String, mode: AppearanceMode, scale: Float): String =
        "$state-360-${mode.name.lowercase()}-t${(scale * 10).toInt()}.png"

    private fun render(scene: Scene, mode: AppearanceMode, scale: Float, check: ComposeUiTest.() -> Unit = {}) {
        Locale.setDefault(Locale.forLanguageTag("en"))
        kitUiTest(945, 900) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2.625f, scale)) {
                    KitTheme(
                        appearance =
                            KitAppearance(
                                mode = mode,
                                style = Style.Solid,
                                motion = MotionLevel.Off,
                            ),
                        platform = DesktopKitPlatform(),
                        localeTag = "en",
                        stillFrame = true,
                    ) {
                        Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                            // The screen's dialog host: the bubble's Send again asks through a kit dialog.
                            KitSheetHost(Modifier.fillMaxSize()) {
                                KitStandaloneRedaction {
                                    ChatTranscriptList(
                                        rows = stateOf().rows,
                                        live = null,
                                        pending = persistentListOf(scene.bubble),
                                        words = transcriptWords,
                                        listWords = scene.words,
                                        list = rememberTranscriptListState(),
                                        reveal = rememberRevealRegistry(),
                                        motion = KitMotionLevel.Off,
                                        onOpenMenu = null,
                                        onRetrySend = { scene.taps?.sent = it },
                                        onCancelWaiting = { scene.taps?.cancelled = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(500)
            waitForIdle()
            ImageIO.write(
                onRoot().captureToImage().toAwtImage(),
                "png",
                File(out, fileName(scene.state, mode, scale)),
            )
            check()
        }
    }

    @Test
    fun `B-500 offline outbox before and after renders at 360dp`() {
        for (mode in themes) {
            for (scale in scales) {
                render(before, mode, scale)
                val taps = Taps()
                render(Scene(after.bubble, "after", taps = taps), mode, scale) {
                    onNodeWithText("Waiting for connection — sends when back online").assertIsDisplayed()
                    onNodeWithText("Cancel").assertIsDisplayed().performClick()
                    assertEquals(2L, taps.cancelled, "Cancel names this very message")
                }
            }
        }
    }

    @Test
    fun `B-500 held message states render at 360dp`() {
        for (mode in themes) {
            for (scale in scales) {
                val undoTaps = Taps()
                render(Scene(undo.bubble, "undo", taps = undoTaps), mode, scale) {
                    onNodeWithText("Waiting for undo to finish").assertIsDisplayed()
                    onNodeWithText("Cancel").assertIsDisplayed().performClick()
                    assertEquals(3L, undoTaps.cancelled, "Cancel names this very message")
                }
                val savedTaps = Taps()
                render(Scene(savedOff.bubble, "saved-off", taps = savedTaps), mode, scale) {
                    onNodeWithText("Saved · automatic sending is off").assertIsDisplayed()
                    onNodeWithText("Cancel").assertIsDisplayed()
                    onNodeWithText("Send now").assertIsDisplayed().performClick()
                    assertEquals(4L, savedTaps.sent, "Send now asks for this very message")
                }
                render(unconfirmed, mode, scale) {
                    onNodeWithText("We couldn't confirm your message arrived.").assertIsDisplayed()
                    onNodeWithText("Send again").assertIsDisplayed().performClick()
                    waitForIdle()
                    onNodeWithText("It may already have reached OpenCode. Sending again can duplicate it.")
                        .assertExists()
                    ImageIO.write(
                        onRoot().captureToImage().toAwtImage(),
                        "png",
                        File(out, fileName("unconfirmed-send-again", mode, scale)),
                    )
                }
                render(refused, mode, scale) {
                    onNodeWithText("Not sent").assertIsDisplayed()
                    onNodeWithText("The server refused the message.").assertIsDisplayed()
                    onNodeWithText("Try again").assertIsDisplayed()
                }
            }
        }
    }
}
