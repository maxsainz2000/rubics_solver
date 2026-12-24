package com.offlinecube.solver.core.cube

/**
 * Canonical face identifiers matching Kociemba / min2phase ordering:
 * U(0..8), R(9..17), F(18..26), D(27..35), L(36..44), B(45..53).
 */
enum class FaceId(
    val index: Int,
    val centerFaceletIndex: Int,
    val notation: String,
) {
    U(0, 4, "U"),
    R(1, 13, "R"),
    F(2, 22, "F"),
    D(3, 31, "D"),
    L(4, 40, "L"),
    B(5, 49, "B");

    /** The face directly opposite this face. */
    val opposite: FaceId get() = entries[(index + 3) % 6]

    /** Starting facelet index (inclusive) in the canonical 54-sticker array. */
    val startFaceletIndex: Int get() = index * 9

    companion object {
        /** The 6 center facelet indices: U=4, R=13, F=22, D=31, L=40, B=49. */
        val CENTER_INDICES: Set<Int> = entries.mapTo(LinkedHashSet()) { it.centerFaceletIndex }

        /** Parses a single Singmaster face letter (`U`, `R`, `F`, `D`, `L`, `B`). */
        fun fromNotation(char: Char): FaceId = when (char.uppercaseChar()) {
            'U' -> U
            'R' -> R
            'F' -> F
            'D' -> D
            'L' -> L
            'B' -> B
            else -> throw IllegalArgumentException("Unknown face notation: '$char'")
        }
    }
}

/**
 * Integer 3D unit vector in right-handed OpenGL world space (`+X = R`, `+Y = U`, `+Z = F`).
 */
data class IntVec3(val x: Int, val y: Int, val z: Int) {
    operator fun unaryMinus(): IntVec3 = IntVec3(-x, -y, -z)

    operator fun plus(other: IntVec3): IntVec3 = IntVec3(x + other.x, y + other.y, z + other.z)

    operator fun times(scalar: Int): IntVec3 = IntVec3(x * scalar, y * scalar, z * scalar)

    infix fun dot(other: IntVec3): Int = x * other.x + y * other.y + z * other.z

    infix fun cross(other: IntVec3): IntVec3 = IntVec3(
        x = y * other.z - z * other.y,
        y = z * other.x - x * other.z,
        z = x * other.y - y * other.x,
    )

    companion object {
        /** Returns the [FaceId] corresponding to a cardinal unit vector. */
        fun toFaceId(vec: IntVec3): FaceId = when (vec) {
            IntVec3(0, 1, 0) -> FaceId.U
            IntVec3(1, 0, 0) -> FaceId.R
            IntVec3(0, 0, 1) -> FaceId.F
            IntVec3(0, -1, 0) -> FaceId.D
            IntVec3(-1, 0, 0) -> FaceId.L
            IntVec3(0, 0, -1) -> FaceId.B
            else -> throw IllegalArgumentException("Vector $vec is not a cardinal face normal")
        }
    }
}

/**
 * Shared right-handed face coordinate basis bridging Kociemba 54-facelet indexing
 * and OpenGL ES 3D world space (`+X = R`, `+Y = U`, `+Z = F`).
 *
 * When looking directly at a face from outside the cube:
 * - [normal] points outward toward the viewer.
 * - [uRight] points left-to-right (increasing column `0 -> 2`).
 * - [vDown] points top-to-bottom (increasing row `0 -> 2`).
 * - Right-handed invariant: `uRight × (-vDown) == normal`.
 */
data class FaceCoordinateBasis(
    val face: FaceId,
    val normal: IntVec3,
    val uRight: IntVec3,
    val vDown: IntVec3,
) {
    /** Converts `(col, row)` in `0..2` to the canonical facelet index in `0..53`. */
    fun faceletIndex(col: Int, row: Int): Int {
        require(col in 0..2 && row in 0..2) { "col ($col) and row ($row) must be in 0..2" }
        return face.startFaceletIndex + row * 3 + col
    }

    /** Returns the `(col, row)` in `0..2` for a facelet index belonging to [face]. */
    fun colRowOf(faceletIndex: Int): Pair<Int, Int> {
        val local = faceletIndex - face.startFaceletIndex
        require(local in 0..8) { "Facelet $faceletIndex does not belong to face $face" }
        return (local % 3) to (local / 3)
    }

    /** Returns the integer cubie lattice coordinate in `{-1, 0, 1}^3` for `(col, row)`. */
    fun cubieLatticePos(col: Int, row: Int): IntVec3 {
        require(col in 0..2 && row in 0..2) { "col ($col) and row ($row) must be in 0..2" }
        return normal + uRight * (col - 1) + vDown * (row - 1)
    }

    /** Returns the canonical facelet index for a sticker on [cubiePos] facing [normal]. */
    fun faceletIndexForLatticePos(cubiePos: IntVec3): Int {
        val col = (cubiePos dot uRight) + 1
        val row = (cubiePos dot vDown) + 1
        return faceletIndex(col, row)
    }

    companion object {
        val U = FaceCoordinateBasis(
            face = FaceId.U,
            normal = IntVec3(0, 1, 0),
            uRight = IntVec3(1, 0, 0),
            vDown = IntVec3(0, 0, 1),
        )
        val R = FaceCoordinateBasis(
            face = FaceId.R,
            normal = IntVec3(1, 0, 0),
            uRight = IntVec3(0, 0, -1),
            vDown = IntVec3(0, -1, 0),
        )
        val F = FaceCoordinateBasis(
            face = FaceId.F,
            normal = IntVec3(0, 0, 1),
            uRight = IntVec3(1, 0, 0),
            vDown = IntVec3(0, -1, 0),
        )
        val D = FaceCoordinateBasis(
            face = FaceId.D,
            normal = IntVec3(0, -1, 0),
            uRight = IntVec3(1, 0, 0),
            vDown = IntVec3(0, 0, -1),
        )
        val L = FaceCoordinateBasis(
            face = FaceId.L,
            normal = IntVec3(-1, 0, 0),
            uRight = IntVec3(0, 0, 1),
            vDown = IntVec3(0, -1, 0),
        )
        val B = FaceCoordinateBasis(
            face = FaceId.B,
            normal = IntVec3(0, 0, -1),
            uRight = IntVec3(-1, 0, 0),
            vDown = IntVec3(0, -1, 0),
        )

        private val BY_FACE: List<FaceCoordinateBasis> = listOf(U, R, F, D, L, B)

        /** Looks up the coordinate basis for [face]. */
        fun forFace(face: FaceId): FaceCoordinateBasis = BY_FACE[face.index]

        /** Returns the canonical `(cubiePos, normal)` pair for any facelet index in `0..53`. */
        fun stickerPositionAndNormal(faceletIndex: Int): Pair<IntVec3, IntVec3> {
            require(faceletIndex in 0..53) { "Facelet index must be in 0..53, got $faceletIndex" }
            val basis = BY_FACE[faceletIndex / 9]
            val (col, row) = basis.colRowOf(faceletIndex)
            return basis.cubieLatticePos(col, row) to basis.normal
        }

        /** Returns the canonical facelet index in `0..53` for a sticker at `(cubiePos, normal)`. */
        fun faceletIndexFor(cubiePos: IntVec3, normal: IntVec3): Int {
            val face = IntVec3.toFaceId(normal)
            return forFace(face).faceletIndexForLatticePos(cubiePos)
        }
    }
}
