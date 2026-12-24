package com.offlinecube.solver.feature.solve

import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.DemoScrambler
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.core.cube.TurnAmount
import com.offlinecube.solver.core.gl.ProjectedArrowBadge
import com.offlinecube.solver.core.solver.CubeSolver
import com.offlinecube.solver.core.solver.SolveResult
import com.offlinecube.solver.core.solver.SolverStatus
import com.offlinecube.solver.core.storage.CubeSessionSnapshot
import com.offlinecube.solver.core.storage.SessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SolveViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun solvePrecomputesStepStatesAndEndsSolved() = runTest(testDispatcher) {
        val scramble = listOf(
            Move(FaceId.R, TurnAmount.CW_90),
            Move(FaceId.U, TurnAmount.HALF_180),
            Move(FaceId.F, TurnAmount.CCW_90),
        )
        val scrambledCubie = CubieCube.solved().applyAll(scramble)
        val solution = scramble.reversed().map { it.inverse }

        val fakeSolver = FakeCubeSolver { Result.success(SolveResult(solution, 14L, 2, 1)) }
        val repo = FakeSessionRepository()

        val vm = SolveViewModel(
            initialCube = scrambledCubie.toFaceletCube(),
            cubeSolver = fakeSolver,
            sessionRepository = repo,
        )
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(1, fakeSolver.solveCallCount)
        assertFalse(state.isSolving)
        assertFalse(state.isSolved)
        assertNull(state.errorMessage)
        assertEquals(14L, state.solveTimeMs)
        assertEquals(solution, state.moves)
        assertEquals(solution.size + 1, state.stepStates.size)
        assertEquals(scrambledCubie, state.stepStates.first())
        assertTrue(state.stepStates.last().isSolved())
        assertEquals(0, state.currentStep)
        assertEquals(solution.first(), state.activeMove)
        assertEquals(scrambledCubie.toFaceletCube().toKociembaString(), state.currentFaceletCube.toKociembaString())
    }

    @Test
    fun nextPreviousAndReplayUpdateStepsAndEffects() = runTest(testDispatcher) {
        val scramble = listOf(
            Move(FaceId.R, TurnAmount.CW_90),
            Move(FaceId.U, TurnAmount.CW_90),
            Move(FaceId.F, TurnAmount.HALF_180),
        )
        val scrambledCubie = CubieCube.solved().applyAll(scramble)
        val solution = scramble.reversed().map { it.inverse }

        val vm = SolveViewModel(
            initialCube = scrambledCubie.toFaceletCube(),
            cubeSolver = FakeCubeSolver { Result.success(SolveResult(solution, 9L, 2, 1)) },
            sessionRepository = FakeSessionRepository(),
        )
        val effects = collectEffects(vm)
        advanceUntilIdle()
        effects.clear()

        // Step 0 -> 1
        vm.onIntent(SolveIntent.NextStep)
        runCurrent()
        assertTrue(vm.uiState.value.isAnimatingTurn)
        assertEquals(
            SolveEffect.AnimateMove(solution[0], 1.0f, 1),
            effects.single(),
        )
        // Ignored while already animating
        vm.onIntent(SolveIntent.NextStep)
        assertEquals(1, effects.size)

        vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
        runCurrent()
        assertFalse(vm.uiState.value.isAnimatingTurn)
        assertEquals(1, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isSolved)
        assertEquals(SolveEffect.OrbitToFace(solution[1].face), effects.last())

        // Replay current move (step 1) stays at step 1
        effects.clear()
        vm.onIntent(SolveIntent.ReplayCurrentMove)
        runCurrent()
        assertTrue(vm.uiState.value.isAnimatingTurn)
        assertTrue(effects.contains(SolveEffect.AnimateMove(solution[1], 1.0f, 1)))
        vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
        runCurrent()
        assertEquals(1, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isAnimatingTurn)

        // Previous step: 1 -> 0 using inverse move
        effects.clear()
        vm.onIntent(SolveIntent.PreviousStep)
        runCurrent()
        assertTrue(vm.uiState.value.isAnimatingTurn)
        assertTrue(effects.contains(SolveEffect.AnimateMove(solution[0].inverse, 1.0f, 0)))
        vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
        runCurrent()
        assertEquals(0, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isSolved)

        // Advance all the way to solved
        repeat(solution.size) {
            vm.onIntent(SolveIntent.NextStep)
            runCurrent()
            vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
            runCurrent()
        }
        assertEquals(solution.size, vm.uiState.value.currentStep)
        assertTrue(vm.uiState.value.isSolved)
        assertNull(vm.uiState.value.activeMove)

        // Duplicate completion callback is ignored safely
        vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
        assertEquals(solution.size, vm.uiState.value.currentStep)

        // Replay from solved end replays moves.last() from moves.size - 1
        effects.clear()
        vm.onIntent(SolveIntent.ReplayCurrentMove)
        runCurrent()
        val lastIdx = solution.size - 1
        assertEquals(lastIdx, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isSolved)
        assertTrue(vm.uiState.value.isAnimatingTurn)
        assertTrue(effects.contains(SolveEffect.AnimateMove(solution.last(), 1.0f, lastIdx)))
        vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
        runCurrent()
        assertEquals(lastIdx, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isAnimatingTurn)
    }

    @Test
    fun scrubToStepJumpsInstantlyAndClampsOutOfRange() = runTest(testDispatcher) {
        val solution = DemoScrambler.generate(length = 8, seed = 42L)
        val scrambledCubie = CubieCube.solved().applyAll(solution.reversed().map { it.inverse })
        val repo = FakeSessionRepository()

        val vm = SolveViewModel(
            initialCube = scrambledCubie.toFaceletCube(),
            cubeSolver = FakeCubeSolver { Result.success(SolveResult(solution, 5L, 4, 4)) },
            sessionRepository = repo,
        )
        advanceUntilIdle()

        vm.onIntent(SolveIntent.ScrubToStep(5))
        runCurrent()
        assertEquals(5, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isSolved)
        assertFalse(vm.uiState.value.isAnimatingTurn)
        assertEquals(5, repo.lastScheduled?.currentStep)

        // Clamp negative to 0
        vm.onIntent(SolveIntent.ScrubToStep(-10))
        runCurrent()
        assertEquals(0, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isSolved)

        // Clamp beyond end to moves.size (solved)
        vm.onIntent(SolveIntent.ScrubToStep(999))
        runCurrent()
        assertEquals(solution.size, vm.uiState.value.currentStep)
        assertTrue(vm.uiState.value.isSolved)
        assertEquals(solution.size, repo.lastScheduled?.currentStep)
    }

    @Test
    fun togglePlayPauseAutoAdvancesAndStopsAtSolvedOrPause() = runTest(testDispatcher) {
        val solution = listOf(
            Move(FaceId.U, TurnAmount.CW_90),
            Move(FaceId.R, TurnAmount.CW_90),
            Move(FaceId.F, TurnAmount.CW_90),
        )
        val scrambledCubie = CubieCube.solved().applyAll(solution.reversed().map { it.inverse })

        val vm = SolveViewModel(
            initialCube = scrambledCubie.toFaceletCube(),
            cubeSolver = FakeCubeSolver { Result.success(SolveResult(solution, 4L, 2, 1)) },
            sessionRepository = FakeSessionRepository(),
        )
        advanceUntilIdle()

        // Start autoplay
        vm.onIntent(SolveIntent.TogglePlayPause)
        runCurrent()
        assertTrue(vm.uiState.value.isPlaying)
        assertTrue(vm.uiState.value.isAnimatingTurn)
        assertEquals(0, vm.uiState.value.currentStep)

        // Complete step 0 -> beat pause -> auto-triggers step 1
        vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
        runCurrent()
        assertEquals(1, vm.uiState.value.currentStep)
        assertTrue(vm.uiState.value.isPlaying)
        assertFalse(vm.uiState.value.isAnimatingTurn)

        // Pause during beat delay
        vm.onIntent(SolveIntent.TogglePlayPause)
        runCurrent()
        assertFalse(vm.uiState.value.isPlaying)
        advanceTimeBy(1000L)
        runCurrent()
        assertFalse(vm.uiState.value.isAnimatingTurn)
        assertEquals(1, vm.uiState.value.currentStep)

        // Resume autoplay and let it finish to solved state
        vm.onIntent(SolveIntent.TogglePlayPause)
        runCurrent()
        assertTrue(vm.uiState.value.isPlaying)
        assertTrue(vm.uiState.value.isAnimatingTurn)

        // Finish step 1 -> step 2
        vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
        advanceTimeBy(SolveViewModel.AUTO_PLAY_BEAT_PAUSE_MS + 10L)
        runCurrent()
        assertEquals(2, vm.uiState.value.currentStep)
        assertTrue(vm.uiState.value.isAnimatingTurn)

        // Finish step 2 -> step 3 (solved) stops autoplay automatically
        vm.onIntent(SolveIntent.OnTurnAnimationCompleted)
        runCurrent()
        assertEquals(3, vm.uiState.value.currentStep)
        assertTrue(vm.uiState.value.isSolved)
        assertFalse(vm.uiState.value.isPlaying)
        assertFalse(vm.uiState.value.isAnimatingTurn)
    }

    @Test
    fun playbackSpeedClampsAndCaptionsPersist() = runTest(testDispatcher) {
        val repo = FakeSessionRepository()
        val vm = SolveViewModel(
            initialCube = FaceletCube.solved(),
            cubeSolver = FakeCubeSolver(),
            sessionRepository = repo,
        )
        advanceUntilIdle()

        vm.onIntent(SolveIntent.SetPlaybackSpeed(5.0f))
        assertEquals(2.0f, vm.uiState.value.playbackSpeed, 1e-5f)
        assertEquals(2.0f, repo.lastScheduled?.playbackSpeed ?: -1f, 1e-5f)

        vm.onIntent(SolveIntent.SetPlaybackSpeed(0.1f))
        assertEquals(0.5f, vm.uiState.value.playbackSpeed, 1e-5f)
        assertEquals(0.5f, repo.lastScheduled?.playbackSpeed ?: -1f, 1e-5f)

        vm.onIntent(SolveIntent.SetPlaybackSpeed(Float.NaN))
        assertEquals(1.0f, vm.uiState.value.playbackSpeed, 1e-5f)

        assertTrue(vm.uiState.value.showMoveCaptions)
        vm.onIntent(SolveIntent.ToggleMoveCaptions)
        assertFalse(vm.uiState.value.showMoveCaptions)
        assertFalse(repo.lastScheduled?.showMoveCaptions ?: true)
    }

    @Test
    fun sessionRestoreRestoresExactStepWithoutReSolving() = runTest(testDispatcher) {
        val solution = DemoScrambler.generate(length = 8, seed = 99L)
        val scrambledCubie = CubieCube.solved().applyAll(solution.reversed().map { it.inverse })
        val customAnchor = OrientationAnchor(top = FaceId.D, front = FaceId.R)
        val savedSnapshot = CubeSessionSnapshot(
            faceletCube = scrambledCubie.toFaceletCube(),
            solutionMoves = solution,
            currentStep = 5,
            anchor = customAnchor,
            paletteId = ColorPalette.ColorblindSafe.id,
            visualStyle = CubeVisualStyle.STICKERLESS,
            showMoveCaptions = false,
            playbackSpeed = 1.5f,
        )
        val fakeSolver = FakeCubeSolver()
        val repo = FakeSessionRepository(initialSnapshot = savedSnapshot)

        val vm = SolveViewModel(
            initialCube = null,
            cubeSolver = fakeSolver,
            sessionRepository = repo,
        )
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(0, fakeSolver.solveCallCount)
        assertEquals(5, state.currentStep)
        assertEquals(solution, state.moves)
        assertEquals(solution.size + 1, state.stepStates.size)
        assertTrue(state.stepStates.last().isSolved())
        assertEquals(customAnchor, state.anchor)
        assertEquals(ColorPalette.ColorblindSafe, state.palette)
        assertEquals(CubeVisualStyle.STICKERLESS, state.visualStyle)
        assertFalse(state.showMoveCaptions)
        assertEquals(1.5f, state.playbackSpeed, 1e-5f)
        assertEquals(solution[5], state.activeMove)
    }

    @Test
    fun alreadySolvedCubeSetsIsSolvedWithZeroMoves() = runTest(testDispatcher) {
        val fakeSolver = FakeCubeSolver()
        val vm = SolveViewModel(
            initialCube = FaceletCube.solved(),
            cubeSolver = fakeSolver,
            sessionRepository = FakeSessionRepository(),
        )
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(0, fakeSolver.solveCallCount)
        assertTrue(state.isSolved)
        assertFalse(state.isSolving)
        assertTrue(state.moves.isEmpty())
        assertEquals(1, state.stepStates.size)
        assertTrue(state.stepStates.first().isSolved())
        assertNull(state.activeMove)
    }

    @Test
    fun solverFailureSurfacesErrorMessageAndRetryRecovers() = runTest(testDispatcher) {
        val scramble = listOf(Move(FaceId.R, TurnAmount.CW_90))
        val scrambled = CubieCube.solved().applyAll(scramble)
        var shouldFail = true
        val fakeSolver = FakeCubeSolver {
            if (shouldFail) {
                Result.failure(IllegalStateException("Solver timed out"))
            } else {
                Result.success(SolveResult(listOf(Move(FaceId.R, TurnAmount.CCW_90)), 7L, 1, 0))
            }
        }

        val vm = SolveViewModel(
            initialCube = scrambled.toFaceletCube(),
            cubeSolver = fakeSolver,
            sessionRepository = FakeSessionRepository(),
        )
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSolving)
        assertEquals("Solver timed out", vm.uiState.value.errorMessage)

        shouldFail = false
        vm.retrySolve()
        advanceUntilIdle()

        assertNull(vm.uiState.value.errorMessage)
        assertEquals(1, vm.uiState.value.moves.size)
        assertTrue(vm.uiState.value.stepStates.last().isSolved())
    }

    @Test
    fun newRandomDemoAndEditCubeWorkAsExpected() = runTest(testDispatcher) {
        val solution = listOf(Move(FaceId.U, TurnAmount.CW_90))
        val repo = FakeSessionRepository()
        val fakeSolver = FakeCubeSolver {
            Result.success(SolveResult(solution, 3L, 1, 0))
        }
        val vm = SolveViewModel(
            initialCube = FaceletCube.solved(),
            cubeSolver = fakeSolver,
            sessionRepository = repo,
        )
        val effects = collectEffects(vm)
        advanceUntilIdle()

        vm.onIntent(SolveIntent.NewRandomDemo)
        advanceUntilIdle()
        assertEquals(1, fakeSolver.solveCallCount)
        assertEquals(solution, vm.uiState.value.moves)
        assertEquals(0, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isSolved)

        vm.onIntent(SolveIntent.EditCube)
        advanceUntilIdle()
        assertTrue(repo.clearSolutionCalled)
        assertTrue(
            "Expected NavigateToEdit in $effects",
            effects.contains(SolveEffect.NavigateToEdit),
        )
    }

    @Test
    fun cameraLabelAndDoubleTurnBadgeFilterProperly() = runTest(testDispatcher) {
        val solution = listOf(
            Move(FaceId.R, TurnAmount.HALF_180),
            Move(FaceId.U, TurnAmount.CW_90),
        )
        val scrambled = CubieCube.solved().applyAll(solution.reversed().map { it.inverse })
        val vm = SolveViewModel(
            initialCube = scrambled.toFaceletCube(),
            cubeSolver = FakeCubeSolver { Result.success(SolveResult(solution, 2L, 1, 1)) },
            sessionRepository = FakeSessionRepository(),
        )
        advanceUntilIdle()

        vm.onIntent(SolveIntent.OnCameraViewLabelChanged("Back"))
        assertEquals("Back", vm.uiState.value.cameraViewLabel)

        val projected = ProjectedArrowBadge("×2 · 180°", 320f, 480f, visible = true)
        vm.onIntent(SolveIntent.OnDoubleTurnBadgeProjected(projected))
        assertNotNull(vm.uiState.value.doubleTurnBadge)
        assertEquals("×2 · 180°", vm.uiState.value.doubleTurnBadge?.text)

        // Move to 90° step -> badge must be suppressed
        vm.onIntent(SolveIntent.ScrubToStep(1))
        vm.onIntent(SolveIntent.OnDoubleTurnBadgeProjected(projected))
        assertNull(vm.uiState.value.doubleTurnBadge)
    }

    private fun TestScope.collectEffects(vm: SolveViewModel): MutableList<SolveEffect> {
        val collected = mutableListOf<SolveEffect>()
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            vm.effects.collect { collected.add(it) }
        }
        return collected
    }

    private class FakeCubeSolver(
        private val onSolve: (CubieCube) -> Result<SolveResult> = {
            Result.success(SolveResult(emptyList(), 0L, 0, 0))
        },
    ) : CubeSolver {
        private val _status = MutableStateFlow<SolverStatus>(SolverStatus.Ready(10L, false))
        override val status: StateFlow<SolverStatus> = _status.asStateFlow()
        var solveCallCount: Int = 0
            private set

        override suspend fun warmUp() {
            _status.value = SolverStatus.Ready(10L, false)
        }

        override suspend fun solve(
            cubieCube: CubieCube,
            maxMoves: Int,
            timeBudgetMs: Long,
        ): Result<SolveResult> {
            solveCallCount++
            return onSolve(cubieCube)
        }
    }

    private class FakeSessionRepository(
        initialSnapshot: CubeSessionSnapshot = CubeSessionSnapshot(),
    ) : SessionRepository {
        private val flow = MutableStateFlow(initialSnapshot)
        override val sessionFlow: Flow<CubeSessionSnapshot> = flow
        var lastScheduled: CubeSessionSnapshot? = null
            private set
        var clearSolutionCalled: Boolean = false
            private set

        override suspend fun readSnapshot(): CubeSessionSnapshot = flow.value

        override fun scheduleSave(snapshot: CubeSessionSnapshot) {
            lastScheduled = snapshot
            flow.value = snapshot
        }

        override suspend fun saveImmediate(snapshot: CubeSessionSnapshot) {
            lastScheduled = snapshot
            flow.value = snapshot
        }

        override suspend fun clearSolution() {
            clearSolutionCalled = true
            flow.value = flow.value.copy(solutionMoves = emptyList(), currentStep = 0)
        }
    }
}
