package com.offlinecube.solver.core.storage

import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor

/**
 * Immutable persisted snapshot of the user's cube editor state, active solution playback,
 * orientation anchor, and visual preferences.
 */
data class CubeSessionSnapshot(
    val faceletCube: FaceletCube = FaceletCube.blankWithLockedCenters(),
    val solutionMoves: List<Move> = emptyList(),
    val currentStep: Int = 0,
    val anchor: OrientationAnchor = OrientationAnchor(),
    val paletteId: String = ColorPalette.Standard.id,
    val visualStyle: CubeVisualStyle = CubeVisualStyle.CLASSIC_STICKERED,
    val showMoveCaptions: Boolean = true,
    val playbackSpeed: Float = 1.0f,
) {
    /** Whether a non-empty solution is currently saved for guided playback. */
    val hasActiveSolution: Boolean get() = solutionMoves.isNotEmpty()
}
