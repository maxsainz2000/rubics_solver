package com.offlinecube.solver.feature.camera

import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.FaceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CieLabAndDeltaE2000Test {

    @Test
    fun `srgb to lab matches standard D65 reference values`() {
        val white = CieLabMath.rgbToLab(255, 255, 255)
        assertEquals(100.0, white.l, 0.05)
        assertEquals(0.0, white.a, 0.05)
        assertEquals(0.0, white.b, 0.05)

        val black = CieLabMath.rgbToLab(0, 0, 0)
        assertEquals(0.0, black.l, 0.01)
        assertEquals(0.0, black.a, 0.01)
        assertEquals(0.0, black.b, 0.01)

        val red = CieLabMath.rgbToLab(255, 0, 0)
        assertEquals(53.23, red.l, 0.1)
        assertEquals(80.11, red.a, 0.1)
        assertEquals(67.22, red.b, 0.1)

        val green = CieLabMath.rgbToLab(0, 255, 0)
        assertEquals(87.74, green.l, 0.1)
        assertEquals(-86.18, green.a, 0.1)
        assertEquals(83.18, green.b, 0.1)

        val blue = CieLabMath.rgbToLab(0, 0, 255)
        assertEquals(32.30, blue.l, 0.1)
        assertEquals(79.20, blue.a, 0.1)
        assertEquals(-107.86, blue.b, 0.1)
    }

    @Test
    fun `rgb to lab to rgb round-trips standard cube palette`() {
        for (face in FaceId.entries) {
            val argb = ColorPalette.Standard.faceColorsArgb.getValue(face).toInt()
            val expectedR = (argb ushr 16) and 0xFF
            val expectedG = (argb ushr 8) and 0xFF
            val expectedB = argb and 0xFF

            val lab = CieLabMath.argbToLab(argb)
            val roundTrip = CieLabMath.labToRgb(lab)
            assertTrue("R mismatch for $face", abs(roundTrip.r - expectedR) <= 1)
            assertTrue("G mismatch for $face", abs(roundTrip.g - expectedG) <= 1)
            assertTrue("B mismatch for $face", abs(roundTrip.b - expectedB) <= 1)
        }
    }

    @Test
    fun `yuvToRgb handles neutral white black gray and chroma extremes`() {
        val white = CieLabMath.yuvToRgb(255, 128, 128)
        assertEquals(RgbSample(255, 255, 255), white)

        val black = CieLabMath.yuvToRgb(0, 128, 128)
        assertEquals(RgbSample(0, 0, 0), black)

        val gray = CieLabMath.yuvToRgb(128, 128, 128)
        assertEquals(RgbSample(128, 128, 128), gray)

        val redTint = CieLabMath.yuvToRgb(120, 90, 240)
        assertTrue(redTint.r > redTint.g && redTint.r > redTint.b)

        val blueTint = CieLabMath.yuvToRgb(120, 240, 110)
        assertTrue(blueTint.b > blueTint.r && blueTint.b > blueTint.g)
    }

    @Test
    fun `deltaE2000 satisfies identity and symmetry`() {
        val samples = FaceId.entries.map { face ->
            CieLabMath.argbToLab(ColorPalette.Standard.faceColorsArgb.getValue(face).toInt())
        }
        for (a in samples) {
            assertEquals(0.0, DeltaE2000.deltaE2000(a, a), 1e-12)
            for (b in samples) {
                assertEquals(
                    DeltaE2000.deltaE2000(a, b),
                    DeltaE2000.deltaE2000(b, a),
                    1e-12,
                )
            }
        }
    }

    @Test
    fun `deltaE2000 matches Sharma Wu Dalal 2005 reference pairs`() {
        // Subset of Table 1 from Sharma, Wu, and Dalal (2005)
        data class RefPair(val c1: CieLabColor, val c2: CieLabColor, val expected: Double)

        val pairs = listOf(
            // Pair 1: classic chromatic pair
            RefPair(CieLabColor(50.0, 2.6772, -79.7751), CieLabColor(50.0, 0.0, -82.7485), 2.0425),
            // Pair 2: blue region with RT rotation term
            RefPair(CieLabColor(50.0, 3.1571, -77.2803), CieLabColor(50.0, 0.0, -82.7485), 2.8615),
            // Pair 3: low-chroma gray pair testing G factor
            RefPair(CieLabColor(50.0, 2.8361, -74.0200), CieLabColor(50.0, 0.0, -82.7485), 3.4412),
            // Pair 4: negative a*
            RefPair(CieLabColor(50.0, -1.3802, -84.2814), CieLabColor(50.0, 0.0, -82.7485), 1.0000),
            // Pair 7: hue wraparound near 0/360 degrees
            RefPair(CieLabColor(50.0, 2.5, 0.0), CieLabColor(50.0, 0.0, -2.5), 4.3065),
            // Pair 11: high lightness
            RefPair(CieLabColor(50.0, 2.5, 0.0), CieLabColor(73.0, 25.0, -18.0), 27.1492),
            // Pair 19: blue/purple wraparound
            RefPair(CieLabColor(2.0776, 0.0795, -1.1350), CieLabColor(0.9033, -0.0636, -0.5514), 0.9082),
            // Pair 24: pure neutral + hue difference
            RefPair(CieLabColor(50.0, 0.0, 0.0), CieLabColor(50.0, -1.0, 2.0), 2.3669),
            // Pair 25: identical lightness, zero chroma
            RefPair(CieLabColor(60.2574, -34.0099, 36.2677), CieLabColor(60.4626, -34.1751, 39.4387), 1.2644),
            // Pair 29: warm red/orange hues
            RefPair(CieLabColor(63.0109, -31.0961, -5.8663), CieLabColor(62.8187, -29.7946, -4.0864), 1.2630),
            // Pair 34: zero chroma edge case (10 / (1 + 0.015*25/sqrt(45)))
            RefPair(CieLabColor(50.0, 0.0, 0.0), CieLabColor(60.0, 0.0, 0.0), 9.4706),
        )

        for ((idx, pair) in pairs.withIndex()) {
            val actual = DeltaE2000.deltaE2000(pair.c1, pair.c2)
            assertEquals("Pair #$idx mismatch", pair.expected, actual, 0.005)
        }
    }

    @Test
    fun `deltaE2000 cleanly separates Red vs Orange and White vs Yellow`() {
        val red = CieLabMath.argbToLab(ColorPalette.Standard.faceColorsArgb.getValue(FaceId.R).toInt())
        val orange = CieLabMath.argbToLab(ColorPalette.Standard.faceColorsArgb.getValue(FaceId.L).toInt())
        val white = CieLabMath.argbToLab(ColorPalette.Standard.faceColorsArgb.getValue(FaceId.U).toInt())
        val yellow = CieLabMath.argbToLab(ColorPalette.Standard.faceColorsArgb.getValue(FaceId.D).toInt())

        val redOrangeDe = DeltaE2000.deltaE2000(red, orange)
        val whiteYellowDe = DeltaE2000.deltaE2000(white, yellow)

        assertTrue("Expected clear Red/Orange separation, got $redOrangeDe", redOrangeDe > 12.0)
        assertTrue("Expected clear White/Yellow separation, got $whiteYellowDe", whiteYellowDe > 25.0)
    }
}
