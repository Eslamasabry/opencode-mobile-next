package io.github.eslamasabry.oc.feature.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.model.FileDiff
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.feature.review.presentation.CommentAnchor
import io.github.eslamasabry.oc.feature.review.presentation.CommentSide
import io.github.eslamasabry.oc.feature.review.presentation.CommentStatus
import io.github.eslamasabry.oc.feature.review.presentation.FileDiffActions
import io.github.eslamasabry.oc.feature.review.presentation.FileDiffUi
import io.github.eslamasabry.oc.feature.review.presentation.LineComment
import io.github.eslamasabry.oc.feature.review.presentation.ReviewLoad
import io.github.eslamasabry.oc.feature.review.ui.FileDiffScreen
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.KitWindowInfo
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.collections.immutable.persistentListOf

@OptIn(ExperimentalTestApi::class)
class ReviewHunksViewTest {
    private var previous: Locale = Locale.getDefault()

    @BeforeTest
    fun english() {
        previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
    }

    @AfterTest
    fun restore() = Locale.setDefault(previous)

    @Composable
    private fun Scene(
        width: Dp = 412.dp,
        height: Dp = 900.dp,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(motion = MotionLevel.Off),
                localeTag = "en",
                stillFrame = true,
            ) {
                CompositionLocalProvider(
                    LocalKitWindow provides KitWindowInfo(width.value, height.value),
                    LocalKitRedactor provides Redactor(),
                ) {
                    Box(Modifier.size(width, height).background(LocalKitColors.current.ground)) { content() }
                }
            }
        }
    }

    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    private val twoHunks =
        FileDiff(
            "src/a.kt",
            patch =
                "@@ -1,2 +1,2 @@\n-val x = 1\n+log()\n }\n" +
                    "@@ -40,2 +40,2 @@\n-val z = 3\n+log()\n }\n",
            additions = 2,
            deletions = 2,
        )

    private fun page(diff: FileDiff = twoHunks, canComment: Boolean = true) =
        FileDiffUi("src/a.kt", load = ReviewLoad.Ready, diff = diff, canComment = canComment)

    private class Calls : FileDiffActions {
        override fun back() = Unit

        override fun retry() = Unit
    }

    @Test
    fun `B-156 capture before pictures at 360 dp text 1_0 and 1_3`() {
        val draft =
            LineComment(
                "c1",
                CommentAnchor("src/a.kt", CommentSide.New, 40, 40, persistentListOf("log()")),
                "check this",
                CommentStatus.Draft,
            )
        val withDraft = page().copy(comments = persistentListOf(draft), drafts = 1)
        for ((scale, tag) in listOf(1f to "1_0", 1.3f to "1_3")) {
            runComposeUiTest {
                setContent {
                    Scene(width = 360.dp, height = 800.dp, fontScale = scale) { FileDiffScreen(page(), Calls()) }
                }
                waitForIdle()
                assertEquals(0, onAllNodesWithTag("kit-expand-row-header").fetchSemanticsNodes().size)
                savePicture("before-b156-hunks-open-360-$tag")
            }
            runComposeUiTest {
                setContent {
                    Scene(width = 360.dp, height = 800.dp, fontScale = scale) { FileDiffScreen(withDraft, Calls()) }
                }
                waitForIdle()
                assertEquals(0, onAllNodesWithTag("kit-expand-row-header").fetchSemanticsNodes().size)
                savePicture("before-b156-hunks-draft-360-$tag")
            }
        }
    }
}
