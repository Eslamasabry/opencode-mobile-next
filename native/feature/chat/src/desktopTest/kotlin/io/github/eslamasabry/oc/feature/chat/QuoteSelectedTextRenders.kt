package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.feature.chat.composer.BasicComposer
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerUi
import io.github.eslamasabry.oc.feature.chat.presentation.ChatOutside
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.LinkCheck
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted

/**
 * Capture only (nothing asserted): issue 165 on the real chat page with the real message box, 360 dp. The menu with
 * Quote, then the box after it; "Select text" with a passage chosen, then the box, which already held words, after
 * its Quote. Writes PNGs to `build/quote-selected-text` so test runs return them via render-pull.
 */
@OptIn(ExperimentalTestApi::class)
class QuoteSelectedTextRenders {
    private val out: File = File("build/quote-selected-text").also(File::mkdirs)

    init {
        QuoteFlickerProbe.install() // TEMPORARY: removed once the findings are read
    }

    /** Stands for the app's platform side; nothing leaves the test. */
    private val outside =
        object : ChatOutside {
            override fun mask(text: String): String = text

            override fun copy(text: String): Boolean = true

            override fun share(text: String): Boolean = true

            override fun checkLink(url: String): LinkCheck = LinkCheck.Ask("example.com")

            override fun openLink(url: String): Boolean = false
        }

    private val composerActions =
        object : BasicComposerActions {
            override fun draftChanged(text: String) = Unit

            override suspend fun send(text: String) = true

            override suspend fun selectModel(choice: ComposerModel?, variant: String) = true
        }

    private fun host(draft: String) =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                BasicComposer(
                    BasicComposerUi(
                        available = true,
                        sending = false,
                        steers = false,
                        targetKey = "quote",
                        models = ComposerModels(usesDefault = true),
                        filesAvailable = true,
                        draft = DraftFacts(text = draft),
                    ),
                    composerActions,
                    chrome,
                    modifier,
                )
            }
        }

    private fun page(
        dark: Boolean,
        scale: Float,
        draft: String,
        allow: Set<Allow>,
        act: KitUiTest.(shot: (String) -> Unit) -> Unit,
    ) {
        val dir = out
        Locale.setDefault(Locale.forLanguageTag("en"))
        val world = FakeChatWorld()
        world.transcript.value = stateOf(*turn(1, ask = PROMPT, answer = ANSWER).toTypedArray())
        world.title.value = "Quote a message"
        // The menu offers Select text and Quote only where the app can reach the platform (an outside is wired).
        val presenter = ChatPresenter(world, RecordingNavigator(), Immediate, outside = outside)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val states = presenter.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
        val composer = host(draft)
        val tag = "${if (dark) "dark" else "light"}-360-$scale"
        kitUiTest(WIDTH, HEIGHT, allow = allow) {
            setContent {
                val state by states.collectAsState()
                CompositionLocalProvider(LocalDensity provides Density(DENSITY, scale)) {
                    KitTheme(
                        appearance =
                            KitAppearance(
                                mode = if (dark) AppearanceMode.Dark else AppearanceMode.Light,
                                style = Style.Solid,
                                motion = MotionLevel.Off,
                            ),
                        platform = DesktopKitPlatform(),
                        localeTag = "en",
                        stillFrame = true,
                    ) {
                        CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                ChatScreen(state, presenter, composer)
                            }
                        }
                    }
                }
            }
            waitForIdle()
            onNodeWithText(PROMPT, useUnmergedTree = true).performTouchInput { longClick() }
            waitForIdle()
            act { name ->
                waitForIdle()
                val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
                ImageIO.write(image, "png", File(dir, "quote-$name-$tag.png"))
            }
        }
    }

    // Quote puts its chip in the box: the box grows and the transcript makes room above it. KitScreen pads the
    // transcript one frame after it measures the box (onSizeChanged), the kit's owner's to change, not this job's.
    private val chipArrives =
        setOf(
            Allow.jump("kit-screen-bottom", "the quote chip's row joins the box on the person's Quote"),
            Allow.jump("chat-turn-footer", "the transcript makes room for the box the quote chip grew"),
        )

    // Select text shows the person's message in its sheet over the transcript, which still holds it.
    private val sheetShows =
        setOf(Allow.double("Name the longest river", "Select text shows the message in its sheet, on the person's tap"))

    // One look per test: a flicker finding on one page never costs the other pictures.
    private fun menu(dark: Boolean, scale: Float) =
        page(dark, scale, draft = "", allow = chipArrives) { shot ->
            shot("1-menu")
            onNodeWithText("Quote").performClick()
            shot("2-box-after-menu")
        }

    private fun selectText(dark: Boolean, scale: Float) =
        page(dark, scale, draft = "My own words", allow = chipArrives + sheetShows) { shot ->
            onNodeWithText("Select text").performClick()
            waitForIdle()
            val start = PROMPT.indexOf(PASSAGE)
            onNode(selectable).performTextInputSelection(TextRange(start, start + PASSAGE.length))
            shot("3-select-text")
            onNodeWithText("Quote").performClick()
            shot("4-box-after-select")
        }

    @Test
    fun `menu, dark`() = menu(dark = true, scale = 1.0f)

    @Test
    fun `menu, light, large text`() = menu(dark = false, scale = 1.3f)

    @Test
    fun `select text, dark`() = selectText(dark = true, scale = 1.0f)

    @Test
    fun `select text, light, large text`() = selectText(dark = false, scale = 1.3f)

    private val selectable =
        SemanticsMatcher.keyIsDefined(SemanticsActions.SetSelection) and
            (hasTestTag("chat-select-text") or hasAnyAncestor(hasTestTag("chat-select-text")))

    private companion object {
        const val DENSITY = 2.625f
        const val WIDTH = 945 // 360 dp
        const val HEIGHT = 2100 // 800 dp
        const val PROMPT = "Name the longest river and say why it bends"
        const val PASSAGE = "say why it bends"
        const val ANSWER = "The Nile. It bends where hard rock turns the water aside."
    }
}
