package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor

/** Interaction mode controlling whether short taps pick stickers for painting. */
enum class CubeInteractionMode {
    PAINT,
    SOLVE,
}

/**
 * Screen-space projection payload for the crisp Compose `×2 · 180°` pill overlay floating
 * above a double-turn 3D arrow ribbon midpoint.
 */
data class ProjectedArrowBadge(
    val text: String,
    val xPx: Float,
    val yPx: Float,
    val visible: Boolean,
)

/**
 * Immutable snapshot consumed lock-free by [CubeRenderer] via an `AtomicReference`.
 * Deliberately free of Compose annotations so `:core:gl-renderer` stays dependency-light.
 */
data class CubeSceneState(
    val faceletCube: FaceletCube = FaceletCube.blankWithLockedCenters(),
    val palette: ColorPalette = ColorPalette.Standard,
    val visualStyle: CubeVisualStyle = CubeVisualStyle.CLASSIC_STICKERED,
    val anchor: OrientationAnchor = OrientationAnchor(),
    val highlightedFacelets: Set<Int> = emptySet(),
    val lowConfidenceFacelets: Set<Int> = emptySet(),
    val activeMove: Move? = null,
    val enableMotionPreview: Boolean = false,
    val interactionMode: CubeInteractionMode = CubeInteractionMode.PAINT,
)
