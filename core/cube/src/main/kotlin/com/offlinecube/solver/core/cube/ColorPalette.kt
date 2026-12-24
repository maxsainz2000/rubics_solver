package com.offlinecube.solver.core.cube

/**
 * Color theme decoupled from abstract [FaceId] topology so colorblind-safe and custom
 * palettes never affect solver or orientation algebra.
 */
data class ColorPalette(
    val id: String,
    val displayName: String,
    val faceColorsArgb: Map<FaceId, Long>,
    val colorNames: Map<FaceId, String>,
) {
    /** Returns a copy of this palette with [face] overridden to [argb] and optional [colorName]. */
    fun withFaceColor(
        face: FaceId,
        argb: Long,
        colorName: String? = null,
    ): ColorPalette = copy(
        faceColorsArgb = faceColorsArgb + (face to argb),
        colorNames = if (colorName != null) colorNames + (face to colorName) else colorNames,
    )

    companion object {
        val Standard = ColorPalette(
            id = "standard",
            displayName = "Classic Rubik's",
            faceColorsArgb = mapOf(
                FaceId.U to 0xFFF5F7FAL,
                FaceId.D to 0xFFF7D62BL,
                FaceId.F to 0xFF19A94FL,
                FaceId.B to 0xFF1A5ED8L,
                FaceId.R to 0xFFD92B2BL,
                FaceId.L to 0xFFFF7A1AL,
            ),
            colorNames = mapOf(
                FaceId.U to "White",
                FaceId.D to "Yellow",
                FaceId.F to "Green",
                FaceId.B to "Blue",
                FaceId.R to "Red",
                FaceId.L to "Orange",
            ),
        )

        val ColorblindSafe = ColorPalette(
            id = "colorblind_okabe_ito",
            displayName = "High-Contrast (Colorblind-Safe)",
            faceColorsArgb = mapOf(
                FaceId.U to 0xFFF8F9FAL,
                FaceId.D to 0xFFF0E442L,
                FaceId.F to 0xFF009E73L,
                FaceId.B to 0xFF0055B3L,
                FaceId.R to 0xFFCC3377L,
                FaceId.L to 0xFFE69F00L,
            ),
            colorNames = mapOf(
                FaceId.U to "White",
                FaceId.D to "Yellow",
                FaceId.F to "Teal",
                FaceId.B to "Blue",
                FaceId.R to "Rose",
                FaceId.L to "Amber",
            ),
        )

        val ALL_PRESETS: List<ColorPalette> = listOf(Standard, ColorblindSafe)

        /** Resolves a preset palette by [id], falling back to [Standard] if unknown. */
        fun fromId(id: String): ColorPalette =
            ALL_PRESETS.firstOrNull { it.id == id } ?: Standard
    }
}
