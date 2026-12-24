package com.offlinecube.solver.core.cube

/**
 * Group-theoretic cubie representation matching Kociemba / min2phase conventions:
 * - Corners: `URF(0), UFL(1), ULB(2), UBR(3), DFR(4), DLF(5), DBL(6), DRB(7)`
 * - Edges:   `UR(0), UF(1), UL(2), UB(3), DR(4), DF(5), DL(6), DB(7), FR(8), FL(9), BL(10), BR(11)`
 */
data class CubieCube(
    val cp: IntArray,
    val co: IntArray,
    val ep: IntArray,
    val eo: IntArray,
) {
    init {
        require(cp.size == 8) { "cp must have length 8, got ${cp.size}" }
        require(co.size == 8) { "co must have length 8, got ${co.size}" }
        require(ep.size == 12) { "ep must have length 12, got ${ep.size}" }
        require(eo.size == 12) { "eo must have length 12, got ${eo.size}" }
    }

    /** Returns `true` iff every corner and edge is in its home slot with orientation `0`. */
    fun isSolved(): Boolean {
        for (i in 0 until 8) {
            if (cp[i] != i || co[i] != 0) return false
        }
        for (i in 0 until 12) {
            if (ep[i] != i || eo[i] != 0) return false
        }
        return true
    }

    /** Returns the state resulting from applying [move] to this cube. */
    fun apply(move: Move): CubieCube = multiply(moveCube(move))

    /** Returns the state resulting from applying [moves] in order to this cube. */
    fun applyAll(moves: Iterable<Move>): CubieCube {
        var current = this
        for (move in moves) {
            current = current.apply(move)
        }
        return current
    }

    /**
     * Composes this cube with [other] (`result = this * other`):
     * slot `i` receives the piece currently in `this` at slot `other.cp[i]` / `other.ep[i]`.
     */
    fun multiply(other: CubieCube): CubieCube {
        val nextCp = IntArray(8)
        val nextCo = IntArray(8)
        for (i in 0 until 8) {
            val from = other.cp[i]
            nextCp[i] = cp[from]
            nextCo[i] = (co[from] + other.co[i]) % 3
        }
        val nextEp = IntArray(12)
        val nextEo = IntArray(12)
        for (i in 0 until 12) {
            val from = other.ep[i]
            nextEp[i] = ep[from]
            nextEo[i] = (eo[from] + other.eo[i]) % 2
        }
        return CubieCube(nextCp, nextCo, nextEp, nextEo)
    }

    /** Returns the group-theoretic inverse satisfying `this.multiply(inverse()).isSolved()`. */
    fun inverse(): CubieCube {
        val invCp = IntArray(8)
        val invCo = IntArray(8)
        for (i in 0 until 8) {
            val piece = cp[i]
            invCp[piece] = i
            invCo[piece] = (3 - (co[i] % 3)) % 3
        }
        val invEp = IntArray(12)
        val invEo = IntArray(12)
        for (i in 0 until 12) {
            val piece = ep[i]
            invEp[piece] = i
            invEo[piece] = eo[i] and 1
        }
        return CubieCube(invCp, invCo, invEp, invEo)
    }

    /** Projects this cubie state deterministically onto a canonical 54-sticker [FaceletCube]. */
    fun toFaceletCube(): FaceletCube {
        val stickers = Array<FaceId?>(54) { idx ->
            if (idx in FaceId.CENTER_INDICES) FaceId.entries[idx / 9] else null
        }
        for (c in 0 until 8) {
            val piece = cp[c]
            val ori = co[c]
            for (n in 0 until 3) {
                stickers[CORNER_FACELET[c][(n + ori) % 3]] = CORNER_COLOR[piece][n]
            }
        }
        for (e in 0 until 12) {
            val piece = ep[e]
            val ori = eo[e]
            for (n in 0 until 2) {
                stickers[EDGE_FACELET[e][(n + ori) % 2]] = EDGE_COLOR[piece][n]
            }
        }
        return FaceletCube(stickers)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CubieCube) return false
        return cp.contentEquals(other.cp) &&
            co.contentEquals(other.co) &&
            ep.contentEquals(other.ep) &&
            eo.contentEquals(other.eo)
    }

    override fun hashCode(): Int {
        var result = cp.contentHashCode()
        result = 31 * result + co.contentHashCode()
        result = 31 * result + ep.contentHashCode()
        result = 31 * result + eo.contentHashCode()
        return result
    }

    override fun toString(): String =
        "CubieCube(cp=${cp.contentToString()}, co=${co.contentToString()}, " +
            "ep=${ep.contentToString()}, eo=${eo.contentToString()})"

    companion object {
        const val CORNER_COUNT = 8
        const val EDGE_COUNT = 12

        val CORNER_NAMES: List<String> = listOf(
            "URF", "UFL", "ULB", "UBR", "DFR", "DLF", "DBL", "DRB",
        )

        val EDGE_NAMES: List<String> = listOf(
            "UR", "UF", "UL", "UB", "DR", "DF", "DL", "DB", "FR", "FL", "BL", "BR",
        )

        /**
         * Canonical corner facelet triples ordered clockwise around each corner from outside,
         * starting with the U/D reference facelet.
         */
        val CORNER_FACELET: Array<IntArray> = arrayOf(
            intArrayOf(8, 9, 20),   // URF: U8, R9, F20
            intArrayOf(6, 18, 38),  // UFL: U6, F18, L38
            intArrayOf(0, 36, 47),  // ULB: U0, L36, B47
            intArrayOf(2, 45, 11),  // UBR: U2, B45, R11
            intArrayOf(29, 26, 15), // DFR: D29, F26, R15
            intArrayOf(27, 44, 24), // DLF: D27, L44, F24
            intArrayOf(33, 53, 42), // DBL: D33, B53, L42
            intArrayOf(35, 17, 51), // DRB: D35, R17, B51
        )

        /** Canonical edge facelet pairs, starting with the U/D (or F/B for E-slice) reference. */
        val EDGE_FACELET: Array<IntArray> = arrayOf(
            intArrayOf(5, 10),  // UR: U5, R10
            intArrayOf(7, 19),  // UF: U7, F19
            intArrayOf(3, 37),  // UL: U3, L37
            intArrayOf(1, 46),  // UB: U1, B46
            intArrayOf(32, 16), // DR: D32, R16
            intArrayOf(28, 25), // DF: D28, F25
            intArrayOf(30, 43), // DL: D30, L43
            intArrayOf(34, 52), // DB: D34, B52
            intArrayOf(23, 12), // FR: F23, R12
            intArrayOf(21, 41), // FL: F21, L41
            intArrayOf(50, 39), // BL: B50, L39
            intArrayOf(48, 14), // BR: B48, R14
        )

        /** Canonical corner sticker colors matching [CORNER_FACELET]. */
        val CORNER_COLOR: Array<Array<FaceId>> = arrayOf(
            arrayOf(FaceId.U, FaceId.R, FaceId.F), // URF
            arrayOf(FaceId.U, FaceId.F, FaceId.L), // UFL
            arrayOf(FaceId.U, FaceId.L, FaceId.B), // ULB
            arrayOf(FaceId.U, FaceId.B, FaceId.R), // UBR
            arrayOf(FaceId.D, FaceId.F, FaceId.R), // DFR
            arrayOf(FaceId.D, FaceId.L, FaceId.F), // DLF
            arrayOf(FaceId.D, FaceId.B, FaceId.L), // DBL
            arrayOf(FaceId.D, FaceId.R, FaceId.B), // DRB
        )

        /** Canonical edge sticker colors matching [EDGE_FACELET]. */
        val EDGE_COLOR: Array<Array<FaceId>> = arrayOf(
            arrayOf(FaceId.U, FaceId.R), // UR
            arrayOf(FaceId.U, FaceId.F), // UF
            arrayOf(FaceId.U, FaceId.L), // UL
            arrayOf(FaceId.U, FaceId.B), // UB
            arrayOf(FaceId.D, FaceId.R), // DR
            arrayOf(FaceId.D, FaceId.F), // DF
            arrayOf(FaceId.D, FaceId.L), // DL
            arrayOf(FaceId.D, FaceId.B), // DB
            arrayOf(FaceId.F, FaceId.R), // FR
            arrayOf(FaceId.F, FaceId.L), // FL
            arrayOf(FaceId.B, FaceId.L), // BL
            arrayOf(FaceId.B, FaceId.R), // BR
        )

        private val BASE_CW_MOVES: Array<CubieCube> = arrayOf(
            // U
            CubieCube(
                cp = intArrayOf(3, 0, 1, 2, 4, 5, 6, 7),
                co = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0),
                ep = intArrayOf(3, 0, 1, 2, 4, 5, 6, 7, 8, 9, 10, 11),
                eo = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            ),
            // R
            CubieCube(
                cp = intArrayOf(4, 1, 2, 0, 7, 5, 6, 3),
                co = intArrayOf(2, 0, 0, 1, 1, 0, 0, 2),
                ep = intArrayOf(8, 1, 2, 3, 11, 5, 6, 7, 4, 9, 10, 0),
                eo = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            ),
            // F
            CubieCube(
                cp = intArrayOf(1, 5, 2, 3, 0, 4, 6, 7),
                co = intArrayOf(1, 2, 0, 0, 2, 1, 0, 0),
                ep = intArrayOf(0, 9, 2, 3, 4, 8, 6, 7, 1, 5, 10, 11),
                eo = intArrayOf(0, 1, 0, 0, 0, 1, 0, 0, 1, 1, 0, 0),
            ),
            // D
            CubieCube(
                cp = intArrayOf(0, 1, 2, 3, 5, 6, 7, 4),
                co = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0),
                ep = intArrayOf(0, 1, 2, 3, 5, 6, 7, 4, 8, 9, 10, 11),
                eo = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            ),
            // L
            CubieCube(
                cp = intArrayOf(0, 2, 6, 3, 4, 1, 5, 7),
                co = intArrayOf(0, 1, 2, 0, 0, 2, 1, 0),
                ep = intArrayOf(0, 1, 10, 3, 4, 5, 9, 7, 8, 2, 6, 11),
                eo = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            ),
            // B
            CubieCube(
                cp = intArrayOf(0, 1, 3, 7, 4, 5, 2, 6),
                co = intArrayOf(0, 0, 1, 2, 0, 0, 2, 1),
                ep = intArrayOf(0, 1, 2, 11, 4, 5, 6, 10, 8, 9, 3, 7),
                eo = intArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 1),
            ),
        )

        private val MOVE_CUBES: Array<CubieCube> = Array(18) { moveIdx ->
            val faceIdx = moveIdx / 3
            val base = BASE_CW_MOVES[faceIdx]
            when (TurnAmount.entries[moveIdx % 3]) {
                TurnAmount.CW_90 -> base
                TurnAmount.HALF_180 -> base.multiply(base)
                TurnAmount.CCW_90 -> base.multiply(base).multiply(base)
            }
        }

        /** Returns the elementary [CubieCube] permutation corresponding to [move]. */
        fun moveCube(move: Move): CubieCube = MOVE_CUBES[move.index]

        /** Returns the identity (solved) [CubieCube]. */
        fun solved(): CubieCube = CubieCube(
            cp = IntArray(8) { it },
            co = IntArray(8),
            ep = IntArray(12) { it },
            eo = IntArray(12),
        )

        /**
         * Converts a complete, legally pieced [FaceletCube] into a [CubieCube].
         * Throws [IllegalArgumentException] if any sticker is missing or piece colors are invalid.
         */
        fun fromFaceletCube(facelets: FaceletCube): CubieCube {
            require(facelets.isComplete()) { "FaceletCube has unpainted stickers" }

            val cp = IntArray(8)
            val co = IntArray(8)
            for (i in 0 until 8) {
                var ori = -1
                for (o in 0 until 3) {
                    val col = facelets[CORNER_FACELET[i][o]]!!
                    if (col == FaceId.U || col == FaceId.D) {
                        ori = o
                        break
                    }
                }
                require(ori != -1) {
                    "Corner slot ${CORNER_NAMES[i]} is missing a U/D reference sticker"
                }
                val col0 = facelets[CORNER_FACELET[i][ori]]!!
                val col1 = facelets[CORNER_FACELET[i][(ori + 1) % 3]]!!
                val col2 = facelets[CORNER_FACELET[i][(ori + 2) % 3]]!!

                var matched = -1
                for (j in 0 until 8) {
                    if (col0 == CORNER_COLOR[j][0] &&
                        col1 == CORNER_COLOR[j][1] &&
                        col2 == CORNER_COLOR[j][2]
                    ) {
                        matched = j
                        break
                    }
                }
                require(matched != -1) {
                    "Corner slot ${CORNER_NAMES[i]} has invalid colors ($col0, $col1, $col2)"
                }
                cp[i] = matched
                co[i] = ori
            }

            val ep = IntArray(12)
            val eo = IntArray(12)
            for (i in 0 until 12) {
                val col0 = facelets[EDGE_FACELET[i][0]]!!
                val col1 = facelets[EDGE_FACELET[i][1]]!!

                var matched = -1
                var flip = 0
                for (j in 0 until 12) {
                    if (col0 == EDGE_COLOR[j][0] && col1 == EDGE_COLOR[j][1]) {
                        matched = j
                        flip = 0
                        break
                    }
                    if (col0 == EDGE_COLOR[j][1] && col1 == EDGE_COLOR[j][0]) {
                        matched = j
                        flip = 1
                        break
                    }
                }
                require(matched != -1) {
                    "Edge slot ${EDGE_NAMES[i]} has invalid colors ($col0, $col1)"
                }
                ep[i] = matched
                eo[i] = flip
            }

            return CubieCube(cp, co, ep, eo)
        }
    }
}
