package com.offlinecube.solver.feature.input

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.OrientationAnchor

@Immutable
data class CubeInputSourceMetadata(
    val id: String,
    val label: String,
    val requiresCameraPermission: Boolean,
)

data class CubeDraftResult(
    val facelets: FaceletCube,
    val stickerConfidences: FloatArray? = null, // length 54 in 0f..1f (null for manual)
    val sourceId: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CubeDraftResult) return false
        return facelets == other.facelets &&
            sourceId == other.sourceId &&
            (stickerConfidences contentEquals other.stickerConfidences)
    }

    override fun hashCode(): Int {
        var result = facelets.hashCode()
        result = 31 * result + (stickerConfidences?.contentHashCode() ?: 0)
        result = 31 * result + sourceId.hashCode()
        return result
    }
}

interface CubeInputSource {
    val metadata: CubeInputSourceMetadata
    @Composable
    fun RenderCaptureScreen(
        anchor: OrientationAnchor,
        palette: ColorPalette,
        onResult: (CubeDraftResult) -> Unit,
        onCancel: () -> Unit,
    )
}

class CubeInputSourceRegistry(val sources: List<CubeInputSource>) {
    fun findById(id: String): CubeInputSource? = sources.firstOrNull { it.metadata.id == id }
}
