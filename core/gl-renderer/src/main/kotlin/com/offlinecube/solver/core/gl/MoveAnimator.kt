package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.TurnAmount
import kotlin.math.pow

/** Current active slice rotation produced by [MoveAnimator]. */
data class ActiveSliceTransform(
    val move: Move,
    val angleDeg: Float,
    val isFullTurn: Boolean,
)

/**
 * Pure-Kotlin animation driver for:
 * - Full turn executions (`350 ms` for 90°, `480 ms` for 180°, scaled by speed `0.5f..2.0f`)
 *   with cubic ease-in-out and atomic completion callback.
 * - Idle `6°` micro-nudge previews (`0.8 s` pause → `0.35 s` nudge out → `0.25 s` settle back),
 *   automatically suspended during manual camera drag or full turn execution.
 */
class MoveAnimator {
    @Volatile
    private var activeTurnMove: Move? = null
    private var turnElapsedMs: Float = 0f
    private var turnDurationMs: Float = 0f
    private var turnTargetAngleDeg: Float = 0f
    private var turnOnComplete: (() -> Unit)? = null

    private var nudgeCycleSec: Float = 0f
    private var lastPreviewMove: Move? = null

    val isAnimatingTurn: Boolean get() = activeTurnMove != null

    val currentTurnMove: Move? get() = activeTurnMove

    /**
     * Begins executing a full animated turn of [move] at [playbackSpeed] (clamped `0.5f..2.0f`).
     * If a previous turn is still running, its completion callback is invoked atomically first
     * so state machines never miss a transition.
     */
    fun startTurn(
        move: Move,
        playbackSpeed: Float = 1f,
        onComplete: () -> Unit = {},
    ) {
        val pending = turnOnComplete
        turnOnComplete = null
        activeTurnMove = null
        pending?.invoke()

        activeTurnMove = move
        turnElapsedMs = 0f
        turnDurationMs = durationMsFor(move, playbackSpeed)
        turnTargetAngleDeg = CubeCoordinateMapping.rotationAngleDeg(move.amount)
        turnOnComplete = onComplete
        nudgeCycleSec = 0f
    }

    /** Suspends idle micro-nudge preview and resets its cycle timer to the beginning of the pause. */
    fun suspendPreview() {
        nudgeCycleSec = 0f
    }

    /** Cancels all animations without invoking completion callbacks. */
    fun cancelAll() {
        activeTurnMove = null
        turnElapsedMs = 0f
        turnDurationMs = 0f
        turnTargetAngleDeg = 0f
        turnOnComplete = null
        nudgeCycleSec = 0f
        lastPreviewMove = null
    }

    /**
     * Advances animation clocks by [deltaMs] and returns the active slice transform (or `null`
     * if no slice should be rotated this frame).
     */
    fun advance(
        deltaMs: Long,
        previewMove: Move?,
        previewEnabled: Boolean,
        isUserDragging: Boolean,
    ): ActiveSliceTransform? {
        val turnMove = activeTurnMove
        if (turnMove != null) {
            if (deltaMs > 0L) {
                turnElapsedMs += deltaMs.toFloat()
            }
            val progress = if (turnDurationMs > 0f) {
                (turnElapsedMs / turnDurationMs).coerceIn(0f, 1f)
            } else {
                1f
            }
            val eased = easeInOutCubic(progress)
            val angle = turnTargetAngleDeg * eased
            if (progress >= 1f) {
                val callback = turnOnComplete
                activeTurnMove = null
                turnOnComplete = null
                turnElapsedMs = 0f
                turnDurationMs = 0f
                turnTargetAngleDeg = 0f
                callback?.invoke()
                return null
            }
            return ActiveSliceTransform(
                move = turnMove,
                angleDeg = angle,
                isFullTurn = true,
            )
        }

        if (!previewEnabled || previewMove == null || isUserDragging) {
            nudgeCycleSec = 0f
            lastPreviewMove = previewMove
            return null
        }

        if (lastPreviewMove != previewMove) {
            nudgeCycleSec = 0f
            lastPreviewMove = previewMove
        }
        if (deltaMs > 0L) {
            nudgeCycleSec = (nudgeCycleSec + deltaMs.toFloat() / 1000f) % NUDGE_CYCLE_SEC
        }

        return ActiveSliceTransform(
            move = previewMove,
            angleDeg = nudgeAngleDeg(previewMove, nudgeCycleSec),
            isFullTurn = false,
        )
    }

    companion object {
        const val NUDGE_PAUSE_SEC: Float = 0.8f
        const val NUDGE_OUT_SEC: Float = 0.35f
        const val NUDGE_SETTLE_SEC: Float = 0.25f
        const val NUDGE_CYCLE_SEC: Float = NUDGE_PAUSE_SEC + NUDGE_OUT_SEC + NUDGE_SETTLE_SEC
        const val NUDGE_ANGLE_DEG: Float = 6f

        const val TURN_90_DURATION_MS: Float = 350f
        const val TURN_180_DURATION_MS: Float = 480f
        const val MIN_PLAYBACK_SPEED: Float = 0.5f
        const val MAX_PLAYBACK_SPEED: Float = 2.0f

        /** Returns the scaled full-turn duration in milliseconds for [move] and [playbackSpeed]. */
        fun durationMsFor(move: Move, playbackSpeed: Float = 1f): Float {
            val base = if (move.amount == TurnAmount.HALF_180) TURN_180_DURATION_MS else TURN_90_DURATION_MS
            val clampedSpeed = playbackSpeed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
            return base / clampedSpeed
        }

        /**
         * Pure function computing the idle micro-nudge angle in degrees at [cycleTimeSec]
         * within the `1.40 s` cycle: `0.8 s` pause → `0.35 s` nudge to `±6°` → `0.25 s` settle.
         */
        fun nudgeAngleDeg(move: Move, cycleTimeSec: Float): Float {
            val t = ((cycleTimeSec % NUDGE_CYCLE_SEC) + NUDGE_CYCLE_SEC) % NUDGE_CYCLE_SEC
            val signedMax = when (move.amount) {
                TurnAmount.CW_90, TurnAmount.HALF_180 -> -NUDGE_ANGLE_DEG
                TurnAmount.CCW_90 -> NUDGE_ANGLE_DEG
            }
            return when {
                t < NUDGE_PAUSE_SEC -> 0f
                t < NUDGE_PAUSE_SEC + NUDGE_OUT_SEC -> {
                    val p = (t - NUDGE_PAUSE_SEC) / NUDGE_OUT_SEC
                    easeInOutCubic(p) * signedMax
                }
                else -> {
                    val p = (t - NUDGE_PAUSE_SEC - NUDGE_OUT_SEC) / NUDGE_SETTLE_SEC
                    (1f - easeInOutCubic(p)) * signedMax
                }
            }
        }

        /** Smooth cubic ease-in-out curve mapping `[0, 1]` to `[0, 1]`. */
        fun easeInOutCubic(t: Float): Float {
            val c = t.coerceIn(0f, 1f)
            return if (c < 0.5f) {
                4f * c * c * c
            } else {
                1f - (-2f * c + 2f).pow(3) * 0.5f
            }
        }
    }
}
