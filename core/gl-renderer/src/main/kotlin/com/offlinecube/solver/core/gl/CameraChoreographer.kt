package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.FaceCoordinateBasis
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.OrientationAnchor
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Spherical camera choreographer with shortest-angle yaw wraparound, pitch clamping,
 * smoothstep auto-orbit transitions, immediate cancellation on user drag, and
 * human-readable viewpoint classification for the persistent orientation HUD.
 */
class CameraChoreographer(
    initialYawDeg: Float = HOME_YAW_DEG,
    initialPitchDeg: Float = HOME_PITCH_DEG,
    initialDistance: Float = DEFAULT_DISTANCE,
) {
    var yawDeg: Float = normalizeYawDeg(initialYawDeg)
        private set

    var pitchDeg: Float = clampPitch(initialPitchDeg)
        private set

    var distance: Float = initialDistance.coerceIn(MIN_DISTANCE, MAX_DISTANCE)
        private set

    private var startYawDeg: Float = yawDeg
    private var startPitchDeg: Float = pitchDeg
    private var targetYawDeg: Float = yawDeg
    private var targetPitchDeg: Float = pitchDeg
    private var deltaYawDeg: Float = 0f
    private var orbitElapsedMs: Float = 0f
    private var orbitDurationMs: Float = 0f

    @Volatile
    var isOrbiting: Boolean = false
        private set

    /** Orbits smoothly to reveal physical [face] interpreted inside [anchor]'s holding frame. */
    fun orbitToFace(
        face: FaceId,
        anchor: OrientationAnchor = OrientationAnchor(),
        durationMs: Long = ORBIT_DURATION_MS,
    ) {
        val canonicalFace = anchor.physicalToCanonical(face)
        val (targetYaw, targetPitch) = targetForCanonicalFace(canonicalFace)
        startOrbit(targetYaw, targetPitch, durationMs)
    }

    /**
     * Orbits smoothly to frame a set of physical facelet indices (e.g. validation error
     * stickers or low-confidence camera reads) interpreted inside [anchor]'s holding frame.
     */
    fun orbitToFacelets(
        indices: Set<Int>,
        anchor: OrientationAnchor = OrientationAnchor(),
        durationMs: Long = ORBIT_DURATION_MS,
    ) {
        val valid = indices.filter { it in 0..53 }
        if (valid.isEmpty()) {
            resetToHome(durationMs)
            return
        }

        val modelToWorld = CubeCoordinateMapping.anchorModelToWorldMatrix(anchor)
        var sumX = 0f
        var sumY = 0f
        var sumZ = 0f
        for (idx in valid) {
            val n = FaceCoordinateBasis.stickerPositionAndNormal(idx).second
            val worldNormal = Mat4.transformDirection(
                modelToWorld,
                Vec3(n.x.toFloat(), n.y.toFloat(), n.z.toFloat()),
            )
            sumX += worldNormal.x
            sumY += worldNormal.y
            sumZ += worldNormal.z
        }

        val lenSq = sumX * sumX + sumY * sumY + sumZ * sumZ
        if (lenSq < 1e-4f) {
            // Opposing stickers cancel out; pick the first sticker's canonical face target.
            val firstFace = FaceId.entries[valid.first() / 9]
            orbitToFace(firstFace, anchor, durationMs)
            return
        }

        // If all stickers belong to one face, prefer its curated studio framing target.
        val distinctFaces = valid.mapTo(HashSet()) { it / 9 }
        if (distinctFaces.size == 1) {
            orbitToFace(FaceId.entries[distinctFaces.first()], anchor, durationMs)
            return
        }

        val len = sqrt(lenSq)
        val nx = sumX / len
        val ny = sumY / len
        val nz = sumZ / len
        val yaw = Math.toDegrees(atan2(nx.toDouble(), nz.toDouble())).toFloat()
        val pitch = Math.toDegrees(atan2(ny.toDouble(), sqrt((nx * nx + nz * nz).toDouble()))).toFloat()
        startOrbit(
            targetYawDeg = yaw,
            targetPitchDeg = clampPitch(pitch + 10f),
            durationMs = durationMs,
        )
    }

    /** Smoothly returns to the classic isometric home angle `(+35°, +28°)`. */
    fun resetToHome(durationMs: Long = ORBIT_DURATION_MS) {
        startOrbit(HOME_YAW_DEG, HOME_PITCH_DEG, durationMs)
    }

    /** Starts a shortest-angle smoothstep transition to the given `(yawDeg, pitchDeg)`. */
    fun startOrbit(
        targetYawDeg: Float,
        targetPitchDeg: Float,
        durationMs: Long = ORBIT_DURATION_MS,
    ) {
        val clampedPitch = clampPitch(targetPitchDeg)
        val normTargetYaw = normalizeYawDeg(targetYawDeg)
        val deltaYaw = shortestYawDeltaDeg(yawDeg, normTargetYaw)

        if (durationMs <= 0L || (abs(deltaYaw) < 0.05f && abs(clampedPitch - pitchDeg) < 0.05f)) {
            yawDeg = normTargetYaw
            pitchDeg = clampedPitch
            this.targetYawDeg = normTargetYaw
            this.targetPitchDeg = clampedPitch
            deltaYawDeg = 0f
            orbitElapsedMs = 0f
            orbitDurationMs = 0f
            isOrbiting = false
            return
        }

        startYawDeg = yawDeg
        startPitchDeg = pitchDeg
        this.targetYawDeg = normTargetYaw
        this.targetPitchDeg = clampedPitch
        deltaYawDeg = deltaYaw
        orbitElapsedMs = 0f
        orbitDurationMs = durationMs.toFloat()
        isOrbiting = true
    }

    /** Immediately snaps the camera to `(yawDeg, pitchDeg, distance)` and cancels any orbit. */
    fun snapTo(
        yawDeg: Float,
        pitchDeg: Float,
        distance: Float = this.distance,
    ) {
        this.yawDeg = normalizeYawDeg(yawDeg)
        this.pitchDeg = clampPitch(pitchDeg)
        this.distance = distance.coerceIn(MIN_DISTANCE, MAX_DISTANCE)
        this.targetYawDeg = this.yawDeg
        this.targetPitchDeg = this.pitchDeg
        deltaYawDeg = 0f
        orbitElapsedMs = 0f
        orbitDurationMs = 0f
        isOrbiting = false
    }

    /** Applies a manual drag delta, immediately canceling any in-flight auto-orbit. */
    fun onUserDragDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
        isOrbiting = false
        orbitElapsedMs = 0f
        orbitDurationMs = 0f
        yawDeg = normalizeYawDeg(yawDeg + deltaYawDeg)
        pitchDeg = clampPitch(pitchDeg + deltaPitchDeg)
        targetYawDeg = yawDeg
        targetPitchDeg = pitchDeg
        this.deltaYawDeg = 0f
    }

    /** Advances any active smoothstep orbit by [deltaMs]. Returns `true` if still orbiting. */
    fun advance(deltaMs: Long): Boolean {
        if (!isOrbiting) return false
        if (deltaMs > 0L) {
            orbitElapsedMs += deltaMs.toFloat()
        }
        val t = if (orbitDurationMs > 0f) (orbitElapsedMs / orbitDurationMs).coerceIn(0f, 1f) else 1f
        val s = smoothstep(t)
        yawDeg = normalizeYawDeg(startYawDeg + deltaYawDeg * s)
        pitchDeg = clampPitch(startPitchDeg + (targetPitchDeg - startPitchDeg) * s)
        if (t >= 1f) {
            yawDeg = targetYawDeg
            pitchDeg = targetPitchDeg
            isOrbiting = false
        }
        return isOrbiting
    }

    /** Computes the camera eye position in world space looking toward the origin. */
    fun cameraPosition(distanceOverride: Float = distance): Vec3 {
        val yawRad = Math.toRadians(yawDeg.toDouble())
        val pitchRad = Math.toRadians(pitchDeg.toDouble())
        val cosPitch = cos(pitchRad)
        return Vec3(
            x = (distanceOverride * cosPitch * sin(yawRad)).toFloat(),
            y = (distanceOverride * sin(pitchRad)).toFloat(),
            z = (distanceOverride * cosPitch * cos(yawRad)).toFloat(),
        )
    }

    /** Builds the OpenGL right-handed view matrix for the current spherical camera pose. */
    fun viewMatrix(
        out: FloatArray = FloatArray(16),
        distanceOverride: Float = distance,
    ): FloatArray = Mat4.lookAt(cameraPosition(distanceOverride), Vec3.ZERO, Vec3.UP, out)

    /** Classifies the current viewing side for the persistent orientation HUD pill. */
    fun classifyViewLabel(): String {
        if (pitchDeg < -20f) return "Bottom"
        val y = normalizeYawDeg(yawDeg)
        return when {
            abs(y) >= 115f -> "Back"
            y <= -22f -> "Left"
            y >= 65f -> "Right"
            else -> "Front"
        }
    }

    companion object {
        const val HOME_YAW_DEG: Float = 35f
        const val HOME_PITCH_DEG: Float = 28f
        const val LEFT_YAW_DEG: Float = -38f
        const val LEFT_PITCH_DEG: Float = 26f
        const val BOTTOM_YAW_DEG: Float = 32f
        const val BOTTOM_PITCH_DEG: Float = -30f
        const val BACK_YAW_DEG: Float = 145f
        const val BACK_PITCH_DEG: Float = 28f

        const val MIN_PITCH_DEG: Float = -80f
        const val MAX_PITCH_DEG: Float = 80f
        const val DEFAULT_DISTANCE: Float = 7.4f
        const val MIN_DISTANCE: Float = 4.5f
        const val MAX_DISTANCE: Float = 14f
        const val ORBIT_DURATION_MS: Long = 320L

        /** Returns the shortest signed angle delta in `[-180, +180)` from [currentYawDeg] to [targetYawDeg]. */
        fun shortestYawDeltaDeg(currentYawDeg: Float, targetYawDeg: Float): Float =
            ((targetYawDeg - currentYawDeg + 540f) % 360f + 360f) % 360f - 180f

        /** Wraps any yaw angle into `(-180, +180]`. */
        fun normalizeYawDeg(yawDeg: Float): Float {
            val wrapped = ((yawDeg + 180f) % 360f + 360f) % 360f - 180f
            return if (wrapped == -180f) 180f else wrapped
        }

        fun clampPitch(pitchDeg: Float): Float = pitchDeg.coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)

        /** Curated `(yawDeg, pitchDeg)` framing target for a face in canonical holding space. */
        fun targetForCanonicalFace(canonicalFace: FaceId): Pair<Float, Float> = when (canonicalFace) {
            FaceId.U, FaceId.R, FaceId.F -> HOME_YAW_DEG to HOME_PITCH_DEG
            FaceId.L -> LEFT_YAW_DEG to LEFT_PITCH_DEG
            FaceId.D -> BOTTOM_YAW_DEG to BOTTOM_PITCH_DEG
            FaceId.B -> BACK_YAW_DEG to BACK_PITCH_DEG
        }

        fun smoothstep(t: Float): Float {
            val c = t.coerceIn(0f, 1f)
            return c * c * (3f - 2f * c)
        }
    }
}
