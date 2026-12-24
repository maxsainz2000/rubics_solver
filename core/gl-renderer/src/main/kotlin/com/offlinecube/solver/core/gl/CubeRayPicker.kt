package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.OrientationAnchor
import kotlin.math.abs

/** Hit result from [CubeRayPicker] identifying the exact struck sticker on `[-1.5, +1.5]^3`. */
data class RayPickResult(
    val face: FaceId,
    val row: Int,
    val col: Int,
    val faceletIndex: Int,
)

/**
 * $O(1)$ analytical Ray-AABB sticker picker against the cube's outer bounding box
 * `[-1.5, +1.5]^3` in physical cube space.
 */
object CubeRayPicker {
    private const val EPS = 1e-8f

    /**
     * Picks the sticker under screen coordinate `(xPx, yPx)` given the combined `P * V` matrix
     * and optional cube [modelMatrix] (e.g. [CubeCoordinateMapping.anchorModelToWorldMatrix]).
     */
    fun pick(
        xPx: Float,
        yPx: Float,
        viewportW: Int,
        viewportH: Int,
        viewProjMatrix: FloatArray,
        modelMatrix: FloatArray = Mat4.identity(),
        halfExtent: Float = CubeCoordinateMapping.HALF_EXTENT,
    ): RayPickResult? {
        if (viewportW <= 0 || viewportH <= 0) return null
        val mvp = Mat4.multiply(viewProjMatrix, modelMatrix)
        val invMvp = Mat4.invert(mvp) ?: return null
        return pickWithInverseMvp(xPx, yPx, viewportW, viewportH, invMvp, halfExtent)
    }

    /** Convenience overload accounting directly for [anchor] holding orientation. */
    fun pick(
        xPx: Float,
        yPx: Float,
        viewportW: Int,
        viewportH: Int,
        viewProjMatrix: FloatArray,
        anchor: OrientationAnchor,
        halfExtent: Float = CubeCoordinateMapping.HALF_EXTENT,
    ): RayPickResult? {
        val model = CubeCoordinateMapping.anchorModelToWorldMatrix(anchor)
        return pick(xPx, yPx, viewportW, viewportH, viewProjMatrix, model, halfExtent)
    }

    /** Picks using a precomputed inverse `P * V * M` matrix. */
    fun pickWithInverseMvp(
        xPx: Float,
        yPx: Float,
        viewportW: Int,
        viewportH: Int,
        invMvpMatrix: FloatArray,
        halfExtent: Float = CubeCoordinateMapping.HALF_EXTENT,
    ): RayPickResult? {
        if (viewportW <= 0 || viewportH <= 0) return null
        val xNdc = (2f * xPx) / viewportW - 1f
        val yNdc = 1f - (2f * yPx) / viewportH
        val nearPoint = Mat4.transformPoint(invMvpMatrix, Vec3(xNdc, yNdc, -1f))
        val farPoint = Mat4.transformPoint(invMvpMatrix, Vec3(xNdc, yNdc, 1f))
        val dir = (farPoint - nearPoint).normalized()
        if (!nearPoint.isFinite() || !dir.isFinite() || dir.lengthSquared() < EPS) return null
        return intersectAabb(nearPoint, dir, halfExtent)
    }

    /**
     * Runs exact slab intersection of ray `origin + t * dir` against `[-halfExtent, +halfExtent]^3`.
     */
    fun intersectAabb(
        origin: Vec3,
        dir: Vec3,
        halfExtent: Float = CubeCoordinateMapping.HALF_EXTENT,
    ): RayPickResult? {
        val minB = -halfExtent
        val maxB = halfExtent

        var tMin = Float.NEGATIVE_INFINITY
        var tMax = Float.POSITIVE_INFINITY
        var hitAxis = -1
        var hitSign = 1

        for (axis in 0..2) {
            val o = origin[axis]
            val d = dir[axis]
            if (abs(d) < EPS) {
                if (o < minB || o > maxB) return null
            } else {
                val invD = 1f / d
                var t1 = (minB - o) * invD
                var t2 = (maxB - o) * invD
                var sign1 = -1
                if (t1 > t2) {
                    val tmp = t1
                    t1 = t2
                    t2 = tmp
                    sign1 = 1
                }
                if (t1 > tMin) {
                    tMin = t1
                    hitAxis = axis
                    hitSign = sign1
                }
                if (t2 < tMax) {
                    tMax = t2
                }
                if (tMin > tMax) return null
            }
        }

        if (tMax < 0f || tMin > tMax) return null
        if (tMin < 0f || hitAxis == -1) {
            // Origin started inside the cube; not a valid outer sticker tap.
            return null
        }

        val hitPoint = origin + dir * tMin
        val face = when (hitAxis) {
            0 -> if (hitSign > 0) FaceId.R else FaceId.L
            1 -> if (hitSign > 0) FaceId.U else FaceId.D
            else -> if (hitSign > 0) FaceId.F else FaceId.B
        }

        val (row, col, faceletIndex) = CubeCoordinateMapping.faceletFromHitPoint(face, hitPoint)
        return RayPickResult(
            face = face,
            row = row,
            col = col,
            faceletIndex = faceletIndex,
        )
    }
}
