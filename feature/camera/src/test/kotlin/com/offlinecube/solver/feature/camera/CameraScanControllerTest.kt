package com.offlinecube.solver.feature.camera

import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.feature.input.CubeDraftResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraScanControllerTest {

    private fun faceLabFor(face: FaceId): List<CieLabColor> {
        val argb = ColorPalette.Standard.faceColorsArgb.getValue(face).toInt()
        val lab = CieLabMath.argbToLab(argb)
        return List(9) { lab }
    }

    @Test
    fun `guided sequence follows F R B L U D relative to anchor and emits CubeDraftResult`() {
        val anchor = OrientationAnchor(top = FaceId.U, front = FaceId.F)
        var callbackDraft: CubeDraftResult? = null
        var now = 0L

        val controller = CameraScanController(
            anchor = anchor,
            palette = ColorPalette.Standard,
            stabilityGate = StabilityGate(requiredSteadyFrames = 5, maxDeltaE = 3.5),
            advanceCooldownMs = 1_000L,
            clockMs = { now },
            onResult = { callbackDraft = it },
        )

        val expectedOrder = listOf(FaceId.F, FaceId.R, FaceId.B, FaceId.L, FaceId.U, FaceId.D)
        var finalDraft: CubeDraftResult? = null

        for ((stepIdx, face) in expectedOrder.withIndex()) {
            val stateBefore = controller.uiState.value
            assertEquals(stepIdx, stateBefore.currentStepIndex)
            assertEquals(face, stateBefore.currentFaceId)

            val samples = faceLabFor(face)
            repeat(4) {
                assertNull(controller.onFrameSampled(samples))
                assertEquals(it + 1, controller.uiState.value.steadyFrameCount)
            }
            val emitted = controller.onFrameSampled(samples)
            if (stepIdx < 5) {
                assertNull(emitted)
                // Advance past transition cooldown before next face
                now += 1_000L
            } else {
                finalDraft = emitted
            }
        }

        assertNotNull(finalDraft)
        assertEquals(finalDraft, callbackDraft)
        assertEquals(finalDraft, controller.completedDraft.value)
        assertTrue(controller.uiState.value.isComplete)
        assertEquals(FaceletCube.solved(), finalDraft!!.facelets)
        assertEquals(CameraCubeInputSource.SOURCE_ID, finalDraft.sourceId)
    }

    @Test
    fun `custom anchor remaps guided sequence and flip instructions`() {
        val customAnchor = OrientationAnchor(top = FaceId.D, front = FaceId.R)
        val controller = CameraScanController(
            anchor = customAnchor,
            palette = ColorPalette.Standard,
            advanceCooldownMs = 0L,
        )

        assertEquals(customAnchor.front, controller.uiState.value.currentFaceId)
        assertTrue(controller.uiState.value.flipInstruction.contains("Red"))

        repeat(5) { controller.onFrameSampled(faceLabFor(customAnchor.front)) }
        assertEquals(customAnchor.right, controller.uiState.value.currentFaceId)
        assertTrue(controller.uiState.value.flipInstruction.contains("Rotate cube left"))
    }

    @Test
    fun `cooldown suppresses premature auto-advance while updating preview`() {
        var now = 0L
        val controller = CameraScanController(
            anchor = OrientationAnchor(),
            palette = ColorPalette.Standard,
            advanceCooldownMs = 1_500L,
            clockMs = { now },
        )

        val fSamples = faceLabFor(FaceId.F)
        repeat(5) { controller.onFrameSampled(fSamples) }
        assertEquals(1, controller.uiState.value.currentStepIndex)
        assertTrue(controller.uiState.value.isInTransitionCooldown)

        // Frame arriving 200ms later stays at steadyCount 0 and does NOT advance.
        now = 200L
        controller.onFrameSampled(fSamples)
        assertEquals(1, controller.uiState.value.currentStepIndex)
        assertEquals(0, controller.uiState.value.steadyFrameCount)
        assertEquals(9, controller.uiState.value.livePreviewRgb.size)

        // After cooldown elapses, stability gate resumes normally.
        now = 1_600L
        controller.onFrameSampled(faceLabFor(FaceId.R))
        assertEquals(1, controller.uiState.value.steadyFrameCount)
        assertFalse(controller.uiState.value.isInTransitionCooldown)
    }

    @Test
    fun `undoLastFace and recaptureCurrentFace reset step and stability state`() {
        val controller = CameraScanController(
            anchor = OrientationAnchor(),
            palette = ColorPalette.Standard,
            advanceCooldownMs = 0L,
        )

        // Capture F -> advances to R
        repeat(5) { controller.onFrameSampled(faceLabFor(FaceId.F)) }
        assertEquals(1, controller.uiState.value.currentStepIndex)
        assertTrue(controller.uiState.value.canUndo)

        // Progress halfway on R, then recapture
        repeat(3) { controller.onFrameSampled(faceLabFor(FaceId.R)) }
        assertEquals(3, controller.uiState.value.steadyFrameCount)
        controller.recaptureCurrentFace()
        assertEquals(1, controller.uiState.value.currentStepIndex)
        assertEquals(0, controller.uiState.value.steadyFrameCount)

        // Undo returns to F and removes F from scannedFaces
        controller.undoLastFace()
        assertEquals(0, controller.uiState.value.currentStepIndex)
        assertFalse(controller.uiState.value.canUndo)
        assertFalse(FaceId.F in controller.uiState.value.scannedFaces)
        assertFalse(ScanFaceSlot.FRONT in controller.uiState.value.completedSlots)
    }

    @Test
    fun `toggleTorch flips torchEnabled without resetting progress`() {
        val controller = CameraScanController(
            anchor = OrientationAnchor(),
            palette = ColorPalette.Standard,
            advanceCooldownMs = 0L,
        )
        assertFalse(controller.uiState.value.torchEnabled)
        controller.toggleTorch()
        assertTrue(controller.uiState.value.torchEnabled)
        controller.toggleTorch()
        assertFalse(controller.uiState.value.torchEnabled)
    }
}
