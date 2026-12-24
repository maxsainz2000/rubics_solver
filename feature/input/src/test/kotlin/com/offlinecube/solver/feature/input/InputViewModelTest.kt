package com.offlinecube.solver.feature.input

import androidx.compose.runtime.Composable
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeValidator
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.core.cube.TurnAmount
import com.offlinecube.solver.core.cube.ValidationIssue
import com.offlinecube.solver.core.cube.ValidationResult
import com.offlinecube.solver.core.storage.CubeSessionSnapshot
import com.offlinecube.solver.core.storage.SessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InputViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        repo: FakeSessionRepository = FakeSessionRepository(),
        registry: CubeInputSourceRegistry = CubeInputSourceRegistry(emptyList()),
        solverStatusFlow: MutableStateFlow<Boolean>? = null,
    ): InputViewModel = InputViewModel(
        sessionRepository = repo,
        inputSourceRegistry = registry,
        solverStatusFlow = solverStatusFlow,
    )

    @Test
    fun paintingStickerUpdatesCubeAndLiveColorCounts() = runTest {
        val repo = FakeSessionRepository()
        val vm = createViewModel(repo)
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.colorCounts[FaceId.F])
        assertEquals(1, vm.uiState.value.colorCounts[FaceId.U])

        vm.onIntent(InputIntent.SelectColor(FaceId.F))
        // Paint 3 unpainted stickers on the U face
        vm.onIntent(InputIntent.PaintSticker(0))
        vm.onIntent(InputIntent.PaintSticker(1))
        vm.onIntent(InputIntent.PaintSticker(2))

        val state = vm.uiState.value
        assertEquals(FaceId.F, state.cube[0])
        assertEquals(FaceId.F, state.cube[1])
        assertEquals(FaceId.F, state.cube[2])
        assertEquals(4, state.colorCounts[FaceId.F])
        assertEquals(1, state.colorCounts[FaceId.U])

        // Paint remaining stickers up to 9/9 and verify over-count (10/9)
        listOf(3, 5, 6, 7, 8).forEach { vm.onIntent(InputIntent.PaintSticker(it)) }
        assertEquals(9, vm.uiState.value.colorCounts[FaceId.F])
        vm.onIntent(InputIntent.PaintSticker(9))
        assertEquals(10, vm.uiState.value.colorCounts[FaceId.F])
    }

    @Test
    fun lockedCentersRejectTapsUntilUnlocked() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onIntent(InputIntent.SelectColor(FaceId.R))
        assertTrue(vm.uiState.value.centersLocked)

        for (centerIdx in FaceId.CENTER_INDICES) {
            val original = vm.uiState.value.cube[centerIdx]
            vm.onIntent(InputIntent.PaintSticker(centerIdx))
            assertEquals("Locked center $centerIdx must not change", original, vm.uiState.value.cube[centerIdx])
        }

        // Unlock centers and verify center tap is now applied
        vm.onIntent(InputIntent.SetCentersLocked(false))
        vm.onIntent(InputIntent.PaintSticker(4))
        assertEquals(FaceId.R, vm.uiState.value.cube[4])
    }

    @Test
    fun submittingInvalidBlankCubePopulatesIssuesAndDoesNotNavigate() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        val effects = mutableListOf<InputEffect>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        vm.onIntent(InputIntent.SubmitForSolve)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.validationIssues.isNotEmpty())
        assertTrue(state.validationIssues.any { it is ValidationIssue.MissingStickers })
        assertEquals(48, state.highlightedFacelets.size)
        assertTrue(effects.none { it is InputEffect.NavigateToSolve })
        assertTrue(effects.any { it is InputEffect.OrbitToFacelets })

        job.cancel()
    }

    @Test
    fun submittingInvalidParityCubeHighlightsAffectedPieces() = runTest {
        val flippedEdge = CubieCube.solved().copy(
            eo = IntArray(12).also { it[0] = 1 },
        ).toFaceletCube()
        val repo = FakeSessionRepository(CubeSessionSnapshot(faceletCube = flippedEdge))
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val effects = mutableListOf<InputEffect>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        vm.onIntent(InputIntent.SubmitForSolve)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.validationIssues.any { it is ValidationIssue.EdgeFlipParity })
        assertTrue(vm.uiState.value.highlightedFacelets.isNotEmpty())
        assertTrue(effects.none { it is InputEffect.NavigateToSolve })
        assertTrue(effects.any { it is InputEffect.OrbitToFacelets })

        // Painting any sticker clears stale validation errors
        vm.onIntent(InputIntent.SelectColor(FaceId.U))
        vm.onIntent(InputIntent.PaintSticker(0))
        assertTrue(vm.uiState.value.validationIssues.isEmpty())
        assertTrue(vm.uiState.value.highlightedFacelets.isEmpty())

        job.cancel()
    }

    @Test
    fun submittingValidCubePersistsAndEmitsNavigateToSolve() = runTest {
        val validCube = CubieCube.solved()
            .apply(Move(FaceId.R, TurnAmount.CW_90))
            .apply(Move(FaceId.U, TurnAmount.CCW_90))
            .toFaceletCube()
        val anchor = OrientationAnchor(top = FaceId.F, front = FaceId.D)
        val repo = FakeSessionRepository(
            CubeSessionSnapshot(
                faceletCube = validCube,
                solutionMoves = listOf(Move(FaceId.U, TurnAmount.CW_90)),
                currentStep = 1,
                anchor = anchor,
            ),
        )
        val vm = createViewModel(repo)
        advanceUntilIdle()

        val effects = mutableListOf<InputEffect>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        vm.onIntent(InputIntent.SubmitForSolve)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.validationIssues.isEmpty())
        assertTrue(vm.uiState.value.highlightedFacelets.isEmpty())
        assertEquals(1, repo.immediateSaveCount)
        assertTrue(repo.latestSnapshot.solutionMoves.isEmpty())
        assertEquals(0, repo.latestSnapshot.currentStep)
        assertEquals(
            listOf(InputEffect.NavigateToSolve(validCube, anchor)),
            effects,
        )

        job.cancel()
    }

    @Test
    fun focusIssueSwitchesTo3DAndOrbitsToHighlightedFacelets() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onIntent(InputIntent.SetViewMode(InputViewMode.NET_2D))
        assertEquals(InputViewMode.NET_2D, vm.uiState.value.viewMode)

        val effects = mutableListOf<InputEffect>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        val issue = ValidationIssue.MissingStickers(setOf(18, 19, 20))
        vm.onIntent(InputIntent.FocusIssue(issue))
        advanceUntilIdle()

        assertEquals(InputViewMode.CUBE_3D, vm.uiState.value.viewMode)
        assertEquals(listOf(InputEffect.OrbitToFacelets(setOf(18, 19, 20))), effects)

        job.cancel()
    }

    @Test
    fun applyExternalDraftFlagsLowConfidenceExcludingCentersAndPaintClearsIt() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        val solved = FaceletCube.solved()
        val confidences = FloatArray(54) { 0.92f }
        confidences[4] = 0.10f // Center — must be excluded
        confidences[13] = 0.20f // Center — must be excluded
        confidences[0] = 0.64f // Below threshold -> flagged
        confidences[18] = 0.30f // Below threshold -> flagged
        confidences[27] = 0.65f // Exact threshold -> NOT flagged

        val draft = CubeDraftResult(
            facelets = solved,
            stickerConfidences = confidences,
            sourceId = "camera_scanner",
        )
        vm.onIntent(InputIntent.ApplyExternalDraft(draft))

        assertEquals(solved, vm.uiState.value.cube)
        assertEquals(setOf(0, 18), vm.uiState.value.lowConfidenceFacelets)
        assertEquals(FaceId.entries.associateWith { 9 }, vm.uiState.value.colorCounts)

        // Painting flagged sticker 0 clears only index 0
        vm.onIntent(InputIntent.SelectColor(FaceId.U))
        vm.onIntent(InputIntent.PaintSticker(0))
        assertEquals(setOf(18), vm.uiState.value.lowConfidenceFacelets)
    }

    @Test
    fun quickActionsAndSettingsUpdateStateCorrectly() = runTest {
        val solverReady = MutableStateFlow(false)
        val vm = createViewModel(solverStatusFlow = solverReady)
        advanceUntilIdle()

        val effects = mutableListOf<InputEffect>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects.add(it) } }

        // Demo scramble is valid and non-blank
        vm.onIntent(InputIntent.LoadDemoScramble)
        assertTrue(vm.uiState.value.cube.isComplete())
        assertTrue(CubeValidator.validate(vm.uiState.value.cube) is ValidationResult.Valid)
        assertEquals(FaceId.entries.associateWith { 9 }, vm.uiState.value.colorCounts)

        // Reset to solved
        vm.onIntent(InputIntent.ResetToSolved)
        assertEquals(FaceletCube.solved(), vm.uiState.value.cube)

        // Clear to centers
        vm.onIntent(InputIntent.ClearToCenters)
        assertEquals(FaceletCube.blankWithLockedCenters(), vm.uiState.value.cube)

        // Palette, visual style, view mode, anchor, camera label
        vm.onIntent(InputIntent.SetPalette(ColorPalette.ColorblindSafe))
        vm.onIntent(InputIntent.SetVisualStyle(CubeVisualStyle.STICKERLESS))
        vm.onIntent(InputIntent.SetViewMode(InputViewMode.NET_2D))
        val newAnchor = OrientationAnchor(top = FaceId.D, front = FaceId.L)
        vm.onIntent(InputIntent.SetAnchor(newAnchor))
        vm.onIntent(InputIntent.UpdateCameraViewLabel("Back"))
        solverReady.value = true
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(ColorPalette.ColorblindSafe, state.palette)
        assertEquals(CubeVisualStyle.STICKERLESS, state.visualStyle)
        assertEquals(InputViewMode.NET_2D, state.viewMode)
        assertEquals(newAnchor, state.anchor)
        assertEquals("Back", state.cameraViewLabel)
        assertTrue(state.solverReady)
        assertTrue(effects.contains(InputEffect.ResetCamera))

        job.cancel()
    }

    @Test
    fun persistenceRoundTripRestoresInNewViewModel() = runTest {
        val repo = FakeSessionRepository()
        val firstVm = createViewModel(repo)
        advanceUntilIdle()

        firstVm.onIntent(InputIntent.LoadDemoScramble)
        firstVm.onIntent(InputIntent.SetPalette(ColorPalette.ColorblindSafe))
        firstVm.onIntent(InputIntent.SetVisualStyle(CubeVisualStyle.STICKERLESS))
        firstVm.onIntent(InputIntent.SetAnchor(OrientationAnchor(top = FaceId.R, front = FaceId.F)))

        val expected = firstVm.uiState.value

        val secondVm = createViewModel(repo)
        advanceUntilIdle()

        val restored = secondVm.uiState.value
        assertEquals(expected.cube, restored.cube)
        assertEquals(expected.colorCounts, restored.colorCounts)
        assertEquals(expected.palette, restored.palette)
        assertEquals(expected.visualStyle, restored.visualStyle)
        assertEquals(expected.anchor, restored.anchor)
    }

    @Test
    fun cubeMutationsClearStaleSolutionWhilePreferencesPreserveIt() = runTest {
        val savedMoves = listOf(Move(FaceId.R, TurnAmount.CW_90), Move(FaceId.U, TurnAmount.CCW_90))
        val initialCube = CubieCube.solved().apply(Move(FaceId.U, TurnAmount.CW_90)).toFaceletCube()

        // Preference updates preserve saved solution
        val prefRepo = FakeSessionRepository(
            CubeSessionSnapshot(
                faceletCube = initialCube,
                solutionMoves = savedMoves,
                currentStep = 1,
            ),
        )
        val prefVm = createViewModel(prefRepo)
        advanceUntilIdle()
        prefVm.onIntent(InputIntent.SetPalette(ColorPalette.ColorblindSafe))
        prefVm.onIntent(InputIntent.SetVisualStyle(CubeVisualStyle.STICKERLESS))
        prefVm.onIntent(InputIntent.SetAnchor(OrientationAnchor(top = FaceId.F, front = FaceId.D)))
        assertEquals(savedMoves, prefRepo.latestSnapshot.solutionMoves)
        assertEquals(1, prefRepo.latestSnapshot.currentStep)

        // paintSticker clears stale solution
        prefVm.onIntent(InputIntent.SelectColor(FaceId.R))
        prefVm.onIntent(InputIntent.PaintSticker(0))
        assertTrue(prefRepo.latestSnapshot.solutionMoves.isEmpty())
        assertEquals(0, prefRepo.latestSnapshot.currentStep)

        // replaceCube (ResetToSolved) clears stale solution
        val resetRepo = FakeSessionRepository(
            CubeSessionSnapshot(faceletCube = initialCube, solutionMoves = savedMoves, currentStep = 2),
        )
        val resetVm = createViewModel(resetRepo)
        advanceUntilIdle()
        resetVm.onIntent(InputIntent.ResetToSolved)
        assertTrue(resetRepo.latestSnapshot.solutionMoves.isEmpty())
        assertEquals(0, resetRepo.latestSnapshot.currentStep)

        // applyExternalDraft clears stale solution
        val draftRepo = FakeSessionRepository(
            CubeSessionSnapshot(faceletCube = initialCube, solutionMoves = savedMoves, currentStep = 1),
        )
        val draftVm = createViewModel(draftRepo)
        advanceUntilIdle()
        draftVm.onIntent(InputIntent.ApplyExternalDraft(CubeDraftResult(FaceletCube.solved(), null, "cam")))
        assertTrue(draftRepo.latestSnapshot.solutionMoves.isEmpty())
        assertEquals(0, draftRepo.latestSnapshot.currentStep)
    }

    @Test
    fun inputSourceRegistryAndDraftResultEqualityWork() = runTest {
        val fakeSource = object : CubeInputSource {
            override val metadata = CubeInputSourceMetadata(
                id = "camera_scanner",
                label = "Scan Cube",
                requiresCameraPermission = true,
            )

            @Composable
            override fun RenderCaptureScreen(
                anchor: OrientationAnchor,
                palette: ColorPalette,
                onResult: (CubeDraftResult) -> Unit,
                onCancel: () -> Unit,
            ) = Unit
        }
        val registry = CubeInputSourceRegistry(listOf(fakeSource))
        assertEquals(fakeSource, registry.findById("camera_scanner"))
        assertNull(registry.findById("missing"))

        val vm = createViewModel(registry = registry)
        advanceUntilIdle()
        assertEquals(listOf(fakeSource.metadata), vm.uiState.value.availableInputSources)

        val d1 = CubeDraftResult(FaceletCube.solved(), floatArrayOf(0.5f, 0.9f), "cam")
        val d2 = CubeDraftResult(FaceletCube.solved(), floatArrayOf(0.5f, 0.9f), "cam")
        val d3 = CubeDraftResult(FaceletCube.solved(), floatArrayOf(0.2f, 0.9f), "cam")
        assertEquals(d1, d2)
        assertEquals(d1.hashCode(), d2.hashCode())
        assertNotEquals(d1, d3)
    }

    private class FakeSessionRepository(
        initial: CubeSessionSnapshot = CubeSessionSnapshot(),
    ) : SessionRepository {
        private val state = MutableStateFlow(initial)
        override val sessionFlow: Flow<CubeSessionSnapshot> = state.asStateFlow()

        var immediateSaveCount: Int = 0
            private set

        val latestSnapshot: CubeSessionSnapshot get() = state.value

        override suspend fun readSnapshot(): CubeSessionSnapshot = state.value

        override fun scheduleSave(snapshot: CubeSessionSnapshot) {
            state.value = snapshot
        }

        override suspend fun saveImmediate(snapshot: CubeSessionSnapshot) {
            immediateSaveCount++
            state.value = snapshot
        }

        override suspend fun clearSolution() {
            state.value = state.value.copy(solutionMoves = emptyList(), currentStep = 0)
        }
    }
}
