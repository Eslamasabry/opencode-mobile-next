package io.github.eslamasabry.oc.ui.design

import io.github.eslamasabry.oc.ui.design.color.Argb
import io.github.eslamasabry.oc.ui.design.color.EditorialPalette
import io.github.eslamasabry.oc.ui.design.color.Graphite
import io.github.eslamasabry.oc.ui.design.color.Roles
import io.github.eslamasabry.oc.ui.design.color.argb
import io.github.eslamasabry.oc.ui.design.color.wcagContrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EditorialPaletteTest {
    private val families =
        mapOf(
            "Paper" to EditorialPalette.paper,
            "Stone" to EditorialPalette.stone,
            "Slate" to EditorialPalette.slate,
            "Graphite" to EditorialPalette.graphite,
            "Indigo" to EditorialPalette.indigo,
            "Sky" to EditorialPalette.sky,
            "Coral" to EditorialPalette.coral,
            "Amber" to EditorialPalette.amber,
            "Sage" to EditorialPalette.sage,
            "Crimson" to EditorialPalette.crimson,
        )

    private val expectedStops =
        mapOf(
            "Paper" to
                listOf(
                    0xFFF3F1EC, 0xFFEDEBE6, 0xFFD9D7D2, 0xFFBFBDB9, 0xFFA3A19D,
                    0xFF888681, 0xFF6D6C67, 0xFF54524E, 0xFF3C3A36, 0xFF252420,
                ),
            "Stone" to
                listOf(
                    0xFFFBF6ED, 0xFFEFEBE2, 0xFFDAD6CD, 0xFFC1BDB5, 0xFFA5A199,
                    0xFF89867E, 0xFF6F6B63, 0xFF56524B, 0xFF3D3A33, 0xFF27241D,
                ),
            "Slate" to
                listOf(
                    0xFFF3F7FE, 0xFFE7EBF3, 0xFFD3D8E0, 0xFFB9BEC6, 0xFF9DA2A9,
                    0xFF82868E, 0xFF6B6F76, 0xFF4F5359, 0xFF373B41, 0xFF21242A,
                ),
            "Graphite" to
                listOf(
                    0xFFF8F7F4, 0xFFECEBE8, 0xFFD9D7D4, 0xFFBFBDBB, 0xFFA3A19F,
                    0xFF878683, 0xFF6D6C69, 0xFF535250, 0xFF3B3A38, 0xFF1F1E1C,
                ),
            "Indigo" to
                listOf(
                    0xFFF4F7FF, 0xFFE4EBFE, 0xFFC9D6FE, 0xFFA5BBFF, 0xFF7E9AFF,
                    0xFF5B78FA, 0xFF3A4FD1, 0xFF3245AC, 0xFF202E84, 0xFF10175F,
                ),
            "Sky" to
                listOf(
                    0xFFF0F8FE, 0xFFDBEEFE, 0xFFB5DDFF, 0xFF8EC4F1, 0xFF6BA8D9,
                    0xFF4C93C9, 0xFF3071A1, 0xFF1E5780, 0xFF0A3E60, 0xFF01263F,
                ),
            "Coral" to
                listOf(
                    0xFFFFF4F1, 0xFFFFE4DE, 0xFFFEC9BD, 0xFFFFA28C, 0xFFEC7E65,
                    0xFFE2664B, 0xFFB1432C, 0xFF8D2E1A, 0xFF6A1A08, 0xFF470A01,
                ),
            "Amber" to
                listOf(
                    0xFFFFF5E8, 0xFFFFE7C7, 0xFFFCD090, 0xFFE5B46C, 0xFFE0A23A,
                    0xFFB27901, 0xFF906102, 0xFF6F4A03, 0xFF503400, 0xFF332001,
                ),
            "Sage" to
                listOf(
                    0xFFEBFDE8, 0xFFDEF2DB, 0xFFCADFC6, 0xFFAEC5AB, 0xFF90AA8D,
                    0xFF6E8A6A, 0xFF5B7457, 0xFF445941, 0xFF2E402C, 0xFF1A2818,
                ),
            "Crimson" to
                listOf(
                    0xFFFEF4F3, 0xFFFFE4E1, 0xFFFFC8C3, 0xFFFFA099, 0xFFF17771,
                    0xFFD95450, 0xFFC23B3B, 0xFF912727, 0xFF6D1216, 0xFF4A0107,
                ),
        )

    private val expectedLight =
        Roles(
            dark = false,
            ground = argb(0xFFF3F1EC),
            surface1 = argb(0xFFF8F7F4),
            surface2 = argb(0xFFFFFFFF),
            surface3 = argb(0xFFDAD6CD),
            hairline = argb(0x1A1F1E1C),
            text1 = argb(0xFF1F1E1C),
            text2 = argb(0xFF4F5359),
            text3 = argb(0xFF54524E),
            accent = argb(0xFF3A4FD1),
            onAccent = argb(0xFFFFFFFF),
            partner = argb(0xFF3071A1),
            onPartner = argb(0xFFFFFFFF),
            attention = argb(0xFF6F4A03),
            attentionFill = argb(0xFFE0A23A),
            onAttentionFill = argb(0xFF1F1E1C),
            attentionSurface = argb(0x24E0A23A),
            attentionLine = argb(0x4D906102),
            success = argb(0xFF5B7457),
            scrim = argb(0x94000000),
            codeKeyword = argb(0xFF3A4FD1),
            codeString = argb(0xFFB1432C),
            codeType = argb(0xFF3071A1),
            elevationShadow = argb(0x4D000000),
        )

    private val expectedDark =
        Roles(
            dark = true,
            ground = argb(0xFF1F1E1C),
            surface1 = argb(0xFF252420),
            surface2 = argb(0xFF2C2B28),
            surface3 = argb(0xFF3B3A38),
            hairline = argb(0x1AF3F1EC),
            text1 = argb(0xFFF3F1EC),
            text2 = argb(0xFFB9BEC6),
            text3 = argb(0xFFB9BEC6),
            accent = argb(0xFF7E9AFF),
            onAccent = argb(0xFF1F1E1C),
            partner = argb(0xFF6BA8D9),
            onPartner = argb(0xFF1F1E1C),
            attention = argb(0xFFE0A23A),
            attentionFill = argb(0xFFE0A23A),
            onAttentionFill = argb(0xFF1F1E1C),
            attentionSurface = argb(0x17E0A23A),
            attentionLine = argb(0x4DE0A23A),
            success = argb(0xFF90AA8D),
            scrim = argb(0x94000000),
            codeKeyword = argb(0xFF7E9AFF),
            codeString = argb(0xFFEC7E65),
            codeType = argb(0xFF6BA8D9),
            elevationShadow = argb(0x4D000000),
        )

    @Test
    fun `B-KIT-061 editorial palette exposes all ten families and one hundred exact stops`() {
        assertEquals(expectedStops.keys, families.keys)
        assertEquals(100, families.values.sumOf { it.stops.size })
        for ((family, expected) in expectedStops) {
            assertEquals(expected.map { argb(it) }, families.getValue(family).stops, family)
        }
    }

    @Test
    fun `B-KIT-061 Graphite light and dark use the approved editorial roles`() {
        assertEquals(expectedLight, Graphite.light)
        assertEquals(expectedDark, Graphite.dark)
    }

    @Test
    fun `B-KIT-003 editorial text and accent roles meet AA on every required surface`() {
        val failures = mutableListOf<String>()
        for ((mode, roles) in listOf("light" to Graphite.light, "dark" to Graphite.dark)) {
            val colors = readableRoles(roles)
            for ((surfaceName, surface) in cardSurfaces(roles)) {
                recordBelowAa(failures, mode, colors, surfaceName, surface)
            }
            val sunkenInks = colors.take(3) + ("attention" to roles.attention)
            recordBelowAa(failures, mode, sunkenInks, "surface3", roles.surface3)
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun cardSurfaces(roles: Roles): List<Pair<String, Argb>> =
        listOf("ground" to roles.ground, "surface1" to roles.surface1, "surface2" to roles.surface2)

    private fun readableRoles(roles: Roles): List<Pair<String, Argb>> =
        listOf(
            "text1" to roles.text1,
            "text2" to roles.text2,
            "text3" to roles.text3,
            "accent" to roles.accent,
            "partner" to roles.partner,
            "attention" to roles.attention,
            "success" to roles.success,
            "codeKeyword" to roles.codeKeyword,
            "codeString" to roles.codeString,
            "codeType" to roles.codeType,
        )

    private fun recordBelowAa(
        failures: MutableList<String>,
        mode: String,
        colors: List<Pair<String, Argb>>,
        surfaceName: String,
        surface: Argb,
    ) {
        for ((roleName, color) in colors) {
            val ratio = wcagContrast(color, surface)
            if (ratio < 4.5) failures += "$mode $roleName on $surfaceName: $ratio"
        }
    }
}
