package com.offlinecube.solver.core.solver

import com.offlinecube.solver.core.cube.CubieCube
import java.util.ArrayDeque
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Pure-Kotlin Kociemba two-phase (`min2phase`) solver implementing [CubeSolver].
 *
 * - Thread-safe lazy initialization guarded by [initMutex].
 * - Optional binary disk caching via [cacheStore] with header magic `"M2P1"`, schema version,
 *   length check, and CRC32 validation; corrupt or stale caches are cleared and regenerated.
 * - Zero-allocation IDA* hot loop via pooled [SearchSession] buffers.
 * - Cooperative coroutine cancellation checked every 1,024 search nodes.
 */
class Min2PhaseCubeSolver(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val cacheStore: TableCacheStore? = null,
) : CubeSolver {

    private val _status = MutableStateFlow<SolverStatus>(SolverStatus.Idle)
    override val status: StateFlow<SolverStatus> = _status.asStateFlow()

    private val initMutex = Mutex()
    @Volatile
    private var tables: SolverTables? = null

    private val sessionPoolLock = Any()
    private val sessionPool = ArrayDeque<SearchSession>()

    override suspend fun warmUp() {
        ensureInitialized()
    }

    override suspend fun solve(
        cubieCube: CubieCube,
        maxMoves: Int,
        timeBudgetMs: Long,
    ): Result<SolveResult> {
        // Fast path: solved cube requires zero moves (no table wait needed if already warm or cold)
        if (cubieCube.isSolved()) {
            return Result.success(
                SolveResult(
                    moves = emptyList(),
                    solveTimeMs = 0L,
                    phase1Moves = 0,
                    phase2Moves = 0,
                ),
            )
        }

        val readyTables = try {
            ensureInitialized()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return Result.failure(t)
        }

        return withContext(dispatcher) {
            val ctx = currentCoroutineContext()
            ctx.ensureActive()
            val session = acquireSession(readyTables)
            try {
                val result = session.solve(
                    cubieCube = cubieCube,
                    maxMoves = maxMoves,
                    timeBudgetMs = timeBudgetMs,
                    coroutineContext = ctx,
                )
                if (result != null) {
                    Result.success(result)
                } else {
                    Result.failure(
                        IllegalStateException(
                            "Solver exceeded time budget (${timeBudgetMs} ms) without finding a solution",
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                releaseSession(session)
            }
        }
    }

    private suspend fun ensureInitialized(): SolverTables {
        tables?.let { return it }
        return initMutex.withLock {
            tables?.let { return@withLock it }
            withContext(dispatcher) {
                val startNanos = System.nanoTime()
                _status.value = SolverStatus.Initializing(progress = 0f)
                try {
                    // Attempt binary cache load first
                    val cachedBytes = try {
                        cacheStore?.read()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }

                    if (cachedBytes != null) {
                        val loaded = SolverTables.deserialize(cachedBytes)
                        if (loaded != null) {
                            tables = loaded
                            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
                            _status.value = SolverStatus.Ready(
                                initTimeMs = elapsedMs,
                                loadedFromCache = true,
                            )
                            return@withContext loaded
                        } else {
                            // Corrupt, truncated, wrong magic, or outdated schema version -> clear & regenerate
                            try {
                                cacheStore?.clear()
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                // Best-effort clear; proceed with pure-Kotlin table generation
                            }
                        }
                    }

                    val generated = SolverTables.generate { progress ->
                        _status.value = SolverStatus.Initializing(progress = progress)
                    }
                    tables = generated
                    val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
                    _status.value = SolverStatus.Ready(
                        initTimeMs = elapsedMs,
                        loadedFromCache = false,
                    )

                    // Persist newly generated tables safely without failing solver readiness on write errors
                    if (cacheStore != null) {
                        try {
                            cacheStore.write(generated.serialize())
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            // Cache write failure should not prevent solving in memory
                        }
                    }

                    generated
                } catch (ce: CancellationException) {
                    if (tables == null) {
                        _status.value = SolverStatus.Idle
                    }
                    throw ce
                } catch (t: Throwable) {
                    _status.value = SolverStatus.Failed(reason = t.message ?: t::class.simpleName.orEmpty())
                    throw t
                }
            }
        }
    }

    private fun acquireSession(readyTables: SolverTables): SearchSession =
        synchronized(sessionPoolLock) {
            if (sessionPool.isEmpty()) SearchSession(readyTables) else sessionPool.removeFirst()
        }

    private fun releaseSession(session: SearchSession) {
        synchronized(sessionPoolLock) {
            if (sessionPool.size < 4) {
                sessionPool.addFirst(session)
            }
        }
    }
}
