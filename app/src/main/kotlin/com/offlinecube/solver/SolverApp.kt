package com.offlinecube.solver

import android.app.Application
import com.offlinecube.solver.di.AppContainer

/**
 * Application entry point initializing the offline [AppContainer] and kicking off
 * background solver table warm-up immediately at process start.
 */
class SolverApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.warmUpSolver()
    }
}
