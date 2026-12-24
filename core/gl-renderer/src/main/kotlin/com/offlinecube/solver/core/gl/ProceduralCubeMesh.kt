package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceCoordinateBasis
import com.offlinecube.solver.core.cube.FaceId
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Interleaved pure-Kotlin geometry container (`posX, posY, posZ, normX, normY, normZ`, stride = 6).
 */
class MeshData(
    val vertices: FloatArray,
    val indices: IntArray,
    val floatsPerVertex: Int = FLOATS_PER_VERTEX,
) {
    val vertexCount: Int get() = vertices.size / floatsPerVertex
    val indexCount: Int get() = indices.size

    fun toShortIndices(): ShortArray {
        require(vertexCount <= 65_535) { "Too many vertices ($vertexCount) for GL_UNSIGNED_SHORT" }
        return ShortArray(indices.size) { indices[it].toShort() }
    }

    companion object {
        const val FLOATS_PER_VERTEX: Int = 6
    }
}

/**
 * Procedural generator for both visual cube styles described in Blueprint Section 5.2:
 * - [CubeVisualStyle.CLASSIC_STICKERED]: chamfered dark charcoal body (`#16181D`, bevel `0.065`)
 *   + inset rounded-rectangle stickers (margin `0.09`, corner radius `0.11`, offset `+0.008`).
 * - [CubeVisualStyle.STICKERLESS]: smaller dark core (`#0F1115`) + flush rounded colored shell
 *   plates (`0.985` span, soft beveled lip).
 */
object ProceduralCubeMesh {
    // Classic stickered constants
    const val CLASSIC_BODY_COLOR_ARGB: Long = 0xFF16181DL
    const val CLASSIC_HALF_SIZE: Float = 0.5f
    const val CLASSIC_BEVEL_RADIUS: Float = 0.065f
    const val CLASSIC_STICKER_INSET: Float = 0.09f
    const val CLASSIC_STICKER_CORNER_RADIUS: Float = 0.11f
    const val CLASSIC_STICKER_OFFSET: Float = 0.008f

    // Stickerless constants
    const val STICKERLESS_BODY_COLOR_ARGB: Long = 0xFF0F1115L
    const val STICKERLESS_HALF_SIZE: Float = 0.486f
    const val STICKERLESS_BEVEL_RADIUS: Float = 0.055f
    const val STICKERLESS_PLATE_SPAN: Float = 0.985f
    const val STICKERLESS_PLATE_CORNER_RADIUS: Float = 0.085f
    const val STICKERLESS_PLATE_OFFSET: Float = 0.008f
    const val STICKERLESS_LIP_DEPTH: Float = 0.045f

    /** Color of unpainted (`null`) stickers in Paint mode so empty slots read cleanly. */
    const val UNPAINTED_STICKER_COLOR_ARGB: Long = 0xFF2B3240L

    fun bodyColorArgb(style: CubeVisualStyle): Long = when (style) {
        CubeVisualStyle.CLASSIC_STICKERED -> CLASSIC_BODY_COLOR_ARGB
        CubeVisualStyle.STICKERLESS -> STICKERLESS_BODY_COLOR_ARGB
    }

    /** Generates the canonical single-cubie body mesh centered at `(0, 0, 0)`. */
    fun createCubieBody(style: CubeVisualStyle, bevelSegments: Int = 3): MeshData = when (style) {
        CubeVisualStyle.CLASSIC_STICKERED -> createRoundedBox(
            halfSize = CLASSIC_HALF_SIZE,
            bevelRadius = CLASSIC_BEVEL_RADIUS,
            bevelSegments = bevelSegments,
        )
        CubeVisualStyle.STICKERLESS -> createRoundedBox(
            halfSize = STICKERLESS_HALF_SIZE,
            bevelRadius = STICKERLESS_BEVEL_RADIUS,
            bevelSegments = bevelSegments,
        )
    }

    /**
     * Generates a canonical single sticker/shell patch in local face space (`+Z` outward normal,
     * `+X` right, `+Y` up) centered on the face at `z = 0.5 + offsetOutward`.
     */
    fun createLocalStickerPatch(
        style: CubeVisualStyle,
        cornerSegments: Int = 4,
    ): MeshData = when (style) {
        CubeVisualStyle.CLASSIC_STICKERED -> {
            val halfWidth = CLASSIC_HALF_SIZE - CLASSIC_STICKER_INSET
            createRoundedPatch(
                halfWidth = halfWidth,
                cornerRadius = CLASSIC_STICKER_CORNER_RADIUS,
                zTop = CLASSIC_HALF_SIZE + CLASSIC_STICKER_OFFSET,
                lipDepth = 0f,
                lipInset = 0f,
                cornerSegments = cornerSegments,
            )
        }
        CubeVisualStyle.STICKERLESS -> {
            val halfWidth = STICKERLESS_PLATE_SPAN * 0.5f
            createRoundedPatch(
                halfWidth = halfWidth,
                cornerRadius = STICKERLESS_PLATE_CORNER_RADIUS,
                zTop = STICKERLESS_HALF_SIZE + STICKERLESS_PLATE_OFFSET,
                lipDepth = STICKERLESS_LIP_DEPTH,
                lipInset = 0.032f,
                cornerSegments = cornerSegments,
            )
        }
    }

    /**
     * Builds a watertight chamfered/beveled box by clamping face-grid samples onto the inner box
     * `[-inner, +inner]^3` and pushing outward along the unit direction by [bevelRadius].
     * Neighbouring faces share identical vertex positions and normals along every 45° seam.
     */
    fun createRoundedBox(
        halfSize: Float,
        bevelRadius: Float,
        bevelSegments: Int = 3,
    ): MeshData {
        val bevel = bevelRadius.coerceIn(0.001f, halfSize * 0.45f)
        val inner = halfSize - bevel
        val segs = bevelSegments.coerceAtLeast(1)

        // Uniform angular spacing across [0, 45°] so every seam hits exact 45°.
        val samples = buildList(2 * (segs + 1)) {
            for (i in segs downTo 0) {
                val theta = (Math.PI * 0.25) * (i.toDouble() / segs.toDouble())
                add(-(inner + (bevel * tan(theta)).toFloat()))
            }
            for (i in 0..segs) {
                val theta = (Math.PI * 0.25) * (i.toDouble() / segs.toDouble())
                add(inner + (bevel * tan(theta)).toFloat())
            }
        }
        val n = samples.size
        val vertsPerFace = n * n
        val trisPerFace = (n - 1) * (n - 1) * 2

        val vertices = FloatArray(6 * vertsPerFace * MeshData.FLOATS_PER_VERTEX)
        val indices = IntArray(6 * trisPerFace * 3)

        var vOut = 0
        var iOut = 0

        for (face in FaceId.entries) {
            val basis = FaceCoordinateBasis.forFace(face)
            val normal = Vec3(basis.normal.x.toFloat(), basis.normal.y.toFloat(), basis.normal.z.toFloat())
            val uRight = Vec3(basis.uRight.x.toFloat(), basis.uRight.y.toFloat(), basis.uRight.z.toFloat())
            // vUp = -vDown so (uRight × vUp) == normal (guaranteed CCW outward winding).
            val vUp = Vec3(-basis.vDown.x.toFloat(), -basis.vDown.y.toFloat(), -basis.vDown.z.toFloat())
            val baseVertex = vOut / MeshData.FLOATS_PER_VERTEX

            for (row in 0 until n) {
                val tv = samples[row]
                for (col in 0 until n) {
                    val su = samples[col]
                    val q = normal * halfSize + uRight * su + vUp * tv
                    val cx = q.x.coerceIn(-inner, inner)
                    val cy = q.y.coerceIn(-inner, inner)
                    val cz = q.z.coerceIn(-inner, inner)
                    val core = Vec3(cx, cy, cz)
                    val dir = (q - core).normalized()
                    val pos = core + dir * bevel

                    vertices[vOut++] = pos.x
                    vertices[vOut++] = pos.y
                    vertices[vOut++] = pos.z
                    vertices[vOut++] = dir.x
                    vertices[vOut++] = dir.y
                    vertices[vOut++] = dir.z
                }
            }

            for (row in 0 until n - 1) {
                for (col in 0 until n - 1) {
                    val bl = baseVertex + row * n + col
                    val br = bl + 1
                    val tl = bl + n
                    val tr = tl + 1
                    indices[iOut++] = bl
                    indices[iOut++] = br
                    indices[iOut++] = tr
                    indices[iOut++] = bl
                    indices[iOut++] = tr
                    indices[iOut++] = tl
                }
            }
        }

        return MeshData(vertices = vertices, indices = indices)
    }

    /**
     * Generates a rounded-rectangle patch in local face coordinates (`+Z` normal).
     * When [lipDepth] > 0, adds a soft beveled perimeter skirt for the Stickerless look.
     */
    private fun createRoundedPatch(
        halfWidth: Float,
        cornerRadius: Float,
        zTop: Float,
        lipDepth: Float,
        lipInset: Float,
        cornerSegments: Int,
    ): MeshData {
        val r = cornerRadius.coerceIn(0.005f, halfWidth * 0.85f)
        val innerHalf = halfWidth - r
        val segs = cornerSegments.coerceAtLeast(2)

        // Build closed CCW perimeter loop (x, y, outX, outY).
        val perimeterX = ArrayList<Float>((segs + 1) * 4)
        val perimeterY = ArrayList<Float>((segs + 1) * 4)
        val dirX = ArrayList<Float>((segs + 1) * 4)
        val dirY = ArrayList<Float>((segs + 1) * 4)

        val cornerCenters = arrayOf(
            innerHalf to innerHalf,     // top-right: 0 -> 90°
            -innerHalf to innerHalf,    // top-left: 90 -> 180°
            -innerHalf to -innerHalf,   // bottom-left: 180 -> 270°
            innerHalf to -innerHalf,    // bottom-right: 270 -> 360°
        )
        for (cIdx in 0 until 4) {
            val (cx, cy) = cornerCenters[cIdx]
            val startAngle = cIdx * (Math.PI * 0.5)
            for (s in 0..segs) {
                val angle = startAngle + (Math.PI * 0.5) * (s.toDouble() / segs.toDouble())
                val ox = cos(angle).toFloat()
                val oy = sin(angle).toFloat()
                perimeterX.add(cx + ox * r)
                perimeterY.add(cy + oy * r)
                dirX.add(ox)
                dirY.add(oy)
            }
        }

        val ringCount = perimeterX.size
        val hasLip = lipDepth > 0f
        val vertCount = if (hasLip) 1 + ringCount * 3 else 1 + ringCount
        val triCount = if (hasLip) ringCount * 5 else ringCount

        val vertices = FloatArray(vertCount * MeshData.FLOATS_PER_VERTEX)
        val indices = IntArray(triCount * 3)

        var vOut = 0
        // Vertex 0: flat patch center.
        vertices[vOut++] = 0f
        vertices[vOut++] = 0f
        vertices[vOut++] = zTop
        vertices[vOut++] = 0f
        vertices[vOut++] = 0f
        vertices[vOut++] = 1f

        // Ring 1: flat top perimeter (slightly inward when Stickerless so lip rounds off smoothly).
        val topScale = if (hasLip) (halfWidth - lipInset) / halfWidth else 1f
        for (k in 0 until ringCount) {
            vertices[vOut++] = perimeterX[k] * topScale
            vertices[vOut++] = perimeterY[k] * topScale
            vertices[vOut++] = zTop
            vertices[vOut++] = 0f
            vertices[vOut++] = 0f
            vertices[vOut++] = 1f
        }

        var iOut = 0
        for (k in 0 until ringCount) {
            val next = (k + 1) % ringCount
            indices[iOut++] = 0
            indices[iOut++] = 1 + k
            indices[iOut++] = 1 + next
        }

        if (hasLip) {
            // Ring 2: mid-bevel shoulder.
            val midRingStart = 1 + ringCount
            val zMid = zTop - lipDepth * 0.3f
            val midOffset = (1f - topScale) * 0.45f
            for (k in 0 until ringCount) {
                val n = Vec3(dirX[k] * 0.58f, dirY[k] * 0.58f, 0.81f).normalized()
                vertices[vOut++] = perimeterX[k] * (topScale + midOffset)
                vertices[vOut++] = perimeterY[k] * (topScale + midOffset)
                vertices[vOut++] = zMid
                vertices[vOut++] = n.x
                vertices[vOut++] = n.y
                vertices[vOut++] = n.z
            }

            // Ring 3: outer lip skirt tucked toward the dark core.
            val skirtRingStart = midRingStart + ringCount
            val zSkirt = zTop - lipDepth
            for (k in 0 until ringCount) {
                val n = Vec3(dirX[k] * 0.96f, dirY[k] * 0.96f, 0.28f).normalized()
                vertices[vOut++] = perimeterX[k]
                vertices[vOut++] = perimeterY[k]
                vertices[vOut++] = zSkirt
                vertices[vOut++] = n.x
                vertices[vOut++] = n.y
                vertices[vOut++] = n.z
            }

            for (k in 0 until ringCount) {
                val next = (k + 1) % ringCount
                // Connect ring 1 -> ring 2
                val a0 = 1 + k
                val a1 = 1 + next
                val b0 = midRingStart + k
                val b1 = midRingStart + next
                indices[iOut++] = a0
                indices[iOut++] = b0
                indices[iOut++] = b1
                indices[iOut++] = a0
                indices[iOut++] = b1
                indices[iOut++] = a1
                // Connect ring 2 -> ring 3
                val c0 = skirtRingStart + k
                val c1 = skirtRingStart + next
                indices[iOut++] = b0
                indices[iOut++] = c0
                indices[iOut++] = c1
                indices[iOut++] = b0
                indices[iOut++] = c1
                indices[iOut++] = b1
            }
        }

        return MeshData(vertices = vertices, indices = indices)
    }

    /** Transforms a local-space `+Z` sticker patch onto a specific physical facelet `(faceletIndex)`. */
    fun transformStickerToFacelet(localPatch: MeshData, faceletIndex: Int): MeshData {
        val (cubiePos, _) = FaceCoordinateBasis.stickerPositionAndNormal(faceletIndex)
        val basis = FaceCoordinateBasis.forFace(FaceId.entries[faceletIndex / 9])
        val nVec = Vec3(basis.normal.x.toFloat(), basis.normal.y.toFloat(), basis.normal.z.toFloat())
        val uVec = Vec3(basis.uRight.x.toFloat(), basis.uRight.y.toFloat(), basis.uRight.z.toFloat())
        val vUp = Vec3(-basis.vDown.x.toFloat(), -basis.vDown.y.toFloat(), -basis.vDown.z.toFloat())
        val center = Vec3(cubiePos.x.toFloat(), cubiePos.y.toFloat(), cubiePos.z.toFloat())

        val src = localPatch.vertices
        val dst = FloatArray(src.size)
        var i = 0
        while (i < src.size) {
            val px = src[i]
            val py = src[i + 1]
            val pz = src[i + 2]
            val nx = src[i + 3]
            val ny = src[i + 4]
            val nz = src[i + 5]

            val worldPos = center + uVec * px + vUp * py + nVec * pz
            val worldNorm = (uVec * nx + vUp * ny + nVec * nz).normalized()

            dst[i] = worldPos.x
            dst[i + 1] = worldPos.y
            dst[i + 2] = worldPos.z
            dst[i + 3] = worldNorm.x
            dst[i + 4] = worldNorm.y
            dst[i + 5] = worldNorm.z
            i += MeshData.FLOATS_PER_VERTEX
        }
        return MeshData(vertices = dst, indices = localPatch.indices.copyOf())
    }
}
