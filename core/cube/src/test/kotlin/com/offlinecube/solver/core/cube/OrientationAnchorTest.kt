package com.offlinecube.solver.core.cube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationAnchorTest {

    @Test
    fun defaultAnchorHasRightHandedBasisAndIdentityMatrix() {
        val anchor = OrientationAnchor()
        assertEquals(FaceId.U, anchor.top)
        assertEquals(FaceId.F, anchor.front)
        assertEquals(FaceId.R, anchor.right)
        assertEquals(FaceId.L, anchor.left)
        assertEquals(FaceId.D, anchor.bottom)
        assertEquals(FaceId.B, anchor.back)

        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val actual = anchor.worldRotationMatrix4x4()
        assertEquals(16, actual.size)
        for (i in 0 until 16) {
            assertEquals(identity[i], actual[i], 1e-6f)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSameTopAndFront() {
        OrientationAnchor(top = FaceId.U, front = FaceId.U)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOppositeTopAndFront() {
        OrientationAnchor(top = FaceId.U, front = FaceId.D)
    }

    @Test
    fun all24AnchorsAreUniqueOrthogonalAndRightHanded() {
        assertEquals(24, OrientationAnchor.ALL_24.size)
        assertEquals(24, OrientationAnchor.ALL_24.toSet().size)

        val distinctMatrices = HashSet<List<Float>>()
        for (anchor in OrientationAnchor.ALL_24) {
            val faces = setOf(
                anchor.top,
                anchor.bottom,
                anchor.front,
                anchor.back,
                anchor.right,
                anchor.left,
            )
            assertEquals("Anchor $anchor must cover all 6 faces", 6, faces.size)

            val m = anchor.worldRotationMatrix4x4()
            distinctMatrices.add(m.toList())
            val det = determinant3x3(m)
            assertEquals("Anchor $anchor must have det = +1", 1f, det, 1e-6f)

            // Check orthonormal columns
            val c0 = floatArrayOf(m[0], m[1], m[2])
            val c1 = floatArrayOf(m[4], m[5], m[6])
            val c2 = floatArrayOf(m[8], m[9], m[10])
            assertEquals(1f, dot(c0, c0), 1e-6f)
            assertEquals(1f, dot(c1, c1), 1e-6f)
            assertEquals(1f, dot(c2, c2), 1e-6f)
            assertEquals(0f, dot(c0, c1), 1e-6f)
            assertEquals(0f, dot(c1, c2), 1e-6f)
            assertEquals(0f, dot(c0, c2), 1e-6f)
        }
        assertEquals(24, distinctMatrices.size)
    }

    @Test
    fun all24AnchorsPreserveSolvedStateAndRoundTrip() {
        val solvedFacelets = FaceletCube.solved()
        val solvedCubie = CubieCube.solved()
        val scrambled = CubieCube.solved().applyAll(DemoScrambler.generate(length = 20, seed = 99L))

        for (anchor in OrientationAnchor.ALL_24) {
            assertEquals(solvedFacelets, anchor.conjugateFaceletsToCanonical(solvedFacelets))
            assertEquals(solvedFacelets, anchor.conjugateFaceletsFromCanonical(solvedFacelets))
            assertTrue(anchor.conjugateToCanonical(solvedCubie).isSolved())
            assertTrue(anchor.conjugateFromCanonical(solvedCubie).isSolved())

            val canon = anchor.conjugateToCanonical(scrambled)
            assertEquals(scrambled, anchor.conjugateFromCanonical(canon))

            for (face in FaceId.entries) {
                assertEquals(face, anchor.physicalToCanonical(anchor.canonicalToPhysical(face)))
                assertEquals(face, anchor.canonicalToPhysical(anchor.physicalToCanonical(face)))
            }
        }
    }

    @Test
    fun all24AnchorsCommuteWithAll18Moves() {
        val phys = CubieCube.solved().applyAll(DemoScrambler.generate(length = 18, seed = 777L))

        for (anchor in OrientationAnchor.ALL_24) {
            val canon = anchor.conjugateToCanonical(phys)
            for (move in Move.ALL_18) {
                val lhs = anchor.conjugateToCanonical(phys.apply(move))
                val rhs = canon.apply(anchor.conjugateMoveToCanonical(move))
                assertEquals(
                    "Commutation failed for anchor=$anchor, move=$move",
                    lhs,
                    rhs,
                )
                assertEquals(
                    move,
                    anchor.conjugateMoveToPhysical(anchor.conjugateMoveToCanonical(move)),
                )
            }
        }
    }

    @Test
    fun conjugateFaceletsPreservesNullStickersInRotatedSlots() {
        val anchor = OrientationAnchor(top = FaceId.F, front = FaceId.D)
        val blank = FaceletCube.solved().withSticker(FaceId.F.centerFaceletIndex, null)
        val canon = anchor.conjugateFaceletsToCanonical(blank)
        assertNull(canon[FaceId.U.centerFaceletIndex])
        assertEquals(blank, anchor.conjugateFaceletsFromCanonical(canon))
    }

    private fun determinant3x3(m: FloatArray): Float {
        // Column-major 4x4: col0=(m[0],m[1],m[2]), col1=(m[4],m[5],m[6]), col2=(m[8],m[9],m[10])
        return m[0] * (m[5] * m[10] - m[9] * m[6]) -
            m[4] * (m[1] * m[10] - m[9] * m[2]) +
            m[8] * (m[1] * m[6] - m[5] * m[2])
    }

    private fun dot(a: FloatArray, b: FloatArray): Float =
        a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}
