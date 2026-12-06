package io.github.eslamasabry.oc.feature.chat.rb.o42

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.LayoutDirection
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
            Locale.setDefault(Locale.forLanguageTag("en"))
            val el = probeForkScene("EL", localeTag = null, dirOverride = null)
            val er = probeForkScene("ER", localeTag = null, dirOverride = LayoutDirection.Rtl)
            val ea = probeForkScene("EA", localeTag = "ar", dirOverride = null)
            val el1 = probeClick1Only("Fork from this prompt")
            Locale.setDefault(Locale.forLanguageTag("ar"))
            val al = probeForkScene("AL", localeTag = null, dirOverride = LayoutDirection.Ltr)
            val ar = probeForkScene("AR", localeTag = null, dirOverride = null)
            val ar1 = probeClick1Only("إنشاء فرع من هذا الطلب")
            throw AssertionError("$origNote | $el | $er | $ea | $al | $ar | c1:$el1/$ar1")
        } finally {
            Locale.setDefault(savedLocale)
        }
    }

    private fun probeClick1Only(label: String): String {
        var found = "none"
        try {
            kitUiTest {
                val presenter = ChatPresenter(FakeChatWorld(), RecordingNavigator(), Immediate)
                val entry = TimelineEntryUi("prompt", "row", true, "Fix checkout", null, true)
                val timeline = TimelineUi("", persistentListOf(entry), false, false, null)
                setContent {
                    KitTheme(
                        platform = DesktopKitPlatform(),
                        appearance = KitAppearance(motion = MotionLevel.Off),
                    ) {
                        KitStandaloneRedaction {
                            KitSheetHost {
                                ChatTimelineSheet(timeline, presenter)
                            }
                        }
                    }
                }
                onNodeWithTag("timeline-fork-prompt", useUnmergedTree = true).performClick()
                val nodes = onAllNodes(hasText(label), useUnmergedTree = true).fetchSemanticsNodes()
                found =
                    if (nodes.isEmpty()) "0"
                    else {
                        val b = nodes.first().boundsInWindow
                        "${nodes.size}@${b.left.toInt()},${b.top.toInt()}"
                    }
            }
        } catch (_: FlickerFailure) {
            // Keep found value from click-1 probe.
        }
        return found
    }

    private fun probeForkScene(tag: String, localeTag: String?, dirOverride: LayoutDirection?): String {
        val times = mutableListOf<Long>()
        var captured: List<RecordedFrame> = emptyList()
        var status = "P"
        try {
            kitUiTest {
                try {
                    runForkScene(times, localeTag, dirOverride)
                } finally {
                    captured = readFrames(this)
                }
            }
        } catch (e: FlickerFailure) {
            val f = e.findings.first()
            status = "F(${f.rule}@${f.frame})"
        }
        return "$tag:$status/${transientTrace(captured)}"
    }

    private fun KitUiTest.runForkScene(
        times: MutableList<Long>,
        localeTag: String?,
        dirOverride: LayoutDirection?,
    ) {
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
            val body: @Composable () -> Unit = {
                KitStandaloneRedaction {
                    KitSheetHost {
                        ChatTimelineSheet(timeline, actions)
                    }
                }
            }
            val themed: @Composable () -> Unit = {
                if (dirOverride != null) {
                    CompositionLocalProvider(LocalLayoutDirection provides dirOverride, content = body)
                } else {
                    body()
                }
            }
            if (localeTag != null) {
                KitTheme(
                    platform = DesktopKitPlatform(),
                    appearance = KitAppearance(motion = MotionLevel.Off),
                    localeTag = localeTag,
                    content = themed,
                )
            } else {
                KitTheme(
                    platform = DesktopKitPlatform(),
                    appearance = KitAppearance(motion = MotionLevel.Off),
                    content = themed,
                )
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

    private fun diagKitUiTest(tag: String, block: suspend KitUiTest.(MutableList<Long>) -> Unit) {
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
                origNote = "O[$loc]:P/${transientTrace(captured)}"
            }
        } catch (e: FlickerFailure) {
            val f = e.findings.first()
            origNote = "O[$loc]:F(${f.rule}@${f.frame})/${transientTrace(captured)}"
            throw AssertionError(origNote, e)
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

    private fun transientTrace(frames: List<RecordedFrame>): String {
        val byId = LinkedHashMap<Int, Pair<Boolean, MutableList<Int>>>()
        frames.forEach { fr ->
            fr.nodes.forEach { n ->
                byId.getOrPut(n.id) { n.isText to mutableListOf() }.second.add(fr.index)
            }
        }
        val trans = byId.entries.filter { (_, p) -> p.second.size < frames.size }
        if (trans.isEmpty()) return "none"
        return trans.joinToString(",") { (_, p) ->
            val kind = if (p.first) "T" else "F"
            "$kind:${p.second.first()}..${p.second.last()}(${p.second.size})"
        }
    }

    private companion object {
        var origNote = "O:notrun"
    }
}
