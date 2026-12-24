package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.FaceCoordinateBasis
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.IntVec3
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.core.cube.TurnAmount
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Single source of truth bridging `:core:cube`'s [FaceCoordinateBasis] and `OrientationAnchor`
 * with OpenGL ES 3.0 world space (`+X = R`, `+Y = U`, `+Z = F`), cubie pitch `1.0`, and outer
 * bounding box `[-1.5, +1.5]^3`.
 */
object CubeCoordinateMapping {
    const val HALF_EXTENT: Float = 1.5f
    const val CUBIE_PITCH: Float = 1.0f

    /** All 27 cubie lattice positions `(x, y, z) ∈ {-1, 0, 1}^3`. */
    val ALL_CUBIE_POSITIONS: List<IntVec3> = buildList(27) {
        for (x in -1..1) {
            for (y in -1..1) {
                for (z in -1..1) {
                    add(IntVec3(x, y, z))
                }
            }
        }
    }

    /** Returns the outward unit normal vector for [face] in physical cube space. */
    fun faceNormal(face: FaceId): Vec3 {
        val n = FaceCoordinateBasis.forFace(face).normal
        return Vec3(n.x.toFloat(), n.y.toFloat(), n.z.toFloat())
    }

    /** Returns `true` iff cubie at lattice coordinate [cubiePos] belongs to [face]'s outer slice. */
    fun isCubieInFaceSlice(cubiePos: IntVec3, face: FaceId): Boolean =
        (cubiePos dot FaceCoordinateBasis.forFace(face).normal) == 1

    /**
     * Exact OpenGL right-handed rotation angle in degrees around the face's outward normal.
     * Looking directly at a face from outside, a clockwise 90° turn is `-90°`.
     */
    fun rotationAngleDeg(amount: TurnAmount): Float = -90f * amount.quarterTurnsCw

    /** Rotation matrix rotating a slice around [face]'s outward normal by [angleDeg] degrees. */
    fun sliceRotationMatrix(
        face: FaceId,
        angleDeg: Float,
        out: FloatArray = FloatArray(16),
    ): FloatArray = Mat4.rotateAxisAngle(faceNormal(face), angleDeg, out)

    /** Full turn rotation matrix for [move] in physical cube coordinates. */
    fun moveRotationMatrix(move: Move, out: FloatArray = FloatArray(16)): FloatArray =
        sliceRotationMatrix(move.face, rotationAngleDeg(move.amount), out)

    /**
     * Returns the proper 4×4 model matrix (`det = +1`) placing physical cube coordinates into
     * the viewer's anchored holding frame (`top → +Y`, `front → +Z`, `right → +X`).
     *
     * Because [OrientationAnchor.worldRotationMatrix4x4] maps canonical `(R, U, F)` to physical
     * `(right, top, front)`, its transpose maps physical coordinates into anchored world space.
     */
    fun anchorModelToWorldMatrix(
        anchor: OrientationAnchor,
        out: FloatArray = FloatArray(16),
    ): FloatArray = Mat4.transpose(anchor.worldRotationMatrix4x4(), out)

    /** Converts a struck point on [face] of `[-1.5, +1.5]^3` to `(row, col, faceletIndex)`. */
    fun faceletFromHitPoint(face: FaceId, physicalPoint: Vec3): Triple<Int, Int, Int> {
        val basis = FaceCoordinateBasis.forFace(face)
        val uRight = Vec3(basis.uRight.x.toFloat(), basis.uRight.y.toFloat(), basis.uRight.z.toFloat())
        val vDown = Vec3(basis.vDown.x.toFloat(), basis.vDown.y.toFloat(), basis.vDown.z.toFloat())
        val uCoord = physicalPoint dot uRight
        val vCoord = physicalPoint dot vDown
        val col = floor(uCoord + HALF_EXTENT).toInt().coerceIn(0, 2)
        val row = floor(vCoord + HALF_EXTENT).toInt().coerceIn(0, 2)
        val faceletIndex = basis.faceletIndex(col = col, row = row)
        return Triple(row, col, faceletIndex)
    }

    /** Returns the world-space center of [faceletIndex] on the outer face of `[-1.5, +1.5]^3`. */
    fun stickerOuterCenter(faceletIndex: Int): Vec3 {
        val (cubiePos, normal) = FaceCoordinateBasis.stickerPositionAndNormal(faceletIndex)
        return Vec3(
            x = cubiePos.x + normal.x * 0.5f,
            y = cubiePos.y + normal.y * 0.5f,
            z = cubiePos.z + normal.z * 0.5f,
        )
    }

    /** Applies an exact discrete quarter/half turn rotation to an integer vector around [face]. */
    fun rotateIntVec(vec: IntVec3, face: FaceId, amount: TurnAmount): IntVec3 {
        val m = moveRotationMatrix(Move(face, amount))
        val rotated = Mat4.transformDirection(m, Vec3(vec.x.toFloat(), vec.y.toFloat(), vec.z.toFloat()))
        return IntVec3(
            x = rotated.x.roundToInt(),
            y = rotated.y.roundToInt(),
            z = rotated.z.roundToInt(),
        )
    }
}
