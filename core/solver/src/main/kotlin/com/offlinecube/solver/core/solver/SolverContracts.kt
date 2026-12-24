package com.offlinecube.solver.core.solver

import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.Move
import kotlinx.coroutines.flow.StateFlow

sealed interface SolverStatus {
    data object Idle : SolverStatus
    data class Initializing(val progress: Float = 0f) : SolverStatus
    data class Ready(val initTimeMs: Long, val loadedFromCache: Boolean) : SolverStatus
    data class Failed(val reason: String) : SolverStatus
}

data class SolveResult(
    val moves: List<Move>,
    val solveTimeMs: Long,
    val phase1Moves: Int,
    val phase2Moves: Int,
)

interface TableCacheStore {
    suspend fun read(): ByteArray?
    suspend fun write(bytes: ByteArray)
    suspend fun clear()
}

interface CubeSolver {
    val status: StateFlow<SolverStatus>
    suspend fun warmUp()
    suspend fun solve(
        cubieCube: CubieCube,
        maxMoves: Int = 21,
        timeBudgetMs: Long = 100L,
    ): Result<SolveResult>
}
