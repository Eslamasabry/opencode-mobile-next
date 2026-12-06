package io.github.eslamasabry.oc.feature.chat.rb.o42

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.feature.chat.FakeChatWorld
import io.github.eslamasabry.oc.feature.chat.Immediate
import io.github.eslamasabry.oc.feature.chat.RecordingNavigator
import io.github.eslamasabry.oc.feature.chat.presentation.ChatActions
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.TimelineUi
import io.github.eslamasabry.oc.feature.chat.presentation.TimelineEntryUi
import io.github.eslamasabry.oc.feature.chat.ui.ChatTimelineSheet
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.FlickerFailure
import io.github.eslamasabry.oc.ui.gate.flicker.FrameRecorder
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.RecordedFrame
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.row.KitRow
import io.github.eslamasabry.oc.ui.kit.row.KitRowTrailing
import io.github.eslamasabry.oc.ui.kit.foundation.KitLineAction
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kitchat.code.KitStandaloneRedaction
import kotlinx.collections.immutable.persistentListOf
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TimelineScreenTest {
    @Test fun `C03 timeline fork is a separate glyph target and never also jumps`() = diagKitUiTest("orig") { times ->
        val selections = mutableListOf<Pair<String, Boolean>>()
        val presenter = ChatPresenter(FakeChatWorld(), RecordingNavigator(), Immediate)
        val actions = object : ChatActions by presenter {
            override fun timelineSelect(messageId: String, fork: Boolean) { selections += messageId to fork }
        }
        setContent {
            KitTheme(platform = DesktopKitPlatform(), appearance = KitAppearance(motion = MotionLevel.Off)) {
                KitStandaloneRedaction {
                    KitSheetHost {
                        ChatTimelineSheet(TimelineUi("", persistentListOf(TimelineEntryUi("prompt", "row", true, "Fix checkout", null, true)), false, false, null), actions)
                    }
                }
            }
        }
        times += mainClock.currentTime
        // KitRow reads as one node; the fork glyph is its own target under it (clicked where it is drawn).
        onNodeWithTag("timeline-fork-prompt", useUnmergedTree = true).performClick()
        times += mainClock.currentTime
        assertEquals(listOf("prompt" to true), selections)
        // The glyph forks at once: no menu or second step opens.
        onNodeWithTag("kit-menu").assertDoesNotExist()
        onNodeWithTag("timeline-row-prompt").performClick()
        times += mainClock.currentTime
        assertEquals(listOf("prompt" to true, "prompt" to false), selections)
    }

    @Test fun `C03 kit row disables its glyph action with the row`() = kitUiTest {
        var calls = 0
        setContent {
            KitTheme(platform = DesktopKitPlatform()) {
                KitRow(
                    "Fix checkout", enabled = false, disabledReason = "Conversation changed",
                    trailing = KitRowTrailing.IconAction(KitLineAction("Fork from this prompt", { calls++ }, icon = KitIcons.branch)),
                )
            }
        }
        onNodeWithContentDescription("Fork from this prompt").assertIsNotEnabled().performClick()
        assertEquals(0, calls)
    }

    @Test fun `C03 timeline filters before the search announcement settles`() = kitUiTest {
        val queries = mutableListOf<String>()
        val presenter = ChatPresenter(FakeChatWorld(), RecordingNavigator(), Immediate)
        val actions = object : ChatActions by presenter {
            override fun timelineQuery(query: String) { queries += query }
        }
        setContent {
            KitTheme(platform = DesktopKitPlatform(), appearance = KitAppearance(motion = MotionLevel.Off)) {
                KitStandaloneRedaction {
                    KitSheetHost {
                        ChatTimelineSheet(TimelineUi("", persistentListOf(), false, false, null), actions)
                    }
                }
            }
        }
        mainClock.autoAdvance = false
        onNodeWithTag("kit-search-field").performTextInput("checkout")
        waitForIdle()
        assertEquals(listOf("checkout"), queries)
    }

    @Test fun `C03 kit row permits the timeline's two line preview at normal text size`() = kitUiTest {
        val title = "A long message preview that needs more than one line in this narrow timeline"
        setContent {
            KitTheme(platform = DesktopKitPlatform()) {
                Column(Modifier.width(240.dp)) {
                    // A short title is one line; a long one wraps to two (every row may, since audit 2: a row title
                    // never ends in "…" while a second line fits), and the timeline asks for two by name.
                    KitRow("Short", Modifier.testTag("one-line"))
                    KitRow(title, Modifier.testTag("two-lines"), titleMaxLines = 2)
                }
            }
        }
        fun titleHeight(tag: String) = onNode(hasTestTag("kit-row-title") and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.height
        assertTrue(titleHeight("two-lines") > titleHeight("one-line"))
    }

    @Test fun `C03 fork glyph does not flicker after an earlier scene`() {
        val savedLocale = Locale.getDefault()
        try {
            // Earlier tests in the same JVM may leave an Arabic locale and a recent kit press recorded.
            Locale.setDefault(Locale.forLanguageTag("ar"))
            diagKitUiTest("pre") { _ ->
                setContent {
                    KitTheme(platform = DesktopKitPlatform()) {
                        KitSheetHost {
                            KitRow("Earlier row", onClick = {})
                        }
                    }
                }
                onNodeWithText("Earlier row").performClick()
            }
            diagKitUiTest("post") { times ->
                val selections = mutableListOf<Pair<String, Boolean>>()
                val presenter = ChatPresenter(FakeChatWorld(), RecordingNavigator(), Immediate)
                val actions = object : ChatActions by presenter {
                    override fun timelineSelect(messageId: String, fork: Boolean) {
                        selections += messageId to fork
                    }
                }
                val entry = TimelineEntryUi("prompt", "row", true, "Fix checkout", null, true)
                val timeline = TimelineUi("", persistentListOf(entry), false, false, null)
                setContent {
                    KitTheme(
                        platform = DesktopKitPlatform(),
                        appearance = KitAppearance(motion = MotionLevel.Off),
                    ) {
                        KitStandaloneRedaction {
                            KitSheetHost {
                                ChatTimelineSheet(timeline, actions)
                            }
                        }
                    }
                }
                times += mainClock.currentTime
                onNodeWithTag("timeline-fork-prompt", useUnmergedTree = true).performClick()
                times += mainClock.currentTime
                assertEquals(listOf("prompt" to true), selections)
                onNodeWithTag("kit-menu").assertDoesNotExist()
                onNodeWithTag("timeline-row-prompt").performClick()
                times += mainClock.currentTime
                assertEquals(listOf("prompt" to true, "prompt" to false), selections)
            }
        } finally {
            Locale.setDefault(savedLocale)
        }
    }

    private fun diagKitUiTest(tag: String, block: suspend KitUiTest.(MutableList<Long>) -> Unit) {
        val order = ++callOrder
        val loc = Locale.getDefault().toLanguageTag()
        val times = mutableListOf<Long>()
        var captured: List<RecordedFrame> = emptyList()
        try {
            kitUiTest {
                try {
                    block(times)
                } finally {
                    captured = readFrames(this)
                }
            }
            if (tag == "orig") {
                origNote = "orig[$loc] N=${captured.size} t=${times.joinToString("/")} ${forkTrace(captured)}"
            }
        } catch (e: FlickerFailure) {
            val f = e.findings.first()
            val trace = forkTrace(captured, f.label)
            val t = times.joinToString("/")
            val msg = "#$order $tag[$loc] N=${captured.size} t=$t ${f.rule}@${f.frame} $trace | $origNote"
            throw AssertionError(msg, e)
        }
    }

    private fun readFrames(test: KitUiTest): List<RecordedFrame> =
        runCatching {
            val recField = KitUiTest::class.java.getDeclaredField("recorder").apply { isAccessible = true }
            val rec = recField.get(test) as? FrameRecorder ?: return emptyList()
            val fField = FrameRecorder::class.java.getDeclaredField("frames").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (fField.get(rec) as List<RecordedFrame>).toList()
        }.getOrDefault(emptyList())

    private fun forkTrace(frames: List<RecordedFrame>, target: String? = null): String {
        val byId = LinkedHashMap<String, MutableList<Int>>()
        frames.forEach { fr ->
            fr.nodes.forEach { n ->
                val hit =
                    (target != null && n.label == target) ||
                        n.tag == "timeline-fork-prompt" ||
                        "Fork" in n.label ||
                        "فرع" in n.label
                if (hit) {
                    val kind = if (n.isText) "T" else "F"
                    val shortTag = if (n.tag == "timeline-fork-prompt") "fork" else (n.tag ?: "-")
                    val key = "${n.id}$kind($shortTag)@${n.box.left.toInt()},${n.box.top.toInt()}"
                    byId.getOrPut(key) { mutableListOf() }.add(fr.index)
                }
            }
        }
        return byId.entries.joinToString(",") { (k, fs) -> "$k:${fs.first()}..${fs.last()}(${fs.size})" }
    }

    private companion object {
        var callOrder = 0
        var origNote = "none"
    }
}
