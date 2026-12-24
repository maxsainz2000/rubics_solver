package com.offlinecube.solver.core.gl

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Lightweight pure-Kotlin 3D float vector with zero Android runtime dependencies. */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun unaryMinus(): Vec3 = Vec3(-x, -y, -z)

    operator fun times(scalar: Float): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)

    operator fun div(scalar: Float): Vec3 = Vec3(x / scalar, y / scalar, z / scalar)

    infix fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    infix fun cross(other: Vec3): Vec3 = Vec3(
        x = y * other.z - z * other.y,
        y = z * other.x - x * other.z,
        z = x * other.y - y * other.x,
    )

    fun lengthSquared(): Float = x * x + y * y + z * z

    fun length(): Float = sqrt(lengthSquared())

    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-8f) Vec3(x / len, y / len, z / len) else ZERO
    }

    fun isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

    operator fun get(axis: Int): Float = when (axis) {
        0 -> x
        1 -> y
        2 -> z
        else -> throw IndexOutOfBoundsException("Axis must be 0..2, got $axis")
    }

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)
    }
}

/** Result of projecting a 3D world point to 2D viewport pixel coordinates. */
data class ProjectedScreenPoint(
    val xPx: Float,
    val yPx: Float,
    val ndcZ: Float,
    val visible: Boolean,
)

/**
 * Pure-Kotlin column-major 4×4 matrix utilities matching OpenGL ES 3.0 conventions so
 * raycasting, camera projection, and `×2` badge math execute identically on JVM tests
 * and on the Android GL thread.
 */
object Mat4 {
    fun identity(out: FloatArray = FloatArray(16)): FloatArray {
        out.fill(0f)
        out[0] = 1f
        out[5] = 1f
        out[10] = 1f
        out[15] = 1f
        return out
    }

    fun copy(src: FloatArray, out: FloatArray = FloatArray(16)): FloatArray {
        System.arraycopy(src, 0, out, 0, 16)
        return out
    }

    /** Multiplies column-major matrices `out = a * b`. Safe when `out` aliases `a` or `b`. */
    fun multiply(a: FloatArray, b: FloatArray, out: FloatArray = FloatArray(16)): FloatArray {
        val tmp = if (out === a || out === b) FloatArray(16) else out
        for (col in 0 until 4) {
            val b0 = b[col * 4]
            val b1 = b[col * 4 + 1]
            val b2 = b[col * 4 + 2]
            val b3 = b[col * 4 + 3]
            tmp[col * 4] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3
            tmp[col * 4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3
            tmp[col * 4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3
            tmp[col * 4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3
        }
        if (tmp !== out) {
            System.arraycopy(tmp, 0, out, 0, 16)
        }
        return out
    }

    /** Returns the transpose of a 4×4 matrix (equal to the inverse for orthonormal rotations). */
    fun transpose(m: FloatArray, out: FloatArray = FloatArray(16)): FloatArray {
        val tmp = if (out === m) FloatArray(16) else out
        for (r in 0 until 4) {
            for (c in 0 until 4) {
                tmp[c * 4 + r] = m[r * 4 + c]
            }
        }
        if (tmp !== out) {
            System.arraycopy(tmp, 0, out, 0, 16)
        }
        return out
    }

    /** Extracts the column-major 3×3 upper-left matrix into [out] (for pure rotation/normal transforms). */
    fun toUpper3x3(m: FloatArray, out: FloatArray = FloatArray(9)): FloatArray {
        out[0] = m[0]; out[1] = m[1]; out[2] = m[2]
        out[3] = m[4]; out[4] = m[5]; out[5] = m[6]
        out[6] = m[8]; out[7] = m[9]; out[8] = m[10]
        return out
    }

    fun translation(x: Float, y: Float, z: Float, out: FloatArray = FloatArray(16)): FloatArray {
        identity(out)
        out[12] = x
        out[13] = y
        out[14] = z
        return out
    }

    fun scale(x: Float, y: Float, z: Float, out: FloatArray = FloatArray(16)): FloatArray {
        out.fill(0f)
        out[0] = x
        out[5] = y
        out[10] = z
        out[15] = 1f
        return out
    }

    /** Right-handed Rodrigues rotation around [axis] by [angleDeg] degrees. */
    fun rotateAxisAngle(
        axis: Vec3,
        angleDeg: Float,
        out: FloatArray = FloatArray(16),
    ): FloatArray {
        val n = axis.normalized()
        if (n.lengthSquared() < 1e-8f) return identity(out)
        val rad = Math.toRadians(angleDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val t = 1f - c
        val x = n.x
        val y = n.y
        val z = n.z

        // Column 0
        out[0] = t * x * x + c
        out[1] = t * x * y + s * z
        out[2] = t * x * z - s * y
        out[3] = 0f
        // Column 1
        out[4] = t * x * y - s * z
        out[5] = t * y * y + c
        out[6] = t * y * z + s * x
        out[7] = 0f
        // Column 2
        out[8] = t * x * z + s * y
        out[9] = t * y * z - s * x
        out[10] = t * z * z + c
        out[11] = 0f
        // Column 3
        out[12] = 0f
        out[13] = 0f
        out[14] = 0f
        out[15] = 1f
        return out
    }

    /** Standard OpenGL symmetric perspective projection matrix. */
    fun perspective(
        fovYDeg: Float,
        aspect: Float,
        near: Float,
        far: Float,
        out: FloatArray = FloatArray(16),
    ): FloatArray {
        val safeAspect = if (aspect > 1e-5f) aspect else 1f
        val f = (1.0 / tan(Math.toRadians(fovYDeg.toDouble()) * 0.5)).toFloat()
        val rangeInv = 1f / (near - far)
        out.fill(0f)
        out[0] = f / safeAspect
        out[5] = f
        out[10] = (far + near) * rangeInv
        out[11] = -1f
        out[14] = 2f * far * near * rangeInv
        return out
    }

    /** Standard OpenGL right-handed view matrix looking from [eye] toward [center] with up vector [up]. */
    fun lookAt(
        eye: Vec3,
        center: Vec3,
        up: Vec3,
        out: FloatArray = FloatArray(16),
    ): FloatArray {
        val f = (center - eye).normalized()
        var s = f cross up
        if (s.lengthSquared() < 1e-8f) {
            // Degenerate when eye is directly above/below center along up; pick stable fallback.
            val fallbackUp = if (abs(f.y) > 0.99f) Vec3(0f, 0f, 1f) else Vec3(0f, 1f, 0f)
            s = f cross fallbackUp
        }
        val right = s.normalized()
        val u = right cross f

        // Column 0
        out[0] = right.x
        out[1] = u.x
        out[2] = -f.x
        out[3] = 0f
        // Column 1
        out[4] = right.y
        out[5] = u.y
        out[6] = -f.y
        out[7] = 0f
        // Column 2
        out[8] = right.z
        out[9] = u.z
        out[10] = -f.z
        out[11] = 0f
        // Column 3
        out[12] = -(right dot eye)
        out[13] = -(u dot eye)
        out[14] = f dot eye
        out[15] = 1f
        return out
    }

    /** Builds an orthonormal basis matrix from right-handed column vectors (`+X`, `+Y`, `+Z`). */
    fun fromBasisColumns(
        xCol: Vec3,
        yCol: Vec3,
        zCol: Vec3,
        out: FloatArray = FloatArray(16),
    ): FloatArray {
        out[0] = xCol.x; out[1] = xCol.y; out[2] = xCol.z; out[3] = 0f
        out[4] = yCol.x; out[5] = yCol.y; out[6] = yCol.z; out[7] = 0f
        out[8] = zCol.x; out[9] = zCol.y; out[10] = zCol.z; out[11] = 0f
        out[12] = 0f; out[13] = 0f; out[14] = 0f; out[15] = 1f
        return out
    }

    /**
     * Exact cofactor/adjugate inversion for a column-major 4×4 matrix.
     * Returns `null` if the matrix is singular (|det| < 1e-12).
     */
    fun invert(m: FloatArray, out: FloatArray = FloatArray(16)): FloatArray? {
        val inv = if (out === m) FloatArray(16) else out

        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] +
            m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]

        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] -
            m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]

        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] +
            m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]

        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] -
            m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]

        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] -
            m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]

        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] +
            m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]

        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] -
            m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]

        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] +
            m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]

        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] +
            m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]

        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] -
            m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]

        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] +
            m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]

        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] -
            m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]

        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] -
            m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]

        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] +
            m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]

        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] -
            m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]

        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] +
            m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]

        val det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (!det.isFinite() || abs(det) < 1e-12f) return null

        val invDet = 1f / det
        for (i in 0 until 16) {
            inv[i] *= invDet
        }
        if (inv !== out) {
            System.arraycopy(inv, 0, out, 0, 16)
        }
        return out
    }

    /** Transforms a 3D point with homogeneous perspective divide by `w`. */
    fun transformPoint(m: FloatArray, p: Vec3): Vec3 {
        val x = m[0] * p.x + m[4] * p.y + m[8] * p.z + m[12]
        val y = m[1] * p.x + m[5] * p.y + m[9] * p.z + m[13]
        val z = m[2] * p.x + m[6] * p.y + m[10] * p.z + m[14]
        val w = m[3] * p.x + m[7] * p.y + m[11] * p.z + m[15]
        return if (abs(w) > 1e-8f) Vec3(x / w, y / w, z / w) else Vec3(x, y, z)
    }

    /** Transforms a 3D direction vector using only the upper-left 3×3 linear part. */
    fun transformDirection(m: FloatArray, v: Vec3): Vec3 = Vec3(
        x = m[0] * v.x + m[4] * v.y + m[8] * v.z,
        y = m[1] * v.x + m[5] * v.y + m[9] * v.z,
        z = m[2] * v.x + m[6] * v.y + m[10] * v.z,
    )

    /**
     * Projects [worldPoint] through column-major [mvp] into top-left-origin viewport pixels.
     * `visible` is true when the point is in front of the camera (`w > 0`), inside clip depth
     * `[-1, 1]`, and within `[0, viewportW] × [0, viewportH]`.
     */
    fun projectToScreen(
        mvp: FloatArray,
        worldPoint: Vec3,
        viewportW: Int,
        viewportH: Int,
    ): ProjectedScreenPoint {
        if (viewportW <= 0 || viewportH <= 0) {
            return ProjectedScreenPoint(0f, 0f, 0f, visible = false)
        }
        val cx = mvp[0] * worldPoint.x + mvp[4] * worldPoint.y + mvp[8] * worldPoint.z + mvp[12]
        val cy = mvp[1] * worldPoint.x + mvp[5] * worldPoint.y + mvp[9] * worldPoint.z + mvp[13]
        val cz = mvp[2] * worldPoint.x + mvp[6] * worldPoint.y + mvp[10] * worldPoint.z + mvp[14]
        val cw = mvp[3] * worldPoint.x + mvp[7] * worldPoint.y + mvp[11] * worldPoint.z + mvp[15]
        if (cw <= 1e-5f) {
            return ProjectedScreenPoint(0f, 0f, 1f, visible = false)
        }
        val ndcX = cx / cw
        val ndcY = cy / cw
        val ndcZ = cz / cw
        val xPx = (ndcX + 1f) * 0.5f * viewportW
        val yPx = (1f - ndcY) * 0.5f * viewportH
        val visible = ndcZ in -1f..1f &&
            xPx in 0f..viewportW.toFloat() &&
            yPx in 0f..viewportH.toFloat()
        return ProjectedScreenPoint(xPx = xPx, yPx = yPx, ndcZ = ndcZ, visible = visible)
    }
}
