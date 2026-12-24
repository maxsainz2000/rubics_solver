package com.offlinecube.solver.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.solver.CubeSolver
import com.offlinecube.solver.core.solver.Min2PhaseCubeSolver
import com.offlinecube.solver.core.solver.SolverStatus
import com.offlinecube.solver.core.storage.DataStoreSessionRepository
import com.offlinecube.solver.core.storage.FileTableCacheStore
import com.offlinecube.solver.core.storage.SessionRepository
import com.offlinecube.solver.core.storage.cubeSessionDataStore
import com.offlinecube.solver.feature.camera.CameraCubeInputSource
import com.offlinecube.solver.feature.input.CubeInputSourceRegistry
import com.offlinecube.solver.feature.input.InputViewModel
import com.offlinecube.solver.feature.solve.SolveViewModel
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Manual application-scoped dependency graph wiring all offline modules (M1–M6):
 * `:core:cube`, `:core:solver`, `:core:storage`, `:core:gl-renderer`,
 * `:feature:input`, `:feature:solve`, and `:feature:camera`.
 */
class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val tableCacheStore: FileTableCacheStore = FileTableCacheStore(
        file = File(appContext.filesDir, TABLE_CACHE_FILE_NAME),
    )

    val cubeSolver: CubeSolver = Min2PhaseCubeSolver(
        dispatcher = Dispatchers.Default,
        cacheStore = tableCacheStore,
    )

    val sessionRepository: SessionRepository = DataStoreSessionRepository(
        dataStore = appContext.cubeSessionDataStore,
    )

    val inputSourceRegistry: CubeInputSourceRegistry = CubeInputSourceRegistry(
        sources = listOf(CameraCubeInputSource()),
    )

    val solverReadyFlow: StateFlow<Boolean> = cubeSolver.status
        .map { status -> status is SolverStatus.Ready }
        .stateIn(
            scope = applicationScope,
            started = SharingStarted.Eagerly,
            initialValue = false,
        )

    fun warmUpSolver() {
        applicationScope.launch {
            cubeSolver.warmUp()
        }
    }

    fun inputViewModelFactory(): ViewModelProvider.Factory =
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(InputViewModel::class.java)) {
                    "Unexpected ViewModel class: ${modelClass.name}"
                }
                return InputViewModel(
                    sessionRepository = sessionRepository,
                    inputSourceRegistry = inputSourceRegistry,
                    solverStatusFlow = solverReadyFlow,
                ) as T
            }
        }

    fun solveViewModelFactory(initialCube: FaceletCube?): ViewModelProvider.Factory =
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(SolveViewModel::class.java)) {
                    "Unexpected ViewModel class: ${modelClass.name}"
                }
                return SolveViewModel(
                    initialCube = initialCube,
                    cubeSolver = cubeSolver,
                    sessionRepository = sessionRepository,
                ) as T
            }
        }

    companion object {
        const val TABLE_CACHE_FILE_NAME: String = "min2phase_tables_v1.bin"
    }
}
