package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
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

/**
 * B-500 360 dp renders (light & dark, text 1.0 & 1.3) of the offline outbox bubble: before (a failed offline send) and
 * after (held for the connection), and each state the held message can show: waiting for an undo, saved with
 * automatic sending off, delivery unconfirmed, and an online refusal. Plus visible copy and action checks. Writes
 * PNGs to `native/feature/chat/build/renders/offline-outbox-keep-message/`.
 */
@OptIn(ExperimentalTestApi::class)
class OfflineOutboxRenders {
    private val out: File = File("build/renders/offline-outbox-keep-message").also(File::mkdirs)

    private object Words : ChatTranscriptWords {
        override val jumpToLatest: String = "Jump to latest"

        override fun workLine(calls: Int, failed: Int, state: WorkState): String = "$calls steps"

        override fun notice(kind: NoticeKind): String = "Notice"

        override fun footer(failed: Boolean): String = "More"

        override fun thought(firstLine: String): String = firstLine
    }

    private val listWords =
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
    private val refusedWords =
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

    private val words = "Please run the checkout suite and post the failing trace."
    private val files = listOf(PendingFile("trace-log.txt", "text/plain", null))

    private val beforeBubble =
        PendingSend(
            localId = 1L,
            text = words,
            state = PendingState.Failed,
            failure = Failure.Network(NetworkWhy.Offline),
            files = files,
        )

    private val afterBubble =
        PendingSend(
            localId = 2L,
            text = words,
            state = PendingState.WaitingForConnection,
            files = files,
        )

    private val undoBubble = PendingSend(localId = 3L, text = words, state = PendingState.WaitingForUndo, files = files)

    private val savedBubble =
        PendingSend(localId = 4L, text = words, state = PendingState.SavedAutomaticOff, files = files)

    /** What a restart shows for a send that may have arrived: no record the waiting-sends page could resend. */
    private val unconfirmedBubble =
        PendingSend(localId = 5L, text = words, state = PendingState.Unconfirmed, files = files)

    private val refusedBubble =
        PendingSend(
            localId = 6L,
            text = words,
            state = PendingState.Failed,
            failure = Failure.Rejected(status = 400),
            files = files,
        )

    private fun render(
        bubble: PendingSend,
        mode: AppearanceMode,
        scale: Float,
        fileName: String,
        words: ChatListWords = listWords,
        tapped: MutableLong? = null,
        cancelled: MutableLong? = null,
        check: SemanticsNodeInteractionsProvider.() -> Unit = {},
    ) {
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
                            KitStandaloneRedaction {
                                ChatTranscriptList(
                                    rows = stateOf().rows,
                                    live = null,
                                    pending = persistentListOf(bubble),
                                    words = Words,
                                    listWords = words,
                                    list = rememberTranscriptListState(),
                                    reveal = rememberRevealRegistry(),
                                    motion = KitMotionLevel.Off,
                                    onOpenMenu = null,
                                    onRetrySend = { tapped?.value = it },
                                    onCancelWaiting = { cancelled?.value = it },
                                )
                            }
                        }
                    }
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(500)
            waitForIdle()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, fileName))
            check()
        }
    }

    private class MutableLong(var value: Long = -1L)

    private val themes = listOf(AppearanceMode.Light, AppearanceMode.Dark)
    private val scales = listOf(1.0f, 1.3f)

    private fun name(state: String, mode: AppearanceMode, scale: Float): String =
        "$state-360-${mode.name.lowercase()}-t${(scale * 10).toInt()}.png"

    @Test
    fun `B-500 offline outbox before and after renders at 360dp`() {
        for (mode in themes) {
            for (scale in scales) {
                render(beforeBubble, mode, scale, name("before", mode, scale))
                val cancelled = MutableLong()
                render(afterBubble, mode, scale, name("after", mode, scale), cancelled = cancelled) {
                    onNodeWithText("Waiting for connection — sends when back online").assertIsDisplayed()
                    onNodeWithText("Cancel").assertIsDisplayed().performClick()
                    assertEquals(2L, cancelled.value, "Cancel names this very message")
                }
            }
        }
    }

    @Test
    fun `B-500 held message states render at 360dp`() {
        for (mode in themes) {
            for (scale in scales) {
                val cancelled = MutableLong()
                render(undoBubble, mode, scale, name("undo", mode, scale), cancelled = cancelled) {
                    onNodeWithText("Waiting for undo to finish").assertIsDisplayed()
                    onNodeWithText("Cancel").assertIsDisplayed().performClick()
                    assertEquals(3L, cancelled.value)
                }
                val sentNow = MutableLong()
                render(savedBubble, mode, scale, name("saved-off", mode, scale), tapped = sentNow) {
                    onNodeWithText("Saved · automatic sending is off").assertIsDisplayed()
                    onNodeWithText("Cancel").assertIsDisplayed()
                    onNodeWithText("Send now").assertIsDisplayed().performClick()
                    assertEquals(4L, sentNow.value, "Send now asks for this very message")
                }
                render(unconfirmedBubble, mode, scale, name("unconfirmed", mode, scale)) {
                    onNodeWithText("We couldn't confirm your message arrived.").assertIsDisplayed()
                    onNodeWithText("Send again").assertIsDisplayed().performClick()
                    waitForIdle()
                    onNodeWithText("It may already have reached OpenCode. Sending again can duplicate it.")
                        .assertExists()
                }
                render(refusedBubble, mode, scale, name("refused", mode, scale), words = refusedWords) {
                    onNodeWithText("Not sent").assertIsDisplayed()
                    onNodeWithText("The server refused the message.").assertIsDisplayed()
                    onNodeWithText("Try again").assertIsDisplayed()
                }
            }
        }
    }
}
