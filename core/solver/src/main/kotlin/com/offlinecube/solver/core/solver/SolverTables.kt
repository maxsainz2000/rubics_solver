package com.offlinecube.solver.core.solver

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Precomputed `min2phase` move, symmetry, and nibble-packed pruning tables.
 *
 * Total pruning memory:
 * - Phase 1: `udSliceFlipPrun` (507 KB) + `udSliceTwistPrun` (80 KB) + `twistFlipPrun` (332 KB)
 * - Phase 2: `mcPermPrun` (33 KB) + `mePermPrun` (33 KB) + `cCombPPrun` (97 KB)
 * Total: ~1.08 MB pruning + ~0.62 MB move/sym tables.
 */
internal class SolverTables(
    // Phase 1 move tables
    val twistMove: ShortArray,          // N_TWIST * 18
    val flipMove: ShortArray,           // N_FLIP * 18
    val udSliceMove: ShortArray,        // N_SLICE1 * 18
    // Phase 1 u4_even (8-way) symmetry tables
    val twistR2S: ShortArray,           // N_TWIST: (cls shl 3) or sym8
    val twistS2R: ShortArray,           // N_TWIST_SYM
    val flipConj8: ShortArray,          // N_FLIP * 8
    val sliceConj8: ShortArray,         // N_SLICE1 * 8
    // Phase 1 nibble-packed pruning tables (4 bits/entry, 8 entries/Int)
    val udSliceFlipPrun: IntArray,      // N_FLIP * N_SLICE1
    val udSliceTwistPrun: IntArray,     // N_TWIST_SYM * N_SLICE1
    val twistFlipPrun: IntArray,        // N_TWIST_SYM * N_FLIP
    // Phase 2 D4h (16-way) symmetry tables
    val cPermR2S: IntArray,             // N_PERM: (cls shl 4) or sym16
    val cPermS2R: IntArray,             // N_PERM_SYM
    val ePermR2S: IntArray,             // N_PERM: (cls shl 4) or sym16
    val ePermS2R: IntArray,             // N_PERM_SYM
    // Phase 2 move & conjugation tables
    val cPermMove: IntArray,            // N_PERM_SYM * 10: (newCls shl 4) or stepSym
    val ePermMove: IntArray,            // N_PERM_SYM * 10: (newCls shl 4) or stepSym
    val mPermMove: ByteArray,           // N_MPERM * 10
    val mPermConj: ByteArray,           // N_MPERM * 16
    val cCombMove: ByteArray,           // N_CCOMB * 10
    val cCombConj: ByteArray,           // N_CCOMB * 16
    // Phase 2 nibble-packed pruning tables
    val mcPermPrun: IntArray,           // N_PERM_SYM * N_MPERM
    val mePermPrun: IntArray,           // N_PERM_SYM * N_MPERM
    val cCombPPrun: IntArray,           // N_PERM_SYM * N_CCOMB
) {
    fun getPrun(table: IntArray, index: Int): Int =
        (table[index ushr 3] ushr ((index and 7) shl 2)) and 0xF

    /** Serializes all tables into the versioned CRC32-protected binary cache format. */
    fun serialize(): ByteArray {
        val payloadSize =
            (twistMove.size + flipMove.size + udSliceMove.size +
                twistR2S.size + twistS2R.size + flipConj8.size + sliceConj8.size) * 2 +
                (udSliceFlipPrun.size + udSliceTwistPrun.size + twistFlipPrun.size +
                    cPermR2S.size + cPermS2R.size + ePermR2S.size + ePermS2R.size +
                    cPermMove.size + ePermMove.size +
                    mcPermPrun.size + mePermPrun.size + cCombPPrun.size) * 4 +
                (mPermMove.size + mPermConj.size + cCombMove.size + cCombConj.size)

        val out = ByteArray(HEADER_SIZE + payloadSize)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.put(MAGIC_BYTES)
        buf.putInt(SCHEMA_VERSION)
        buf.putInt(payloadSize)
        buf.putInt(0) // CRC placeholder

        buf.putShorts(twistMove)
        buf.putShorts(flipMove)
        buf.putShorts(udSliceMove)
        buf.putShorts(twistR2S)
        buf.putShorts(twistS2R)
        buf.putShorts(flipConj8)
        buf.putShorts(sliceConj8)

        buf.putInts(udSliceFlipPrun)
        buf.putInts(udSliceTwistPrun)
        buf.putInts(twistFlipPrun)

        buf.putInts(cPermR2S)
        buf.putInts(cPermS2R)
        buf.putInts(ePermR2S)
        buf.putInts(ePermS2R)

        buf.putInts(cPermMove)
        buf.putInts(ePermMove)
        buf.put(mPermMove)
        buf.put(mPermConj)
        buf.put(cCombMove)
        buf.put(cCombConj)

        buf.putInts(mcPermPrun)
        buf.putInts(mePermPrun)
        buf.putInts(cCombPPrun)

        check(buf.position() == out.size) {
            "Serialized size mismatch: wrote ${buf.position()}, expected ${out.size}"
        }

        val crc = CRC32().apply { update(out, HEADER_SIZE, payloadSize) }.value.toInt()
        buf.putInt(12, crc)
        return out
    }

    companion object {
        const val N_TWIST = 2187
        const val N_TWIST_SYM = 324
        const val N_FLIP = 2048
        const val N_SLICE1 = 495
        const val N_PERM = 40320
        const val N_PERM_SYM = 2768
        const val N_MPERM = 24
        const val N_CCOMB = 70

        const val SCHEMA_VERSION = 1
        const val HEADER_SIZE = 16
        val MAGIC_BYTES: ByteArray = byteArrayOf('M'.code.toByte(), '2'.code.toByte(), 'P'.code.toByte(), '1'.code.toByte())

        private const val UNVISITED = 0xF
        private const val UNVISITED_WORD = -0x1 // 0xFFFFFFFF

        /**
         * Validates header magic, schema version, payload length, and CRC32.
         * Returns `null` if [bytes] is missing, truncated, corrupted, or outdated.
         */
        fun deserialize(bytes: ByteArray): SolverTables? {
            if (bytes.size < HEADER_SIZE) return null
            for (i in 0 until 4) {
                if (bytes[i] != MAGIC_BYTES[i]) return null
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            buf.position(4)
            val version = buf.int
            if (version != SCHEMA_VERSION) return null
            val payloadLength = buf.int
            val expectedCrc = buf.int
            if (payloadLength < 0 || bytes.size != HEADER_SIZE + payloadLength) return null

            val actualCrc = CRC32().apply { update(bytes, HEADER_SIZE, payloadLength) }.value.toInt()
            if (actualCrc != expectedCrc) return null

            val expectedPayload =
                (N_TWIST * 18 + N_FLIP * 18 + N_SLICE1 * 18 +
                    N_TWIST + N_TWIST_SYM + N_FLIP * 8 + N_SLICE1 * 8) * 2 +
                    (prunWords(N_FLIP * N_SLICE1) + prunWords(N_TWIST_SYM * N_SLICE1) +
                        prunWords(N_TWIST_SYM * N_FLIP) +
                        N_PERM + N_PERM_SYM + N_PERM + N_PERM_SYM +
                        N_PERM_SYM * 10 + N_PERM_SYM * 10 +
                        prunWords(N_PERM_SYM * N_MPERM) + prunWords(N_PERM_SYM * N_MPERM) +
                        prunWords(N_PERM_SYM * N_CCOMB)) * 4 +
                    (N_MPERM * 10 + N_MPERM * 16 + N_CCOMB * 10 + N_CCOMB * 16)
            if (payloadLength != expectedPayload) return null

            return try {
                SolverTables(
                    twistMove = buf.getShorts(N_TWIST * 18),
                    flipMove = buf.getShorts(N_FLIP * 18),
                    udSliceMove = buf.getShorts(N_SLICE1 * 18),
                    twistR2S = buf.getShorts(N_TWIST),
                    twistS2R = buf.getShorts(N_TWIST_SYM),
                    flipConj8 = buf.getShorts(N_FLIP * 8),
                    sliceConj8 = buf.getShorts(N_SLICE1 * 8),
                    udSliceFlipPrun = buf.getInts(prunWords(N_FLIP * N_SLICE1)),
                    udSliceTwistPrun = buf.getInts(prunWords(N_TWIST_SYM * N_SLICE1)),
                    twistFlipPrun = buf.getInts(prunWords(N_TWIST_SYM * N_FLIP)),
                    cPermR2S = buf.getInts(N_PERM),
                    cPermS2R = buf.getInts(N_PERM_SYM),
                    ePermR2S = buf.getInts(N_PERM),
                    ePermS2R = buf.getInts(N_PERM_SYM),
                    cPermMove = buf.getInts(N_PERM_SYM * 10),
                    ePermMove = buf.getInts(N_PERM_SYM * 10),
                    mPermMove = buf.getBytes(N_MPERM * 10),
                    mPermConj = buf.getBytes(N_MPERM * 16),
                    cCombMove = buf.getBytes(N_CCOMB * 10),
                    cCombConj = buf.getBytes(N_CCOMB * 16),
                    mcPermPrun = buf.getInts(prunWords(N_PERM_SYM * N_MPERM)),
                    mePermPrun = buf.getInts(prunWords(N_PERM_SYM * N_MPERM)),
                    cCombPPrun = buf.getInts(prunWords(N_PERM_SYM * N_CCOMB)),
                )
            } catch (_: Throwable) {
                null
            }
        }

        /** Generates all move, symmetry, and pruning tables in pure Kotlin. */
        fun generate(onProgress: (Float) -> Unit = {}): SolverTables {
            onProgress(0.05f)
            val twistMove = buildTwistMove()
            val flipMove = buildFlipMove()
            val udSliceMove = buildUDSliceMove()

            val (twistR2S, twistS2R, twistSymState) = buildTwistSym()
            val flipConj8 = buildFlipConj8()
            val sliceConj8 = buildSliceConj8()
            onProgress(0.20f)

            val udSliceFlipPrun = buildUDSliceFlipPrun(flipMove, udSliceMove)
            onProgress(0.45f)

            val udSliceTwistPrun = buildUDSliceTwistPrun(twistMove, udSliceMove, twistR2S, twistS2R, twistSymState, sliceConj8)
            onProgress(0.58f)

            val twistFlipPrun = buildTwistFlipPrun(twistMove, flipMove, twistR2S, twistS2R, twistSymState, flipConj8)
            onProgress(0.76f)

            val (cPermR2S, cPermS2R, cPermSymState) = buildPermSym(isCorner = true)
            val (ePermR2S, ePermS2R, ePermSymState) = buildPermSym(isCorner = false)
            val cPermMove = buildPermMove(cPermR2S, cPermS2R, isCorner = true)
            val ePermMove = buildPermMove(ePermR2S, ePermS2R, isCorner = false)
            val (mPermMove, mPermConj) = buildMPermTables()
            val (cCombMove, cCombConj) = buildCCombTables()
            onProgress(0.88f)

            val mcPermPrun = buildPermMPermPrun(cPermMove, cPermSymState, mPermMove, mPermConj)
            val mePermPrun = buildPermMPermPrun(ePermMove, ePermSymState, mPermMove, mPermConj)
            val cCombPPrun = buildCCombPPrun(ePermMove, ePermSymState, cCombMove, cCombConj)
            onProgress(1.0f)

            return SolverTables(
                twistMove = twistMove,
                flipMove = flipMove,
                udSliceMove = udSliceMove,
                twistR2S = twistR2S,
                twistS2R = twistS2R,
                flipConj8 = flipConj8,
                sliceConj8 = sliceConj8,
                udSliceFlipPrun = udSliceFlipPrun,
                udSliceTwistPrun = udSliceTwistPrun,
                twistFlipPrun = twistFlipPrun,
                cPermR2S = cPermR2S,
                cPermS2R = cPermS2R,
                ePermR2S = ePermR2S,
                ePermS2R = ePermS2R,
                cPermMove = cPermMove,
                ePermMove = ePermMove,
                mPermMove = mPermMove,
                mPermConj = mPermConj,
                cCombMove = cCombMove,
                cCombConj = cCombConj,
                mcPermPrun = mcPermPrun,
                mePermPrun = mePermPrun,
                cCombPPrun = cCombPPrun,
            )
        }

        private fun prunWords(entries: Int): Int = (entries + 7) ushr 3

        private fun getPrunStatic(table: IntArray, index: Int): Int =
            (table[index ushr 3] ushr ((index and 7) shl 2)) and 0xF

        private fun setPrunStatic(table: IntArray, index: Int, value: Int) {
            val wordIdx = index ushr 3
            val shift = (index and 7) shl 2
            table[wordIdx] = (table[wordIdx] and (0xF shl shift).inv()) or (value shl shift)
        }

        private fun buildTwistMove(): ShortArray {
            val table = ShortArray(N_TWIST * 18)
            val c = RawCubie()
            val d = RawCubie()
            for (i in 0 until N_TWIST) {
                c.setTwist(i)
                for (m in 0 until 18) {
                    d.setMultiply(c, RawCubie.MOVE_CUBES[m])
                    table[i * 18 + m] = d.getTwist().toShort()
                }
            }
            return table
        }

        private fun buildFlipMove(): ShortArray {
            val table = ShortArray(N_FLIP * 18)
            val c = RawCubie()
            val d = RawCubie()
            for (i in 0 until N_FLIP) {
                c.setFlip(i)
                for (m in 0 until 18) {
                    d.setMultiply(c, RawCubie.MOVE_CUBES[m])
                    table[i * 18 + m] = d.getFlip().toShort()
                }
            }
            return table
        }

        private fun buildUDSliceMove(): ShortArray {
            val table = ShortArray(N_SLICE1 * 18)
            val c = RawCubie()
            val d = RawCubie()
            for (i in 0 until N_SLICE1) {
                c.setUDSlice(i)
                for (m in 0 until 18) {
                    d.setMultiply(c, RawCubie.MOVE_CUBES[m])
                    table[i * 18 + m] = d.getUDSlice().toShort()
                }
            }
            return table
        }

        private fun buildTwistSym(): Triple<ShortArray, ShortArray, ByteArray> {
            val r2s = ShortArray(N_TWIST) { -1 }
            val s2r = ShortArray(N_TWIST_SYM)
            val symState = ByteArray(N_TWIST_SYM)
            val c = RawCubie()
            val conj = RawCubie()
            var count = 0
            for (raw in 0 until N_TWIST) {
                if (r2s[raw] >= 0) continue
                val cls = count++
                s2r[cls] = raw.toShort()
                c.setTwist(raw)
                var stab = 0
                for (s in 0 until 8) {
                    val s16 = RawCubie.U4_EVEN_TO_SYM16[s]
                    conj.setConjugate(c, RawCubie.SYM_CUBE[s16], RawCubie.SYM_INV_CUBE[s16], RawCubie.SYM_IS_MIRROR[s16])
                    val mapped = conj.getTwist()
                    if (mapped == raw) {
                        stab = stab or (1 shl s)
                    }
                    // Store sInv so that u4Even[sInv] * mapped * u4Even[sInv]^-1 == raw
                    if (r2s[mapped] < 0) {
                        val sInv = RawCubie.U4_EVEN_INV[s]
                        r2s[mapped] = ((cls shl 3) or sInv).toShort()
                    }
                }
                symState[cls] = stab.toByte()
            }
            check(count == N_TWIST_SYM) { "Expected $N_TWIST_SYM twist sym classes, got $count" }
            return Triple(r2s, s2r, symState)
        }

        private fun buildFlipConj8(): ShortArray {
            val table = ShortArray(N_FLIP * 8)
            val c = RawCubie()
            val conj = RawCubie()
            for (raw in 0 until N_FLIP) {
                c.setFlip(raw)
                for (s in 0 until 8) {
                    val s16 = RawCubie.U4_EVEN_TO_SYM16[s]
                    conj.setConjugate(c, RawCubie.SYM_CUBE[s16], RawCubie.SYM_INV_CUBE[s16], RawCubie.SYM_IS_MIRROR[s16])
                    table[raw * 8 + s] = conj.getFlip().toShort()
                }
            }
            return table
        }

        private fun buildSliceConj8(): ShortArray {
            val table = ShortArray(N_SLICE1 * 8)
            val c = RawCubie()
            val conj = RawCubie()
            for (raw in 0 until N_SLICE1) {
                c.setUDSlice(raw)
                for (s in 0 until 8) {
                    val s16 = RawCubie.U4_EVEN_TO_SYM16[s]
                    conj.setConjugate(c, RawCubie.SYM_CUBE[s16], RawCubie.SYM_INV_CUBE[s16], RawCubie.SYM_IS_MIRROR[s16])
                    table[raw * 8 + s] = conj.getUDSlice().toShort()
                }
            }
            return table
        }

        private fun buildUDSliceFlipPrun(flipMove: ShortArray, udSliceMove: ShortArray): IntArray {
            val size = N_FLIP * N_SLICE1
            val table = IntArray(prunWords(size)) { UNVISITED_WORD }
            setPrunStatic(table, 0, 0)
            var done = 1
            var depth = 0
            while (done < size && depth < 14) {
                val inv = depth >= 7
                val nextDepth = depth + 1
                var idx = 0
                for (flip in 0 until N_FLIP) {
                    val fBase = flip * 18
                    for (slice in 0 until N_SLICE1) {
                        val cur = getPrunStatic(table, idx)
                        if (inv) {
                            if (cur == UNVISITED) {
                                val sBase = slice * 18
                                for (m in 0 until 18) {
                                    val nf = flipMove[fBase + m].toInt()
                                    val ns = udSliceMove[sBase + m].toInt()
                                    if (getPrunStatic(table, nf * N_SLICE1 + ns) == depth) {
                                        setPrunStatic(table, idx, nextDepth)
                                        done++
                                        break
                                    }
                                }
                            }
                        } else {
                            if (cur == depth) {
                                val sBase = slice * 18
                                for (m in 0 until 18) {
                                    val nf = flipMove[fBase + m].toInt()
                                    val ns = udSliceMove[sBase + m].toInt()
                                    val nIdx = nf * N_SLICE1 + ns
                                    if (getPrunStatic(table, nIdx) == UNVISITED) {
                                        setPrunStatic(table, nIdx, nextDepth)
                                        done++
                                    }
                                }
                            }
                        }
                        idx++
                    }
                }
                depth++
            }
            return table
        }

        private fun buildUDSliceTwistPrun(
            twistMove: ShortArray,
            udSliceMove: ShortArray,
            twistR2S: ShortArray,
            twistS2R: ShortArray,
            twistSymState: ByteArray,
            sliceConj8: ShortArray,
        ): IntArray {
            val size = N_TWIST_SYM * N_SLICE1
            val table = IntArray(prunWords(size)) { UNVISITED_WORD }
            setPrunStatic(table, 0, 0)
            var done = 1
            var depth = 0
            while (done < size && depth < 14) {
                val inv = depth >= 7
                val nextDepth = depth + 1
                var idx = 0
                for (tCls in 0 until N_TWIST_SYM) {
                    val tBase = twistS2R[tCls].toInt() * 18
                    for (slice in 0 until N_SLICE1) {
                        val cur = getPrunStatic(table, idx)
                        if (inv) {
                            if (cur == UNVISITED) {
                                val sBase = slice * 18
                                for (m in 0 until 18) {
                                    val tr = twistR2S[twistMove[tBase + m].toInt()].toInt()
                                    val ntCls = tr ushr 3
                                    val tSym = tr and 7
                                    val ns = udSliceMove[sBase + m].toInt()
                                    val nIdx = ntCls * N_SLICE1 + sliceConj8[ns * 8 + tSym].toInt()
                                    if (getPrunStatic(table, nIdx) == depth) {
                                        setPrunStatic(table, idx, nextDepth)
                                        done++
                                        break
                                    }
                                }
                            }
                        } else {
                            if (cur == depth) {
                                val sBase = slice * 18
                                for (m in 0 until 18) {
                                    val tr = twistR2S[twistMove[tBase + m].toInt()].toInt()
                                    val ntCls = tr ushr 3
                                    val tSym = tr and 7
                                    val ns = sliceConj8[udSliceMove[sBase + m].toInt() * 8 + tSym].toInt()
                                    val nIdx = ntCls * N_SLICE1 + ns
                                    if (getPrunStatic(table, nIdx) == UNVISITED) {
                                        setPrunStatic(table, nIdx, nextDepth)
                                        done++
                                        val stab = twistSymState[ntCls].toInt() and 0xFF
                                        if (stab != 1) {
                                            for (s in 1 until 8) {
                                                if ((stab and (1 shl s)) != 0) {
                                                    val sIdx = ntCls * N_SLICE1 + sliceConj8[ns * 8 + s].toInt()
                                                    if (getPrunStatic(table, sIdx) == UNVISITED) {
                                                        setPrunStatic(table, sIdx, nextDepth)
                                                        done++
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        idx++
                    }
                }
                depth++
            }
            return table
        }

        private fun buildTwistFlipPrun(
            twistMove: ShortArray,
            flipMove: ShortArray,
            twistR2S: ShortArray,
            twistS2R: ShortArray,
            twistSymState: ByteArray,
            flipConj8: ShortArray,
        ): IntArray {
            val size = N_TWIST_SYM * N_FLIP
            val table = IntArray(prunWords(size)) { UNVISITED_WORD }
            setPrunStatic(table, 0, 0)
            var done = 1
            var depth = 0
            while (done < size && depth < 14) {
                val inv = depth >= 6
                val nextDepth = depth + 1
                var idx = 0
                for (tCls in 0 until N_TWIST_SYM) {
                    val tBase = twistS2R[tCls].toInt() * 18
                    for (flip in 0 until N_FLIP) {
                        val cur = getPrunStatic(table, idx)
                        if (inv) {
                            if (cur == UNVISITED) {
                                val fBase = flip * 18
                                for (m in 0 until 18) {
                                    val tr = twistR2S[twistMove[tBase + m].toInt()].toInt()
                                    val ntCls = tr ushr 3
                                    val tSym = tr and 7
                                    val nf = flipMove[fBase + m].toInt()
                                    val nIdx = ntCls * N_FLIP + flipConj8[nf * 8 + tSym].toInt()
                                    if (getPrunStatic(table, nIdx) == depth) {
                                        setPrunStatic(table, idx, nextDepth)
                                        done++
                                        break
                                    }
                                }
                            }
                        } else {
                            if (cur == depth) {
                                val fBase = flip * 18
                                for (m in 0 until 18) {
                                    val tr = twistR2S[twistMove[tBase + m].toInt()].toInt()
                                    val ntCls = tr ushr 3
                                    val tSym = tr and 7
                                    val nf = flipConj8[flipMove[fBase + m].toInt() * 8 + tSym].toInt()
                                    val nIdx = ntCls * N_FLIP + nf
                                    if (getPrunStatic(table, nIdx) == UNVISITED) {
                                        setPrunStatic(table, nIdx, nextDepth)
                                        done++
                                        val stab = twistSymState[ntCls].toInt() and 0xFF
                                        if (stab != 1) {
                                            for (s in 1 until 8) {
                                                if ((stab and (1 shl s)) != 0) {
                                                    val sIdx = ntCls * N_FLIP + flipConj8[nf * 8 + s].toInt()
                                                    if (getPrunStatic(table, sIdx) == UNVISITED) {
                                                        setPrunStatic(table, sIdx, nextDepth)
                                                        done++
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        idx++
                    }
                }
                depth++
            }
            return table
        }

        private fun buildPermSym(isCorner: Boolean): Triple<IntArray, IntArray, ShortArray> {
            val r2s = IntArray(N_PERM) { -1 }
            val s2r = IntArray(N_PERM_SYM)
            val symState = ShortArray(N_PERM_SYM)
            val c = RawCubie()
            val conj = RawCubie()
            var count = 0
            for (raw in 0 until N_PERM) {
                if (r2s[raw] >= 0) continue
                val cls = count++
                s2r[cls] = raw
                if (isCorner) c.setCPerm(raw) else c.setEPerm(raw)
                var stab = 0
                for (s in 0 until 16) {
                    conj.setConjugate(c, RawCubie.SYM_CUBE[s], RawCubie.SYM_INV_CUBE[s], RawCubie.SYM_IS_MIRROR[s])
                    val mapped = if (isCorner) conj.getCPerm() else conj.getEPerm()
                    if (mapped == raw) {
                        stab = stab or (1 shl s)
                    }
                    if (r2s[mapped] < 0) {
                        val sInv = RawCubie.SYM_INV_IDX[s]
                        r2s[mapped] = (cls shl 4) or sInv
                    }
                }
                symState[cls] = stab.toShort()
            }
            check(count == N_PERM_SYM) {
                "Expected $N_PERM_SYM ${if (isCorner) "cPerm" else "ePerm"} sym classes, got $count"
            }
            return Triple(r2s, s2r, symState)
        }

        private fun buildPermMove(r2s: IntArray, s2r: IntArray, isCorner: Boolean): IntArray {
            val table = IntArray(N_PERM_SYM * 10)
            val c = RawCubie()
            val d = RawCubie()
            for (cls in 0 until N_PERM_SYM) {
                val raw = s2r[cls]
                if (isCorner) c.setCPerm(raw) else c.setEPerm(raw)
                for (udm in 0 until 10) {
                    d.setMultiply(c, RawCubie.MOVE_CUBES[RawCubie.UD2STD[udm]])
                    val nextRaw = if (isCorner) d.getCPerm() else d.getEPerm()
                    table[cls * 10 + udm] = r2s[nextRaw]
                }
            }
            return table
        }

        private fun buildMPermTables(): Pair<ByteArray, ByteArray> {
            val move = ByteArray(N_MPERM * 10)
            val conj = ByteArray(N_MPERM * 16)
            val c = RawCubie()
            val d = RawCubie()
            for (i in 0 until N_MPERM) {
                c.setMPerm(i)
                for (udm in 0 until 10) {
                    d.setMultiply(c, RawCubie.MOVE_CUBES[RawCubie.UD2STD[udm]])
                    move[i * 10 + udm] = d.getMPerm().toByte()
                }
                for (s in 0 until 16) {
                    d.setConjugate(c, RawCubie.SYM_CUBE[s], RawCubie.SYM_INV_CUBE[s], RawCubie.SYM_IS_MIRROR[s])
                    conj[i * 16 + s] = d.getMPerm().toByte()
                }
            }
            return move to conj
        }

        private fun buildCCombTables(): Pair<ByteArray, ByteArray> {
            val move = ByteArray(N_CCOMB * 10)
            val conj = ByteArray(N_CCOMB * 16)
            val c = RawCubie()
            val d = RawCubie()
            for (i in 0 until N_CCOMB) {
                c.setCComb(i)
                for (udm in 0 until 10) {
                    d.setMultiply(c, RawCubie.MOVE_CUBES[RawCubie.UD2STD[udm]])
                    move[i * 10 + udm] = d.getCComb().toByte()
                }
                for (s in 0 until 16) {
                    d.setConjugate(c, RawCubie.SYM_CUBE[s], RawCubie.SYM_INV_CUBE[s], RawCubie.SYM_IS_MIRROR[s])
                    conj[i * 16 + s] = d.getCComb().toByte()
                }
            }
            return move to conj
        }

        private fun buildPermMPermPrun(
            permMove: IntArray,
            permSymState: ShortArray,
            mPermMove: ByteArray,
            mPermConj: ByteArray,
        ): IntArray {
            val size = N_PERM_SYM * N_MPERM
            val table = IntArray(prunWords(size)) { UNVISITED_WORD }
            setPrunStatic(table, 0, 0)
            var done = 1
            var depth = 0
            while (done < size && depth < 14) {
                val inv = depth >= 10
                val nextDepth = depth + 1
                var idx = 0
                for (cls in 0 until N_PERM_SYM) {
                    val pBase = cls * 10
                    for (mPerm in 0 until N_MPERM) {
                        val cur = getPrunStatic(table, idx)
                        if (inv) {
                            if (cur == UNVISITED) {
                                val mBase = mPerm * 10
                                for (udm in 0 until 10) {
                                    val pr = permMove[pBase + udm]
                                    val nCls = pr ushr 4
                                    val stepSym = pr and 15
                                    val nm = mPermConj[(mPermMove[mBase + udm].toInt() and 0xFF) * 16 + stepSym].toInt() and 0xFF
                                    if (getPrunStatic(table, nCls * N_MPERM + nm) == depth) {
                                        setPrunStatic(table, idx, nextDepth)
                                        done++
                                        break
                                    }
                                }
                            }
                        } else {
                            if (cur == depth) {
                                val mBase = mPerm * 10
                                for (udm in 0 until 10) {
                                    val pr = permMove[pBase + udm]
                                    val nCls = pr ushr 4
                                    val stepSym = pr and 15
                                    val nm = mPermConj[(mPermMove[mBase + udm].toInt() and 0xFF) * 16 + stepSym].toInt() and 0xFF
                                    val nIdx = nCls * N_MPERM + nm
                                    if (getPrunStatic(table, nIdx) == UNVISITED) {
                                        setPrunStatic(table, nIdx, nextDepth)
                                        done++
                                        val stab = permSymState[nCls].toInt() and 0xFFFF
                                        if (stab != 1) {
                                            for (s in 1 until 16) {
                                                if ((stab and (1 shl s)) != 0) {
                                                    val sIdx = nCls * N_MPERM + (mPermConj[nm * 16 + s].toInt() and 0xFF)
                                                    if (getPrunStatic(table, sIdx) == UNVISITED) {
                                                        setPrunStatic(table, sIdx, nextDepth)
                                                        done++
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        idx++
                    }
                }
                depth++
            }
            return table
        }

        private fun buildCCombPPrun(
            ePermMove: IntArray,
            ePermSymState: ShortArray,
            cCombMove: ByteArray,
            cCombConj: ByteArray,
        ): IntArray {
            val size = N_PERM_SYM * N_CCOMB
            val table = IntArray(prunWords(size)) { UNVISITED_WORD }
            setPrunStatic(table, 0, 0)
            var done = 1
            var depth = 0
            while (done < size && depth < 14) {
                val inv = depth >= 9
                val nextDepth = depth + 1
                var idx = 0
                for (cls in 0 until N_PERM_SYM) {
                    val pBase = cls * 10
                    for (comb in 0 until N_CCOMB) {
                        val cur = getPrunStatic(table, idx)
                        if (inv) {
                            if (cur == UNVISITED) {
                                val cBase = comb * 10
                                for (udm in 0 until 10) {
                                    val pr = ePermMove[pBase + udm]
                                    val nCls = pr ushr 4
                                    val stepSym = pr and 15
                                    val nc = cCombConj[(cCombMove[cBase + udm].toInt() and 0xFF) * 16 + stepSym].toInt() and 0xFF
                                    if (getPrunStatic(table, nCls * N_CCOMB + nc) == depth) {
                                        setPrunStatic(table, idx, nextDepth)
                                        done++
                                        break
                                    }
                                }
                            }
                        } else {
                            if (cur == depth) {
                                val cBase = comb * 10
                                for (udm in 0 until 10) {
                                    val pr = ePermMove[pBase + udm]
                                    val nCls = pr ushr 4
                                    val stepSym = pr and 15
                                    val nc = cCombConj[(cCombMove[cBase + udm].toInt() and 0xFF) * 16 + stepSym].toInt() and 0xFF
                                    val nIdx = nCls * N_CCOMB + nc
                                    if (getPrunStatic(table, nIdx) == UNVISITED) {
                                        setPrunStatic(table, nIdx, nextDepth)
                                        done++
                                        val stab = ePermSymState[nCls].toInt() and 0xFFFF
                                        if (stab != 1) {
                                            for (s in 1 until 16) {
                                                if ((stab and (1 shl s)) != 0) {
                                                    val sIdx = nCls * N_CCOMB + (cCombConj[nc * 16 + s].toInt() and 0xFF)
                                                    if (getPrunStatic(table, sIdx) == UNVISITED) {
                                                        setPrunStatic(table, sIdx, nextDepth)
                                                        done++
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        idx++
                    }
                }
                depth++
            }
            return table
        }

        private fun ByteBuffer.putShorts(arr: ShortArray) {
            asShortBuffer().put(arr)
            position(position() + arr.size * 2)
        }

        private fun ByteBuffer.putInts(arr: IntArray) {
            asIntBuffer().put(arr)
            position(position() + arr.size * 4)
        }

        private fun ByteBuffer.getShorts(count: Int): ShortArray {
            val arr = ShortArray(count)
            asShortBuffer().get(arr)
            position(position() + count * 2)
            return arr
        }

        private fun ByteBuffer.getInts(count: Int): IntArray {
            val arr = IntArray(count)
            asIntBuffer().get(arr)
            position(position() + count * 4)
            return arr
        }

        private fun ByteBuffer.getBytes(count: Int): ByteArray = ByteArray(count).also { get(it) }
    }
}
