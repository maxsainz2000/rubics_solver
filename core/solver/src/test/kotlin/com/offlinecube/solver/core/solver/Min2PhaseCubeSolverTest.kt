package com.offlinecube.solver.core.solver

import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.Move
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import kotlin.random.Random

class Min2PhaseCubeSolverTest {

    private class InMemoryTableCacheStore(initial: ByteArray? = null) : TableCacheStore {
        @Volatile
        var data: ByteArray? = initial
        val readCount = AtomicInteger(0)
        val writeCount = AtomicInteger(0)
        val clearCount = AtomicInteger(0)

        override suspend fun read(): ByteArray? {
            readCount.incrementAndGet()
            return data?.copyOf()
        }

        override suspend fun write(bytes: ByteArray) {
            writeCount.incrementAndGet()
            data = bytes.copyOf()
        }

        override suspend fun clear() {
            clearCount.incrementAndGet()
            data = null
        }
    }

    companion object {
        private lateinit var sharedSolver: Min2PhaseCubeSolver
        private lateinit var sharedTables: SolverTables

        @BeforeClass
        @JvmStatic
        fun setUpOnce() = runBlocking {
            val cache = InMemoryTableCacheStore()
            sharedSolver = Min2PhaseCubeSolver(dispatcher = Dispatchers.Default, cacheStore = cache)
            val t0 = System.nanoTime()
            sharedSolver.warmUp()
            val initMs = (System.nanoTime() - t0) / 1_000_000.0
            val status = sharedSolver.status.value
            assertTrue("Expected Ready status, got $status", status is SolverStatus.Ready)
            assertFalse("Cold start must not report loadedFromCache", (status as SolverStatus.Ready).loadedFromCache)
            val serialized = cache.data
            assertNotNull("Expected warmUp to persist serialized tables", serialized)
            sharedTables = requireNotNull(SolverTables.deserialize(serialized!!))
            println("Cold table generation: %.1f ms, cache payload: %.2f MB".format(initMs, serialized.size / (1024.0 * 1024.0)))
        }
    }

    @Test
    fun `coordinate round-trips and pruning table sanity`() {
        val c = RawCubie()
        for (twist in listOf(0, 1, 42, 1000, 2186)) {
            c.setTwist(twist)
            assertEquals(twist, c.getTwist())
        }
        for (flip in listOf(0, 1, 137, 1024, 2047)) {
            c.setFlip(flip)
            assertEquals(flip, c.getFlip())
        }
        for (slice in listOf(0, 1, 123, 300, 494)) {
            c.setUDSlice(slice)
            assertEquals(slice, c.getUDSlice())
        }
        for (perm in listOf(0, 1, 5555, 20160, 40319)) {
            c.setCPerm(perm)
            assertEquals(perm, c.getCPerm())
            c.setEPerm(perm)
            assertEquals(perm, c.getEPerm())
        }
        for (mp in 0 until 24) {
            c.setMPerm(mp)
            assertEquals(mp, c.getMPerm())
        }
        for (cb in 0 until 70) {
            c.setCComb(cb)
            assertEquals(cb, c.getCComb())
        }

        // Solved state must have distance 0 in every pruning table
        assertEquals(0, sharedTables.getPrun(sharedTables.udSliceFlipPrun, 0))
        assertEquals(0, sharedTables.getPrun(sharedTables.udSliceTwistPrun, 0))
        assertEquals(0, sharedTables.getPrun(sharedTables.twistFlipPrun, 0))
        assertEquals(0, sharedTables.getPrun(sharedTables.mcPermPrun, 0))
        assertEquals(0, sharedTables.getPrun(sharedTables.mePermPrun, 0))
        assertEquals(0, sharedTables.getPrun(sharedTables.cCombPPrun, 0))

        // Verify no entry remains unvisited (0xF) in any pruning table
        assertNoUnvisited("udSliceFlipPrun", sharedTables.udSliceFlipPrun, SolverTables.N_FLIP * SolverTables.N_SLICE1)
        assertNoUnvisited("udSliceTwistPrun", sharedTables.udSliceTwistPrun, SolverTables.N_TWIST_SYM * SolverTables.N_SLICE1)
        assertNoUnvisited("twistFlipPrun", sharedTables.twistFlipPrun, SolverTables.N_TWIST_SYM * SolverTables.N_FLIP)
        assertNoUnvisited("mcPermPrun", sharedTables.mcPermPrun, SolverTables.N_PERM_SYM * SolverTables.N_MPERM)
        assertNoUnvisited("mePermPrun", sharedTables.mePermPrun, SolverTables.N_PERM_SYM * SolverTables.N_MPERM)
        assertNoUnvisited("cCombPPrun", sharedTables.cCombPPrun, SolverTables.N_PERM_SYM * SolverTables.N_CCOMB)
        // Verify admissibility: after k random moves from solved, pruning distance must be <= k
        val rng = Random(42L)
        val probe = RawCubie()
        val tmp = RawCubie()
        for (trial in 0 until 200) {
            probe.setFrom(RawCubie())
            for (k in 1..12) {
                val m = rng.nextInt(18)
                tmp.setMultiply(probe, RawCubie.MOVE_CUBES[m])
                probe.setFrom(tmp)
                val t = probe.getTwist()
                val f = probe.getFlip()
                val s = probe.getUDSlice()
                val tr = sharedTables.twistR2S[t].toInt()
                val tCls = tr ushr 3
                val tSym = tr and 7
                val h1 = sharedTables.getPrun(sharedTables.udSliceFlipPrun, f * SolverTables.N_SLICE1 + s)
                val h2 = sharedTables.getPrun(sharedTables.udSliceTwistPrun, tCls * SolverTables.N_SLICE1 + (sharedTables.sliceConj8[s * 8 + tSym].toInt()))
                val h3 = sharedTables.getPrun(sharedTables.twistFlipPrun, tCls * SolverTables.N_FLIP + (sharedTables.flipConj8[f * 8 + tSym].toInt()))
                assertTrue("udSliceFlipPrun overestimated: $h1 > $k", h1 <= k)
                assertTrue("udSliceTwistPrun overestimated: $h2 > $k", h2 <= k)
                assertTrue("twistFlipPrun overestimated: $h3 > $k", h3 <= k)
            }
            // Phase 2 G1 admissibility
            probe.setFrom(RawCubie())
            for (k in 1..12) {
                val udm = rng.nextInt(10)
                tmp.setMultiply(probe, RawCubie.MOVE_CUBES[RawCubie.UD2STD[udm]])
                probe.setFrom(tmp)
                val cr = sharedTables.cPermR2S[probe.getCPerm()]
                val er = sharedTables.ePermR2S[probe.getEPerm()]
                val mp = probe.getMPerm()
                val cb = probe.getCComb()
                val h1 = sharedTables.getPrun(sharedTables.mcPermPrun, (cr ushr 4) * 24 + (sharedTables.mPermConj[mp * 16 + (cr and 15)].toInt() and 0xFF))
                val h2 = sharedTables.getPrun(sharedTables.mePermPrun, (er ushr 4) * 24 + (sharedTables.mPermConj[mp * 16 + (er and 15)].toInt() and 0xFF))
                val h3 = sharedTables.getPrun(sharedTables.cCombPPrun, (er ushr 4) * 70 + (sharedTables.cCombConj[cb * 16 + (er and 15)].toInt() and 0xFF))
                assertTrue("mcPermPrun overestimated: $h1 > $k", h1 <= k)
                assertTrue("mePermPrun overestimated: $h2 > $k", h2 <= k)
                assertTrue("cCombPPrun overestimated: $h3 > $k", h3 <= k)
            }
        }
    }

    private fun assertNoUnvisited(name: String, table: IntArray, entries: Int) {
        var maxDist = 0
        for (i in 0 until entries) {
            val d = sharedTables.getPrun(table, i)
            assertTrue("$name has unvisited entry at $i", d < 0xF)
            if (d > maxDist) maxDist = d
        }
        println("Pruning table $name: $entries entries, max distance = $maxDist")
    }

    @Test
    fun `solved cube returns 0 moves and all 18 single moves return 1-move inverse`() = runBlocking {
        val solvedResult = sharedSolver.solve(CubieCube.solved()).getOrThrow()
        assertEquals(0, solvedResult.moves.size)
        assertEquals(0, solvedResult.phase1Moves)
        assertEquals(0, solvedResult.phase2Moves)

        for (move in Move.ALL_18) {
            val single = CubieCube.solved().apply(move)
            val result = sharedSolver.solve(single).getOrThrow()
            assertEquals("Expected 1-move solution for $move, got ${result.moves}", 1, result.moves.size)
            assertEquals("Expected inverse of $move", move.inverse, result.moves.single())
            assertTrue(single.applyAll(result.moves).isSolved())
        }
    }

    @Test
    fun `known hard positions solve accurately`() = runBlocking {
        // 1. Superflip (all 12 edges flipped, corners solved; God's number = 20 HTM)
        val superflip = CubieCube(
            cp = IntArray(8) { it },
            co = IntArray(8),
            ep = IntArray(12) { it },
            eo = IntArray(12) { 1 },
        )
        val superflipRes = sharedSolver.solve(superflip, maxMoves = 20, timeBudgetMs = 2000L).getOrThrow()
        assertTrue(
            "Superflip solution did not return identity: ${superflipRes.moves}",
            superflip.applyAll(superflipRes.moves).isSolved(),
        )
        println(
            "Superflip: ${superflipRes.moves.size} moves (p1=${superflipRes.phase1Moves}, p2=${superflipRes.phase2Moves}) " +
                "in ${superflipRes.solveTimeMs} ms -> ${superflipRes.moves.joinToString(" ")}",
        )
        assertTrue(
            "Superflip expected <= 20 moves, got ${superflipRes.moves.size}: ${superflipRes.moves}",
            superflipRes.moves.size <= 20,
        )

        // 2. Checkerboard: U2 D2 R2 L2 F2 B2
        val checkerboardMoves = Move.parseSequence("U2 D2 R2 L2 F2 B2")
        val checkerboard = CubieCube.solved().applyAll(checkerboardMoves)
        val checkRes = sharedSolver.solve(checkerboard, maxMoves = 21, timeBudgetMs = 500L).getOrThrow()
        assertTrue(checkerboard.applyAll(checkRes.moves).isSolved())
        assertTrue("Checkerboard expected <= 6 moves, got ${checkRes.moves.size}", checkRes.moves.size <= 6)
        println(
            "Checkerboard: ${checkRes.moves.size} moves in ${checkRes.solveTimeMs} ms -> " +
                checkRes.moves.joinToString(" "),
        )

        // 3. Cube-in-a-Cube
        val cubeInCubeMoves = Move.parseSequence("F L F U' R U F2 L2 U' L' B D' B' L2 U")
        val cubeInCube = CubieCube.solved().applyAll(cubeInCubeMoves)
        val cicRes = sharedSolver.solve(cubeInCube, maxMoves = 21, timeBudgetMs = 500L).getOrThrow()
        assertTrue(cubeInCube.applyAll(cicRes.moves).isSolved())
        assertTrue("Cube-in-a-Cube expected <= 20 moves, got ${cicRes.moves.size}", cicRes.moves.size <= 20)
        println(
            "Cube-in-a-Cube: ${cicRes.moves.size} moves in ${cicRes.solveTimeMs} ms -> " +
                cicRes.moves.joinToString(" "),
        )
    }

    @Test
    fun `1000 random 25-move scrambles solve within 22 moves and p95 under 50ms`() = runBlocking {
        val rng = Random(20261224L)
        val count = 1_000
        val scrambles = Array(count) { generateScramble(rng, 25) }

        // JIT warm-up on a few solves so benchmark reflects steady-state latency
        for (i in 0 until 20) {
            val res = sharedSolver.solve(scrambles[i], maxMoves = 21, timeBudgetMs = 100L).getOrThrow()
            assertTrue(scrambles[i].applyAll(res.moves).isSolved())
        }

        val latenciesMs = DoubleArray(count)
        var maxMovesFound = 0
        var totalMoves = 0
        var failures = 0
        for (i in 0 until count) {
            val cube = scrambles[i]
            val t0 = System.nanoTime()
            val result = sharedSolver.solve(cube, maxMoves = 21, timeBudgetMs = 100L)
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
            latenciesMs[i] = elapsedMs
            if (result.isFailure) {
                failures++
                println("Scramble #$i FAILED in %.2f ms: %s".format(elapsedMs, result.exceptionOrNull()?.message))
                continue
            }
            val res = result.getOrThrow()

            assertTrue("Scramble #$i failed to solve: ${res.moves}", cube.applyAll(res.moves).isSolved())
            assertTrue(
                "Scramble #$i exceeded 22 moves: got ${res.moves.size}",
                res.moves.size <= 22,
            )
            assertEquals(res.phase1Moves + res.phase2Moves, res.moves.size)
            if (res.moves.size > maxMovesFound) maxMovesFound = res.moves.size
            totalMoves += res.moves.size
        }

        latenciesMs.sort()
        val p50 = latenciesMs[(count * 0.50).toInt()]
        val p95 = latenciesMs[(count * 0.95).toInt()]
        val maxMs = latenciesMs[count - 1]
        val solvedCount = count - failures
        val avgMoves = if (solvedCount > 0) totalMoves.toDouble() / solvedCount else 0.0
        println(
            "1,000 scrambles benchmark: solved=$solvedCount/$count, p50=%.2f ms, p95=%.2f ms, max=%.2f ms, avgMoves=%.2f, maxMoves=%d"
                .format(p50, p95, maxMs, avgMoves, maxMovesFound),
        )
        assertEquals("Expected all 1,000 scrambles to solve", 0, failures)
        assertTrue("Expected p95 < 50 ms on JVM, got %.2f ms".format(p95), p95 < 50.0)
    }

    @Test
    fun `table cache binary round-trip and corruption recovery`() = runBlocking {
        val store = InMemoryTableCacheStore()
        val solver1 = Min2PhaseCubeSolver(dispatcher = Dispatchers.Default, cacheStore = store)
        solver1.warmUp()
        val status1 = solver1.status.value as SolverStatus.Ready
        assertFalse(status1.loadedFromCache)
        val validBytes = requireNotNull(store.data)

        val testCube = generateScramble(Random(999L), 25)
        val sol1 = solver1.solve(testCube, maxMoves = 21, timeBudgetMs = 200L).getOrThrow()
        assertTrue(testCube.applyAll(sol1.moves).isSolved())

        // Valid cache hit
        val solver2 = Min2PhaseCubeSolver(dispatcher = Dispatchers.Default, cacheStore = store)
        solver2.warmUp()
        val status2 = solver2.status.value as SolverStatus.Ready
        assertTrue("Second solver must load from cache", status2.loadedFromCache)
        println("Cache hit load time: ${status2.initTimeMs} ms")
        val sol2 = solver2.solve(testCube, maxMoves = 21, timeBudgetMs = 200L).getOrThrow()
        assertEquals(sol1.moves, sol2.moves)

        // Test all 4 corruption modes: magic, version, length, CRC32
        val corruptCases = listOf(
            "bad magic" to validBytes.copyOf().also { it[0] = 'X'.code.toByte() },
            "bad version" to validBytes.copyOf().also {
                ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN).putInt(4, SolverTables.SCHEMA_VERSION + 1)
            },
            "truncated length" to validBytes.copyOf(validBytes.size - 17),
            "bad CRC32" to validBytes.copyOf().also {
                it[validBytes.size - 1] = (it[validBytes.size - 1].toInt() xor 0xFF).toByte()
            },
        )
        for ((label, corruptBytes) in corruptCases) {
            val corruptStore = InMemoryTableCacheStore(corruptBytes)
            val recovered = Min2PhaseCubeSolver(dispatcher = Dispatchers.Default, cacheStore = corruptStore)
            recovered.warmUp()
            val status = recovered.status.value as SolverStatus.Ready
            assertFalse("$label should fall back to regeneration", status.loadedFromCache)
            assertEquals("$label should clear corrupt cache", 1, corruptStore.clearCount.get())
            assertEquals("$label should write regenerated cache", 1, corruptStore.writeCount.get())
            val sol = recovered.solve(testCube, maxMoves = 21, timeBudgetMs = 200L).getOrThrow()
            assertTrue("$label recovered solver failed", testCube.applyAll(sol.moves).isSolved())
        }
    }

    @Test
    fun `concurrent warmUp initializes tables only once`() = runBlocking {
        val store = InMemoryTableCacheStore()
        val solver = Min2PhaseCubeSolver(dispatcher = Dispatchers.Default, cacheStore = store)
        val jobs = (0 until 8).map {
            async(Dispatchers.Default) {
                solver.warmUp()
            }
        }
        jobs.awaitAll()
        assertEquals("initMutex should ensure single read/init", 1, store.readCount.get())
        assertEquals("initMutex should ensure single write", 1, store.writeCount.get())
        assertTrue(solver.status.value is SolverStatus.Ready)
    }

    @Test
    fun `mid-search coroutine cancellation throws CancellationException and preserves solver state`() = runBlocking {
        // Superflip with tight target triggers sustained IDA* node checks across axes
        val hardCube = CubieCube(
            cp = IntArray(8) { it },
            co = IntArray(8),
            ep = IntArray(12) { it },
            eo = IntArray(12) { 1 },
        )
        var cancelledObserved = false
        val job = launch(Dispatchers.Default) {
            // Request an impossible target (<= 10 moves for Superflip, optimal is 20)
            // so the search runs continuously until canceled.
            try {
                repeat(100) {
                    sharedSolver.solve(hardCube, maxMoves = 10, timeBudgetMs = 10_000L)
                }
            } catch (ce: CancellationException) {
                cancelledObserved = true
                throw ce
            }
        }
        delay(25L)
        val cancelStart = System.nanoTime()
        job.cancel()
        job.join()
        val cancelLatencyMs = (System.nanoTime() - cancelStart) / 1_000_000.0
        assertTrue("Expected CancellationException inside solve job", cancelledObserved)
        assertTrue("Expected prompt cancellation, took %.1f ms".format(cancelLatencyMs), cancelLatencyMs < 500.0)
        println("Mid-search cancellation latency: %.2f ms".format(cancelLatencyMs))

        // Solver must remain Ready and healthy for subsequent solves
        assertTrue(sharedSolver.status.value is SolverStatus.Ready)
        val followUp = generateScramble(Random(12345L), 25)
        val res = sharedSolver.solve(followUp, maxMoves = 21, timeBudgetMs = 200L).getOrThrow()
        assertTrue(followUp.applyAll(res.moves).isSolved())
    }

    private fun generateScramble(rng: Random, length: Int): CubieCube {
        var cube = CubieCube.solved()
        var lastAxis = -1
        var prevAxis = -1
        var count = 0
        while (count < length) {
            val moveIdx = rng.nextInt(18)
            val axis = moveIdx / 3
            if (axis == lastAxis) continue
            if (axis == prevAxis && (lastAxis - axis == 3 || axis - lastAxis == 3)) continue
            cube = cube.apply(Move.ALL_18[moveIdx])
            prevAxis = lastAxis
            lastAxis = axis
            count++
        }
        return cube
    }
}
