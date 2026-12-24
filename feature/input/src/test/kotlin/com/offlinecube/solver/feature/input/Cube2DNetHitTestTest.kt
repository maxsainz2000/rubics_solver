package com.offlinecube.solver.feature.input

import com.offlinecube.solver.core.cube.FaceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Cube2DNetHitTestTest {

    @Test
    fun all54FaceletsHitExactIndicesAcrossMultipleAspectRatios() {
        val viewports = listOf(
            1080f to 1920f, // portrait phone
            800f to 800f,   // square
            1920f to 1080f, // landscape tablet
            360f to 640f,   // compact screen
        )

        for ((width, height) in viewports) {
            val layout = Cube2DNetHitTest.computeLayout(width, height, paddingPx = 16f)
            assertTrue("cellSize must be positive", layout.cellSize > 0f)

            for (expectedIndex in 0 until 54) {
                val rect = Cube2DNetHitTest.tileRect(expectedIndex, layout)
                // Center hit
                assertEquals(
                    "Viewport ${width}x$height center hit mismatch for $expectedIndex",
                    expectedIndex,
                    Cube2DNetHitTest.hitTest(rect.centerX, rect.centerY, layout),
                )
                // Near all 4 interior corners
                val inset = rect.width * 0.05f
                assertEquals(
                    expectedIndex,
                    Cube2DNetHitTest.hitTest(rect.left + inset, rect.top + inset, layout),
                )
                assertEquals(
                    expectedIndex,
                    Cube2DNetHitTest.hitTest(rect.right - inset, rect.top + inset, layout),
                )
                assertEquals(
                    expectedIndex,
                    Cube2DNetHitTest.hitTest(rect.left + inset, rect.bottom - inset, layout),
                )
                assertEquals(
                    expectedIndex,
                    Cube2DNetHitTest.hitTest(rect.right - inset, rect.bottom - inset, layout),
                )
            }
        }
    }

    @Test
    fun canonicalCrossSpatialOrderMatchesSection31() {
        val layout = Cube2DNetHitTest.computeLayout(1200f, 900f)
        val u = Cube2DNetHitTest.faceRect(FaceId.U, layout)
        val l = Cube2DNetHitTest.faceRect(FaceId.L, layout)
        val f = Cube2DNetHitTest.faceRect(FaceId.F, layout)
        val r = Cube2DNetHitTest.faceRect(FaceId.R, layout)
        val b = Cube2DNetHitTest.faceRect(FaceId.B, layout)
        val d = Cube2DNetHitTest.faceRect(FaceId.D, layout)

        // Vertical alignment: U above F above D
        assertEquals(u.left, f.left, 0.01f)
        assertEquals(f.left, d.left, 0.01f)
        assertTrue(u.bottom < f.top)
        assertTrue(f.bottom < d.top)

        // Horizontal alignment: L, F, R, B
        assertEquals(l.top, f.top, 0.01f)
        assertEquals(f.top, r.top, 0.01f)
        assertEquals(r.top, b.top, 0.01f)
        assertTrue(l.right < f.left)
        assertTrue(f.right < r.left)
        assertTrue(r.right < b.left)

        // Verify row-major indexing inside U (0..2 top row, 6..8 bottom row)
        assertEquals(0, Cube2DNetHitTest.hitTest(Cube2DNetHitTest.tileRect(0, layout).centerX, Cube2DNetHitTest.tileRect(0, layout).centerY, layout))
        assertTrue(Cube2DNetHitTest.tileRect(0, layout).centerX < Cube2DNetHitTest.tileRect(2, layout).centerX)
        assertTrue(Cube2DNetHitTest.tileRect(0, layout).centerY < Cube2DNetHitTest.tileRect(6, layout).centerY)
    }

    @Test
    fun emptyMarginsAndGapsReturnNull() {
        val layout = Cube2DNetHitTest.computeLayout(1000f, 800f)

        // Far outside net
        assertNull(Cube2DNetHitTest.hitTest(0f, 0f, layout))
        assertNull(Cube2DNetHitTest.hitTest(999f, 799f, layout))

        // Empty corner slot above L face
        val uRect = Cube2DNetHitTest.faceRect(FaceId.U, layout)
        val lRect = Cube2DNetHitTest.faceRect(FaceId.L, layout)
        assertNull(Cube2DNetHitTest.hitTest(lRect.centerX, uRect.centerY, layout))

        // Inter-face gap between F and R
        val fRect = Cube2DNetHitTest.faceRect(FaceId.F, layout)
        val rRect = Cube2DNetHitTest.faceRect(FaceId.R, layout)
        assertNull(Cube2DNetHitTest.hitTest((fRect.right + rRect.left) * 0.5f, fRect.centerY, layout))

        // Inter-tile gap between sticker 0 and sticker 1 inside U
        val s0 = Cube2DNetHitTest.tileRect(0, layout)
        val s1 = Cube2DNetHitTest.tileRect(1, layout)
        assertNull(Cube2DNetHitTest.hitTest((s0.right + s1.left) * 0.5f, s0.centerY, layout))
    }
}
