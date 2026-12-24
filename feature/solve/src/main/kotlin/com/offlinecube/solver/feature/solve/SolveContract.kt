package com.offlinecube.solver.feature.solve

import androidx.compose.runtime.Immutable
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.core.gl.ProjectedArrowBadge
import com.offlinecube.solver.core.solver.SolverStatus

/** Screen-space projected pill overlay state for `180°` double-turn guide arrows. */
@Immutable
data class ProjectedBadge(
    val text: String,
    val xPx: Float,
    val yPx: Float,
    val visible: Boolean,
)

/** Immutable UI state for the 3D guided solver and playback deck. */
@Immutable
data class SolveUiState(
    val stepStates: List<CubieCube> = emptyList(),
    val moves: List<Move> = emptyList(),
    val currentStep: Int = 0,
    val isPlaying: Boolean = false,
    val isAnimatingTurn: Boolean = false,
    val playbackSpeed: Float = DEFAULT_PLAYBACK_SPEED,
    val showMoveCaptions: Boolean = true,
    val anchor: OrientationAnchor = OrientationAnchor(),
    val palette: ColorPalette = ColorPalette.Standard,
    val visualStyle: CubeVisualStyle = CubeVisualStyle.CLASSIC_STICKERED,
    val cameraViewLabel: String = DEFAULT_CAMERA_VIEW_LABEL,
    val doubleTurnBadge: ProjectedBadge? = null,
    val solveTimeMs: Long = 0L,
    val isSolved: Boolean = false,
    val solverStatus: SolverStatus = SolverStatus.Idle,
    val isSolving: Boolean = false,
    val errorMessage: String? = null,
) {
    /** The next move to perform from [currentStep], or `null` when solved or empty. */
    val activeMove: Move? get() = moves.getOrNull(currentStep)

    /** 54-sticker projection of the cube at [currentStep]. */
    val currentFaceletCube: FaceletCube
        get() = stepStates.getOrNull(currentStep)?.toFaceletCube() ?: FaceletCube.solved()

    companion object {
        const val MIN_PLAYBACK_SPEED: Float = 0.5f
        const val MAX_PLAYBACK_SPEED: Float = 2.0f
        const val DEFAULT_PLAYBACK_SPEED: Float = 1.0f
        const val DEFAULT_CAMERA_VIEW_LABEL: String = "Front"
    }
}

/** User actions and renderer callbacks processed by [SolveViewModel]. */
sealed interface SolveIntent {
    data object NextStep : SolveIntent
    data object PreviousStep : SolveIntent
    data object ReplayCurrentMove : SolveIntent
    data object TogglePlayPause : SolveIntent
    data class ScrubToStep(val step: Int) : SolveIntent
    data class SetPlaybackSpeed(val speed: Float) : SolveIntent
    data object ToggleMoveCaptions : SolveIntent
    data object ResetCameraView : SolveIntent
    data object EditCube : SolveIntent
    data object NewRandomDemo : SolveIntent

    // Renderer callbacks
    data object OnTurnAnimationCompleted : SolveIntent
    data class OnCameraViewLabelChanged(val label: String) : SolveIntent
    data class OnDoubleTurnBadgeProjected(val badge: ProjectedArrowBadge?) : SolveIntent
}

/** One-shot side effects consumed by the 3D host and navigation layer. */
sealed interface SolveEffect {
    data class AnimateMove(
        val move: Move,
        val playbackSpeed: Float,
        val targetStep: Int,
    ) : SolveEffect

    data class OrbitToFace(val face: FaceId) : SolveEffect
    data object ResetCamera : SolveEffect
    data object NavigateToEdit : SolveEffect
}
