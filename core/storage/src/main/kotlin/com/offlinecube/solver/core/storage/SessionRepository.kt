package com.offlinecube.solver.core.storage

import kotlinx.coroutines.flow.Flow

/**
 * Offline persistence contract for the active cube session and user preferences.
 */
interface SessionRepository {
    /** Emits the persisted session snapshot whenever any stored preference changes. */
    val sessionFlow: Flow<CubeSessionSnapshot>

    /** Reads the latest persisted snapshot once. */
    suspend fun readSnapshot(): CubeSessionSnapshot

    /** Schedules a debounced persistence write (300 ms by default) on the IO dispatcher. */
    fun scheduleSave(snapshot: CubeSessionSnapshot)

    /** Cancels any pending debounced write and persists [snapshot] immediately. */
    suspend fun saveImmediate(snapshot: CubeSessionSnapshot)

    /** Clears the saved solution and resets `currentStep` while preserving cube and preferences. */
    suspend fun clearSolution()
}
