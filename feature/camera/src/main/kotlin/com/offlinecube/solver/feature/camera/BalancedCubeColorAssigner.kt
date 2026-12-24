package com.offlinecube.solver.feature.camera

import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.feature.input.CubeDraftResult
import kotlin.math.exp

/**
 * Globally optimal balanced 8-slot sticker color assigner operating in relative CIE L*a*b* space.
 *
 * Uses the 6 scanned center stickers (index `4` of each face) as dynamic per-session color
 * centroids `μ_k`, builds a `48 × 6` [DeltaE2000] cost matrix, expands it to `48 × 48`
 * (8 slots per color), and solves the minimum-cost perfect matching using the pure-Kotlin
 * O(N^3) Hungarian (Kuhn-Munkres) algorithm.
 */
object BalancedCubeColorAssigner {
    private const val FACE_COUNT = 6
    private const val STICKERS_PER_FACE = 9
    private const val CENTER_LOCAL_INDEX = 4
    private const val NON_CENTER_PER_COLOR = 8
    private const val NON_CENTER_COUNT = FACE_COUNT * NON_CENTER_PER_COLOR // 48

    // Sigmoid calibration for margin = ΔE_2ndBest - ΔE_assigned:
    // margin = 0 -> 0.22, margin = 5 -> 0.50, margin = 7 -> 0.62 (< 0.65), margin = 15 -> 0.92.
    private const val CONFIDENCE_MIDPOINT_MARGIN = 5.0
    private const val CONFIDENCE_SCALE = 4.0

    /**
     * Assigns all 54 cube facelets from 6 scanned faces (each containing 9 [CieLabColor] values
     * in canonical row-major order, with index `4` as the face's center centroid).
     *
     * Guarantees every [FaceId] appears **exactly 9 times** (1 locked center + 8 matched stickers)
     * and returns per-sticker confidence scores in `0f..1f` (centers fixed at `1.0f`).
     */
    fun assign(
        faceSamples: Map<FaceId, List<CieLabColor>>,
        sourceId: String = CameraCubeInputSource.SOURCE_ID,
    ): CubeDraftResult {
        val faces = FaceId.entries
        val centroids = Array(FACE_COUNT) { k ->
            val face = faces[k]
            val samples = faceSamples[face]
                ?: throw IllegalArgumentException("Missing scanned face samples for $face")
            require(samples.size == STICKERS_PER_FACE) {
                "Expected 9 samples for face $face, got ${samples.size}"
            }
            samples[CENTER_LOCAL_INDEX]
        }

        // Gather the 48 non-center samples and their canonical facelet indices (0..53).
        val nonCenterIndices = IntArray(NON_CENTER_COUNT)
        val nonCenterSamples = Array(NON_CENTER_COUNT) { CieLabColor(0.0, 0.0, 0.0) }
        var cursor = 0
        for (face in faces) {
            val samples = faceSamples.getValue(face)
            for (local in 0 until STICKERS_PER_FACE) {
                if (local == CENTER_LOCAL_INDEX) continue
                nonCenterIndices[cursor] = face.startFaceletIndex + local
                nonCenterSamples[cursor] = samples[local]
                cursor++
            }
        }

        // Build 48×6 perceptual cost matrix using CIEDE2000 against the 6 dynamic center centroids.
        val cost48x6 = Array(NON_CENTER_COUNT) { i ->
            val sample = nonCenterSamples[i]
            DoubleArray(FACE_COUNT) { k ->
                DeltaE2000.deltaE2000(sample, centroids[k])
            }
        }

        // Expand 48×6 into a square 48×48 cost matrix (each color replicated 8 times).
        val cost48x48 = Array(NON_CENTER_COUNT) { i ->
            val row = cost48x6[i]
            DoubleArray(NON_CENTER_COUNT) { slot ->
                row[slot / NON_CENTER_PER_COLOR]
            }
        }

        val assignedSlotForRow = solveHungarianMinCost(cost48x48)

        val stickers = arrayOfNulls<FaceId>(54)
        val confidences = FloatArray(54)

        // Lock centers directly to their corresponding FaceId with confidence 1.0f.
        for (face in faces) {
            val centerIdx = face.centerFaceletIndex
            stickers[centerIdx] = face
            confidences[centerIdx] = 1.0f
        }

        // Populate assigned non-center stickers and compute margin-based confidence.
        for (i in 0 until NON_CENTER_COUNT) {
            val faceletIdx = nonCenterIndices[i]
            val assignedColorIdx = assignedSlotForRow[i] / NON_CENTER_PER_COLOR
            stickers[faceletIdx] = faces[assignedColorIdx]

            val row = cost48x6[i]
            val assignedCost = row[assignedColorIdx]
            var secondBestCost = Double.POSITIVE_INFINITY
            for (k in 0 until FACE_COUNT) {
                if (k == assignedColorIdx) continue
                if (row[k] < secondBestCost) {
                    secondBestCost = row[k]
                }
            }
            val margin = secondBestCost - assignedCost
            confidences[faceletIdx] = marginToConfidence(margin)
        }

        return CubeDraftResult(
            facelets = FaceletCube(stickers),
            stickerConfidences = confidences,
            sourceId = sourceId,
        )
    }

    /**
     * Smoothly maps a ΔE2000 assignment margin (`ΔE_2ndBest - ΔE_assigned`) into `0f..1f`.
     */
    fun marginToConfidence(margin: Double): Float {
        val z = (margin - CONFIDENCE_MIDPOINT_MARGIN) / CONFIDENCE_SCALE
        val clampedZ = z.coerceIn(-40.0, 40.0)
        val prob = 1.0 / (1.0 + exp(-clampedZ))
        return prob.toFloat().coerceIn(0f, 1f)
    }

    /**
     * Pure-Kotlin O(N^3) Hungarian (Kuhn-Munkres) minimum-cost assignment solver.
     *
     * Given an `n × n` cost matrix [cost], returns an `IntArray` `assignment` of length `n`
     * where row `i` is matched to column `assignment[i]`, minimizing `sum(cost[i][assignment[i]])`.
     */
    internal fun solveHungarianMinCost(cost: Array<DoubleArray>): IntArray {
        val n = cost.size
        // 1-indexed potentials and matching arrays (index 0 is dummy sentinel).
        val u = DoubleArray(n + 1)
        val v = DoubleArray(n + 1)
        val p = IntArray(n + 1)
        val way = IntArray(n + 1)
        val minv = DoubleArray(n + 1)
        val used = BooleanArray(n + 1)

        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            for (k in 0..n) {
                minv[k] = Double.POSITIVE_INFINITY
                used[k] = false
            }

            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = Double.POSITIVE_INFINITY
                var j1 = 0
                val costRow = cost[i0 - 1]

                for (j in 1..n) {
                    if (!used[j]) {
                        val cur = costRow[j - 1] - u[i0] - v[j]
                        if (cur < minv[j]) {
                            minv[j] = cur
                            way[j] = j0
                        }
                        if (minv[j] < delta) {
                            delta = minv[j]
                            j1 = j
                        }
                    }
                }

                for (j in 0..n) {
                    if (used[j]) {
                        u[p[j]] += delta
                        v[j] -= delta
                    } else {
                        minv[j] -= delta
                    }
                }
                j0 = j1
            } while (p[j0] != 0)

            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }

        val assignment = IntArray(n)
        for (j in 1..n) {
            assignment[p[j] - 1] = j - 1
        }
        return assignment
    }
}
