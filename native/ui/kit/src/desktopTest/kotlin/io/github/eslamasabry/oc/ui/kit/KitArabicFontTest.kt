package io.github.eslamasabry.oc.ui.kit

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.platform.PlatformFont
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.design.type.TypeScale
import io.github.eslamasabry.oc.ui.kit.theme.KitFontFamilies
import io.github.eslamasabry.oc.ui.kit.theme.rememberKitFonts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

/** The Arabic locale reads in bundled IBM Plex Sans Arabic; every other locale keeps Geist and Geist Mono. */
@OptIn(ExperimentalTestApi::class)
class KitArabicFontTest {
    private fun fonts(block: (arabic: KitFontFamilies, latin: KitFontFamilies) -> Unit) =
        runComposeUiTest {
            lateinit var arabic: KitFontFamilies
            lateinit var latin: KitFontFamilies
            setContent {
                arabic = rememberKitFonts(arabic = true)
                latin = rememberKitFonts(arabic = false)
            }
            waitForIdle()
            block(arabic, latin)
        }

    private fun FontFamily.fontList(): FontListFontFamily =
        assertIs<FontListFontFamily>(this, "expected bundled fonts, got $this")

    private fun FontListFontFamily.files(): Set<String> =
        fonts.map { font ->
            val identity = assertIs<PlatformFont>(font, "expected a bundled font file, got $font").identity
            identity.substringAfterLast('/').substringBefore(".ttf")
        }.toSet()

    private fun FontListFontFamily.faces(): Set<Pair<Int, FontStyle>> =
        fonts.map { it.weight.weight to it.style }.toSet()

    private val sansFaces: Set<Pair<Int, FontStyle>> =
        TypeScale.sansWeights.flatMap { w -> listOf(w to FontStyle.Normal, w to FontStyle.Italic) }.toSet()

    @Test
    fun `B-KIT-003 Arabic sans is bundled IBM Plex Sans Arabic at every sans weight`() =
        fonts { arabic, _ ->
            val sans = arabic.sans.fontList()
            assertEquals(sansFaces, sans.faces(), "every TypeScale.sansWeights weight, upright and italic")
            assertEquals(
                setOf(
                    "ibm_plex_sans_arabic_regular",
                    "ibm_plex_sans_arabic_medium",
                    "ibm_plex_sans_arabic_semibold",
                    "ibm_plex_sans_arabic_bold",
                ),
                sans.files(),
            )
        }

    @Test
    fun `B-KIT-003 Arabic weights map to the nearest IBM Plex Sans Arabic face`() =
        fonts { arabic, _ ->
            val byWeight =
                arabic.sans.fontList().fonts.groupBy({ it.weight.weight }) { font ->
                    (font as PlatformFont).identity.substringAfterLast('/').substringBefore(".ttf")
                }
            val expected =
                mapOf(
                    400 to "regular",
                    500 to "medium",
                    600 to "semibold",
                    650 to "semibold",
                    700 to "bold",
                    750 to "bold",
                    800 to "bold",
                )
            expected.forEach { (weight, face) ->
                assertEquals(setOf("ibm_plex_sans_arabic_$face"), byWeight.getValue(weight).toSet(), "weight $weight")
            }
        }

    @Test
    fun `B-KIT-003 non-Arabic sans stays Geist and mono stays Geist Mono in both locales`() =
        fonts { arabic, latin ->
            val latinSans = latin.sans.fontList()
            assertEquals(sansFaces, latinSans.faces())
            assertEquals(setOf("geist_variable", "geist_italic_variable"), latinSans.files())
            assertNotEquals(arabic.sans, latin.sans)
            val monoFiles = setOf("geist_mono_variable", "geist_mono_italic_variable")
            assertEquals(monoFiles, arabic.mono.fontList().files())
            assertEquals(monoFiles, latin.mono.fontList().files())
            assertEquals(latin.mono.fontList().faces(), arabic.mono.fontList().faces())
            val monoWeights = latin.mono.fontList().fonts.map { it.weight.weight }.toSet()
            assertEquals(TypeScale.monoWeights.toSet(), monoWeights)
        }

    @Test
    fun `B-KIT-003 Arabic keeps zero tracking on every role so cursive shaping stays joined`() {
        TypeRole.entries.forEach { role ->
            assertEquals(0f, TypeScale.forLocale(role, arabic = true).trackingSp, "$role")
            assertEquals(TypeScale.of(role), TypeScale.forLocale(role, arabic = false), "$role")
        }
    }
}
