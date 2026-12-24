package com.offlinecube.solver.feature.camera

import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Perceptual color coordinate in CIE L*a*b* space (D65 reference white).
 */
data class CieLabColor(
    val l: Double,
    val a: Double,
    val b: Double,
)

/**
 * 8-bit sRGB sample with channels clamped to `0..255`.
 */
data class RgbSample(
    val r: Int,
    val g: Int,
    val b: Int,
) {
    /** Packs this sample into an opaque ARGB `Int` (`0xFFRRGGBB`). */
    fun toArgbInt(): Int =
        (0xFF shl 24) or
            ((r.coerceIn(0, 255)) shl 16) or
            ((g.coerceIn(0, 255)) shl 8) or
            (b.coerceIn(0, 255))

    /** Packs this sample into an opaque ARGB `Long` (`0xFFRRGGBBL`). */
    fun toArgbLong(): Long = toArgbInt().toLong() and 0xFFFFFFFFL
}

/**
 * Pure-JVM integer rectangle `[left, right) × [top, bottom)` in image pixel coordinates.
 */
data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)

    init {
        require(right >= left) { "right ($right) must be >= left ($left)" }
        require(bottom >= top) { "bottom ($bottom) must be >= top ($top)" }
    }
}

/**
 * Exact color-space conversions between YUV_420_888, sRGB (IEC 61966-2-1),
 * CIE XYZ (D65), and CIE L*a*b*.
 */
object CieLabMath {
    // CIE D65 2° standard illuminant reference white
    const val REF_WHITE_X: Double = 0.95047
    const val REF_WHITE_Y: Double = 1.00000
    const val REF_WHITE_Z: Double = 1.08883

    private const val SRGB_LINEAR_THRESHOLD = 0.04045
    private const val LINEAR_SRGB_THRESHOLD = 0.0031308
    private const val DELTA = 6.0 / 29.0
    private const val DELTA_CUBED = DELTA * DELTA * DELTA // 216 / 24389 ≈ 0.00885645
    private const val INV_THREE_DELTA_SQ = 1.0 / (3.0 * DELTA * DELTA) // 841 / 108 ≈ 7.787037
    private const val LAB_OFFSET = 4.0 / 29.0

    /** Converts a single sRGB channel (`0..255`) to linear RGB (`0.0..1.0`). */
    fun srgbChannelToLinear(channel: Int): Double {
        val v = channel.coerceIn(0, 255) / 255.0
        return if (v <= SRGB_LINEAR_THRESHOLD) {
            v / 12.92
        } else {
            ((v + 0.055) / 1.055).pow(2.4)
        }
    }

    /** Converts a single linear RGB channel (`0.0..1.0`) back to sRGB (`0..255`). */
    fun linearChannelToSrgb(linear: Double): Int {
        val c = linear.coerceIn(0.0, 1.0)
        val srgb = if (c <= LINEAR_SRGB_THRESHOLD) {
            12.92 * c
        } else {
            1.055 * c.pow(1.0 / 2.4) - 0.055
        }
        return (srgb * 255.0).roundToInt().coerceIn(0, 255)
    }

    /** Computes WCAG/Rec.709 relative luminance (`0.0..1.0`) from sRGB (`0..255`). */
    fun relativeLuminance(r: Int, g: Int, b: Int): Double {
        val rl = srgbChannelToLinear(r)
        val gl = srgbChannelToLinear(g)
        val bl = srgbChannelToLinear(b)
        return 0.2126729 * rl + 0.7151522 * gl + 0.0721750 * bl
    }

    /** Converts an sRGB triplet (`0..255`) into CIE L*a*b* under D65 illuminant. */
    fun rgbToLab(r: Int, g: Int, b: Int): CieLabColor {
        val rl = srgbChannelToLinear(r)
        val gl = srgbChannelToLinear(g)
        val bl = srgbChannelToLinear(b)

        // sRGB (D65) -> CIE XYZ
        val x = 0.4124564 * rl + 0.3575761 * gl + 0.1804375 * bl
        val y = 0.2126729 * rl + 0.7151522 * gl + 0.0721750 * bl
        val z = 0.0193339 * rl + 0.1191920 * gl + 0.9503041 * bl

        val fx = labF(x / REF_WHITE_X)
        val fy = labF(y / REF_WHITE_Y)
        val fz = labF(z / REF_WHITE_Z)

        val l = 116.0 * fy - 16.0
        val a = 500.0 * (fx - fy)
        val bStar = 200.0 * (fy - fz)
        return CieLabColor(l = l, a = a, b = bStar)
    }

    /** Converts an [RgbSample] into CIE L*a*b* under D65 illuminant. */
    fun rgbToLab(sample: RgbSample): CieLabColor = rgbToLab(sample.r, sample.g, sample.b)

    /** Converts a packed ARGB/RGB `Int` into CIE L*a*b* under D65 illuminant. */
    fun argbToLab(argb: Int): CieLabColor {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return rgbToLab(r, g, b)
    }

    /** Converts a [CieLabColor] (D65) back to a clamped 8-bit [RgbSample] for UI preview dots. */
    fun labToRgb(lab: CieLabColor): RgbSample {
        val fy = (lab.l + 16.0) / 116.0
        val fx = fy + lab.a / 500.0
        val fz = fy - lab.b / 200.0

        val x = REF_WHITE_X * labFInv(fx)
        val y = REF_WHITE_Y * labFInv(fy)
        val z = REF_WHITE_Z * labFInv(fz)

        // CIE XYZ -> linear sRGB (D65)
        val rl = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
        val gl = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z
        val bl = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z

        return RgbSample(
            r = linearChannelToSrgb(rl),
            g = linearChannelToSrgb(gl),
            b = linearChannelToSrgb(bl),
        )
    }

    /**
     * Converts a single YUV_420_888 sample (`y`, `u`, `v` in `0..255`) into full-range sRGB
     * using BT.601 coefficients (standard Android CameraX YUV_420_888 conversion).
     */
    fun yuvToRgb(y: Int, u: Int, v: Int): RgbSample {
        val yf = y.coerceIn(0, 255).toDouble()
        val uf = u.coerceIn(0, 255).toDouble() - 128.0
        val vf = v.coerceIn(0, 255).toDouble() - 128.0

        val r = (yf + 1.402 * vf).roundToInt().coerceIn(0, 255)
        val g = (yf - 0.344136 * uf - 0.714136 * vf).roundToInt().coerceIn(0, 255)
        val b = (yf + 1.772 * uf).roundToInt().coerceIn(0, 255)
        return RgbSample(r = r, g = g, b = b)
    }

    /** Averages a non-empty list of [CieLabColor] values component-wise. */
    fun averageLab(samples: List<CieLabColor>): CieLabColor {
        require(samples.isNotEmpty()) { "Cannot average an empty list of CieLabColor" }
        var sumL = 0.0
        var sumA = 0.0
        var sumB = 0.0
        for (sample in samples) {
            sumL += sample.l
            sumA += sample.a
            sumB += sample.b
        }
        val n = samples.size.toDouble()
        return CieLabColor(l = sumL / n, a = sumA / n, b = sumB / n)
    }

    private fun labF(t: Double): Double =
        if (t > DELTA_CUBED) cbrt(t) else (t * INV_THREE_DELTA_SQ) + LAB_OFFSET

    private fun labFInv(t: Double): Double =
        if (t > DELTA) t * t * t else 3.0 * DELTA * DELTA * (t - LAB_OFFSET)
}
