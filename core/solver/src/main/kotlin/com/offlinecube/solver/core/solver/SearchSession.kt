package com.offlinecube.solver.core.solver

import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.Move
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Reusable zero-allocation search workspace for one 6-probe interleaved `min2phase` IDA* solve.
 *
 * All arrays are preallocated once per [SearchSession]; zero heap allocations occur inside
 * [searchPhase1], [initPhase2], or [searchPhase2].
 */
internal class SearchSession(
    private val tables: SolverTables,
) {
    // Search stacks (max Phase 1 = 12, max Phase 2 = 18; sized generously for safety)
    private val move1 = IntArray(20)
    private val move2 = IntArray(24)

    private val twist = IntArray(20)
    private val flip = IntArray(20)
    private val slice = IntArray(20)

    private val cCls = IntArray(24)
    private val cSym = IntArray(24)
    private val eCls = IntArray(24)
    private val eSym = IntArray(24)
    private val mPerm = IntArray(24)
    private val cComb = IntArray(24)

    // Probe state (0..2 forward on U/R/F axes, 3..5 inverse on U/R/F axes)
    private val probeCubies = Array(6) { RawCubie() }
    private val probeTwist = IntArray(6)
    private val probeFlip = IntArray(6)
    private val probeSlice = IntArray(6)
    private val probeMinDist1 = IntArray(6)

    // Scratch buffers for Phase 1 -> Phase 2 permutation replay
    private val baseCubie = RawCubie()
    private val invCubie = RawCubie()
    private val cpBuf = IntArray(8)
    private val cpTmp = IntArray(8)
    private val epBuf = IntArray(12)
    private val epTmp = IntArray(12)

    // Best solution buffer (internal moves 0..17 in original cube frame)
    private val bestMoves = IntArray(32)
    private var bestTotal = Int.MAX_VALUE
    private var bestPhase1Moves = 0
    private var bestPhase2Moves = 0

    // Execution control
    private var nodeCount = 0
    private var deadlineNanos = 0L
    private var refineDeadlineNanos = Long.MAX_VALUE
    private var timedOut = false
    private var probePhase2Tries = 0
    private var probePhase2TryLimit = Int.MAX_VALUE
    private var curProbeIdx = 0
    private var curMaxDepth2 = 0
    private var curDepth1 = 0
    private var foundAtCurDepth1 = false
    private var stopEarly = false
    private var earlyTarget = 20
    private var maxAllowedMoves = 21
    private var activeContext: CoroutineContext? = null

    /**
     * Solves [cubieCube] within [maxMoves] and [timeBudgetMs].
     * Returns `null` only if the time budget expired before any solution was found.
     */
    fun solve(
        cubieCube: CubieCube,
        maxMoves: Int,
        timeBudgetMs: Long,
        coroutineContext: CoroutineContext,
    ): SolveResult? {
        val startNanos = System.nanoTime()
        activeContext = coroutineContext
        val budgetMs = timeBudgetMs.coerceAtLeast(1L)
        deadlineNanos = startNanos + (budgetMs * 1_000_000L)
        refineDeadlineNanos = Long.MAX_VALUE
        timedOut = false
        stopEarly = false
        nodeCount = 0
        bestTotal = Int.MAX_VALUE
        bestPhase1Moves = 0
        bestPhase2Moves = 0
        maxAllowedMoves = maxMoves.coerceIn(1, 30)
        earlyTarget = minOf(20, maxAllowedMoves)

        // Prepare all 6 probes: axes U/R/F (0..2) x forward/inverse
        baseCubie.setFromCubieCube(cubieCube)
        invCubie.setInverse(baseCubie)
        for (urf in 0 until 3) {
            val s = RawCubie.URF_SYM[urf]
            val si = RawCubie.URF_SYM_INV[urf]
            // Forward probe
            val fwdIdx = urf
            val fwd = probeCubies[fwdIdx]
            if (urf == 0) {
                fwd.setFrom(baseCubie)
            } else {
                fwd.setConjugate(baseCubie, s, si, false)
            }
            val ft = fwd.getTwist()
            val ff = fwd.getFlip()
            val fs = fwd.getUDSlice()
            probeTwist[fwdIdx] = ft
            probeFlip[fwdIdx] = ff
            probeSlice[fwdIdx] = fs
            probeMinDist1[fwdIdx] = phase1Heuristic(ft, ff, fs)

            // Inverse probe
            val invIdx = 3 + urf
            val inv = probeCubies[invIdx]
            if (urf == 0) {
                inv.setFrom(invCubie)
            } else {
                inv.setConjugate(invCubie, s, si, false)
            }
            val it = inv.getTwist()
            val iff = inv.getFlip()
            val iss = inv.getUDSlice()
            probeTwist[invIdx] = it
            probeFlip[invIdx] = iff
            probeSlice[invIdx] = iss
            probeMinDist1[invIdx] = phase1Heuristic(it, iff, iss)
        }

        // First pass: fast interleaved 6-probe search aiming for <= maxAllowedMoves (early exit <= 20)
        val pass1Cap = minOf(12, maxAllowedMoves)
        runInterleavedPass(maxDepth1Cap = pass1Cap, phase2Cap = 10, tryLimit = 100)

        // Second pass (only if bestTotal > maxAllowedMoves): prioritize deep Phase 1 / short Phase 2
        // (e.g. Superflip has no 20-move solution with d1 <= 12, but finds one in ~100ms at d1=14, d2=6)
        if (bestTotal > maxAllowedMoves && !timedOut) {
            val highD1 = minOf(14, maxAllowedMoves)
            val lowD1 = maxOf(0, maxAllowedMoves - 8)
            runInterleavedPass(
                startDepth1 = highD1,
                endDepth1 = lowD1,
                step = -1,
                phase2Cap = 8,
                tryLimit = 4_000,
            )
        }

        // Third pass: widen Phase 1 tryLimit with moderate Phase 2 cap
        if (bestTotal > maxAllowedMoves && !timedOut) {
            val fallbackCap = minOf(12, maxOf(maxAllowedMoves, 22))
            runInterleavedPass(maxDepth1Cap = fallbackCap, phase2Cap = 12, tryLimit = 25_000)
        }

        // Final fallback pass (only if still unsolved at all)
        if (bestTotal == Int.MAX_VALUE && !timedOut) {
            runInterleavedPass(maxDepth1Cap = 12, phase2Cap = 18, tryLimit = Int.MAX_VALUE, allowOverMax = true)
        }

        activeContext = null
        if (bestTotal == Int.MAX_VALUE) return null

        val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
        val moveList = ArrayList<Move>(bestTotal)
        for (i in 0 until bestTotal) {
            moveList.add(RawCubie.toCubeMove(bestMoves[i]))
        }
        return SolveResult(
            moves = moveList,
            solveTimeMs = elapsedMs,
            phase1Moves = bestPhase1Moves,
            phase2Moves = bestPhase2Moves,
        )
    }

    private fun runInterleavedPass(
        maxDepth1Cap: Int,
        phase2Cap: Int,
        tryLimit: Int,
        allowOverMax: Boolean = false,
    ) {
        runInterleavedPass(
            startDepth1 = 0,
            endDepth1 = maxDepth1Cap,
            step = 1,
            phase2Cap = phase2Cap,
            tryLimit = tryLimit,
            allowOverMax = allowOverMax,
        )
    }

    private fun runInterleavedPass(
        startDepth1: Int,
        endDepth1: Int,
        step: Int,
        phase2Cap: Int,
        tryLimit: Int,
        allowOverMax: Boolean = false,
    ) {
        val searchCeiling = if (allowOverMax) 30 else maxOf(maxAllowedMoves, 22)
        var depth1 = startDepth1
        while (if (step > 0) depth1 <= endDepth1 else depth1 >= endDepth1) {
            if (stopEarly || timedOut) return
            val effectiveBest = if (bestTotal == Int.MAX_VALUE) searchCeiling + 1 else bestTotal
            if (depth1 >= effectiveBest) {
                if (step > 0) return
                depth1 += step
                continue
            }

            for (probeIdx in 0 until 6) {
                if (stopEarly || timedOut) return
                if (depth1 < probeMinDist1[probeIdx]) continue
                val limitTotal = if (bestTotal == Int.MAX_VALUE) searchCeiling else bestTotal - 1
                val maxD2 = minOf(phase2Cap, limitTotal - depth1)
                if (maxD2 < 0) continue

                curProbeIdx = probeIdx
                curDepth1 = depth1
                curMaxDepth2 = maxD2
                probePhase2Tries = 0
                // Scale per-probe Phase 2 budget inversely with depth2 cost so cheap maxD2<=8 explores thoroughly
                probePhase2TryLimit = if (tryLimit == Int.MAX_VALUE || maxD2 >= 9) {
                    tryLimit
                } else {
                    tryLimit * (if (maxD2 <= 7) 16 else 6)
                }
                foundAtCurDepth1 = false

                twist[0] = probeTwist[probeIdx]
                flip[0] = probeFlip[probeIdx]
                slice[0] = probeSlice[probeIdx]

                searchPhase1(depth = 0, rem = depth1, lastAxis = -1)
            }
            depth1 += step
        }
    }

    private fun phase1Heuristic(t: Int, f: Int, s: Int): Int {
        val tr = tables.twistR2S[t].toInt()
        val tCls = tr ushr 3
        val tSym = tr and 7
        val h1 = tables.getPrun(tables.udSliceFlipPrun, f * SolverTables.N_SLICE1 + s)
        val sc = tables.sliceConj8[s * 8 + tSym].toInt()
        val h2 = tables.getPrun(tables.udSliceTwistPrun, tCls * SolverTables.N_SLICE1 + sc)
        val fc = tables.flipConj8[f * 8 + tSym].toInt()
        val h3 = tables.getPrun(tables.twistFlipPrun, tCls * SolverTables.N_FLIP + fc)
        var h = h1
        if (h2 > h) h = h2
        if (h3 > h) h = h3
        return h
    }

    private fun searchPhase1(depth: Int, rem: Int, lastAxis: Int) {
        if (stopEarly || timedOut) return
        if (rem == 0) {
            // Reached G_1! Check Phase 2.
            initPhase2(curProbeIdx, curDepth1)
            return
        }

        val count = ++nodeCount
        if ((count and 0x3FF) == 0) {
            activeContext?.ensureActive()
            val now = System.nanoTime()
            if (now >= deadlineNanos || (bestTotal <= maxAllowedMoves && now >= refineDeadlineNanos)) {
                timedOut = true
                return
            }
        }

        val tBase = twist[depth] * 18
        val fBase = flip[depth] * 18
        val sBase = slice[depth] * 18
        val nextDepth = depth + 1
        val nextRem = rem - 1
        val lastIsFinal = (rem == 1)
        val maxHAllowed = nextRem

        val twistMove = tables.twistMove
        val flipMove = tables.flipMove
        val udSliceMove = tables.udSliceMove
        val twistR2S = tables.twistR2S
        val sliceConj8 = tables.sliceConj8
        val flipConj8 = tables.flipConj8
        val udSliceFlipPrun = tables.udSliceFlipPrun
        val udSliceTwistPrun = tables.udSliceTwistPrun
        val twistFlipPrun = tables.twistFlipPrun

        for (axis in 0 until 6) {
            if (axis == lastAxis || (lastAxis - axis == 3)) continue
            val mBase = axis * 3
            for (power in 0 until 3) {
                val m = mBase + power
                // Last move of Phase 1 must leave G_1 (non-G1 move), otherwise it belonged to depth1 - 1.
                if (lastIsFinal && RawCubie.IS_G1_MOVE[m]) continue

                val nt = twistMove[tBase + m].toInt()
                val nf = flipMove[fBase + m].toInt()
                val ns = udSliceMove[sBase + m].toInt()

                val idx1 = nf * SolverTables.N_SLICE1 + ns
                val h1 = (udSliceFlipPrun[idx1 ushr 3] ushr ((idx1 and 7) shl 2)) and 0xF
                if (h1 > maxHAllowed) continue

                val tr = twistR2S[nt].toInt()
                val tCls = tr ushr 3
                val tSym = tr and 7

                val sc = sliceConj8[ns * 8 + tSym].toInt()
                val idx2 = tCls * SolverTables.N_SLICE1 + sc
                val h2 = (udSliceTwistPrun[idx2 ushr 3] ushr ((idx2 and 7) shl 2)) and 0xF
                if (h2 > maxHAllowed) continue

                val fc = flipConj8[nf * 8 + tSym].toInt()
                val idx3 = tCls * SolverTables.N_FLIP + fc
                val h3 = (twistFlipPrun[idx3 ushr 3] ushr ((idx3 and 7) shl 2)) and 0xF
                if (h3 > maxHAllowed) continue

                move1[depth] = m
                twist[nextDepth] = nt
                flip[nextDepth] = nf
                slice[nextDepth] = ns

                searchPhase1(nextDepth, nextRem, axis)
                if (stopEarly || timedOut || foundAtCurDepth1) return
                if (probePhase2Tries >= probePhase2TryLimit) return
            }
        }
    }

    private fun initPhase2(probeIdx: Int, depth1: Int) {
        if (probePhase2Tries >= probePhase2TryLimit) return
        probePhase2Tries++

        val start = probeCubies[probeIdx]
        start.cp.copyInto(cpBuf)
        start.ep.copyInto(epBuf)

        // Replay Phase 1 moves onto cp/ep scratch buffers (zero allocations)
        for (i in 0 until depth1) {
            val mc = RawCubie.MOVE_CUBES[move1[i]]
            val mcp = mc.cp
            val mep = mc.ep
            for (k in 0 until 8) cpTmp[k] = cpBuf[mcp[k]]
            for (k in 0 until 12) epTmp[k] = epBuf[mep[k]]
            cpTmp.copyInto(cpBuf)
            epTmp.copyInto(epBuf)
        }

        val cPermRaw = RawCubie.getPerm8(cpBuf)
        val ePermRaw = RawCubie.getPerm8(epBuf)
        val mPerm0 = RawCubie.getMPermFromFull(epBuf)
        val cComb0 = getCCombFromCp(cpBuf)

        val cr = tables.cPermR2S[cPermRaw]
        val cc0 = cr ushr 4
        val cs0 = cr and 15

        val er = tables.ePermR2S[ePermRaw]
        val ec0 = er ushr 4
        val es0 = er and 15

        val h2 = phase2Heuristic(cc0, cs0, ec0, es0, mPerm0, cComb0)
        val maxD2 = minOf(curMaxDepth2, if (bestTotal == Int.MAX_VALUE) curMaxDepth2 else bestTotal - 1 - depth1)
        if (h2 > maxD2) return

        if (h2 == 0) {
            recordSolution(probeIdx, depth1, 0)
            return
        }

        cCls[0] = cc0
        cSym[0] = cs0
        eCls[0] = ec0
        eSym[0] = es0
        mPerm[0] = mPerm0
        cComb[0] = cComb0

        val lastAxis1 = if (depth1 > 0) move1[depth1 - 1] / 3 else -1
        for (depth2 in h2..maxD2) {
            if (stopEarly || timedOut) return
            if (depth1 + depth2 >= bestTotal) return
            if (searchPhase2(depth = 0, rem = depth2, lastAxis = lastAxis1)) {
                recordSolution(probeIdx, depth1, depth2)
                return
            }
        }
    }

    private fun phase2Heuristic(
        cc: Int,
        cs: Int,
        ec: Int,
        es: Int,
        mp: Int,
        cb: Int,
    ): Int {
        val mBase = mp * 16
        val mc = tables.mPermConj[mBase + cs].toInt() and 0xFF
        val h1 = tables.getPrun(tables.mcPermPrun, cc * SolverTables.N_MPERM + mc)
        val me = tables.mPermConj[mBase + es].toInt() and 0xFF
        val h2 = tables.getPrun(tables.mePermPrun, ec * SolverTables.N_MPERM + me)
        val cbc = tables.cCombConj[cb * 16 + es].toInt() and 0xFF
        val h3 = tables.getPrun(tables.cCombPPrun, ec * SolverTables.N_CCOMB + cbc)
        var h = h1
        if (h2 > h) h = h2
        if (h3 > h) h = h3
        return h
    }

    private fun searchPhase2(depth: Int, rem: Int, lastAxis: Int): Boolean {
        if (stopEarly || timedOut) return false
        if (rem == 0) {
            return cCls[depth] == 0 && eCls[depth] == 0 && mPerm[depth] == 0
        }

        val count = ++nodeCount
        if ((count and 0x3FF) == 0) {
            activeContext?.ensureActive()
            val now = System.nanoTime()
            if (now >= deadlineNanos || (bestTotal <= maxAllowedMoves && now >= refineDeadlineNanos)) {
                timedOut = true
                return false
            }
        }

        val cc = cCls[depth]
        val cs = cSym[depth]
        val ec = eCls[depth]
        val es = eSym[depth]
        val mp = mPerm[depth]
        val cb = cComb[depth]

        val cBase = cc * 10
        val eBase = ec * 10
        val mBase = mp * 10
        val cbBase = cb * 10
        val csMoveBase = cs * 10
        val esMoveBase = es * 10
        val nextDepth = depth + 1
        val nextRem = rem - 1

        val symMoveUD = RawCubie.SYM_MOVE_UD
        val symMult = RawCubie.SYM_MULT
        val cPermMove = tables.cPermMove
        val ePermMove = tables.ePermMove
        val mPermMove = tables.mPermMove
        val mPermConj = tables.mPermConj
        val cCombMove = tables.cCombMove
        val cCombConj = tables.cCombConj
        val mcPermPrun = tables.mcPermPrun
        val mePermPrun = tables.mePermPrun
        val cCombPPrun = tables.cCombPPrun

        for (udm in 0 until 10) {
            val axis = RawCubie.UD2STD[udm] / 3
            if (axis == lastAxis || (depth > 0 && lastAxis - axis == 3)) continue
            if (depth == 1 && curDepth1 > 0 && axis == move1[curDepth1 - 1] / 3) continue

            val nmp = mPermMove[mBase + udm].toInt() and 0xFF
            val cMoveVal = cPermMove[cBase + symMoveUD[csMoveBase + udm]]
            val ncc = cMoveVal ushr 4
            val ncs = symMult[(cMoveVal and 15) * 16 + cs]

            val mcIdx = ncc * SolverTables.N_MPERM + (mPermConj[nmp * 16 + ncs].toInt() and 0xFF)
            val h1 = (mcPermPrun[mcIdx ushr 3] ushr ((mcIdx and 7) shl 2)) and 0xF
            if (h1 > nextRem) continue

            val eMoveVal = ePermMove[eBase + symMoveUD[esMoveBase + udm]]
            val nec = eMoveVal ushr 4
            val nes = symMult[(eMoveVal and 15) * 16 + es]

            val meIdx = nec * SolverTables.N_MPERM + (mPermConj[nmp * 16 + nes].toInt() and 0xFF)
            val h2 = (mePermPrun[meIdx ushr 3] ushr ((meIdx and 7) shl 2)) and 0xF
            if (h2 > nextRem) continue

            val ncb = cCombMove[cbBase + udm].toInt() and 0xFF
            val cbIdx = nec * SolverTables.N_CCOMB + (cCombConj[ncb * 16 + nes].toInt() and 0xFF)
            val h3 = (cCombPPrun[cbIdx ushr 3] ushr ((cbIdx and 7) shl 2)) and 0xF
            if (h3 > nextRem) continue

            move2[depth] = udm
            cCls[nextDepth] = ncc
            cSym[nextDepth] = ncs
            eCls[nextDepth] = nec
            eSym[nextDepth] = nes
            mPerm[nextDepth] = nmp
            cComb[nextDepth] = ncb

            if (searchPhase2(nextDepth, nextRem, axis)) return true
            if (timedOut) return false
        }
        return false
    }

    private fun recordSolution(probeIdx: Int, depth1: Int, depth2: Int) {
        val total = depth1 + depth2
        if (total >= bestTotal) return
        bestTotal = total
        bestPhase1Moves = depth1
        bestPhase2Moves = depth2

        val urf = probeIdx % 3
        val isInv = probeIdx >= 3
        val urfMap = RawCubie.URF_MOVE_INV[urf]

        if (!isInv) {
            for (i in 0 until depth1) {
                bestMoves[i] = urfMap[move1[i]]
            }
            for (i in 0 until depth2) {
                bestMoves[depth1 + i] = urfMap[RawCubie.UD2STD[move2[i]]]
            }
        } else {
            // Inverse solution reversed and each move inverted
            var outIdx = 0
            for (i in depth2 - 1 downTo 0) {
                bestMoves[outIdx++] = RawCubie.INV_MOVE[urfMap[RawCubie.UD2STD[move2[i]]]]
            }
            for (i in depth1 - 1 downTo 0) {
                bestMoves[outIdx++] = RawCubie.INV_MOVE[urfMap[move1[i]]]
            }
        }

        if (total <= earlyTarget) {
            stopEarly = true
        } else {
            if (total <= maxAllowedMoves && refineDeadlineNanos == Long.MAX_VALUE) {
                refineDeadlineNanos = minOf(deadlineNanos, System.nanoTime() + 10_000_000L)
            }
            if (depth1 == curDepth1) {
                // Already got shortest Phase 2 for this probe & depth1
                foundAtCurDepth1 = true
            }
        }
    }

    private fun getCCombFromCp(cp: IntArray): Int {
        var ret = 0
        var r = 4
        for (i in 7 downTo 0) {
            if (cp[i] < 4) {
                ret += RawCubie.Cnk[i][r--]
                if (r == 0) break
            }
        }
        return ret
    }
}
