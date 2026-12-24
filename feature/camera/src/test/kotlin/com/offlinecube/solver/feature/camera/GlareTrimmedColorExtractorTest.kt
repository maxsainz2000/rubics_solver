package com.offlinecube.solver.feature.camera

import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.FaceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlareTrimmedColorExtractorTest {

    @Test
    fun `extractFaceLabFromArgb ignores black borders glare highlights and dark shadows`() {
        val width = 300
        val height = 300
        val pixels = IntArray(width * height) { 0xFF000000.toInt() } // black plastic background
        val roi = PixelRect(left = 0, top = 0, right = 300, bottom = 300)

        val cellColors = listOf(
            FaceId.U, FaceId.R, FaceId.F,
            FaceId.D, FaceId.L, FaceId.B,
            FaceId.R, FaceId.U, FaceId.F,
        ).map { face -> ColorPalette.Standard.faceColorsArgb.getValue(face).toInt() }

        val cellSize = 100
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                val baseColor = cellColors[row * 3 + col]
                val cellLeft = col * cellSize
                val cellTop = row * cellSize

                // Fill interior [10..90) leaving 10px black plastic border on all sides.
                for (y in cellTop + 10 until cellTop + 90) {
                    for (x in cellLeft + 10 until cellLeft + 90) {
                        pixels[y * width + x] = baseColor
                    }
                }

                // Inside the inner 40% crop [30..70) = 40×40 = 1600 pixels:
                // Inject 10% blown-out pure white glare (160 pixels) -> dropped by top 15% trim.
                // Inject 10% dark shadow bevel (160 pixels) -> dropped by bottom 15% trim.
                var injected = 0
                for (y in cellTop + 30 until cellTop + 70) {
                    for (x in cellLeft + 30 until cellLeft + 70) {
                        when {
                            injected < 160 -> pixels[y * width + x] = 0xFFFFFFFF.toInt() // pure white glare
                            injected < 320 -> pixels[y * width + x] = 0xFF050505.toInt() // deep shadow
                        }
                        injected++
                    }
                }
            }
        }

        val extracted = GlareTrimmedColorExtractor.extractFaceLabFromArgb(pixels, width, height, roi)
        assertEquals(9, extracted.size)

        for (i in 0 until 9) {
            val expectedLab = CieLabMath.argbToLab(cellColors[i])
            val de = DeltaE2000.deltaE2000(expectedLab, extracted[i])
            assertTrue("Cell $i expected ΔE < 0.01, got $de (expected=$expectedLab actual=${extracted[i]})", de < 0.01)
        }
    }

    @Test
    fun `extractFaceLabFromArgb ignores outer 30 percent cell margins completely`() {
        val width = 300
        val height = 300
        // Fill entire image with bright neon magenta decoy
        val pixels = IntArray(width * height) { 0xFFFF00FF.toInt() }
        val roi = PixelRect(left = 0, top = 0, right = 300, bottom = 300)

        val trueColor = ColorPalette.Standard.faceColorsArgb.getValue(FaceId.F).toInt()
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                // Only paint the inner 40% box [30..70)
                for (y in row * 100 + 30 until row * 100 + 70) {
                    for (x in col * 100 + 30 until col * 100 + 70) {
                        pixels[y * width + x] = trueColor
                    }
                }
            }
        }

        val extracted = GlareTrimmedColorExtractor.extractFaceLabFromArgb(pixels, width, height, roi)
        val expected = CieLabMath.argbToLab(trueColor)
        for (i in 0 until 9) {
            assertEquals(0.0, DeltaE2000.deltaE2000(expected, extracted[i]), 1e-9)
        }
    }

    @Test
    fun `extractFaceSampleFromYuv handles uniform and rotated frames`() {
        val width = 60
        val height = 60
        // Fill YUV with neutral gray (Y=180, U=128, V=128)
        val yBytes = ByteArray(width * height) { 180.toByte() }
        val uBytes = ByteArray((width / 2) * (height / 2)) { 128.toByte() }
        val vBytes = ByteArray((width / 2) * (height / 2)) { 128.toByte() }

        val extracted0 = GlareTrimmedColorExtractor.extractFaceSampleFromYuv(
            yBytes = yBytes,
            uBytes = uBytes,
            vBytes = vBytes,
            width = width,
            height = height,
            yRowStride = width,
            yPixelStride = 1,
            uvRowStride = width / 2,
            uvPixelStride = 1,
            roiRect = PixelRect(0, 0, width, height),
            rotationDegrees = 0,
        )
        val extracted90 = GlareTrimmedColorExtractor.extractFaceSampleFromYuv(
            yBytes = yBytes,
            uBytes = uBytes,
            vBytes = vBytes,
            width = width,
            height = height,
            yRowStride = width,
            yPixelStride = 1,
            uvRowStride = width / 2,
            uvPixelStride = 1,
            roiRect = PixelRect(0, 0, width, height),
            rotationDegrees = 90,
        )

        val expectedRgb = RgbSample(180, 180, 180)
        assertEquals(9, extracted0.labColors.size)
        assertEquals(9, extracted90.labColors.size)
        for (i in 0 until 9) {
            assertEquals(expectedRgb, extracted0.rgbPreviews[i])
            assertEquals(expectedRgb, extracted90.rgbPreviews[i])
        }
    }
}
