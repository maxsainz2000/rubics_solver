package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.FaceCoordinateBasis
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CubeRayPickerTest {
    private val viewportW = 1080
    private val viewportH = 1920
    private val aspect = viewportW.toFloat() / viewportH.toFloat()
    private val proj = Mat4.perspective(fovYDeg = 42f, aspect = aspect, near = 0.5f, far = 35f)

    private fun faceLookView(face: FaceId, distance: Float = 8f): FloatArray {
        val n = CubeCoordinateMapping.faceNormal(face)
        val up = when (face) {
            FaceId.U -> Vec3(0f, 0f, -1f)
            FaceId.D -> Vec3(0f, 0f, 1f)
            else -> Vec3(0f, 1f, 0f)
        }
        return Mat4.lookAt(eye = n * distance, center = Vec3.ZERO, up = up)
    }

    private fun projectToPx(vp: FloatArray, model: FloatArray, worldPoint: Vec3): ProjectedScreenPoint {
        val mvp = Mat4.multiply(vp, model)
        return Mat4.projectToScreen(mvp, worldPoint, viewportW, viewportH)
    }

    @Test
    fun hitsAll54FaceletsFromDirectFaceCameras() {
        val identity = Mat4.identity()
        for (faceletIdx in 0 until 54) {
            val expectedFace = FaceId.entries[faceletIdx / 9]
            val basis = FaceCoordinateBasis.forFace(expectedFace)
            val (expectedCol, expectedRow) = basis.colRowOf(faceletIdx)

            val view = faceLookView(expectedFace)
            val vp = Mat4.multiply(proj, view)
            val center = CubeCoordinateMapping.stickerOuterCenter(faceletIdx)
            val screen = projectToPx(vp, identity, center)
            assertTrue("Facelet $faceletIdx should project inside viewport", screen.visible)

            val hit = CubeRayPicker.pick(
                xPx = screen.xPx,
                yPx = screen.yPx,
                viewportW = viewportW,
                viewportH = viewportH,
                viewProjMatrix = vp,
            )
            assertNotNull("Expected hit on facelet $faceletIdx", hit)
            assertEquals("Face mismatch for facelet $faceletIdx", expectedFace, hit!!.face)
            assertEquals("Row mismatch for facelet $faceletIdx", expectedRow, hit.row)
            assertEquals("Col mismatch for facelet $faceletIdx", expectedCol, hit.col)
            assertEquals("Index mismatch for facelet $faceletIdx", faceletIdx, hit.faceletIndex)
        }
    }

    @Test
    fun hitsVisibleFaceletsFromObliqueChoreographerAngles() {
        val cameraAngles = listOf(
            35f to 28f,   // Home (U, R, F)
            -38f to 26f,  // Left (U, L, F)
            32f to -30f,  // Bottom (D, R, F)
            145f to 28f,  // Back (U, R, B)
            -145f to 28f, // Back-Left (U, L, B)
            -35f to -30f, // Bottom-Left (D, L, F)
            145f to -30f, // Bottom-Back (D, R, B)
        )
        val pickedIndices = HashSet<Int>()
        val identity = Mat4.identity()

        for ((yaw, pitch) in cameraAngles) {
            val cam = CameraChoreographer(initialYawDeg = yaw, initialPitchDeg = pitch, initialDistance = 10f)
            val camPos = cam.cameraPosition()
            val vp = Mat4.multiply(proj, cam.viewMatrix())

            for (faceletIdx in 0 until 54) {
                val (cubiePos, nInt) = FaceCoordinateBasis.stickerPositionAndNormal(faceletIdx)
                val normal = Vec3(nInt.x.toFloat(), nInt.y.toFloat(), nInt.z.toFloat())
                val center = CubeCoordinateMapping.stickerOuterCenter(faceletIdx)
                val toCam = (camPos - center).normalized()
                // Only test stickers clearly facing this camera.
                if ((normal dot toCam) < 0.25f) continue

                val screen = projectToPx(vp, identity, center)
                assertTrue("Visible sticker $faceletIdx at ($yaw,$pitch) should project onscreen", screen.visible)
                val hit = CubeRayPicker.pick(screen.xPx, screen.yPx, viewportW, viewportH, vp)
                assertNotNull("Expected hit on facelet $faceletIdx at ($yaw,$pitch)", hit)
                assertEquals(
                    "Wrong facelet picked at ($yaw,$pitch) for cubie=$cubiePos",
                    faceletIdx,
                    hit!!.faceletIndex,
                )
                pickedIndices.add(hit.faceletIndex)
            }
        }

        assertEquals("Oblique angles together must hit all 54 facelets", 54, pickedIndices.size)
    }

    @Test
    fun hitsAll54FaceletsUnderRotatedOrientationAnchors() {
        val anchors = listOf(
            OrientationAnchor(top = FaceId.R, front = FaceId.F),
            OrientationAnchor(top = FaceId.D, front = FaceId.F),
            OrientationAnchor(top = FaceId.F, front = FaceId.L),
            OrientationAnchor(top = FaceId.B, front = FaceId.U),
        )

        for (anchor in anchors) {
            val model = CubeCoordinateMapping.anchorModelToWorldMatrix(anchor)
            for (faceletIdx in 0 until 54) {
                val physicalFace = FaceId.entries[faceletIdx / 9]
                val canonicalFace = anchor.physicalToCanonical(physicalFace)
                val view = faceLookView(canonicalFace)
                val vp = Mat4.multiply(proj, view)
                val center = CubeCoordinateMapping.stickerOuterCenter(faceletIdx)
                val screen = projectToPx(vp, model, center)
                assertTrue("Anchor $anchor facelet $faceletIdx should be visible", screen.visible)

                val hit = CubeRayPicker.pick(
                    xPx = screen.xPx,
                    yPx = screen.yPx,
                    viewportW = viewportW,
                    viewportH = viewportH,
                    viewProjMatrix = vp,
                    anchor = anchor,
                )
                assertNotNull("Anchor $anchor missed facelet $faceletIdx", hit)
                assertEquals(
                    "Anchor $anchor mismatch for physical facelet $faceletIdx",
                    faceletIdx,
                    hit!!.faceletIndex,
                )
            }
        }
    }

    @Test
    fun all24AnchorsPickCorrectCenterFacelets() {
        for (anchor in OrientationAnchor.ALL_24) {
            val model = CubeCoordinateMapping.anchorModelToWorldMatrix(anchor)
            // Look straight down world +Y (top), +Z (front), +X (right)
            val checks = listOf(
                FaceId.U to anchor.top,
                FaceId.F to anchor.front,
                FaceId.R to anchor.right,
                FaceId.D to anchor.bottom,
                FaceId.L to anchor.left,
                FaceId.B to anchor.back,
            )
            for ((canonicalDir, expectedPhysicalFace) in checks) {
                val vp = Mat4.multiply(proj, faceLookView(canonicalDir))
                val hit = CubeRayPicker.pick(
                    xPx = viewportW * 0.5f,
                    yPx = viewportH * 0.5f,
                    viewportW = viewportW,
                    viewportH = viewportH,
                    viewProjMatrix = vp,
                    anchor = anchor,
                )
                assertNotNull(hit)
                assertEquals(
                    "Anchor $anchor looking from $canonicalDir should hit $expectedPhysicalFace center",
                    expectedPhysicalFace.centerFaceletIndex,
                    hit!!.faceletIndex,
                )
                // Also verify explicit model overload matches anchor overload
                val hitExplicit = CubeRayPicker.pick(
                    xPx = viewportW * 0.5f,
                    yPx = viewportH * 0.5f,
                    viewportW = viewportW,
                    viewportH = viewportH,
                    viewProjMatrix = vp,
                    modelMatrix = model,
                )
                assertEquals(hit, hitExplicit)
            }
        }
    }

    @Test
    fun missesOutsideCubeAndDegenerateInputs() {
        val vp = Mat4.multiply(proj, faceLookView(FaceId.F))
        // Far corners of screen must miss the cube
        assertNull(CubeRayPicker.pick(0f, 0f, viewportW, viewportH, vp))
        assertNull(CubeRayPicker.pick(viewportW.toFloat(), 0f, viewportW, viewportH, vp))
        assertNull(CubeRayPicker.pick(0f, viewportH.toFloat(), viewportW, viewportH, vp))
        assertNull(CubeRayPicker.pick(viewportW.toFloat(), viewportH.toFloat(), viewportW, viewportH, vp))

        // Invalid viewport dimensions
        assertNull(CubeRayPicker.pick(50f, 50f, 0, viewportH, vp))
        assertNull(CubeRayPicker.pick(50f, 50f, viewportW, 0, vp))

        // Singular matrix returns null gracefully
        assertNull(CubeRayPicker.pick(50f, 50f, viewportW, viewportH, FloatArray(16)))

        // Origin inside box returns null
        assertNull(CubeRayPicker.intersectAabb(Vec3.ZERO, Vec3(0f, 0f, 1f)))
    }

    @Test
    fun rayPickAndRotationSignAgree100PercentWithCubieCubeAfterAll18Moves() {
        val solvedFacelets = FaceletCube.solved()
        val solvedCubie = CubieCube.solved()

        for (move in Move.ALL_18) {
            val movedFacelets = solvedCubie.apply(move).toFaceletCube()

            for (srcIdx in 0 until 54) {
                val (cubiePos, normal) = FaceCoordinateBasis.stickerPositionAndNormal(srcIdx)
                val inSlice = CubeCoordinateMapping.isCubieInFaceSlice(cubiePos, move.face)
                val destPos = if (inSlice) {
                    CubeCoordinateMapping.rotateIntVec(cubiePos, move.face, move.amount)
                } else {
                    cubiePos
                }
                val destNormal = if (inSlice) {
                    CubeCoordinateMapping.rotateIntVec(normal, move.face, move.amount)
                } else {
                    normal
                }
                val expectedDestIdx = FaceCoordinateBasis.faceletIndexFor(destPos, destNormal)

                // Ray-pick the destination sticker center from its outward normal
                val destFace = FaceId.entries[expectedDestIdx / 9]
                val vp = Mat4.multiply(proj, faceLookView(destFace))
                val destCenter = CubeCoordinateMapping.stickerOuterCenter(expectedDestIdx)
                val screen = projectToPx(vp, Mat4.identity(), destCenter)
                val hit = CubeRayPicker.pick(screen.xPx, screen.yPx, viewportW, viewportH, vp)
                assertNotNull("Expected hit on $expectedDestIdx after $move", hit)
                assertEquals(expectedDestIdx, hit!!.faceletIndex)

                assertEquals(
                    "After $move, sticker from $srcIdx landed at $expectedDestIdx, mismatch with CubieCube.toFaceletCube()",
                    solvedFacelets[srcIdx],
                    movedFacelets[hit.faceletIndex],
                )
            }
        }
    }
}
