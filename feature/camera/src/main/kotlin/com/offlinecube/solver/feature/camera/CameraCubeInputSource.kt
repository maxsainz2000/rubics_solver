package com.offlinecube.solver.feature.camera

import androidx.compose.runtime.Composable
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.feature.input.CubeDraftResult
import com.offlinecube.solver.feature.input.CubeInputSource
import com.offlinecube.solver.feature.input.CubeInputSourceMetadata

/**
 * Phase 2 offline CameraX 1.7.0 guided 6-face cube scanner plug-in implementing [CubeInputSource].
 */
class CameraCubeInputSource : CubeInputSource {
    override val metadata: CubeInputSourceMetadata = CubeInputSourceMetadata(
        id = SOURCE_ID,
        label = "Scan Cube",
        requiresCameraPermission = true,
    )

    @Composable
    override fun RenderCaptureScreen(
        anchor: OrientationAnchor,
        palette: ColorPalette,
        onResult: (CubeDraftResult) -> Unit,
        onCancel: () -> Unit,
    ) {
        CameraScanScreen(
            anchor = anchor,
            palette = palette,
            onResult = onResult,
            onCancel = onCancel,
        )
    }

    companion object {
        const val SOURCE_ID: String = "camera_scanner"
    }
}
