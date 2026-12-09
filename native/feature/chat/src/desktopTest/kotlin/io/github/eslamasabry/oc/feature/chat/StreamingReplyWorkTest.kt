package io.github.eslamasabry.oc.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.transcript.state.NewestFirst
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPhase
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatUi
import io.github.eslamasabry.oc.feature.chat.presentation.LiveTurnUi
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.feature.chat.ui.TranscriptProbe
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.FrameMeter
import io.github.eslamasabry.oc.ui.gate.flicker.FlickerMode
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiOptions
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.toPersistentList

/**
 * B-CHAT-181, Rune's habit 'unchanged parts are not rebuilt': what one streamed publish costs the chat screen with 100
 * and with 1,000 settled turns. A publish hands the screen the same settled list and a new newest turn; the rows read
 * through the list per publish must not grow with the settled turns behind it.
 */
@OptIn(ExperimentalTestApi::class)
class StreamingReplyWorkTest {
    private val composerSlot =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                KitText("Composer slot", modifier)
            }
        }

    @Composable
    private fun Root(appearance: KitAppearance, stillFrame: Boolean, content: @Composable () -> Unit) {
        KitTheme(
            platform = DesktopKitPlatform(),
            appearance = appearance,
            localeTag = "en",
            stillFrame = stillFrame,
        ) {
            CompositionLocalProvider(LocalKitRedactor provides Redactor(), content = content)
        }
    }

    /** The rows read through the list in one publish, and (while tracing) who read them. */
    private class Reads {
        var n = 0L
        var tracing = false
        val callers = HashMap<String, Int>()
    }

    /** The whole list, oldest first, counting each row read; [NewestFirst] reads its rows only through [get]. */
    private class CountingRows(
        private val inner: PersistentList<TranscriptRow>,
        private val reads: Reads,
    ) : PersistentList<TranscriptRow> by inner {
        override fun get(index: Int): TranscriptRow {
            reads.n++
            if (reads.tracing) {
                val name = reader(Throwable().stackTrace)
                reads.callers[name] = (reads.callers[name] ?: 0) + 1
            }
            return inner[index]
        }

        /**
         * Who read the row: up to three of the app's own frames (any module), innermost first, past the test, the
         * list view and the item keys; with none, the first frame outside the JDK and Kotlin, marked `ext:`.
         */
        private fun reader(stack: Array<StackTraceElement>): String {
            val own =
                stack
                    .filter {
                        it.className.startsWith("io.github.eslamasabry.oc.") &&
                            "StreamingReplyWorkTest" !in it.className &&
                            !it.className.endsWith(".NewestFirst") &&
                            !it.className.endsWith("TranscriptRowFacts\$ItemKeys")
                    }.take(3)
            if (own.isNotEmpty()) return own.joinToString(" < ") { it.short() }
            // The app's own frames left here are the skipped ones (the test, the list view, the keys).
            val inside = listOf("java.", "kotlin.", "jdk.", "io.github.eslamasabry.oc.")
            val ext = stack.firstOrNull { frame -> inside.none { frame.className.startsWith(it) } }
            return "ext:" + (ext?.short() ?: "unknown")
        }

        private fun StackTraceElement.short(): String = "${className.substringAfterLast('.')}.$methodName:$lineNumber"
    }

    /** What one publish cost: rows read, recomposed scopes, time, bytes and settled rows rebuilt. */
    private class Publish(val reads: Long, val scopes: Int, val ns: Long, val bytes: Long, val rebuilt: Int)

    /** What the publishes cost (warm-up included; the figures leave it out) and, while tracing, who read the rows. */
    private class Run(val turns: Int, publishes: List<Publish>, val callers: Map<String, Int>) {
        private val kept = publishes.drop(WARM_UP)

        val readsMax: Long
            get() = kept.maxOf { it.reads }

        fun line(): String {
            val s = kept.map { it.scopes }.sorted()
            return "t$turns readsMax=$readsMax readsMean=${kept.map { it.reads }.average().fmt()} " +
                "scopesMedian=${s[s.size / 2]} scopesMax=${s.last()} " +
                "settledRowsRebuiltMean=${kept.map { it.rebuilt }.average().fmt()} " +
                "allocKbMean=${(kept.map { it.bytes }.average() / KB).fmt()} " +
                "usMean=${(kept.map { it.ns }.average() / US).fmt()}"
        }

        fun topCallers(): String =
            callers.entries.sortedByDescending { it.value }.take(5).joinToString { "${it.key}=${it.value}" }

        private fun Double.fmt(): String = String.format(Locale.ROOT, "%.1f", this)
    }

    /** The list one publish hands over: the same [settled] instance, then the newest turn with [n] streamed words. */
    private fun rowsAt(settled: PersistentList<TranscriptRow>, n: Int, reads: Reads): ImmutableList<TranscriptRow> =
        NewestFirst(
            CountingRows(
                settled.addAll(
                    listOf(
                        prompt("live", "Write the long reply."),
                        block("live", "a-live", "p-live", 0, "Streamed reply " + "word ".repeat(n), live = true),
                    ),
                ),
                reads,
            ),
            settled,
        )

    private fun ui(rows: ImmutableList<TranscriptRow>) =
        ChatUi.loading(Ref).copy(
            title = "Native chat",
            phase = ChatPhase.Live,
            rows = rows,
            newestRowKey = rows.first().key,
            live = LiveTurnUi(stopping = false),
        )

    private fun allocated(): Long =
        (ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)?.currentThreadAllocatedBytes ?: -1L

    /** The screen as the test left it, for a person to look at (build/renders, pulled after the check run). */
    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    private fun measure(turns: Int, trace: Boolean): Run {
        val settled = (1..turns).flatMap { turn(it) }.toPersistentList()
        val reads = Reads()
        val publishes = ArrayList<Publish>()
        kitUiTest(360, 780, options = KitUiOptions(mode = FlickerMode.Report, timeout = 10.minutes)) {
            mainClock.autoAdvance = false
            val meter = FrameMeter.attach(this)
            val actions = ChatPresenter(FakeChatWorld(), RecordingNavigator(), Immediate)
            var state by mutableStateOf(ui(rowsAt(settled, 0, reads)))
            try {
                setContent {
                    Root(KitAppearance(motion = MotionLevel.Off), stillFrame = true) {
                        ChatScreen(state, actions, composerSlot)
                    }
                }
                meter.settle()
                TranscriptProbe.on = true
                for (n in 1..PUBLISHES) {
                    reads.n = 0
                    reads.tracing = trace && n in TRACED
                    TranscriptProbe.rows.clear()
                    val a0 = allocated()
                    val t0 = System.nanoTime()
                    state = ui(rowsAt(settled, n, reads))
                    // Three frames: the engine publishes at most every 50 ms.
                    val scopes = (1..3).sumOf { meter.frame().scopes }
                    val ns = System.nanoTime() - t0
                    val bytes = allocated() - a0
                    val rebuilt =
                        TranscriptProbe.rows
                            .filterKeys { it != "prompt:live" && !it.startsWith("b:a-live/") }
                            .values
                            .sum()
                    publishes += Publish(reads.n, scopes, ns, bytes, rebuilt)
                }
                onNodeWithText("Streamed reply", substring = true, useUnmergedTree = true).assertExists()
                if (turns == 1_000) savePicture("b-chat-181-streaming")
            } finally {
                TranscriptProbe.on = false
                meter.close()
            }
        }
        return Run(turns, publishes, reads.callers)
    }

    @Test
    fun `B-CHAT-181 a streamed word reads no more rows with 1,000 settled turns than with 100`() {
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("en"))
            val short = measure(100, false)
            val long = measure(1_000, true)
            val line = "CHAT_STREAM_WORK " + short.line() + " | " + long.line()
            println(line)
            File("build/renders/b-chat-181-work.txt").apply { parentFile.mkdirs() }.writeText(line + "\n")
            assertTrue(
                long.readsMax <= short.readsMax + 20,
                "rows read per publish: 1000 turns max ${long.readsMax} vs 100 turns max ${short.readsMax}; " +
                    "callers ${long.topCallers()}; $line",
            )
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    private companion object {
        const val PUBLISHES = 120
        const val WARM_UP = 10

        /** Traced publishes: measured ones (after the warm-up), so the trace names who reads in the counted runs. */
        val TRACED = WARM_UP + 1..WARM_UP + 5
        const val KB = 1024.0
        const val US = 1_000.0
    }
}
