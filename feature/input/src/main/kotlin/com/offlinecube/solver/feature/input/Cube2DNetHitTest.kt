package com.offlinecube.solver.feature.input

import com.offlinecube.solver.core.cube.FaceId
import kotlin.math.min

/** Axis-aligned rectangle in canvas pixels for pure-JVM layout and hit-testing. */
data class StickerRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float): Boolean =
        x in left..right && y in top..bottom
}

/** Computed geometry for the canonical 4x3-face unfolded cross net (`U` above `L F R B` above `D`). */
data class Cube2DNetLayout(
    val originX: Float,
    val originY: Float,
    val cellSize: Float,
    val tileGap: Float,
    val faceGap: Float,
) {
    val faceSize: Float get() = 3f * cellSize + 2f * tileGap
    val totalWidth: Float get() = 4f * faceSize + 3f * faceGap
    val totalHeight: Float get() = 3f * faceSize + 2f * faceGap
}

/**
 * Shared layout and hit-testing math for the canonical Section 3.1 unfolded cross net:
 * ```text
 *        [U]
 *   [L]  [F]  [R]  [B]
 *        [D]
 * ```
 * Pure Kotlin (no Android/Compose dependencies) so all 54 facelet hits are JVM-testable.
 */
object Cube2DNetHitTest {
    private const val TILE_GAP_RATIO = 0.08f
    private const val FACE_GAP_RATIO = 0.24f

    /** Face grid coordinates `(col, row)` in the 4×3 cross layout. */
    val FACE_GRID_POSITION: Map<FaceId, Pair<Int, Int>> = mapOf(
        FaceId.U to (1 to 0),
        FaceId.L to (0 to 1),
        FaceId.F to (1 to 1),
        FaceId.R to (2 to 1),
        FaceId.B to (3 to 1),
        FaceId.D to (1 to 2),
    )

    /** Computes a centered, aspect-preserving [Cube2DNetLayout] fitting within `[widthPx] × [heightPx]`. */
    fun computeLayout(
        widthPx: Float,
        heightPx: Float,
        paddingPx: Float = 16f,
    ): Cube2DNetLayout {
        val usableW = (widthPx - 2f * paddingPx).coerceAtLeast(1f)
        val usableH = (heightPx - 2f * paddingPx).coerceAtLeast(1f)

        val widthUnits = 4f * (3f + 2f * TILE_GAP_RATIO) + 3f * FACE_GAP_RATIO
        val heightUnits = 3f * (3f + 2f * TILE_GAP_RATIO) + 2f * FACE_GAP_RATIO

        val cellSize = min(usableW / widthUnits, usableH / heightUnits)
        val tileGap = cellSize * TILE_GAP_RATIO
        val faceGap = cellSize * FACE_GAP_RATIO

        val faceSize = 3f * cellSize + 2f * tileGap
        val totalW = 4f * faceSize + 3f * faceGap
        val totalH = 3f * faceSize + 2f * faceGap

        return Cube2DNetLayout(
            originX = (widthPx - totalW) * 0.5f,
            originY = (heightPx - totalH) * 0.5f,
            cellSize = cellSize,
            tileGap = tileGap,
            faceGap = faceGap,
        )
    }

    /** Returns the bounding rectangle of an entire 3×3 face block. */
    fun faceRect(face: FaceId, layout: Cube2DNetLayout): StickerRect {
        val (faceCol, faceRow) = FACE_GRID_POSITION.getValue(face)
        val left = layout.originX + faceCol * (layout.faceSize + layout.faceGap)
        val top = layout.originY + faceRow * (layout.faceSize + layout.faceGap)
        return StickerRect(
            left = left,
            top = top,
            right = left + layout.faceSize,
            bottom = top + layout.faceSize,
        )
    }

    /** Returns the exact pixel rectangle for canonical facelet index `0..53`. */
    fun tileRect(faceletIndex: Int, layout: Cube2DNetLayout): StickerRect {
        require(faceletIndex in 0..53) { "Facelet index must be in 0..53, got $faceletIndex" }
        val face = FaceId.entries[faceletIndex / 9]
        val local = faceletIndex % 9
        val col = local % 3
        val row = local / 3

        val fRect = faceRect(face, layout)
        val left = fRect.left + col * (layout.cellSize + layout.tileGap)
        val top = fRect.top + row * (layout.cellSize + layout.tileGap)
        return StickerRect(
            left = left,
            top = top,
            right = left + layout.cellSize,
            bottom = top + layout.cellSize,
        )
    }

    /** Maps a tap at `(xPx, yPx)` to its canonical facelet index `0..53`, or `null` if outside any sticker. */
    fun hitTest(xPx: Float, yPx: Float, layout: Cube2DNetLayout): Int? {
        for (face in FaceId.entries) {
            val fRect = faceRect(face, layout)
            if (!fRect.contains(xPx, yPx)) continue

            val stride = layout.cellSize + layout.tileGap
            val localX = xPx - fRect.left
            val localY = yPx - fRect.top
            val col = (localX / stride).toInt()
            val row = (localY / stride).toInt()
            if (col !in 0..2 || row !in 0..2) return null

            val inTileX = localX - col * stride
            val inTileY = localY - row * stride
            if (inTileX <= layout.cellSize && inTileY <= layout.cellSize) {
                return face.startFaceletIndex + row * 3 + col
            }
            return null
        }
        return null
    }
}
