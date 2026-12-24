package com.offlinecube.solver.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.di.AppContainer
import com.offlinecube.solver.feature.input.CubeDraftResult
import com.offlinecube.solver.feature.input.InputIntent
import com.offlinecube.solver.feature.input.InputScreen
import com.offlinecube.solver.feature.input.InputViewModel
import com.offlinecube.solver.feature.solve.SolveIntent
import com.offlinecube.solver.feature.solve.SolveScreen
import com.offlinecube.solver.feature.solve.SolveViewModel
import com.offlinecube.solver.ui.theme.CubeThemeColors
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Type-safe route templates and builders for single-activity Compose Navigation.
 */
object AppRoutes {
    const val INPUT: String = "input"
    const val ARG_SESSION_KEY: String = "sessionKey"
    const val SOLVE: String = "solve/{$ARG_SESSION_KEY}"
    const val ARG_SOURCE_ID: String = "sourceId"
    const val CAPTURE: String = "capture/{$ARG_SOURCE_ID}"

    /** Special session key indicating `SolveScreen` should restore from persisted storage. */
    const val RESTORE_SESSION_KEY: Long = 0L

    fun solveRoute(sessionKey: Long): String = "solve/$sessionKey"

    fun captureRoute(sourceId: String): String = "capture/${URLEncoder.encode(sourceId, UTF8)}"

    fun decodeSourceId(encoded: String): String = URLDecoder.decode(encoded, UTF8)

    private const val UTF8: String = "UTF-8"
}

/**
 * Root navigation graph implementing Blueprint Section 6.1:
 * - Restores persisted session before rendering the first screen (no flash).
 * - Starts on `solve/0` when an active saved solution exists, otherwise `input`.
 * - Passes submitted [FaceletCube] values into a fresh [SolveViewModel] per session key.
 * - Hosts registered `CubeInputSource` plug-ins at `capture/{sourceId}` and delivers
 *   [CubeDraftResult] handoffs straight back into [InputViewModel].
 */
@Composable
fun CubeSolverNavHost(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    var startDestination by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(container) {
        val snapshot = container.sessionRepository.readSnapshot()
        startDestination = if (snapshot.hasActiveSolution) {
            AppRoutes.solveRoute(AppRoutes.RESTORE_SESSION_KEY)
        } else {
            AppRoutes.INPUT
        }
    }

    val resolvedStart = startDestination
    if (resolvedStart == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(CubeThemeColors.Background),
        )
        return
    }

    val navController = rememberNavController()
    val solveCubeHandoffs = remember { mutableStateMapOf<Long, FaceletCube>() }
    var nextSolveSessionKey by remember { mutableLongStateOf(1L) }
    var pendingDraft by remember { mutableStateOf<CubeDraftResult?>(null) }
    var currentAnchor by remember { mutableStateOf(OrientationAnchor()) }
    var currentPalette by remember { mutableStateOf(ColorPalette.Standard) }

    NavHost(
        navController = navController,
        startDestination = resolvedStart,
        modifier = modifier
            .fillMaxSize()
            .background(CubeThemeColors.Background),
    ) {
        composable(route = AppRoutes.INPUT) {
            val inputViewModel: InputViewModel = viewModel(
                factory = container.inputViewModelFactory(),
            )
            val inputState by inputViewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(inputState.anchor, inputState.palette) {
                currentAnchor = inputState.anchor
                currentPalette = inputState.palette
            }

            val draftToApply = pendingDraft
            LaunchedEffect(draftToApply, inputViewModel) {
                if (draftToApply != null) {
                    inputViewModel.onIntent(InputIntent.ApplyExternalDraft(draftToApply))
                    pendingDraft = null
                }
            }

            InputScreen(
                viewModel = inputViewModel,
                onNavigateToSolve = { cube ->
                    val sessionKey = nextSolveSessionKey++
                    solveCubeHandoffs[sessionKey] = cube
                    navController.navigate(AppRoutes.solveRoute(sessionKey)) {
                        popUpTo(AppRoutes.INPUT) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                onLaunchInputSource = { sourceId ->
                    if (container.inputSourceRegistry.findById(sourceId) != null) {
                        navController.navigate(AppRoutes.captureRoute(sourceId)) {
                            launchSingleTop = true
                        }
                    }
                },
            )
        }

        composable(
            route = AppRoutes.SOLVE,
            arguments = listOf(
                navArgument(AppRoutes.ARG_SESSION_KEY) {
                    type = NavType.LongType
                    defaultValue = AppRoutes.RESTORE_SESSION_KEY
                },
            ),
        ) { backStackEntry ->
            val sessionKey = backStackEntry.arguments?.getLong(AppRoutes.ARG_SESSION_KEY)
                ?: AppRoutes.RESTORE_SESSION_KEY
            val initialCube = if (sessionKey == AppRoutes.RESTORE_SESSION_KEY) {
                null
            } else {
                solveCubeHandoffs[sessionKey]
            }
            val solveViewModel: SolveViewModel = viewModel(
                key = "solve_$sessionKey",
                factory = container.solveViewModelFactory(initialCube),
            )

            BackHandler {
                solveViewModel.onIntent(SolveIntent.EditCube)
            }

            SolveScreen(
                viewModel = solveViewModel,
                onEditCube = {
                    solveCubeHandoffs.clear()
                    navController.navigate(AppRoutes.INPUT) {
                        popUpTo(navController.graph.id) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }

        composable(
            route = AppRoutes.CAPTURE,
            arguments = listOf(
                navArgument(AppRoutes.ARG_SOURCE_ID) {
                    type = NavType.StringType
                },
            ),
        ) { backStackEntry ->
            val encodedId = backStackEntry.arguments?.getString(AppRoutes.ARG_SOURCE_ID).orEmpty()
            val sourceId = AppRoutes.decodeSourceId(encodedId)
            val source = remember(sourceId, container) {
                container.inputSourceRegistry.findById(sourceId)
            }

            if (source == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CubeThemeColors.Background),
                )
                LaunchedEffect(Unit) {
                    if (navController.currentBackStackEntry?.destination?.route == AppRoutes.CAPTURE) {
                        navController.popBackStack()
                    }
                }
            } else {
                source.RenderCaptureScreen(
                    anchor = currentAnchor,
                    palette = currentPalette,
                    onResult = { draft ->
                        pendingDraft = draft
                        if (navController.currentBackStackEntry?.destination?.route == AppRoutes.CAPTURE) {
                            navController.popBackStack()
                        }
                    },
                    onCancel = {
                        if (navController.currentBackStackEntry?.destination?.route == AppRoutes.CAPTURE) {
                            navController.popBackStack()
                        }
                    },
                )
            }
        }
    }
}
