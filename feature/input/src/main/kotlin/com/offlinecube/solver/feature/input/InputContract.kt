package com.offlinecube.solver.feature.input

import androidx.compose.runtime.Immutable
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.core.cube.ValidationIssue

/** Active surface mode on the input editor screen. */
enum class InputViewMode {
    CUBE_3D,
    NET_2D,
}

/** Immutable UI state for the manual 3D/2D cube input editor. */
@Immutable
data class InputUiState(
    val cube: FaceletCube = FaceletCube.blankWithLockedCenters(),
    val selectedColor: FaceId = FaceId.F,
    val viewMode: InputViewMode = InputViewMode.CUBE_3D,
    val centersLocked: Boolean = true,
    val palette: ColorPalette = ColorPalette.Standard,
    val visualStyle: CubeVisualStyle = CubeVisualStyle.CLASSIC_STICKERED,
    val anchor: OrientationAnchor = OrientationAnchor(),
    val colorCounts: Map<FaceId, Int> = FaceletCube.blankWithLockedCenters().colorCounts(),
    val validationIssues: List<ValidationIssue> = emptyList(),
    val highlightedFacelets: Set<Int> = emptySet(),
    val lowConfidenceFacelets: Set<Int> = emptySet(),
    val availableInputSources: List<CubeInputSourceMetadata> = emptyList(),
    val solverReady: Boolean = false,
    val cameraViewLabel: String = "Front",
)

/** User actions and renderer callbacks processed by [InputViewModel]. */
sealed interface InputIntent {
    data class PaintSticker(val faceletIndex: Int) : InputIntent
    data class SelectColor(val color: FaceId) : InputIntent
    data class SetViewMode(val mode: InputViewMode) : InputIntent
    data class SetPalette(val palette: ColorPalette) : InputIntent
    data class SetVisualStyle(val style: CubeVisualStyle) : InputIntent
    data class SetAnchor(val anchor: OrientationAnchor) : InputIntent
    data class FocusIssue(val issue: ValidationIssue) : InputIntent
    data object LoadDemoScramble : InputIntent
    data object ResetToSolved : InputIntent
    data object ClearToCenters : InputIntent
    data object SubmitForSolve : InputIntent
    data class ApplyExternalDraft(val draft: CubeDraftResult) : InputIntent
    data class SetCentersLocked(val locked: Boolean) : InputIntent
    data class UpdateCameraViewLabel(val label: String) : InputIntent
}

/** One-shot side effects emitted by [InputViewModel]. */
sealed interface InputEffect {
    data class NavigateToSolve(
        val cube: FaceletCube,
        val anchor: OrientationAnchor,
    ) : InputEffect

    data class OrbitToFacelets(val facelets: Set<Int>) : InputEffect

    data object ResetCamera : InputEffect
}
