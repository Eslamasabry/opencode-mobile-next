package io.github.eslamasabry.oc.feature.usage

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.feature.usage.presentation.LimitsActions
import io.github.eslamasabry.oc.feature.usage.presentation.limitsUi
import io.github.eslamasabry.oc.feature.usage.ui.LimitsContent
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test

/** CX-100 picture at 360 dp to compare: two weekly limits in compact cells, each with its pace in words. */
@OptIn(ExperimentalTestApi::class)
class Cx100PicturesTest {
    private class Quiet : LimitsActions {
        override fun refresh() = Unit
    }

    @Test
    fun `B-CX100-040 picture the compact limit cells with their pace`() = runDesktopComposeUiTest(360, 1000) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            val snapshot = LimitsFixtures.snapshot
            val claude = snapshot.copy(subscriptions = snapshot.subscriptions.filter { it.key == "claude" })
            val state = limitsUi(claude, refreshing = false, nowMs = LimitsFixtures.now, timezone = "UTC")
            setContent {
                KitTheme(
                    platform = DesktopKitPlatform(),
                    appearance = KitAppearance(motion = MotionLevel.Off),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                        Box(Modifier.width(360.dp).height(1_000.dp)) { LimitsContent(state, Quiet()) }
                    }
                }
            }
            waitForIdle()
            savePicture("limits-compact")
        } finally {
            Locale.setDefault(previous)
        }
    }

    /** The screen as the test left it, for a person to compare (build/renders, pulled after the check run). */
    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/cx100-$name-$STAGE.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    private companion object {
        /** Which side of the CX-100 change these pictures show ("before" only for the run on the old screens). */
        const val STAGE = "after"
    }
}
