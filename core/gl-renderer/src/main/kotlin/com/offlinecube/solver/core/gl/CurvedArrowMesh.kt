package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.TurnAmount
import kotlin.math.cos
import kotlin.math.sin

/**
 * Interleaved curved-arrow ribbon geometry (`posX, posY, posZ, texU, texV`, stride = 5).
 */
class ArrowMeshData(
    val vertices: FloatArray,
    val indices: IntArray,
    val isDoubleTurn: Boolean,
    val isCounterClockwise: Boolean,
    val chevronCount: Int,
    val arcSpanDeg: Float,
    val midpointLocal: Vec3,
) {
    val vertexCount: Int get() = vertices.size / FLOATS_PER_VERTEX
    val indexCount: Int get() = indices.size

    companion object {
        const val FLOATS_PER_VERTEX: Int = 5
    }
}

/**
 * Parametric curved ribbon arrow built in local `+Y` (`U` slice) space along radius `r = 1.62f`,
 * ribbon width `0.24f`, elevated along the turning slice centerline (`y = 1.0f`).
 *
 * - Single turn (`CW_90` / `CCW_90`): ~`95°` arc with a single sculpted chevron arrowhead.
 * - Half turn (`HALF_180`): ~`150°` sweeping arc with a **double-chevron arrowhead**.
 * - Reversing direction builds the strip/chevrons with reversed tangent (positive-determinant
 *   transforms everywhere, zero culling inversion).
 */
object CurvedArrowMesh {
    const val RADIUS: Float = 1.62f
    const val WIDTH: Float = 0.24f
    const val SLICE_MID_Y: Float = 1.0f
    const val SINGLE_ARC_DEG: Float = 95f
    const val DOUBLE_ARC_DEG: Float = 150f

    /** Midpoint azimuth in local XZ plane (`55°` faces the home isometric camera directly). */
    const val ARC_CENTER_DEG: Float = 55f

    const val DOUBLE_TURN_BADGE_TEXT: String = "×2 · 180°"

    private const val SHAFT_SEGMENTS = 28
    private const val CHEVRON_HALF_HEIGHT = 0.27f
    private const val CHEVRON_LENGTH_DEG = 16f
    private const val CHEVRON_SPACING_DEG = 13f
    private const val CHEVRON_RADIAL_OFFSET = 0.014f

    /** Builds the canonical local-space curved arrow mesh for the given turn type. */
    fun build(
        isDoubleTurn: Boolean,
        isCounterClockwise: Boolean = false,
    ): ArrowMeshData {
        val totalArcDeg = if (isDoubleTurn) DOUBLE_ARC_DEG else SINGLE_ARC_DEG
        val chevronCount = if (isDoubleTurn) 2 else 1
        val direction = if (isCounterClockwise) -1f else 1f
        val halfArcDeg = totalArcDeg * 0.5f

        val startDeg = ARC_CENTER_DEG - direction * halfArcDeg
        val endDeg = ARC_CENTER_DEG + direction * halfArcDeg
        // Leave room at the leading tip for the arrowhead chevron(s).
        val tipReserveDeg = if (isDoubleTurn) CHEVRON_LENGTH_DEG + CHEVRON_SPACING_DEG else CHEVRON_LENGTH_DEG
        val shaftEndDeg = endDeg - direction * (tipReserveDeg * 0.65f)

        val vertList = ArrayList<Float>((SHAFT_SEGMENTS + 1) * 2 * 5 + chevronCount * 6 * 5)
        val idxList = ArrayList<Int>(SHAFT_SEGMENTS * 6 + chevronCount * 12)

        val halfWidth = WIDTH * 0.5f

        // 1. Curved ribbon shaft strip.
        for (i in 0..SHAFT_SEGMENTS) {
            val u = i.toFloat() / SHAFT_SEGMENTS.toFloat()
            val angleDeg = startDeg + (shaftEndDeg - startDeg) * u
            val rad = Math.toRadians(angleDeg.toDouble())
            val x = (RADIUS * cos(rad)).toFloat()
            val z = (RADIUS * sin(rad)).toFloat()
            val texU = u * 0.78f

            // Bottom edge (texV = 0)
            vertList.add(x)
            vertList.add(SLICE_MID_Y - halfWidth)
            vertList.add(z)
            vertList.add(texU)
            vertList.add(0f)

            // Top edge (texV = 1)
            vertList.add(x)
            vertList.add(SLICE_MID_Y + halfWidth)
            vertList.add(z)
            vertList.add(texU)
            vertList.add(1f)
        }

        for (i in 0 until SHAFT_SEGMENTS) {
            val base = i * 2
            idxList.add(base)
            idxList.add(base + 2)
            idxList.add(base + 3)
            idxList.add(base)
            idxList.add(base + 3)
            idxList.add(base + 1)
        }

        // 2. Sculpted chevron arrowhead(s) at leading tip (1 for 90°, 2 for 180°).
        for (c in 0 until chevronCount) {
            val tipDeg = endDeg - direction * (c * CHEVRON_SPACING_DEG)
            val tailDeg = tipDeg - direction * CHEVRON_LENGTH_DEG
            val notchDeg = tailDeg + direction * (CHEVRON_LENGTH_DEG * 0.36f)
            val headR = RADIUS + CHEVRON_RADIAL_OFFSET + c * 0.004f
            val uBase = if (chevronCount == 1) 0.78f else 0.72f + (chevronCount - 1 - c) * 0.14f
            val uTip = (uBase + 0.18f).coerceAtMost(1f)

            val tipRad = Math.toRadians(tipDeg.toDouble())
            val tailRad = Math.toRadians(tailDeg.toDouble())
            val notchRad = Math.toRadians(notchDeg.toDouble())

            val tipX = (headR * cos(tipRad)).toFloat()
            val tipZ = (headR * sin(tipRad)).toFloat()
            val tailX = (headR * cos(tailRad)).toFloat()
            val tailZ = (headR * sin(tailRad)).toFloat()
            val notchX = (headR * cos(notchRad)).toFloat()
            val notchZ = (headR * sin(notchRad)).toFloat()

            val baseV = vertList.size / ArrowMeshData.FLOATS_PER_VERTEX
            // 0: leading tip (center)
            vertList.add(tipX); vertList.add(SLICE_MID_Y); vertList.add(tipZ)
            vertList.add(uTip); vertList.add(0.5f)
            // 1: upper wing tail
            vertList.add(tailX); vertList.add(SLICE_MID_Y + CHEVRON_HALF_HEIGHT); vertList.add(tailZ)
            vertList.add(uBase); vertList.add(0.95f)
            // 2: inner chevron notch
            vertList.add(notchX); vertList.add(SLICE_MID_Y); vertList.add(notchZ)
            vertList.add(uBase + 0.04f); vertList.add(0.5f)
            // 3: lower wing tail
            vertList.add(tailX); vertList.add(SLICE_MID_Y - CHEVRON_HALF_HEIGHT); vertList.add(tailZ)
            vertList.add(uBase); vertList.add(0.05f)

            // Two triangles forming a sharp chevron arrow pointing toward tip.
            idxList.add(baseV + 0)
            idxList.add(baseV + 1)
            idxList.add(baseV + 2)
            idxList.add(baseV + 0)
            idxList.add(baseV + 2)
            idxList.add(baseV + 3)
        }

        val midRad = Math.toRadians(ARC_CENTER_DEG.toDouble())
        val midpoint = Vec3(
            x = (RADIUS * cos(midRad)).toFloat(),
            y = SLICE_MID_Y,
            z = (RADIUS * sin(midRad)).toFloat(),
        )

        return ArrowMeshData(
            vertices = vertList.toFloatArray(),
            indices = idxList.toIntArray(),
            isDoubleTurn = isDoubleTurn,
            isCounterClockwise = isCounterClockwise,
            chevronCount = chevronCount,
            arcSpanDeg = totalArcDeg,
            midpointLocal = midpoint,
        )
    }

    /**
     * Proper right-handed (`det = +1`) orientation matrix mapping the local `+Y` (`U`) arrow
     * onto any physical [face]'s outer turning slice, oriented so the arrow midpoint faces
     * the corresponding [CameraChoreographer] target angle and flows in the true CW direction.
     */
    fun faceOrientationMatrix(face: FaceId, out: FloatArray = FloatArray(16)): FloatArray =
        when (face) {
            // +Y -> +Y; CW: +X -> +Z; midpoint: Front-Right
            FaceId.U -> Mat4.fromBasisColumns(
                xCol = Vec3(1f, 0f, 0f),
                yCol = Vec3(0f, 1f, 0f),
                zCol = Vec3(0f, 0f, 1f),
                out = out,
            )
            // +Y -> +X; CW: +Z -> +Y; midpoint: Front-Upper-Right
            FaceId.R -> Mat4.fromBasisColumns(
                xCol = Vec3(0f, 0f, 1f),
                yCol = Vec3(1f, 0f, 0f),
                zCol = Vec3(0f, 1f, 0f),
                out = out,
            )
            // +Y -> +Z; CW: +Y -> +X; midpoint: Upper-Right-Front
            FaceId.F -> Mat4.fromBasisColumns(
                xCol = Vec3(0f, 1f, 0f),
                yCol = Vec3(0f, 0f, 1f),
                zCol = Vec3(1f, 0f, 0f),
                out = out,
            )
            // +Y -> -X; CW: +Y -> +Z; midpoint: Upper-Front-Left
            FaceId.L -> Mat4.fromBasisColumns(
                xCol = Vec3(0f, 1f, 0f),
                yCol = Vec3(-1f, 0f, 0f),
                zCol = Vec3(0f, 0f, 1f),
                out = out,
            )
            // +Y -> -Y; CW: +Z -> +X; midpoint: Front-Right-Bottom
            FaceId.D -> Mat4.fromBasisColumns(
                xCol = Vec3(0f, 0f, 1f),
                yCol = Vec3(0f, -1f, 0f),
                zCol = Vec3(1f, 0f, 0f),
                out = out,
            )
            // +Y -> -Z; CW: +X -> +Y; midpoint: Upper-Right-Back
            FaceId.B -> Mat4.fromBasisColumns(
                xCol = Vec3(1f, 0f, 0f),
                yCol = Vec3(0f, 0f, -1f),
                zCol = Vec3(0f, 1f, 0f),
                out = out,
            )
        }

    /** Returns the local-space arrow midpoint `(r * cos(55°), 1.0, r * sin(55°))`. */
    fun localMidpoint(): Vec3 {
        val midRad = Math.toRadians(ARC_CENTER_DEG.toDouble())
        return Vec3(
            x = (RADIUS * cos(midRad)).toFloat(),
            y = SLICE_MID_Y,
            z = (RADIUS * sin(midRad)).toFloat(),
        )
    }
}

/** Projects the 3D midpoint of a `180°` double-turn arrow into Compose viewport pixels. */
object ArrowProjection {
    /**
     * Returns a [ProjectedArrowBadge] for `HALF_180` moves, or `null` for 90° moves.
     */
    fun projectDoubleTurnBadge(
        move: Move,
        cubeModelMatrix: FloatArray,
        viewProjMatrix: FloatArray,
        viewportW: Int,
        viewportH: Int,
    ): ProjectedArrowBadge? {
        if (move.amount != TurnAmount.HALF_180) return null
        val faceOrient = CurvedArrowMesh.faceOrientationMatrix(move.face)
        val arrowModel = Mat4.multiply(cubeModelMatrix, faceOrient)
        val mvp = Mat4.multiply(viewProjMatrix, arrowModel)
        val projected = Mat4.projectToScreen(mvp, CurvedArrowMesh.localMidpoint(), viewportW, viewportH)
        return ProjectedArrowBadge(
            text = CurvedArrowMesh.DOUBLE_TURN_BADGE_TEXT,
            xPx = projected.xPx,
            yPx = projected.yPx,
            visible = projected.visible,
        )
    }
}
