package com.offlinecube.solver.feature.camera

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Standard CIEDE2000 perceptual color-difference metric following
 * Sharma, Wu, and Dalal (2005).
 */
object DeltaE2000 {
    private const val POW_25_7 = 6103515625.0 // 25^7
    private const val DEG_TO_RAD = PI / 180.0
    private const val RAD_TO_DEG = 180.0 / PI

    /**
     * Alias for [deltaE2000] matching blueprint shorthand.
     */
    fun deltaE(
        c1: CieLabColor,
        c2: CieLabColor,
        kL: Double = 1.0,
        kC: Double = 1.0,
        kH: Double = 1.0,
    ): Double = deltaE2000(c1, c2, kL, kC, kH)

    /**
     * Computes the CIEDE2000 color difference between [c1] and [c2].
     *
     * Guaranteed symmetric (`deltaE2000(a, b) == deltaE2000(b, a)`) and zero for identical colors.
     */
    fun deltaE2000(
        c1: CieLabColor,
        c2: CieLabColor,
        kL: Double = 1.0,
        kC: Double = 1.0,
        kH: Double = 1.0,
    ): Double {
        val l1 = c1.l
        val a1 = c1.a
        val b1 = c1.b
        val l2 = c2.l
        val a2 = c2.a
        val b2 = c2.b

        // Step 1: Calculate C1', C2', h1', h2'
        val c1Star = sqrt(a1 * a1 + b1 * b1)
        val c2Star = sqrt(a2 * a2 + b2 * b2)
        val cStarBar = 0.5 * (c1Star + c2Star)
        val cStarBar7 = cStarBar.pow(7.0)
        val g = 0.5 * (1.0 - sqrt(cStarBar7 / (cStarBar7 + POW_25_7)))

        val a1p = (1.0 + g) * a1
        val a2p = (1.0 + g) * a2

        val c1p = sqrt(a1p * a1p + b1 * b1)
        val c2p = sqrt(a2p * a2p + b2 * b2)

        val h1p = hueAngleDeg(a1p, b1)
        val h2p = hueAngleDeg(a2p, b2)

        // Step 2: Calculate ΔL', ΔC', ΔH'
        val dLp = l2 - l1
        val dCp = c2p - c1p

        val cProd = c1p * c2p
        val dhp = if (cProd == 0.0) {
            0.0
        } else {
            val diff = h2p - h1p
            when {
                diff > 180.0 -> diff - 360.0
                diff < -180.0 -> diff + 360.0
                else -> diff
            }
        }
        val dHp = 2.0 * sqrt(cProd) * sin(0.5 * dhp * DEG_TO_RAD)

        // Step 3: Calculate CIEDE2000 Color-Difference ΔE00
        val lBarP = 0.5 * (l1 + l2)
        val cBarP = 0.5 * (c1p + c2p)

        val hBarP = if (cProd == 0.0) {
            h1p + h2p
        } else {
            val absDiff = abs(h1p - h2p)
            when {
                absDiff <= 180.0 -> 0.5 * (h1p + h2p)
                h1p + h2p < 360.0 -> 0.5 * (h1p + h2p + 360.0)
                else -> 0.5 * (h1p + h2p - 360.0)
            }
        }

        val t = 1.0 -
            0.17 * cos((hBarP - 30.0) * DEG_TO_RAD) +
            0.24 * cos((2.0 * hBarP) * DEG_TO_RAD) +
            0.32 * cos((3.0 * hBarP + 6.0) * DEG_TO_RAD) -
            0.20 * cos((4.0 * hBarP - 63.0) * DEG_TO_RAD)

        val dTheta = 30.0 * exp(-((hBarP - 275.0) / 25.0).pow(2.0))
        val cBarP7 = cBarP.pow(7.0)
        val rC = 2.0 * sqrt(cBarP7 / (cBarP7 + POW_25_7))
        val lBarPMinus50Sq = (lBarP - 50.0) * (lBarP - 50.0)
        val sL = 1.0 + (0.015 * lBarPMinus50Sq) / sqrt(20.0 + lBarPMinus50Sq)
        val sC = 1.0 + 0.045 * cBarP
        val sH = 1.0 + 0.015 * cBarP * t
        val rT = -sin(2.0 * dTheta * DEG_TO_RAD) * rC

        val lTerm = dLp / (kL * sL)
        val cTerm = dCp / (kC * sC)
        val hTerm = dHp / (kH * sH)

        val sq = lTerm * lTerm + cTerm * cTerm + hTerm * hTerm + rT * cTerm * hTerm
        return sqrt(sq.coerceAtLeast(0.0))
    }

    private fun hueAngleDeg(ap: Double, b: Double): Double {
        if (ap == 0.0 && b == 0.0) return 0.0
        val deg = atan2(b, ap) * RAD_TO_DEG
        return if (deg < 0.0) deg + 360.0 else deg
    }
}
