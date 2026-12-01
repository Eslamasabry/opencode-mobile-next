package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.feature.chat.composer.BasicComposer
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.InsertRequest
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerUi
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import kotlin.test.Test
import kotlin.test.assertEquals

/** Issue 165: a quote from the chat joins the words already in the message box; it never replaces them. */
@OptIn(ExperimentalTestApi::class)
class ComposerQuoteInsertTest {
    private class Actions : BasicComposerActions {
        val drafts = mutableListOf<String>()

        override fun draftChanged(text: String) {
            drafts += text
        }

        override suspend fun send(text: String): Boolean = true

        override suspend fun selectModel(choice: ComposerModel?, variant: String): Boolean = true
    }

    /** A message box holding [draft] while the chat offers [quote] as a quote. */
    private class Scene(draft: String, quote: String) {
        val actions = Actions()
        var pending by mutableStateOf<InsertRequest?>(InsertRequest(7, quote, quote = true))
        val chrome =
            ComposerChrome(
                { false },
                { false },
                {},
                { pending },
                { id -> if (pending?.id == id) pending = null },
                { null },
                {},
                {},
                { false },
            )
        val ui =
            BasicComposerUi(
                available = true,
                sending = false,
                steers = false,
                targetKey = "p/s",
                models = ComposerModels(usesDefault = true),
                filesAvailable = true,
                draft = DraftFacts(text = draft),
            )
    }

    private fun KitUiTest.show(box: Scene) {
        setContent {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(motion = MotionLevel.Off),
                stillFrame = true,
                localeTag = "en",
            ) {
                Box(Modifier.width(380.dp)) { BasicComposer(box.ui, box.actions, box.chrome) }
            }
        }
        waitForIdle()
        assertEquals(null, box.pending, "the quote was taken once")
    }

    @Test
    fun `B-165-002 a quote lands after the words already in the box, as a Markdown quote`() =
        kitUiTest {
            val box = Scene(draft = "my words", quote = "the docs\nsay so")
            show(box)
            assertEquals("my words\n\n> the docs\n> say so\n\n", box.actions.drafts.last())
        }

    @Test
    fun `B-165-001 a quote into an empty box is the quote and room to type below it`() =
        kitUiTest {
            val box = Scene(draft = "", quote = "the docs")
            show(box)
            assertEquals("> the docs\n\n", box.actions.drafts.last())
        }
}
