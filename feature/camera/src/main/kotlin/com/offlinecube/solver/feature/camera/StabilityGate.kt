package com.offlinecube.solver.feature.camera

/**
 * Snapshot emitted by [StabilityGate.update] for each incoming 9-cell face reading.
 */
data class StabilityState(
    val steadyCount: Int,
    val requiredCount: Int,
    val isLocked: Boolean,
    val averagedSamples: List<CieLabColor>?,
)

/**
 * Tracks consecutive steady 9-cell CIE L*a*b* snapshots.
 *
 * When every cell changes by at most [maxDeltaE] relative to the previous frame for
 * [requiredSteadyFrames] consecutive frames, [StabilityState.isLocked] becomes `true` and
 * [StabilityState.averagedSamples] contains the cell-wise averaged Lab snapshot.
 * If any single cell shifts by more than [maxDeltaE], the counter resets to `1`.
 */
class StabilityGate(
    val requiredSteadyFrames: Int = 5,
    val maxDeltaE: Double = 3.5,
) {
    init {
        require(requiredSteadyFrames >= 1) {
            "requiredSteadyFrames must be >= 1, got $requiredSteadyFrames"
        }
        require(maxDeltaE >= 0.0) {
            "maxDeltaE must be >= 0.0, got $maxDeltaE"
        }
    }

    private val frames = ArrayList<List<CieLabColor>>(requiredSteadyFrames)

    /** Processes one 9-cell face sample and returns the updated [StabilityState]. */
    fun update(samples: List<CieLabColor>): StabilityState {
        require(samples.size == 9) { "Expected 9 cell samples, got ${samples.size}" }
        val snapshot = samples.toList()

        if (frames.isEmpty()) {
            frames.add(snapshot)
        } else {
            val previous = frames.last()
            val isSteady = isWithinThreshold(previous, snapshot)
            if (isSteady) {
                frames.add(snapshot)
            } else {
                frames.clear()
                frames.add(snapshot)
            }
        }

        val count = frames.size.coerceAtMost(requiredSteadyFrames)
        val locked = frames.size >= requiredSteadyFrames
        val averaged = if (locked) computeAveragedSamples() else null
        return StabilityState(
            steadyCount = count,
            requiredCount = requiredSteadyFrames,
            isLocked = locked,
            averagedSamples = averaged,
        )
    }

    /** Clears accumulated frame history (call when advancing, undoing, or recapturing a face). */
    fun reset() {
        frames.clear()
    }

    private fun isWithinThreshold(prev: List<CieLabColor>, current: List<CieLabColor>): Boolean {
        for (i in 0 until 9) {
            if (DeltaE2000.deltaE2000(prev[i], current[i]) > maxDeltaE) {
                return false
            }
        }
        return true
    }

    private fun computeAveragedSamples(): List<CieLabColor> {
        val windowStart = frames.size - requiredSteadyFrames
        val windowSize = requiredSteadyFrames.toDouble()
        return List(9) { cellIdx ->
            var sumL = 0.0
            var sumA = 0.0
            var sumB = 0.0
            for (f in windowStart until frames.size) {
                val c = frames[f][cellIdx]
                sumL += c.l
                sumA += c.a
                sumB += c.b
            }
            CieLabColor(l = sumL / windowSize, a = sumA / windowSize, b = sumB / windowSize)
        }
    }
}
