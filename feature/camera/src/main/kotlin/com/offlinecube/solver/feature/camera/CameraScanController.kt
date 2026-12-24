package com.offlinecube.solver.feature.camera

import androidx.compose.runtime.Immutable
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.feature.input.CubeDraftResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Directional hint animated in the scanner prompt card between faces.
 */
enum class FlipDirection {
    NONE,
    ROTATE_LEFT,
    TILT_DOWN,
    TILT_UP,
}

/**
 * Guided 6-face capture sequence relative to the user's [OrientationAnchor]:
 * `F -> R -> B -> L -> U -> D`.
 */
enum class ScanFaceSlot(
    val shortCode: String,
    val relativeName: String,
    val flipDirection: FlipDirection,
) {
    FRONT("F", "Front", FlipDirection.NONE),
    RIGHT("R", "Right", FlipDirection.ROTATE_LEFT),
    BACK("B", "Back", FlipDirection.ROTATE_LEFT),
    LEFT("L", "Left", FlipDirection.ROTATE_LEFT),
    TOP("U", "Top", FlipDirection.TILT_DOWN),
    BOTTOM("D", "Bottom", FlipDirection.TILT_UP);

    /** Maps this capture slot to the physical [FaceId] under [anchor]. */
    fun targetFace(anchor: OrientationAnchor): FaceId = when (this) {
        FRONT -> anchor.front
        RIGHT -> anchor.right
        BACK -> anchor.back
        LEFT -> anchor.left
        TOP -> anchor.top
        BOTTOM -> anchor.bottom
    }

    /** Human-readable rotation prompt describing how to present this face upright. */
    fun instruction(anchor: OrientationAnchor, palette: ColorPalette): String {
        val targetColor = palette.colorNames[targetFace(anchor)] ?: targetFace(anchor).notation
        val frontColor = palette.colorNames[anchor.front] ?: anchor.front.notation
        return when (this) {
            FRONT -> "Hold cube upright and align $targetColor (Front) face"
            RIGHT -> "Rotate cube left to show $targetColor (Right) face"
            BACK -> "Rotate cube left to show $targetColor (Back) face"
            LEFT -> "Rotate cube left to show $targetColor (Left) face"
            TOP -> "Rotate to $frontColor (Front), then tilt top toward you for $targetColor (Top)"
            BOTTOM -> "Tilt past $frontColor (Front) so $targetColor (Bottom) faces camera"
        }
    }

    companion object {
        val SEQUENCE: List<ScanFaceSlot> = entries
    }
}

/**
 * Immutable UI state for the guided 6-face CameraX scanner.
 */
@Immutable
data class CameraScanUiState(
    val anchor: OrientationAnchor = OrientationAnchor(),
    val palette: ColorPalette = ColorPalette.Standard,
    val currentStepIndex: Int = 0,
    val scannedFaces: Map<FaceId, List<CieLabColor>> = emptyMap(),
    val completedSlots: Set<ScanFaceSlot> = emptySet(),
    val torchEnabled: Boolean = false,
    val steadyFrameCount: Int = 0,
    val requiredSteadyFrames: Int = 5,
    val livePreviewRgb: List<RgbSample> = emptyList(),
    val lastCapturedFace: FaceId? = null,
    val isInTransitionCooldown: Boolean = false,
    val isProcessingFinalResult: Boolean = false,
    val isComplete: Boolean = false,
    val errorMessage: String? = null,
) {
    val currentSlot: ScanFaceSlot?
        get() = ScanFaceSlot.SEQUENCE.getOrNull(currentStepIndex)

    val currentFaceId: FaceId?
        get() = currentSlot?.targetFace(anchor)

    val currentColorName: String
        get() {
            val face = currentFaceId ?: return ""
            return palette.colorNames[face] ?: face.notation
        }

    val flipInstruction: String
        get() = currentSlot?.instruction(anchor, palette) ?: "Processing scanned cube…"

    val canUndo: Boolean
        get() = currentStepIndex > 0 && !isProcessingFinalResult

    val stabilityProgress: Float
        get() = (steadyFrameCount.toFloat() / requiredSteadyFrames.coerceAtLeast(1))
            .coerceIn(0f, 1f)
}

/**
 * Pure-Kotlin state machine driving the guided `F -> R -> B -> L -> U -> D` 6-face capture flow,
 * torch toggle, undo/recapture, stability gating, and final [BalancedCubeColorAssigner] handoff.
 */
class CameraScanController(
    private val anchor: OrientationAnchor,
    private val palette: ColorPalette,
    private val stabilityGate: StabilityGate = StabilityGate(requiredSteadyFrames = 5, maxDeltaE = 3.5),
    private val advanceCooldownMs: Long = 1_100L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val sourceId: String = CameraCubeInputSource.SOURCE_ID,
    private val assigner: (Map<FaceId, List<CieLabColor>>, String) -> CubeDraftResult =
        { samples, id -> BalancedCubeColorAssigner.assign(samples, id) },
    private val onResult: (CubeDraftResult) -> Unit = {},
) {
    private val _uiState = MutableStateFlow(
        CameraScanUiState(
            anchor = anchor,
            palette = palette,
            requiredSteadyFrames = stabilityGate.requiredSteadyFrames,
        ),
    )
    val uiState: StateFlow<CameraScanUiState> = _uiState.asStateFlow()

    private val _completedDraft = MutableStateFlow<CubeDraftResult?>(null)
    val completedDraft: StateFlow<CubeDraftResult?> = _completedDraft.asStateFlow()

    private var cooldownUntilMs: Long = 0L
    private var lastLiveLab: List<CieLabColor>? = null
    private val stateLock = Any()

    /**
     * Feeds one extracted 9-cell frame sample into the stability gate and advances the capture
     * sequence automatically once the face locks for [StabilityGate.requiredSteadyFrames] frames.
     *
     * Returns the emitted [CubeDraftResult] when the 6th and final face completes, else `null`.
     */
    fun onFrameSampled(
        labColors: List<CieLabColor>,
        rgbPreviews: List<RgbSample> = labColors.map { CieLabMath.labToRgb(it) },
    ): CubeDraftResult? {
        require(labColors.size == 9) { "Expected 9 Lab samples, got ${labColors.size}" }
        require(rgbPreviews.size == 9) { "Expected 9 RGB preview samples, got ${rgbPreviews.size}" }

        var emittedDraft: CubeDraftResult? = null
        synchronized(stateLock) {
            val current = _uiState.value
            if (current.isComplete || current.isProcessingFinalResult) return null

            lastLiveLab = labColors.toList()
            val now = clockMs()
            if (now < cooldownUntilMs) {
                _uiState.update {
                    it.copy(
                        livePreviewRgb = rgbPreviews,
                        steadyFrameCount = 0,
                        isInTransitionCooldown = true,
                        errorMessage = null,
                    )
                }
                return null
            }

            val stability = stabilityGate.update(labColors)
            if (!stability.isLocked || stability.averagedSamples == null) {
                _uiState.update {
                    it.copy(
                        livePreviewRgb = rgbPreviews,
                        steadyFrameCount = stability.steadyCount,
                        isInTransitionCooldown = false,
                        errorMessage = null,
                    )
                }
                return null
            }

            emittedDraft = commitCurrentFaceLocked(
                averagedLab = stability.averagedSamples,
                rgbPreviews = rgbPreviews,
                nowMs = now,
            )
        }

        emittedDraft?.let(onResult)
        return emittedDraft
    }

    /**
     * Manually locks the most recent live frame for the current face (if available), allowing
     * users to skip waiting for auto-lock.
     */
    fun captureCurrentFaceNow(): CubeDraftResult? {
        var emittedDraft: CubeDraftResult? = null
        synchronized(stateLock) {
            val current = _uiState.value
            if (current.isComplete || current.isProcessingFinalResult) return null
            val live = lastLiveLab ?: return null
            emittedDraft = commitCurrentFaceLocked(
                averagedLab = live,
                rgbPreviews = current.livePreviewRgb.ifEmpty { live.map { CieLabMath.labToRgb(it) } },
                nowMs = clockMs(),
            )
        }
        emittedDraft?.let(onResult)
        return emittedDraft
    }

    /**
     * Steps back one face in the sequence, discards its captured colors, and resets stability.
     */
    fun undoLastFace() {
        synchronized(stateLock) {
            val current = _uiState.value
            if (current.currentStepIndex <= 0) return

            val prevIndex = (current.currentStepIndex - 1).coerceAtLeast(0)
            val prevSlot = ScanFaceSlot.SEQUENCE[prevIndex]
            val prevFace = prevSlot.targetFace(anchor)

            stabilityGate.reset()
            cooldownUntilMs = 0L
            lastLiveLab = null
            _completedDraft.value = null

            _uiState.update {
                it.copy(
                    currentStepIndex = prevIndex,
                    scannedFaces = it.scannedFaces - prevFace,
                    completedSlots = it.completedSlots - prevSlot,
                    steadyFrameCount = 0,
                    lastCapturedFace = ScanFaceSlot.SEQUENCE.getOrNull(prevIndex - 1)?.targetFace(anchor),
                    isInTransitionCooldown = false,
                    isProcessingFinalResult = false,
                    isComplete = false,
                    errorMessage = null,
                )
            }
        }
    }

    /**
     * Clears the current face's stability buffer so the user can cleanly re-align and recapture.
     */
    fun recaptureCurrentFace() {
        synchronized(stateLock) {
            val current = _uiState.value
            if (current.isComplete || current.isProcessingFinalResult) return
            val activeSlot = current.currentSlot ?: return
            val activeFace = activeSlot.targetFace(anchor)

            stabilityGate.reset()
            cooldownUntilMs = 0L
            _uiState.update {
                it.copy(
                    scannedFaces = it.scannedFaces - activeFace,
                    completedSlots = it.completedSlots - activeSlot,
                    steadyFrameCount = 0,
                    isInTransitionCooldown = false,
                    errorMessage = null,
                )
            }
        }
    }

    /** Toggles the camera torch state. */
    fun toggleTorch() {
        _uiState.update { it.copy(torchEnabled = !it.torchEnabled) }
    }

    /** Records a transient camera or analysis error message for display. */
    fun setError(message: String?) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    /** Resets the entire 6-face scanning session back to `F` (Front). */
    fun resetSession() {
        synchronized(stateLock) {
            stabilityGate.reset()
            cooldownUntilMs = 0L
            lastLiveLab = null
            _completedDraft.value = null
            _uiState.value = CameraScanUiState(
                anchor = anchor,
                palette = palette,
                requiredSteadyFrames = stabilityGate.requiredSteadyFrames,
                torchEnabled = _uiState.value.torchEnabled,
            )
        }
    }

    private fun commitCurrentFaceLocked(
        averagedLab: List<CieLabColor>,
        rgbPreviews: List<RgbSample>,
        nowMs: Long,
    ): CubeDraftResult? {
        val current = _uiState.value
        val activeSlot = current.currentSlot ?: return null
        val activeFace = activeSlot.targetFace(anchor)

        val updatedFaces = current.scannedFaces + (activeFace to averagedLab)
        val updatedSlots = current.completedSlots + activeSlot
        val nextIndex = current.currentStepIndex + 1

        stabilityGate.reset()
        lastLiveLab = null

        if (nextIndex < ScanFaceSlot.SEQUENCE.size) {
            cooldownUntilMs = nowMs + advanceCooldownMs
            _uiState.update {
                it.copy(
                    currentStepIndex = nextIndex,
                    scannedFaces = updatedFaces,
                    completedSlots = updatedSlots,
                    steadyFrameCount = 0,
                    livePreviewRgb = rgbPreviews,
                    lastCapturedFace = activeFace,
                    isInTransitionCooldown = advanceCooldownMs > 0L,
                    errorMessage = null,
                )
            }
            return null
        }

        // All 6 faces collected: run balanced 8-slot Hungarian assignment.
        _uiState.update {
            it.copy(
                currentStepIndex = ScanFaceSlot.SEQUENCE.size,
                scannedFaces = updatedFaces,
                completedSlots = updatedSlots,
                steadyFrameCount = stabilityGate.requiredSteadyFrames,
                livePreviewRgb = rgbPreviews,
                lastCapturedFace = activeFace,
                isInTransitionCooldown = false,
                isProcessingFinalResult = true,
                errorMessage = null,
            )
        }

        val draft = assigner(updatedFaces, sourceId)
        _completedDraft.value = draft
        _uiState.update {
            it.copy(
                isProcessingFinalResult = false,
                isComplete = true,
            )
        }
        return draft
    }
}
