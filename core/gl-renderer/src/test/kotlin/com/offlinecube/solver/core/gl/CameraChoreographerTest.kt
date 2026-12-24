package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.OrientationAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CameraChoreographerTest {
    private val eps = 0.01f

    @Test
    fun shortestYawDeltaWrapsAcrossPlusMinus180WithoutSpinning() {
        assertEquals(20f, CameraChoreographer.shortestYawDeltaDeg(170f, -170f), eps)
        assertEquals(-20f, CameraChoreographer.shortestYawDeltaDeg(-170f, 170f), eps)
        assertEquals(70f, CameraChoreographer.shortestYawDeltaDeg(145f, -145f), eps)
        assertEquals(-70f, CameraChoreographer.shortestYawDeltaDeg(-145f, 145f), eps)
        assertEquals(0f, CameraChoreographer.shortestYawDeltaDeg(35f, 35f), eps)
        assertEquals(-73f, CameraChoreographer.shortestYawDeltaDeg(35f, -38f), eps)
        assertEquals(110f, CameraChoreographer.shortestYawDeltaDeg(35f, 145f), eps)
    }

    @Test
    fun orbitInterpolatesShortestArcAcrossBackSeam() {
        val cam = CameraChoreographer(initialYawDeg = 145f, initialPitchDeg = 28f)
        cam.startOrbit(targetYawDeg = -145f, targetPitchDeg = 28f, durationMs = 320L)
        assertTrue(cam.isOrbiting)

        // Halfway through +70° wraparound from 145° should pass right through 180° (NOT 0°!)
        cam.advance(160L)
        assertEquals(180f, abs(cam.yawDeg), 1.0f)

        // Complete transition
        cam.advance(160L)
        assertFalse(cam.isOrbiting)
        assertEquals(-145f, cam.yawDeg, eps)
        assertEquals(28f, cam.pitchDeg, eps)
    }

    @Test
    fun pitchIsClampedToMinus80AndPlus80() {
        val cam = CameraChoreographer()
        cam.onUserDragDelta(0f, 200f)
        assertEquals(80f, cam.pitchDeg, eps)

        cam.onUserDragDelta(0f, -500f)
        assertEquals(-80f, cam.pitchDeg, eps)

        cam.startOrbit(targetYawDeg = 10f, targetPitchDeg = 120f, durationMs = 0L)
        assertEquals(80f, cam.pitchDeg, eps)

        cam.startOrbit(targetYawDeg = 10f, targetPitchDeg = -120f, durationMs = 0L)
        assertEquals(-80f, cam.pitchDeg, eps)
    }

    @Test
    fun allSixFaceTargetsMatchBlueprintWithDefaultAnchor() {
        val anchor = OrientationAnchor()
        val expected = mapOf(
            FaceId.U to (35f to 28f),
            FaceId.R to (35f to 28f),
            FaceId.F to (35f to 28f),
            FaceId.L to (-38f to 26f),
            FaceId.D to (32f to -30f),
            FaceId.B to (145f to 28f),
        )
        for ((face, target) in expected) {
            val cam = CameraChoreographer(initialYawDeg = 0f, initialPitchDeg = 0f)
            cam.orbitToFace(face, anchor, durationMs = 320L)
            cam.advance(320L)
            assertEquals("Yaw mismatch for $face", target.first, cam.yawDeg, eps)
            assertEquals("Pitch mismatch for $face", target.second, cam.pitchDeg, eps)
        }
    }

    @Test
    fun orbitToFaceRespectsCustomOrientationAnchor() {
        // Hold D on top, F in front -> right = L, left = R, bottom = U, back = B
        val anchor = OrientationAnchor(top = FaceId.D, front = FaceId.F)
        val cam = CameraChoreographer()

        // Physical R is now on user's LEFT side -> should swing to (-38, +26)
        cam.orbitToFace(FaceId.R, anchor, durationMs = 320L)
        cam.advance(320L)
        assertEquals(-38f, cam.yawDeg, eps)
        assertEquals(26f, cam.pitchDeg, eps)

        // Physical U is now on user's BOTTOM side -> should dip to (+32, -30)
        cam.orbitToFace(FaceId.U, anchor, durationMs = 320L)
        cam.advance(320L)
        assertEquals(32f, cam.yawDeg, eps)
        assertEquals(-30f, cam.pitchDeg, eps)
    }

    @Test
    fun manualDragImmediatelyCancelsAutoOrbit() {
        val cam = CameraChoreographer(initialYawDeg = 35f, initialPitchDeg = 28f)
        cam.orbitToFace(FaceId.B, durationMs = 320L)
        assertTrue(cam.isOrbiting)

        cam.advance(80L)
        val yawBeforeDrag = cam.yawDeg
        cam.onUserDragDelta(deltaYawDeg = -10f, deltaPitchDeg = 5f)
        assertFalse("Manual drag must cancel auto-orbit", cam.isOrbiting)

        val yawAfterDrag = cam.yawDeg
        assertEquals(CameraChoreographer.normalizeYawDeg(yawBeforeDrag - 10f), yawAfterDrag, eps)

        // Further advances must not resume old orbit
        cam.advance(500L)
        assertEquals(yawAfterDrag, cam.yawDeg, eps)
    }

    @Test
    fun resetToHomeAndViewLabelClassification() {
        val cam = CameraChoreographer()

        cam.orbitToFace(FaceId.F)
        cam.advance(320L)
        assertEquals("Front", cam.classifyViewLabel())

        cam.orbitToFace(FaceId.L)
        cam.advance(320L)
        assertEquals("Left", cam.classifyViewLabel())

        cam.orbitToFace(FaceId.D)
        cam.advance(320L)
        assertEquals("Bottom", cam.classifyViewLabel())

        cam.orbitToFace(FaceId.B)
        cam.advance(320L)
        assertEquals("Back", cam.classifyViewLabel())

        cam.snapTo(yawDeg = 90f, pitchDeg = 10f)
        assertEquals("Right", cam.classifyViewLabel())

        cam.resetToHome(durationMs = 320L)
        cam.advance(320L)
        assertEquals(35f, cam.yawDeg, eps)
        assertEquals(28f, cam.pitchDeg, eps)
        assertEquals("Front", cam.classifyViewLabel())
    }

    @Test
    fun orbitToFaceletsFramesBackAndLeftStickers() {
        val cam = CameraChoreographer()
        cam.orbitToFacelets(setOf(45, 46, 49)) // B face
        cam.advance(320L)
        assertEquals(145f, cam.yawDeg, eps)
        assertEquals(28f, cam.pitchDeg, eps)

        cam.orbitToFacelets(setOf(36, 39, 40)) // L face
        cam.advance(320L)
        assertEquals(-38f, cam.yawDeg, eps)
        assertEquals(26f, cam.pitchDeg, eps)
    }
}
