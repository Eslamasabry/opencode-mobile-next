package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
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
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * B-641: on a 360 x 800 dp phone at text size 1.3, a prompt's message menu (every action, Quote included) never draws
 * its last row, Delete message, sliced in half at the menu's edge. The real chat page and message box, as on the phone.
 */
@OptIn(ExperimentalTestApi::class)
class MessageMenuFitTest {
    private val outside =
        object : ChatOutside {
            override fun mask(text: String): String = text

            override fun copy(text: String): Boolean = true

            override fun share(text: String): Boolean = true

            override fun checkLink(url: String): LinkCheck = LinkCheck.Ask("example.com")

            override fun openLink(url: String): Boolean = false
        }

    private val composer =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                BasicComposer(
                    BasicComposerUi(
                        available = true,
                        sending = false,
                        steers = false,
                        targetKey = "fit",
                        models = ComposerModels(usesDefault = true),
                        filesAvailable = true,
                    ),
                    object : BasicComposerActions {
                        override fun draftChanged(text: String) = Unit

                        override suspend fun send(text: String) = true

                        override suspend fun selectModel(choice: ComposerModel?, variant: String) = true
                    },
                    chrome,
                    modifier,
                )
            }
        }

    @Test
    fun `B-641 Delete message is never sliced at 360 dp and text 1_3`() =
        kitUiTest(WIDTH, HEIGHT) {
            val world = FakeChatWorld()
            world.transcript.value = stateOf(*turn(1, ask = PROMPT, answer = ANSWER).toTypedArray())
            world.title.value = "Quote a message"
            val presenter = ChatPresenter(world, RecordingNavigator(), Immediate, outside = outside)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = presenter.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                CompositionLocalProvider(LocalDensity provides Density(DENSITY, TEXT_SCALE)) {
                    KitTheme(
                        appearance =
                            KitAppearance(mode = AppearanceMode.Light, style = Style.Solid, motion = MotionLevel.Off),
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
            // The panel's box on screen, and the row's own box unclipped (boundsInRoot is clipped by the panel, so a
            // sliced row would read as whole).
            val panel = onNodeWithTag("kit-menu", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val row = onNodeWithText("Delete message", useUnmergedTree = true).fetchSemanticsNode()
            val top = row.positionInRoot.y
            val bottom = top + row.size.height
            val menu = "${panel.top}..${panel.bottom}"
            assertTrue(
                top >= panel.top && bottom <= panel.bottom,
                "Delete message lies whole in the open menu: words $top..$bottom, menu $menu px",
            )
        }

    private companion object {
        const val DENSITY = 2.625f
        const val TEXT_SCALE = 1.3f
        const val WIDTH = 945 // 360 dp
        const val HEIGHT = 2100 // 800 dp
        const val PROMPT = "Name the longest river and say why it bends"
        const val ANSWER = "The Nile. It bends where hard rock turns the water aside."
    }
}
