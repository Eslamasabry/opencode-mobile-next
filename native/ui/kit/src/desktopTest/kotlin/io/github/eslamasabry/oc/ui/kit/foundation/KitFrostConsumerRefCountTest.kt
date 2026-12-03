@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.foundation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.FrostRole
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.effects.LiquidRole
import io.github.eslamasabry.oc.ui.design.style.GlassLookId
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.effects.kitLiquidFace
import io.github.eslamasabry.oc.ui.kit.frame.KitWordsFade
import io.github.eslamasabry.oc.ui.kit.frame.kitWordsFadeRecorder
import io.github.eslamasabry.oc.ui.kit.frame.rememberKitWordsFade
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Issue #175: [kitFrostSource] must skip offscreen layer recording and version bumps while no
 * frost, liquid-glass, or backdrop-veil consumer is attached, and immediately record once an active
 * consumer attaches.
 */
class KitFrostConsumerRefCountTest {
    @Test
    fun `B-KIT-175 kitFrostSource skips recording when zero consumers are active`() {
        var state: KitFrostState? = null
        var content by mutableStateOf(Color.Red)
        runDesktopComposeUiTest(200, 200) {
            mainClock.autoAdvance = false
            setContent {
                val s = rememberKitFrostState().also { state = it }
                Box(Modifier.fillMaxSize().kitFrostSource(s)) {
                    Box(Modifier.size(40.dp).background(content))
                }
            }
            mainClock.advanceTimeBy(200)
            content = Color.Green
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(0, state!!.version, "zero consumers must not record or advance version")
        }
    }

    @Test
    fun `B-KIT-175 kitBackdropVeil activates recording on attach and stops on detach`() {
        var state: KitFrostState? = null
        var showVeil by mutableStateOf(false)
        var content by mutableStateOf(Color.Red)
        runDesktopComposeUiTest(200, 200) {
            mainClock.autoAdvance = false
            setContent {
                KitTheme(
                    appearance = KitAppearance(style = Style.Solid),
                    platform = FakeKitPlatform(frost = true),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    val s = rememberKitFrostState().also { state = it }
                    val veil = rememberKitChromeVeil()
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().kitFrostSource(s)) {
                            Box(Modifier.size(40.dp).background(content))
                        }
                        if (showVeil) {
                            Box(Modifier.size(80.dp, 32.dp).kitBackdropVeil(s, veil, Color.Black))
                        }
                    }
                }
            }
            mainClock.advanceTimeBy(200)
            content = Color.Green
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(0, state!!.version, "hidden veil must not trigger recording")

            showVeil = true
            repeat(5) { mainClock.advanceTimeByFrame() }
            val vAttached = state!!.version
            assertTrue(vAttached > 0, "attaching active veil must immediately record a frame")

            content = Color.Blue
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertTrue(state!!.version > vAttached, "active veil keeps recording content changes")

            showVeil = false
            repeat(5) { mainClock.advanceTimeByFrame() }
            val vDetached = state!!.version
            content = Color.Yellow
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(vDetached, state!!.version, "detaching veil must stop recording")
        }
    }

    @Test
    fun `B-KIT-175 kitFrost activates recording only when shown and stops when hidden`() {
        var state: KitFrostState? = null
        var shown by mutableStateOf(false)
        var content by mutableStateOf(Color.Red)
        runDesktopComposeUiTest(200, 200) {
            mainClock.autoAdvance = false
            setContent {
                KitTheme(
                    appearance = KitAppearance(style = Style.Glass),
                    platform = FakeKitPlatform(frost = true),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    val s = rememberKitFrostState().also { state = it }
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().kitFrostSource(s)) {
                            Box(Modifier.size(40.dp).background(content))
                        }
                        Box(Modifier.size(80.dp, 32.dp).kitFrost(FrostRole.Composer, s, shown))
                    }
                }
            }
            mainClock.advanceTimeBy(200)
            content = Color.Green
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(0, state!!.version, "hidden kitFrost must not trigger recording")

            shown = true
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertTrue(state!!.version > 0, "showing kitFrost must immediately record a frame")

            shown = false
            repeat(5) { mainClock.advanceTimeByFrame() }
            val vHidden = state!!.version
            content = Color.Blue
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(vHidden, state!!.version, "hiding kitFrost must stop recording")
        }
    }

    @Test
    fun `B-KIT-175 kitLiquidFace over KitFrostState activates recording on attach and stops on detach`() {
        var state: KitFrostState? = null
        var showLiquid by mutableStateOf(false)
        var content by mutableStateOf(Color.Red)
        runDesktopComposeUiTest(200, 200) {
            mainClock.autoAdvance = false
            setContent {
                KitTheme(
                    appearance = KitAppearance(style = Style.Glass, glassLook = GlassLookId.Glossy),
                    platform = FakeKitPlatform(frost = true, liquidGlass = true),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    val s = rememberKitFrostState().also { state = it }
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().kitFrostSource(s)) {
                            Box(Modifier.size(40.dp).background(content))
                        }
                        if (showLiquid) {
                            val face = kitLiquidFace(LiquidRole.Pill, s, RoundedCornerShape(16.dp))
                            Box(Modifier.size(80.dp, 32.dp).then(face ?: Modifier))
                        }
                    }
                }
            }
            mainClock.advanceTimeBy(200)
            content = Color.Green
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(0, state!!.version, "absent liquid consumer must not trigger recording")

            showLiquid = true
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertTrue(state!!.version > 0, "attaching liquid consumer must immediately record")

            showLiquid = false
            repeat(5) { mainClock.advanceTimeByFrame() }
            val vDetached = state!!.version
            content = Color.Blue
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(vDetached, state!!.version, "detaching liquid consumer must stop recording")
        }
    }

    @Test
    fun `B-KIT-175 rememberKitWordsFade propagates consumer activity to underlying KitFrostState`() {
        var state: KitFrostState? = null
        var fade: KitWordsFade? = null
        var showVeil by mutableStateOf(false)
        var content by mutableStateOf(Color.Red)
        runDesktopComposeUiTest(200, 200) {
            mainClock.autoAdvance = false
            setContent {
                KitTheme(
                    appearance = KitAppearance(style = Style.Solid),
                    platform = FakeKitPlatform(frost = true),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    val s = rememberKitFrostState().also { state = it }
                    val f = rememberKitWordsFade(s).also { fade = it }
                    val veil = rememberKitChromeVeil()
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().kitFrostSource(s)) {
                            Box(Modifier.size(40.dp).background(content))
                        }
                        Box(Modifier.size(100.dp).kitWordsFadeRecorder(f, { 50f }, { 8f })) {
                            if (showVeil) {
                                Box(Modifier.size(80.dp, 32.dp).kitBackdropVeil(f.faded!!, veil, Color.Black))
                            }
                        }
                    }
                }
            }
            mainClock.advanceTimeBy(200)
            content = Color.Green
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(0, state!!.version, "words fade without consumer must not record source")
            assertEquals(0, fade!!.faded!!.version, "words fade without consumer must not copy")

            showVeil = true
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertTrue(state!!.version > 0, "consumer on faded copy must wake underlying source")
            assertTrue(fade!!.faded!!.version > 0, "faded copy must record once consumer attaches")

            showVeil = false
            repeat(5) { mainClock.advanceTimeByFrame() }
            val vDetached = state!!.version
            content = Color.Blue
            repeat(5) { mainClock.advanceTimeByFrame() }
            assertEquals(vDetached, state!!.version, "detaching consumer on copy must stop source")
        }
    }
}
