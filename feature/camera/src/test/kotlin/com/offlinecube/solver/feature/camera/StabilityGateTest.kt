package com.offlinecube.solver.feature.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StabilityGateTest {

    private fun solidFace(l: Double, a: Double, b: Double): List<CieLabColor> =
        List(9) { CieLabColor(l, a, b) }

    @Test
    fun `locks after exactly 5 consecutive steady frames and averages samples`() {
        val gate = StabilityGate(requiredSteadyFrames = 5, maxDeltaE = 3.5)

        val frames = listOf(
            solidFace(50.0, 20.0, 10.0),
            solidFace(50.5, 20.5, 10.0),
            solidFace(51.0, 20.0, 10.5),
            solidFace(50.5, 19.5, 10.5),
            solidFace(50.0, 20.0, 10.0),
        )

        for (i in 0 until 4) {
            val state = gate.update(frames[i])
            assertEquals(i + 1, state.steadyCount)
            assertEquals(5, state.requiredCount)
            assertFalse(state.isLocked)
            assertNull(state.averagedSamples)
        }

        val locked = gate.update(frames[4])
        assertEquals(5, locked.steadyCount)
        assertEquals(5, locked.requiredCount)
        assertTrue(locked.isLocked)
        val avg = locked.averagedSamples
        assertNotNull(avg)
        assertEquals(9, avg!!.size)
        assertEquals(50.4, avg[0].l, 1e-6)
        assertEquals(20.0, avg[0].a, 1e-6)
        assertEquals(10.2, avg[0].b, 1e-6)
    }

    @Test
    fun `resets steady count to 1 when a single cell shifts beyond threshold`() {
        val gate = StabilityGate(requiredSteadyFrames = 5, maxDeltaE = 3.5)
        val steady = solidFace(55.0, 40.0, 30.0)

        assertEquals(1, gate.update(steady).steadyCount)
        assertEquals(2, gate.update(steady).steadyCount)
        assertEquals(3, gate.update(steady).steadyCount)

        // Mutate just cell #6 (bottom-left) by a large ΔE shift.
        val shifted = steady.toMutableList().apply {
            this[6] = CieLabColor(80.0, -30.0, 50.0)
        }
        val afterSpike = gate.update(shifted)
        assertEquals(1, afterSpike.steadyCount)
        assertFalse(afterSpike.isLocked)
        assertNull(afterSpike.averagedSamples)

        // Subsequent steady frames matching the new position must climb from 2 to 5.
        assertEquals(2, gate.update(shifted).steadyCount)
        assertEquals(3, gate.update(shifted).steadyCount)
        assertEquals(4, gate.update(shifted).steadyCount)
        assertTrue(gate.update(shifted).isLocked)
    }

    @Test
    fun `reset clears accumulated history`() {
        val gate = StabilityGate(requiredSteadyFrames = 5, maxDeltaE = 3.5)
        val steady = solidFace(60.0, 0.0, 0.0)

        gate.update(steady)
        gate.update(steady)
        gate.update(steady)
        gate.reset()

        val restarted = gate.update(steady)
        assertEquals(1, restarted.steadyCount)
        assertFalse(restarted.isLocked)
    }
}
