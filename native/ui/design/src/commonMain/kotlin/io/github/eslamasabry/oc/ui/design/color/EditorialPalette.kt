@file:Suppress("MagicNumber")

package io.github.eslamasabry.oc.ui.design.color

/** One editorial colour family, with its stops ordered from 50 through 900. */
public data class EditorialScale(
    public val stops: List<Argb>,
) {
    init {
        require(stops.size == 10) { "An editorial scale has exactly 10 stops" }
    }

    /** Stop 400: the dark-theme accent step. */
    public val stop400: Argb get() = stops[4]

    /** Stop 600: the light-theme accent step. */
    public val stop600: Argb get() = stops[6]
}

/** The owner-approved editorial primitives: ten families, each with ten exact stops. */
public object EditorialPalette {
    /** Paper: the warm canvas family. */
    public val paper: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFF3F1EC), argb(0xFFEDEBE6), argb(0xFFD9D7D2), argb(0xFFBFBDB9), argb(0xFFA3A19D),
                argb(0xFF888681), argb(0xFF6D6C67), argb(0xFF54524E), argb(0xFF3C3A36), argb(0xFF252420),
            ),
        )

    /** Stone: the warm surface family. */
    public val stone: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFFBF6ED), argb(0xFFEFEBE2), argb(0xFFDAD6CD), argb(0xFFC1BDB5), argb(0xFFA5A199),
                argb(0xFF89867E), argb(0xFF6F6B63), argb(0xFF56524B), argb(0xFF3D3A33), argb(0xFF27241D),
            ),
        )

    /** Slate: the cool muted family. */
    public val slate: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFF3F7FE), argb(0xFFE7EBF3), argb(0xFFD3D8E0), argb(0xFFB9BEC6), argb(0xFF9DA2A9),
                argb(0xFF82868E), argb(0xFF6B6F76), argb(0xFF4F5359), argb(0xFF373B41), argb(0xFF21242A),
            ),
        )

    /** Graphite: the warm ink family. */
    public val graphite: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFF8F7F4), argb(0xFFECEBE8), argb(0xFFD9D7D4), argb(0xFFBFBDBB), argb(0xFFA3A19F),
                argb(0xFF878683), argb(0xFF6D6C69), argb(0xFF535250), argb(0xFF3B3A38), argb(0xFF1F1E1C),
            ),
        )

    /** Indigo: the primary accent family. */
    public val indigo: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFF4F7FF), argb(0xFFE4EBFE), argb(0xFFC9D6FE), argb(0xFFA5BBFF), argb(0xFF7E9AFF),
                argb(0xFF5B78FA), argb(0xFF3A4FD1), argb(0xFF3245AC), argb(0xFF202E84), argb(0xFF10175F),
            ),
        )

    /** Sky: the information and secondary-accent family. */
    public val sky: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFF0F8FE), argb(0xFFDBEEFE), argb(0xFFB5DDFF), argb(0xFF8EC4F1), argb(0xFF6BA8D9),
                argb(0xFF4C93C9), argb(0xFF3071A1), argb(0xFF1E5780), argb(0xFF0A3E60), argb(0xFF01263F),
            ),
        )

    /** Coral: the code-string accent family. */
    public val coral: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFFFF4F1), argb(0xFFFFE4DE), argb(0xFFFEC9BD), argb(0xFFFFA28C), argb(0xFFEC7E65),
                argb(0xFFE2664B), argb(0xFFB1432C), argb(0xFF8D2E1A), argb(0xFF6A1A08), argb(0xFF470A01),
            ),
        )

    /** Amber: the needs-you attention family. */
    public val amber: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFFFF5E8), argb(0xFFFFE7C7), argb(0xFFFCD090), argb(0xFFE5B46C), argb(0xFFE0A23A),
                argb(0xFFB27901), argb(0xFF906102), argb(0xFF6F4A03), argb(0xFF503400), argb(0xFF332001),
            ),
        )

    /** Sage: the success family. */
    public val sage: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFEBFDE8), argb(0xFFDEF2DB), argb(0xFFCADFC6), argb(0xFFAEC5AB), argb(0xFF90AA8D),
                argb(0xFF6E8A6A), argb(0xFF5B7457), argb(0xFF445941), argb(0xFF2E402C), argb(0xFF1A2818),
            ),
        )

    /** Crimson: the reference-only danger family; Graphite has no danger role. */
    public val crimson: EditorialScale =
        EditorialScale(
            listOf(
                argb(0xFFFEF4F3), argb(0xFFFFE4E1), argb(0xFFFFC8C3), argb(0xFFFFA099), argb(0xFFF17771),
                argb(0xFFD95450), argb(0xFFC23B3B), argb(0xFF912727), argb(0xFF6D1216), argb(0xFF4A0107),
            ),
        )
}
