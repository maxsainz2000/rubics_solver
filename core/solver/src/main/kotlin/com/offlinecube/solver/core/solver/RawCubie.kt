package com.offlinecube.solver.core.solver

import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.TurnAmount

/**
 * Internal mutable cubie representation and coordinate algebra matching `:core:cube` conventions
 * and Chen Shuang's `min2phase` move ordering.
 *
 * Internal move indexing (`0..17`):
 * - `axis = move / 3`: `0=U, 1=R, 2=F, 3=D, 4=L, 5=B` (matches [FaceId.index])
 * - `power = move % 3`: `0=CW_90, 1=HALF_180, 2=CCW_90`
 *   (Note: `:core:cube`'s [TurnAmount] has `CW_90=0, CCW_90=1, HALF_180=2`, so we map explicitly!)
 *
 * Phase 2 (`G_1`) move indexing (`0..9`):
 * - `0=U, 1=U2, 2=U', 3=R2, 4=F2, 5=D, 6=D2, 7=D', 8=L2, 9=B2`
 */
internal class RawCubie(
    val cp: IntArray = IntArray(8) { it },
    val co: IntArray = IntArray(8),
    val ep: IntArray = IntArray(12) { it },
    val eo: IntArray = IntArray(12),
) {
    fun setFrom(other: RawCubie) {
        other.cp.copyInto(cp)
        other.co.copyInto(co)
        other.ep.copyInto(ep)
        other.eo.copyInto(eo)
    }

    fun setFromCubieCube(cube: CubieCube) {
        cube.cp.copyInto(cp)
        cube.co.copyInto(co)
        cube.ep.copyInto(ep)
        cube.eo.copyInto(eo)
    }

    /** Multiplies `a * b` into `this` (no aliasing allowed between `this` and `a`/`b`). */
    fun setMultiply(a: RawCubie, b: RawCubie) {
        for (i in 0 until 8) {
            val from = b.cp[i]
            cp[i] = a.cp[from]
            co[i] = (a.co[from] + b.co[i]) % 3
        }
        for (i in 0 until 12) {
            val from = b.ep[i]
            ep[i] = a.ep[from]
            eo[i] = a.eo[from] xor b.eo[i]
        }
    }

    /** Multiplies `this * b` using preallocated scratch arrays. */
    fun multiplyInPlace(b: RawCubie, tmpCp: IntArray, tmpCo: IntArray, tmpEp: IntArray, tmpEo: IntArray) {
        for (i in 0 until 8) {
            val from = b.cp[i]
            tmpCp[i] = cp[from]
            tmpCo[i] = (co[from] + b.co[i]) % 3
        }
        for (i in 0 until 12) {
            val from = b.ep[i]
            tmpEp[i] = ep[from]
            tmpEo[i] = eo[from] xor b.eo[i]
        }
        tmpCp.copyInto(cp)
        tmpCo.copyInto(co)
        tmpEp.copyInto(ep)
        tmpEo.copyInto(eo)
    }

    fun setInverse(src: RawCubie) {
        for (i in 0 until 8) {
            val p = src.cp[i]
            cp[p] = i
            co[p] = (3 - (src.co[i] % 3)) % 3
        }
        for (i in 0 until 12) {
            val p = src.ep[i]
            ep[p] = i
            eo[p] = src.eo[i] and 1
        }
    }

    /**
     * Writes `sym * src * symInv` into `this`.
     * Handles both proper rotations (`isMirror == false`) and improper D4h reflections (`isMirror == true`).
     */
    fun setConjugate(src: RawCubie, sym: RawCubie, symInv: RawCubie, isMirror: Boolean) {
        for (i in 0 until 8) {
            val j = symInv.cp[i]
            val p = src.cp[j]
            cp[i] = sym.cp[p]
            val rawOri = (sym.co[p] + src.co[j] + symInv.co[i]) % 3
            co[i] = if (isMirror) (3 - rawOri) % 3 else rawOri
        }
        for (i in 0 until 12) {
            val j = symInv.ep[i]
            val p = src.ep[j]
            ep[i] = sym.ep[p]
            eo[i] = sym.eo[p] xor src.eo[j] xor symInv.eo[i]
        }
    }

    // ---- Phase 1 coordinates ----

    /** Corner orientation coordinate in `0..2186` (`3^7`). */
    fun getTwist(): Int {
        var ret = 0
        for (i in 0 until 7) {
            ret = ret * 3 + co[i]
        }
        return ret
    }

    fun setTwist(twist: Int) {
        var x = twist
        var sum = 0
        for (i in 6 downTo 0) {
            val o = x % 3
            co[i] = o
            sum += o
            x /= 3
        }
        co[7] = (3 - (sum % 3)) % 3
    }

    /** Edge orientation coordinate in `0..2047` (`2^11`). */
    fun getFlip(): Int {
        var ret = 0
        for (i in 0 until 11) {
            ret = (ret shl 1) or (eo[i] and 1)
        }
        return ret
    }

    fun setFlip(flip: Int) {
        var x = flip
        var parity = 0
        for (i in 10 downTo 0) {
            val o = x and 1
            eo[i] = o
            parity = parity xor o
            x = x ushr 1
        }
        eo[11] = parity
    }

    /**
     * UD-Slice combination coordinate in `0..494` (`C(12, 4) - 1`).
     * Solved state (E-slice edges in slots `8, 9, 10, 11`) maps to `0`!
     */
    fun getUDSlice(): Int {
        var ret = 0
        var r = 4
        for (i in 11 downTo 0) {
            if (ep[i] >= 8) {
                ret += Cnk[i][r--]
                if (r == 0) break
            }
        }
        return 494 - ret
    }

    fun setUDSlice(slice: Int) {
        var x = 494 - slice
        var r = 4
        var eIdx = 8
        var udIdx = 0
        for (i in 11 downTo 0) {
            if (r > 0 && x >= Cnk[i][r]) {
                x -= Cnk[i][r]
                r--
                ep[i] = eIdx++
            } else {
                ep[i] = udIdx++
            }
            eo[i] = 0
        }
    }

    // ---- Phase 2 coordinates ----

    /** Corner permutation rank in `0..40319` (`8!`). */
    fun getCPerm(): Int = getPerm8(cp)

    fun setCPerm(perm: Int) = setPerm8(cp, perm)

    /** U/D-edge permutation rank in `0..40319` (`8!`), valid in `G_1`. */
    fun getEPerm(): Int = getPerm8(ep)

    fun setEPerm(perm: Int) = setPerm8(ep, perm)

    /** E-slice edge permutation rank in `0..23` (`4!`), valid in `G_1`. */
    fun getMPerm(): Int {
        var ret = 0
        for (i in 0 until 3) {
            var count = 0
            val v = ep[8 + i]
            for (j in i + 1 until 4) {
                if (ep[8 + j] < v) count++
            }
            ret = ret * (4 - i) + count
        }
        return ret
    }

    fun setMPerm(perm: Int) {
        var x = perm
        val used = BooleanArray(4)
        val digits = IntArray(3)
        for (i in 2 downTo 0) {
            val base = 4 - i
            digits[i] = x % base
            x /= base
        }
        for (i in 0 until 3) {
            var k = digits[i]
            var v = 0
            while (true) {
                if (!used[v]) {
                    if (k == 0) break
                    k--
                }
                v++
            }
            ep[8 + i] = 8 + v
            used[v] = true
        }
        for (v in 0 until 4) {
            if (!used[v]) {
                ep[11] = 8 + v
                break
            }
        }
    }

    /**
     * Corner combination coordinate in `0..69` (`C(8, 4)`):
     * encodes which 4 of slots `0..7` contain the U-layer corners `{0, 1, 2, 3}`.
     * Solved state (U corners in slots `0, 1, 2, 3`) maps to `0`.
     */
    fun getCComb(): Int {
        var ret = 0
        var r = 4
        for (i in 7 downTo 0) {
            if (cp[i] < 4) {
                ret += Cnk[i][r--]
                if (r == 0) break
            }
        }
        return ret
    }

    fun setCComb(comb: Int) {
        var x = comb
        var r = 4
        var uIdx = 0
        var dIdx = 4
        for (i in 7 downTo 0) {
            if (r > 0 && x >= Cnk[i][r]) {
                x -= Cnk[i][r]
                r--
                cp[i] = uIdx++
            } else {
                cp[i] = dIdx++
            }
            co[i] = 0
        }
    }

    companion object {
        /** Binomial coefficients `C(n, k)` for `0 <= n <= 12`, `0 <= k <= 4`. */
        val Cnk: Array<IntArray> = Array(13) { IntArray(5) }.apply {
            for (n in 0..12) {
                this[n][0] = 1
                val maxK = minOf(n, 4)
                for (k in 1..maxK) {
                    this[n][k] = this[n - 1][k - 1] + this[n - 1][k]
                }
            }
        }

        /** Maps Phase 2 move index (`0..9`) to internal Phase 1 move index (`0..17`). */
        val UD2STD: IntArray = intArrayOf(
            0, 1, 2,   // U, U2, U'
            4,         // R2
            7,         // F2
            9, 10, 11, // D, D2, D'
            13,        // L2
            16,        // B2
        )

        /** Maps internal Phase 1 move index (`0..17`) to Phase 2 move index (`0..9`), or `-1`. */
        val STD2UD: IntArray = IntArray(18) { -1 }.apply {
            for (i in UD2STD.indices) {
                this[UD2STD[i]] = i
            }
        }

        /** True iff internal move index `m` in `0..17` lies in `G_1 = <U, D, R2, F2, L2, B2>`. */
        val IS_G1_MOVE: BooleanArray = BooleanArray(18) { STD2UD[it] != -1 }

        /** Inverse of internal move index `m` in `0..17` (`power 0 <-> 2`, `1 <-> 1`). */
        val INV_MOVE: IntArray = IntArray(18) { m ->
            val axis = m / 3
            val power = m % 3
            axis * 3 + (2 - power)
        }

        /**
         * Converts an internal move index (`0..17`, where power is `CW=0, HALF=1, CCW=2`)
         * to `:core:cube`'s [Move].
         */
        fun toCubeMove(internalMove: Int): Move {
            val face = FaceId.entries[internalMove / 3]
            val amount = when (internalMove % 3) {
                0 -> TurnAmount.CW_90
                1 -> TurnAmount.HALF_180
                else -> TurnAmount.CCW_90
            }
            return Move(face, amount)
        }

        /**
         * Elementary move cubes indexed by internal move (`0..17`).
         * Derived directly from [CubieCube.moveCube] so conventions are guaranteed identical.
         */
        val MOVE_CUBES: Array<RawCubie> = Array(18) { internalMove ->
            val cc = CubieCube.moveCube(toCubeMove(internalMove))
            RawCubie(
                cp = cc.cp.copyOf(),
                co = cc.co.copyOf(),
                ep = cc.ep.copyOf(),
                eo = cc.eo.copyOf(),
            )
        }

        // ---- Verified symmetry generators (see unit tests) ----

        /**
         * 120° proper rotation around URF-DBL axis:
         * `S_URF3 * M(f) * S_URF3^-1 = M({U->R, R->F, F->U, D->L, L->B, B->D})`.
         */
        val S_URF3: RawCubie = RawCubie(
            cp = intArrayOf(0, 3, 7, 4, 1, 2, 6, 5),
            co = intArrayOf(2, 1, 2, 1, 1, 2, 1, 2),
            ep = intArrayOf(8, 0, 11, 4, 9, 2, 10, 6, 1, 3, 7, 5),
            eo = intArrayOf(1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0),
        )

        /** 180° proper rotation around F-B axis (`U<->D, R<->L`). */
        private val S_F2: RawCubie = RawCubie(
            cp = intArrayOf(5, 4, 7, 6, 1, 0, 3, 2),
            co = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0),
            ep = intArrayOf(6, 5, 4, 7, 2, 1, 0, 3, 9, 8, 11, 10),
            eo = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        )

        /** 90° proper rotation around U-D axis (`F->R->B->L->F`). */
        private val S_U4: RawCubie = RawCubie(
            cp = intArrayOf(3, 0, 1, 2, 7, 4, 5, 6),
            co = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0),
            ep = intArrayOf(3, 0, 1, 2, 7, 4, 5, 6, 11, 8, 9, 10),
            eo = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1),
        )

        /** Reflection across YZ plane (`R<->L`, improper symmetry). */
        private val S_LR2: RawCubie = RawCubie(
            cp = intArrayOf(1, 0, 3, 2, 5, 4, 7, 6),
            co = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0),
            ep = intArrayOf(2, 1, 0, 3, 6, 5, 4, 7, 9, 8, 11, 10),
            eo = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        )

        /**
         * The 16 symmetries of `D4h`, indexed by `(f2 shl 3) or (u4 shl 1) or lr2`.
         * Bit 0 (`lr2 == 1`) marks improper (mirror) symmetries.
         */
        val SYM_CUBE: Array<RawCubie> = Array(16) { RawCubie() }
        val SYM_INV_CUBE: Array<RawCubie> = Array(16) { RawCubie() }
        val SYM_IS_MIRROR: BooleanArray = BooleanArray(16) { (it and 1) != 0 }

        /** `SYM_MULT[a * 16 + b] = c` where `SYM_CUBE[a] * SYM_CUBE[b] == SYM_CUBE[c]`. */
        val SYM_MULT: IntArray = IntArray(256)

        /** `SYM_INV_IDX[a] = b` where `SYM_CUBE[a] * SYM_CUBE[b] == id`. */
        val SYM_INV_IDX: IntArray = IntArray(16)

        /** `SYM_MOVE[s * 18 + m]` satisfies `S_s * M(m) * S_s^-1 == M(SYM_MOVE[s*18 + m])`. */
        val SYM_MOVE: IntArray = IntArray(16 * 18)

        /** `SYM_MOVE_UD[s * 10 + udm]` for Phase 2 moves (`0..9`). */
        val SYM_MOVE_UD: IntArray = IntArray(16 * 10)

        /**
         * The 8 `u4_even` symmetries (`{id, S_LR2, S_U2, S_U2*S_LR2, S_F2, ...}`),
         * which leave edge orientation `eo` independent of `slice`!
         * Maps index `0..7` -> index in `SYM_CUBE` (`0..15`).
         */
        val U4_EVEN_TO_SYM16: IntArray = intArrayOf(0, 1, 4, 5, 8, 9, 12, 13)
        val U4_EVEN_MULT: IntArray = IntArray(64)
        val U4_EVEN_INV: IntArray = IntArray(8)

        /**
         * Translates a move found in probe `urfIdx` (`0..2`) back to the original cube frame:
         * `M_orig = S_URF3^-urfIdx * M_probe * S_URF3^urfIdx`.
         * For `urfIdx == 1`: `U->F, F->R, R->U, D->B, B->L, L->D`.
         * For `urfIdx == 2`: `U->R, R->F, F->U, D->L, L->B, B->D`.
         */
        val URF_MOVE_INV: Array<IntArray> = Array(3) { IntArray(18) }

        /** `S_URF3^urfIdx` and its inverse for `urfIdx in 0..2`. */
        val URF_SYM: Array<RawCubie> = Array(3) { RawCubie() }
        val URF_SYM_INV: Array<RawCubie> = Array(3) { RawCubie() }

        init {
            // Build 16 D4h symmetry cubes
            val f2Powers = arrayOf(RawCubie(), S_F2)
            val u4Powers = Array(4) { RawCubie() }
            for (u in 1 until 4) {
                u4Powers[u].setMultiply(u4Powers[u - 1], S_U4)
            }
            val lr2Powers = arrayOf(RawCubie(), S_LR2)
            val tmp = RawCubie()
            for (f2 in 0..1) {
                for (u4 in 0..3) {
                    tmp.setMultiply(f2Powers[f2], u4Powers[u4])
                    for (lr2 in 0..1) {
                        val idx = (f2 shl 3) or (u4 shl 1) or lr2
                        SYM_CUBE[idx].setMultiply(tmp, lr2Powers[lr2])
                        SYM_INV_CUBE[idx].setInverse(SYM_CUBE[idx])
                    }
                }
            }

            // Build SYM_MULT and SYM_INV_IDX
            val prod = RawCubie()
            for (a in 0 until 16) {
                for (b in 0 until 16) {
                    prod.setMultiply(SYM_CUBE[a], SYM_CUBE[b])
                    var found = -1
                    for (c in 0 until 16) {
                        if (sameCube(prod, SYM_CUBE[c]) && SYM_IS_MIRROR[c] == (SYM_IS_MIRROR[a] xor SYM_IS_MIRROR[b])) {
                            found = c
                            break
                        }
                    }
                    check(found >= 0) { "D4h group closure failed for ($a, $b)" }
                    SYM_MULT[a * 16 + b] = found
                    if (found == 0) SYM_INV_IDX[a] = b
                }
            }

            // Build u4_even tables (8 elements)
            val sym16ToU4 = IntArray(16) { -1 }
            for (i in 0 until 8) {
                sym16ToU4[U4_EVEN_TO_SYM16[i]] = i
            }
            for (a in 0 until 8) {
                val sa = U4_EVEN_TO_SYM16[a]
                U4_EVEN_INV[a] = sym16ToU4[SYM_INV_IDX[sa]]
                for (b in 0 until 8) {
                    val sb = U4_EVEN_TO_SYM16[b]
                    U4_EVEN_MULT[a * 8 + b] = sym16ToU4[SYM_MULT[sa * 16 + sb]]
                }
            }

            // Build SYM_MOVE and SYM_MOVE_UD
            val conj = RawCubie()
            for (s in 0 until 16) {
                for (m in 0 until 18) {
                    conj.setConjugate(MOVE_CUBES[m], SYM_CUBE[s], SYM_INV_CUBE[s], SYM_IS_MIRROR[s])
                    var found = -1
                    for (k in 0 until 18) {
                        if (sameCube(conj, MOVE_CUBES[k])) {
                            found = k
                            break
                        }
                    }
                    check(found >= 0) { "Move conjugation failed for sym=$s move=$m" }
                    SYM_MOVE[s * 18 + m] = found
                }
                for (udm in 0 until 10) {
                    val std = UD2STD[udm]
                    val mapped = SYM_MOVE[s * 18 + std]
                    val mappedUd = STD2UD[mapped]
                    check(mappedUd >= 0) { "G1 move conjugation left G1 for sym=$s udm=$udm" }
                    SYM_MOVE_UD[s * 10 + udm] = mappedUd
                }
            }

            // Build URF_SYM, URF_SYM_INV, and URF_MOVE_INV
            URF_SYM[1].setFrom(S_URF3)
            URF_SYM[2].setMultiply(S_URF3, S_URF3)
            for (i in 0 until 3) {
                URF_SYM_INV[i].setInverse(URF_SYM[i])
            }
            for (i in 0 until 3) {
                for (m in 0 until 18) {
                    conj.setConjugate(MOVE_CUBES[m], URF_SYM_INV[i], URF_SYM[i], false)
                    var found = -1
                    for (k in 0 until 18) {
                        if (sameCube(conj, MOVE_CUBES[k])) {
                            found = k
                            break
                        }
                    }
                    check(found >= 0) { "URF move conjugation failed for urf=$i move=$m" }
                    URF_MOVE_INV[i][m] = found
                }
            }
        }

        private fun sameCube(a: RawCubie, b: RawCubie): Boolean =
            a.cp.contentEquals(b.cp) &&
                a.co.contentEquals(b.co) &&
                a.ep.contentEquals(b.ep) &&
                a.eo.contentEquals(b.eo)

        /** Lehmer code rank of a permutation of `0..7` in `0..40319`. */
        fun getPerm8(arr: IntArray): Int {
            var ret = 0
            for (i in 0 until 7) {
                var count = 0
                val v = arr[i]
                for (j in i + 1 until 8) {
                    if (arr[j] < v) count++
                }
                ret = ret * (8 - i) + count
            }
            return ret
        }

        /** Inverse Lehmer code into `arr[0..7]`. */
        fun setPerm8(arr: IntArray, perm: Int) {
            var x = perm
            val digits = IntArray(7)
            for (i in 6 downTo 0) {
                val base = 8 - i
                digits[i] = x % base
                x /= base
            }
            var used = 0
            for (i in 0 until 7) {
                var k = digits[i]
                var v = 0
                while (true) {
                    if ((used and (1 shl v)) == 0) {
                        if (k == 0) break
                        k--
                    }
                    v++
                }
                arr[i] = v
                used = used or (1 shl v)
            }
            for (v in 0 until 8) {
                if ((used and (1 shl v)) == 0) {
                    arr[7] = v
                    break
                }
            }
        }

        /** Permutation rank of `arr[0..3]` holding values `8..11` in `0..23`. */
        fun getMPermFromFull(ep: IntArray): Int {
            var ret = 0
            for (i in 0 until 3) {
                var count = 0
                val v = ep[8 + i]
                for (j in i + 1 until 4) {
                    if (ep[8 + j] < v) count++
                }
                ret = ret * (4 - i) + count
            }
            return ret
        }
    }
}
