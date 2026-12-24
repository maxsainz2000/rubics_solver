package com.offlinecube.solver.feature.camera

import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.DemoScrambler
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BalancedCubeColorAssignerTest {

    private fun scrambledCube(seed: Long): FaceletCube =
        DemoScrambler.scramble(length = 20, random = Random(seed)).toFaceletCube()

    private fun sampleFacesFor(
        cube: FaceletCube,
        transform: (face: FaceId, faceletIndex: Int, baseLab: CieLabColor) -> CieLabColor,
    ): Map<FaceId, List<CieLabColor>> =
        FaceId.entries.associateWith { face ->
            List(9) { local ->
                val idx = face.startFaceletIndex + local
                val trueColor = cube[idx]!!
                val baseRgb = ColorPalette.Standard.faceColorsArgb.getValue(trueColor).toInt()
                val baseLab = CieLabMath.argbToLab(baseRgb)
                transform(trueColor, idx, baseLab)
            }
        }

    private fun applyWarm2700KCast(baseLab: CieLabColor): CieLabColor {
        // Warm 2700K tungsten/LED indoor shift: pushes White strongly toward Yellow (+b),
        // slightly dims blues, and pulls Red closer to Orange (+b, +L).
        val rgb = CieLabMath.labToRgb(baseLab)
        val warmR = (rgb.r * 1.04).toInt().coerceIn(0, 255)
        val warmG = (rgb.g * 0.90).toInt().coerceIn(0, 255)
        val warmB = (rgb.b * 0.62).toInt().coerceIn(0, 255)
        return CieLabMath.rgbToLab(warmR, warmG, warmB)
    }

    @Test
    fun `neutral 6500K scrambled cube achieves 100 percent accuracy and exact 9 per color`() {
        val expected = scrambledCube(seed = 101L)
        val faces = sampleFacesFor(expected) { _, _, lab -> lab }

        val draft = BalancedCubeColorAssigner.assign(faces)
        assertEquals(CameraCubeInputSource.SOURCE_ID, draft.sourceId)
        assertEquals(expected, draft.facelets)

        val counts = draft.facelets.colorCounts()
        for (face in FaceId.entries) {
            assertEquals("Expected 9 stickers for $face", 9, counts[face])
        }

        val confidences = draft.stickerConfidences
        assertNotNull(confidences)
        assertEquals(54, confidences!!.size)
        for (idx in 0 until 54) {
            if (idx in FaceId.CENTER_INDICES) {
                assertEquals(1.0f, confidences[idx], 1e-6f)
            } else {
                assertTrue("Clean sticker $idx confidence too low: ${confidences[idx]}", confidences[idx] > 0.85f)
            }
        }
    }

    @Test
    fun `warm 2700K incandescent color cast achieves 100 percent accuracy`() {
        val expected = scrambledCube(seed = 202L)
        val rng = Random(42L)
        val faces = sampleFacesFor(expected) { _, _, lab ->
            val warm = applyWarm2700KCast(lab)
            // Add mild per-sticker angle shading jitter
            CieLabColor(
                l = warm.l + (rng.nextDouble() - 0.5) * 3.0,
                a = warm.a + (rng.nextDouble() - 0.5) * 2.5,
                b = warm.b + (rng.nextDouble() - 0.5) * 2.5,
            )
        }

        val draft = BalancedCubeColorAssigner.assign(faces)
        assertEquals(expected, draft.facelets)
        for (face in FaceId.entries) {
            assertEquals(9, draft.facelets.colorCounts()[face])
        }
    }

    @Test
    fun `glare-corrupted and noisy samples achieve 100 percent accuracy with balanced counts`() {
        val expected = scrambledCube(seed = 303L)
        val rng = Random(99L)
        val faces = sampleFacesFor(expected) { _, idx, lab ->
            if (idx in FaceId.CENTER_INDICES) {
                lab
            } else if (idx % 7 == 0) {
                // Simulate mild residual specular glare lifting lightness and slightly desaturating chroma
                CieLabColor(
                    l = (lab.l + 8.0).coerceAtMost(99.0),
                    a = lab.a * 0.82,
                    b = lab.b * 0.82,
                )
            } else {
                CieLabColor(
                    l = lab.l + (rng.nextDouble() - 0.5) * 4.5,
                    a = lab.a + (rng.nextDouble() - 0.5) * 4.0,
                    b = lab.b + (rng.nextDouble() - 0.5) * 4.0,
                )
            }
        }

        val draft = BalancedCubeColorAssigner.assign(faces)
        assertEquals(expected, draft.facelets)
        for (face in FaceId.entries) {
            assertEquals(9, draft.facelets.colorCounts()[face])
        }
    }

    @Test
    fun `ambiguous sticker produces low confidence margin while clean stickers stay high`() {
        val expected = FaceletCube.solved()
        val redLab = CieLabMath.argbToLab(ColorPalette.Standard.faceColorsArgb.getValue(FaceId.R).toInt())
        val orangeLab = CieLabMath.argbToLab(ColorPalette.Standard.faceColorsArgb.getValue(FaceId.L).toInt())
        val halfwayRedOrange = CieLabColor(
            l = (redLab.l + orangeLab.l) / 2.0,
            a = (redLab.a + orangeLab.a) / 2.0,
            b = (redLab.b + orangeLab.b) / 2.0,
        )

        val ambiguousIdx = FaceId.R.startFaceletIndex // index 9 (belongs to Red face)
        val faces = sampleFacesFor(expected) { _, idx, lab ->
            if (idx == ambiguousIdx) halfwayRedOrange else lab
        }

        val draft = BalancedCubeColorAssigner.assign(faces)
        val confidences = draft.stickerConfidences!!
        assertTrue(
            "Expected ambiguous sticker confidence < 0.65f, got ${confidences[ambiguousIdx]}",
            confidences[ambiguousIdx] < 0.65f,
        )
        // A clean non-center blue sticker must have high confidence.
        val cleanIdx = FaceId.B.startFaceletIndex
        assertTrue(
            "Expected clean sticker confidence > 0.9f, got ${confidences[cleanIdx]}",
            confidences[cleanIdx] > 0.9f,
        )
    }

    @Test
    fun `balanced assignment executes in under 2ms average and 5ms max`() {
        val expected = scrambledCube(seed = 404L)
        val faces = sampleFacesFor(expected) { _, _, lab -> lab }

        // JVM warmup
        repeat(20) { BalancedCubeColorAssigner.assign(faces) }

        val runs = 50
        var totalNanos = 0L
        var maxMs = 0.0
        repeat(runs) {
            val start = System.nanoTime()
            BalancedCubeColorAssigner.assign(faces)
            val elapsedNanos = System.nanoTime() - start
            totalNanos += elapsedNanos
            val elapsedMs = elapsedNanos / 1_000_000.0
            if (elapsedMs > maxMs) maxMs = elapsedMs
        }

        val avgMs = (totalNanos / runs.toDouble()) / 1_000_000.0
        println("BalancedCubeColorAssigner 48x48 Hungarian runtime: avg=%.3f ms, max=%.3f ms (%d runs)".format(avgMs, maxMs, runs))
        assertTrue("Expected avg runtime < 2.0 ms, got $avgMs ms", avgMs < 2.0)
        assertTrue("Expected max runtime < 5.0 ms, got $maxMs ms", maxMs < 5.0)
    }
}
