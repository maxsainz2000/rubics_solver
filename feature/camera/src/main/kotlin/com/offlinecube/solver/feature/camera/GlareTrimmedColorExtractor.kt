package com.offlinecube.solver.feature.camera

import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.min

/**
 * Result of extracting one 3×3 cube face from a camera frame or ARGB buffer.
 */
data class ExtractedFaceSample(
    val labColors: List<CieLabColor>,
    val rgbPreviews: List<RgbSample>,
)

/**
 * Extracts 9 sticker colors in canonical row-major order (`0..8`) from a 3×3 ROI while rejecting
 * black plastic borders, rounded corners, shadows, and specular glare highlights:
 *
 * 1. Crops strictly the inner **40%** (`[0.30..0.70]`) of each cell's width and height.
 * 2. Computes per-pixel relative luminance and sorts pixels by luminance.
 * 3. Drops the darkest **15%** (shadows/bevels) and brightest **15%** (specular glare).
 * 4. Computes the channel-wise median R, G, B of the remaining 70% and converts to CIE L*a*b*.
 */
object GlareTrimmedColorExtractor {
    const val INNER_MARGIN_FRACTION: Double = 0.30
    const val TRIM_FRACTION: Double = 0.15

    /**
     * Pure-JVM entry point extracting 9 [CieLabColor] values from an ARGB/RGB [IntArray].
     */
    fun extractFaceLabFromArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        roiRect: PixelRect,
    ): List<CieLabColor> = extractFaceSampleFromArgb(pixels, width, height, roiRect).labColors

    /**
     * Pure-JVM entry point extracting both 9 [CieLabColor] values and 9 [RgbSample] previews
     * from an ARGB/RGB [IntArray].
     */
    fun extractFaceSampleFromArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        roiRect: PixelRect,
    ): ExtractedFaceSample {
        require(width > 0 && height > 0) { "Image dimensions must be positive ($width x $height)" }
        require(pixels.size >= width * height) {
            "Pixel buffer size ${pixels.size} smaller than $width x $height"
        }
        return extractCells(width, height, roiRect, rotationDegrees = 0) { x, y ->
            val argb = pixels[y * width + x]
            RgbSample(
                r = (argb ushr 16) and 0xFF,
                g = (argb ushr 8) and 0xFF,
                b = argb and 0xFF,
            )
        }
    }

    /**
     * Pure-JVM YUV_420_888 extractor used by the Android [ImageProxy] adapter and unit tests.
     *
     * [roiRect] is expressed in upright (post-rotation) coordinates matching the preview overlay.
     */
    fun extractFaceSampleFromYuv(
        yBytes: ByteArray,
        uBytes: ByteArray,
        vBytes: ByteArray,
        width: Int,
        height: Int,
        yRowStride: Int,
        yPixelStride: Int,
        uvRowStride: Int,
        uvPixelStride: Int,
        roiRect: PixelRect,
        rotationDegrees: Int = 0,
    ): ExtractedFaceSample {
        require(width > 0 && height > 0) { "Image dimensions must be positive ($width x $height)" }
        val normRotation = ((rotationDegrees % 360) + 360) % 360
        val uprightWidth = if (normRotation == 90 || normRotation == 270) height else width
        val uprightHeight = if (normRotation == 90 || normRotation == 270) width else height

        return extractCells(uprightWidth, uprightHeight, roiRect, normRotation) { ux, uy ->
            val (sx, sy) = mapUprightToBuffer(ux, uy, width, height, normRotation)
            val yIndex = sy * yRowStride + sx * yPixelStride
            val uvRow = sy / 2
            val uvCol = sx / 2
            val uvIndex = uvRow * uvRowStride + uvCol * uvPixelStride

            val y = yBytes[yIndex].toInt() and 0xFF
            val u = uBytes[uvIndex].toInt() and 0xFF
            val v = vBytes[uvIndex].toInt() and 0xFF
            CieLabMath.yuvToRgb(y, u, v)
        }
    }

    /**
     * Android CameraX [ImageProxy] (`YUV_420_888`) adapter delegating directly to the same
     * glare-trimmed median extraction core used by JVM unit tests.
     *
     * Samples only the inner 40% of each of the 9 cells inside the centered square ROI.
     */
    fun extractFaceSample(
        imageProxy: ImageProxy,
        roiSizeFraction: Float = 0.66f,
    ): ExtractedFaceSample {
        val planes = imageProxy.planes
        require(planes.size >= 3) { "Expected YUV_420_888 with 3 planes, got ${planes.size}" }

        val width = imageProxy.width
        val height = imageProxy.height
        val rotation = imageProxy.imageInfo.rotationDegrees
        val normRotation = ((rotation % 360) + 360) % 360
        val uprightWidth = if (normRotation == 90 || normRotation == 270) height else width
        val uprightHeight = if (normRotation == 90 || normRotation == 270) width else height

        val side = (min(uprightWidth, uprightHeight) * roiSizeFraction).toInt().coerceAtLeast(9)
        val left = (uprightWidth - side) / 2
        val top = (uprightHeight - side) / 2
        val roiRect = PixelRect(left = left, top = top, right = left + side, bottom = top + side)

        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]

        val yBuf = yPlane.buffer.duplicate()
        val uBuf = uPlane.buffer.duplicate()
        val vBuf = vPlane.buffer.duplicate()
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        return extractCells(uprightWidth, uprightHeight, roiRect, normRotation) { ux, uy ->
            val (sx, sy) = mapUprightToBuffer(ux, uy, width, height, normRotation)
            val y = readUnsignedByte(yBuf, sy * yRowStride + sx * yPixelStride)
            val uvRow = sy / 2
            val uvCol = sx / 2
            val u = readUnsignedByte(uBuf, uvRow * uRowStride + uvCol * uPixelStride)
            val v = readUnsignedByte(vBuf, uvRow * vRowStride + uvCol * vPixelStride)
            CieLabMath.yuvToRgb(y, u, v)
        }
    }

    /**
     * Convenience wrapper returning only the 9 [CieLabColor] values for an [ImageProxy].
     */
    fun extractFaceLab(
        imageProxy: ImageProxy,
        roiSizeFraction: Float = 0.66f,
    ): List<CieLabColor> = extractFaceSample(imageProxy, roiSizeFraction).labColors

    /**
     * Computes glare-trimmed median RGB from a list of pixel samples (drops darkest 15% and
     * brightest 15% by relative luminance).
     */
    internal fun computeTrimmedMedianRgb(
        lums: DoubleArray,
        rs: IntArray,
        gs: IntArray,
        bs: IntArray,
        count: Int,
    ): RgbSample {
        require(count > 0) { "Cell must contain at least one pixel" }

        // Sort indices by pixel luminance ascending using a simple primitive index array.
        val order = IntArray(count) { it }
        sortIndicesByLuminance(order, lums, 0, count - 1)

        val trimCount = floor(count * TRIM_FRACTION).toInt()
        val start = trimCount.coerceAtMost((count - 1) / 2)
        val endExclusive = (count - trimCount).coerceAtLeast(start + 1)
        val kept = endExclusive - start

        val keptR = IntArray(kept)
        val keptG = IntArray(kept)
        val keptB = IntArray(kept)
        for (i in 0 until kept) {
            val idx = order[start + i]
            keptR[i] = rs[idx]
            keptG[i] = gs[idx]
            keptB[i] = bs[idx]
        }

        keptR.sort()
        keptG.sort()
        keptB.sort()

        return RgbSample(
            r = medianOfSorted(keptR),
            g = medianOfSorted(keptG),
            b = medianOfSorted(keptB),
        )
    }

    private inline fun extractCells(
        uprightWidth: Int,
        uprightHeight: Int,
        roiRect: PixelRect,
        @Suppress("UNUSED_PARAMETER") rotationDegrees: Int,
        pixelReader: (ux: Int, uy: Int) -> RgbSample,
    ): ExtractedFaceSample {
        val labs = ArrayList<CieLabColor>(9)
        val rgbs = ArrayList<RgbSample>(9)

        val cellW = roiRect.width / 3.0
        val cellH = roiRect.height / 3.0

        for (row in 0 until 3) {
            for (col in 0 until 3) {
                val cellLeft = roiRect.left + col * cellW
                val cellTop = roiRect.top + row * cellH

                // Inner 40%: [0.30 .. 0.70] of cell width and height
                val xStart = (cellLeft + cellW * INNER_MARGIN_FRACTION).toInt()
                    .coerceIn(0, uprightWidth - 1)
                val xEndExclusive = (cellLeft + cellW * (1.0 - INNER_MARGIN_FRACTION)).toInt()
                    .coerceIn(xStart + 1, uprightWidth)
                val yStart = (cellTop + cellH * INNER_MARGIN_FRACTION).toInt()
                    .coerceIn(0, uprightHeight - 1)
                val yEndExclusive = (cellTop + cellH * (1.0 - INNER_MARGIN_FRACTION)).toInt()
                    .coerceIn(yStart + 1, uprightHeight)

                val area = (xEndExclusive - xStart) * (yEndExclusive - yStart)
                // Cap sampling density on very large frames while preserving uniform inner-box coverage.
                val step = if (area > 1024) 2 else 1
                val maxSamples = ((xEndExclusive - xStart + step - 1) / step) *
                    ((yEndExclusive - yStart + step - 1) / step)

                val lums = DoubleArray(maxSamples)
                val rs = IntArray(maxSamples)
                val gs = IntArray(maxSamples)
                val bs = IntArray(maxSamples)
                var count = 0

                var y = yStart
                while (y < yEndExclusive) {
                    var x = xStart
                    while (x < xEndExclusive) {
                        val rgb = pixelReader(x, y)
                        rs[count] = rgb.r
                        gs[count] = rgb.g
                        bs[count] = rgb.b
                        lums[count] = CieLabMath.relativeLuminance(rgb.r, rgb.g, rgb.b)
                        count++
                        x += step
                    }
                    y += step
                }

                val medianRgb = computeTrimmedMedianRgb(lums, rs, gs, bs, count)
                rgbs.add(medianRgb)
                labs.add(CieLabMath.rgbToLab(medianRgb))
            }
        }

        return ExtractedFaceSample(labColors = labs, rgbPreviews = rgbs)
    }

    private fun mapUprightToBuffer(
        ux: Int,
        uy: Int,
        bufferWidth: Int,
        bufferHeight: Int,
        normRotation: Int,
    ): Pair<Int, Int> {
        val sx: Int
        val sy: Int
        when (normRotation) {
            90 -> {
                sx = uy
                sy = bufferHeight - 1 - ux
            }
            180 -> {
                sx = bufferWidth - 1 - ux
                sy = bufferHeight - 1 - uy
            }
            270 -> {
                sx = bufferWidth - 1 - uy
                sy = ux
            }
            else -> {
                sx = ux
                sy = uy
            }
        }
        return sx.coerceIn(0, bufferWidth - 1) to sy.coerceIn(0, bufferHeight - 1)
    }

    private fun readUnsignedByte(buffer: ByteBuffer, index: Int): Int =
        buffer.get(index.coerceIn(0, buffer.limit() - 1)).toInt() and 0xFF

    private fun medianOfSorted(sorted: IntArray): Int {
        val n = sorted.size
        val mid = n / 2
        return if (n and 1 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2
        }
    }

    private fun sortIndicesByLuminance(order: IntArray, lums: DoubleArray, low: Int, high: Int) {
        if (low >= high) return
        // Iterative-friendly quicksort with midpoint pivot (no worst-case stack risk on constant colors).
        var i = low
        var j = high
        val pivot = lums[order[low + (high - low) / 2]]
        while (i <= j) {
            while (lums[order[i]] < pivot) i++
            while (lums[order[j]] > pivot) j--
            if (i <= j) {
                val tmp = order[i]
                order[i] = order[j]
                order[j] = tmp
                i++
                j--
            }
        }
        if (low < j) sortIndicesByLuminance(order, lums, low, j)
        if (i < high) sortIndicesByLuminance(order, lums, i, high)
    }
}
