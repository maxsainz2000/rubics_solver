package com.offlinecube.solver

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.offlinecube.solver.navigation.CubeSolverNavHost
import com.offlinecube.solver.ui.theme.CubeSolverTheme

/**
 * Single-activity Compose host configured for dark edge-to-edge rendering and predictive back.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val container = (application as SolverApp).container
        setContent {
            CubeSolverTheme {
                CubeSolverNavHost(container = container)
            }
        }
    }
}
