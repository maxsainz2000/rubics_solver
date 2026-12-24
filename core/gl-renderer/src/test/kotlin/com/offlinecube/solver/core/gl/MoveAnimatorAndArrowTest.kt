package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.TurnAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MoveAnimatorAndArrowTest {
    private val eps = 0.01f

    @Test
    fun idleNudgeFollowsPauseOutSettleCycleAndDirection() {
        val cw = Move(FaceId.R, TurnAmount.CW_90)
        val ccw = Move(FaceId.R, TurnAmount.CCW_90)
        val half = Move(FaceId.R, TurnAmount.HALF_180)

        // During 0.8s pause -> 0°
        assertEquals(0f, MoveAnimator.nudgeAngleDeg(cw, 0.0f), eps)
        assertEquals(0f, MoveAnimator.nudgeAngleDeg(cw, 0.79f), eps)

        // Peak at end of nudge-out (0.8 + 0.35 = 1.15s)
        assertEquals(-6f, MoveAnimator.nudgeAngleDeg(cw, 1.15f), eps)
        assertEquals(6f, MoveAnimator.nudgeAngleDeg(ccw, 1.15f), eps)
        assertEquals(-6f, MoveAnimator.nudgeAngleDeg(half, 1.15f), eps)

        // Mid-nudge-out (~0.975s) should be halfway (~-3°)
        assertEquals(-3f, MoveAnimator.nudgeAngleDeg(cw, 0.975f), 0.1f)

        // End of settle (1.40s) wraps smoothly back to 0°
        assertEquals(0f, MoveAnimator.nudgeAngleDeg(cw, 1.40f), eps)
    }

    @Test
    fun previewSuspendsDuringManualDragAndFullTurn() {
        val animator = MoveAnimator()
        val previewMove = Move(FaceId.U, TurnAmount.CW_90)

        // Advance into nudge-out while idle
        animator.advance(950L, previewMove, previewEnabled = true, isUserDragging = false)
        val nudging = animator.advance(200L, previewMove, previewEnabled = true, isUserDragging = false)
        assertNotNull(nudging)
        assertFalse(nudging!!.isFullTurn)
        assertTrue(abs(nudging.angleDeg) > 1f)

        // User drag suspends preview immediately
        val duringDrag = animator.advance(16L, previewMove, previewEnabled = true, isUserDragging = true)
        assertNull(duringDrag)

        // Starting full turn overrides preview
        var completed = 0
        animator.startTurn(Move(FaceId.F, TurnAmount.CW_90), playbackSpeed = 1f) { completed++ }
        val turning = animator.advance(100L, previewMove, previewEnabled = true, isUserDragging = false)
        assertNotNull(turning)
        assertTrue(turning!!.isFullTurn)
        assertEquals(FaceId.F, turning.move.face)
        assertEquals(0, completed)
    }

    @Test
    fun fullTurnEasingAndSpeedScalingAndAtomicCompletion() {
        val animator = MoveAnimator()

        // 90° CW at 1.0x -> 350 ms to -90°
        var calls = 0
        animator.startTurn(Move(FaceId.U, TurnAmount.CW_90), playbackSpeed = 1f) { calls++ }
        val mid = animator.advance(175L, previewMove = null, previewEnabled = false, isUserDragging = false)
        assertNotNull(mid)
        assertEquals(-45f, mid!!.angleDeg, 0.5f)
        assertEquals(0, calls)

        val end = animator.advance(175L, previewMove = null, previewEnabled = false, isUserDragging = false)
        assertNull(end)
        assertEquals(1, calls)
        assertFalse(animator.isAnimatingTurn)

        // 180° at 2.0x -> 240 ms to -180°
        assertEquals(240f, MoveAnimator.durationMsFor(Move(FaceId.R, TurnAmount.HALF_180), 2f), eps)
        // Clamping beyond bounds (0.1x -> 0.5x = 700ms; 5x -> 2.0x = 175ms)
        assertEquals(700f, MoveAnimator.durationMsFor(Move(FaceId.R, TurnAmount.CW_90), 0.1f), eps)
        assertEquals(175f, MoveAnimator.durationMsFor(Move(FaceId.R, TurnAmount.CW_90), 5.0f), eps)

        // Starting a new turn completes the previous callback atomically
        var firstDone = 0
        var secondDone = 0
        animator.startTurn(Move(FaceId.L, TurnAmount.CCW_90), 1f) { firstDone++ }
        animator.advance(100L, null, false, false)
        animator.startTurn(Move(FaceId.D, TurnAmount.HALF_180), 2f) { secondDone++ }
        assertEquals(1, firstDone)
        assertEquals(0, secondDone)
        animator.advance(240L, null, false, false)
        assertEquals(1, secondDone)
    }

    @Test
    fun curvedArrowMeshSingleVsDoubleChevronAndCcwMirroring() {
        val singleCw = CurvedArrowMesh.build(isDoubleTurn = false, isCounterClockwise = false)
        val singleCcw = CurvedArrowMesh.build(isDoubleTurn = false, isCounterClockwise = true)
        val doubleCw = CurvedArrowMesh.build(isDoubleTurn = true, isCounterClockwise = false)

        assertEquals(1, singleCw.chevronCount)
        assertEquals(1, singleCcw.chevronCount)
        assertEquals(2, doubleCw.chevronCount)
        assertTrue(doubleCw.arcSpanDeg > singleCw.arcSpanDeg)
        assertEquals(95f, singleCw.arcSpanDeg, eps)
        assertEquals(150f, doubleCw.arcSpanDeg, eps)
        assertTrue(doubleCw.indexCount > singleCw.indexCount)

        for (mesh in listOf(singleCw, singleCcw, doubleCw)) {
            assertTrue(mesh.vertexCount > 0)
            assertTrue(mesh.indexCount > 0)
            for (v in mesh.vertices) {
                assertTrue("Arrow vertex component must be finite", v.isFinite())
            }
            for (idx in mesh.indices) {
                assertTrue("Arrow index out of bounds: $idx", idx in 0 until mesh.vertexCount)
            }
        }

        // Verify CW vs CCW arrowhead tips sit on opposite sides of the midpoint angle
        val cwTipX = singleCw.vertices[singleCw.vertices.size - 4 * ArrowMeshData.FLOATS_PER_VERTEX]
        val ccwTipX = singleCcw.vertices[singleCcw.vertices.size - 4 * ArrowMeshData.FLOATS_PER_VERTEX]
        assertTrue("CW and CCW tips should be separated cleanly", abs(cwTipX - ccwTipX) > 0.5f)
    }

    @Test
    fun arrowFaceOrientationMatricesAreProperRightHanded() {
        for (face in FaceId.entries) {
            val m = CurvedArrowMesh.faceOrientationMatrix(face)
            val xCol = Vec3(m[0], m[1], m[2])
            val yCol = Vec3(m[4], m[5], m[6])
            val zCol = Vec3(m[8], m[9], m[10])

            // yCol must match physical outward normal
            assertEquals(CubeCoordinateMapping.faceNormal(face), yCol)
            // det = x . (y x z) == +1
            val det = xCol dot (yCol cross zCol)
            assertEquals("Determinant must be +1 for $face", 1f, det, 1e-4f)
            // Orthogonal unit axes
            assertEquals(0f, xCol dot yCol, 1e-4f)
            assertEquals(0f, yCol dot zCol, 1e-4f)
            assertEquals(0f, zCol dot xCol, 1e-4f)
        }
    }

    @Test
    fun arrowProjectionReturnsDoubleTurnBadgeInsideViewport() {
        val viewportW = 1080
        val viewportH = 1920
        val proj = Mat4.perspective(42f, viewportW.toFloat() / viewportH.toFloat(), 0.5f, 35f)
        val model = Mat4.identity()

        // 90° moves emit no badge
        val camHome = CameraChoreographer()
        val vpHome = Mat4.multiply(proj, camHome.viewMatrix())
        assertNull(ArrowProjection.projectDoubleTurnBadge(Move(FaceId.U, TurnAmount.CW_90), model, vpHome, viewportW, viewportH))
        assertNull(ArrowProjection.projectDoubleTurnBadge(Move(FaceId.R, TurnAmount.CCW_90), model, vpHome, viewportW, viewportH))

        // All 6 faces' 180° badges project cleanly inside the screen when framed by choreographer
        for (face in FaceId.entries) {
            val cam = CameraChoreographer()
            cam.orbitToFace(face)
            cam.advance(320L)
            val vp = Mat4.multiply(proj, cam.viewMatrix(distanceOverride = 9.5f))
            val badge = ArrowProjection.projectDoubleTurnBadge(
                move = Move(face, TurnAmount.HALF_180),
                cubeModelMatrix = model,
                viewProjMatrix = vp,
                viewportW = viewportW,
                viewportH = viewportH,
            )
            assertNotNull("Expected ×2 badge for $face", badge)
            assertEquals("×2 · 180°", badge!!.text)
            assertTrue("Badge for $face should be visible onscreen (got $badge)", badge.visible)
            assertTrue(badge.xPx in 0f..viewportW.toFloat())
            assertTrue(badge.yPx in 0f..viewportH.toFloat())
        }

        // Degenerate viewport returns invisible badge
        val hidden = ArrowProjection.projectDoubleTurnBadge(Move(FaceId.U, TurnAmount.HALF_180), model, vpHome, 0, 0)
        assertNotNull(hidden)
        assertFalse(hidden!!.visible)
    }
}
