package com.offlinecube.solver.core.cube

import kotlin.random.Random

/**
 * Generates non-redundant Half-Turn Metric (HTM) scrambles for demo/testing mode.
 *
 * Forbids:
 * - Consecutive moves on the same face (e.g. `R R'`).
 * - Redundant opposite-face commutations (e.g. `U D U`, which reduces to `U2 D`).
 */
object DemoScrambler {
    private val AMOUNTS = TurnAmount.entries

    /** Generates a scramble of [length] HTM moves using the supplied [random] source. */
    fun generate(length: Int = 20, random: Random = Random.Default): List<Move> {
        require(length >= 0) { "Scramble length must be non-negative, got $length" }
        val result = ArrayList<Move>(length)
        var lastFace: FaceId? = null
        var prevFace: FaceId? = null

        repeat(length) {
            val last = lastFace
            val prev = prevFace
            val candidates = FaceId.entries.filter { face ->
                when {
                    face == last -> false
                    prev != null && last != null &&
                        last == prev.opposite && face == prev -> false
                    else -> true
                }
            }
            val face = candidates[random.nextInt(candidates.size)]
            val amount = AMOUNTS[random.nextInt(AMOUNTS.size)]
            result.add(Move(face, amount))
            prevFace = lastFace
            lastFace = face
        }
        return result
    }

    /** Generates a deterministic scramble of [length] HTM moves for [seed]. */
    fun generate(length: Int = 20, seed: Long): List<Move> =
        generate(length = length, random = Random(seed))

    /** Applies a freshly generated scramble to a solved [CubieCube]. */
    fun scramble(length: Int = 20, random: Random = Random.Default): CubieCube =
        CubieCube.solved().applyAll(generate(length, random))
}
