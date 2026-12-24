package com.offlinecube.solver.core.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DataStoreSessionRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newDataStoreFile(name: String = "cube_session.preferences_pb"): File =
        File(tempFolder.root, name)

    private fun createDataStore(file: File, scope: CoroutineScope): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file },
        )

    private fun createRepository(
        dataStore: DataStore<Preferences>,
        dispatcher: CoroutineDispatcher,
        scope: CoroutineScope,
        debounceMs: Long = DataStoreSessionRepository.DEFAULT_DEBOUNCE_MS,
    ): DataStoreSessionRepository = DataStoreSessionRepository(
        dataStore = dataStore,
        ioDispatcher = dispatcher,
        scope = scope,
        debounceMs = debounceMs,
    )

    @Test
    fun roundTripAcrossTwoDistinctInstancesPersistsAllFields() = runTest {
        val file = newDataStoreFile("round_trip.preferences_pb")
        val partialCube = FaceletCube.blankWithLockedCenters()
            .withSticker(0, FaceId.U)
            .withSticker(9, FaceId.R)
            .withSticker(18, FaceId.F)
            .withSticker(27, FaceId.D)
            .withSticker(36, FaceId.L)
            .withSticker(45, FaceId.B)
        val solutionMoves = Move.parseSequence("R U' F2 D L' B2")
        val expected = CubeSessionSnapshot(
            faceletCube = partialCube,
            solutionMoves = solutionMoves,
            currentStep = 4,
            anchor = OrientationAnchor(top = FaceId.D, front = FaceId.B),
            paletteId = ColorPalette.ColorblindSafe.id,
            visualStyle = CubeVisualStyle.STICKERLESS,
            showMoveCaptions = false,
            playbackSpeed = 1.5f,
        )
        assertTrue(expected.hasActiveSolution)

        val dispatcher = StandardTestDispatcher(testScheduler)
        val firstJob = SupervisorJob()
        val firstScope = CoroutineScope(firstJob + dispatcher)
        val firstDataStore = createDataStore(file, firstScope)
        val firstRepo = createRepository(firstDataStore, dispatcher, firstScope)

        firstRepo.saveImmediate(expected)
        runCurrent()

        // Verify all 9 exact blueprint preference keys were written.
        val rawPrefs = firstDataStore.data.first()
        assertEquals(partialCube.encode54WithUnknowns(), rawPrefs[DataStoreSessionRepository.KEY_CUBE_FACELETS_54])
        assertEquals("R U' F2 D L' B2", rawPrefs[DataStoreSessionRepository.KEY_SOLUTION_MOVES])
        assertEquals(4, rawPrefs[DataStoreSessionRepository.KEY_CURRENT_STEP])
        assertEquals("D", rawPrefs[DataStoreSessionRepository.KEY_ANCHOR_TOP])
        assertEquals("B", rawPrefs[DataStoreSessionRepository.KEY_ANCHOR_FRONT])
        assertEquals(ColorPalette.ColorblindSafe.id, rawPrefs[DataStoreSessionRepository.KEY_PALETTE_ID])
        assertEquals("STICKERLESS", rawPrefs[DataStoreSessionRepository.KEY_VISUAL_STYLE])
        assertEquals(false, rawPrefs[DataStoreSessionRepository.KEY_SHOW_MOVE_CAPTIONS])
        assertEquals(1.5f, rawPrefs[DataStoreSessionRepository.KEY_PLAYBACK_SPEED])

        // Tear down first DataStore instance completely so the second can open the same file.
        firstScope.cancel()
        firstJob.join()

        val secondJob = SupervisorJob()
        val secondScope = CoroutineScope(secondJob + dispatcher)
        try {
            val secondDataStore = createDataStore(file, secondScope)
            val secondRepo = createRepository(secondDataStore, dispatcher, secondScope)

            val restored = secondRepo.readSnapshot()
            assertEquals(expected, restored)
            assertEquals(partialCube.encode54WithUnknowns(), restored.faceletCube.encode54WithUnknowns())
            assertTrue(restored.hasActiveSolution)
        } finally {
            secondScope.cancel()
            secondJob.join()
        }
    }

    @Test
    fun scheduleSaveDebouncesAndCoalescesRapidWrites() = runTest {
        val file = newDataStoreFile("debounce.preferences_pb")
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dsJob = SupervisorJob()
        val dsScope = CoroutineScope(dsJob + dispatcher)
        try {
            val dataStore = createDataStore(file, dsScope)
            val repo = createRepository(dataStore, dispatcher, dsScope, debounceMs = 300L)

            val snap1 = CubeSessionSnapshot(currentStep = 0, playbackSpeed = 0.75f)
            val snap2 = CubeSessionSnapshot(
                solutionMoves = Move.parseSequence("U R"),
                currentStep = 1,
                playbackSpeed = 1.25f,
            )
            val snap3 = CubeSessionSnapshot(
                faceletCube = FaceletCube.solved(),
                solutionMoves = Move.parseSequence("R U F'"),
                currentStep = 2,
                playbackSpeed = 1.75f,
            )

            repo.scheduleSave(snap1)
            advanceTimeBy(150L)
            runCurrent()
            // Still inside debounce window — defaults remain in storage.
            assertEquals(CubeSessionSnapshot(), repo.readSnapshot())

            repo.scheduleSave(snap2)
            advanceTimeBy(150L)
            runCurrent()
            assertEquals(CubeSessionSnapshot(), repo.readSnapshot())

            repo.scheduleSave(snap3)
            advanceTimeBy(299L)
            runCurrent()
            assertEquals(CubeSessionSnapshot(), repo.readSnapshot())

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(snap3, repo.readSnapshot())
        } finally {
            dsScope.cancel()
            dsJob.join()
        }
    }

    @Test
    fun saveImmediateCancelsPendingDebouncedWrite() = runTest {
        val file = newDataStoreFile("immediate_cancels.preferences_pb")
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dsJob = SupervisorJob()
        val dsScope = CoroutineScope(dsJob + dispatcher)
        try {
            val dataStore = createDataStore(file, dsScope)
            val repo = createRepository(dataStore, dispatcher, dsScope, debounceMs = 300L)

            val stale = CubeSessionSnapshot(
                solutionMoves = Move.parseSequence("U"),
                currentStep = 1,
                playbackSpeed = 0.5f,
            )
            val fresh = CubeSessionSnapshot(
                solutionMoves = Move.parseSequence("R F2 L'"),
                currentStep = 2,
                playbackSpeed = 2.0f,
            )

            repo.scheduleSave(stale)
            advanceTimeBy(100L)
            runCurrent()

            repo.saveImmediate(fresh)
            advanceTimeBy(500L)
            runCurrent()

            assertEquals(fresh, repo.readSnapshot())
        } finally {
            dsScope.cancel()
            dsJob.join()
        }
    }

    @Test
    fun malformedPreferenceValuesRecoverGracefullyToDefaults() = runTest {
        val file = newDataStoreFile("corrupt.preferences_pb")
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dsJob = SupervisorJob()
        val dsScope = CoroutineScope(dsJob + dispatcher)
        try {
            val dataStore = createDataStore(file, dsScope)
            val repo = createRepository(dataStore, dispatcher, dsScope)

            // 1. Corrupt cube string, bad move token, non-orthogonal anchor, unknown palette & style, NaN speed.
            dataStore.edit { prefs ->
                prefs[DataStoreSessionRepository.KEY_CUBE_FACELETS_54] = "NOT_A_VALID_CUBE_STRING"
                prefs[DataStoreSessionRepository.KEY_SOLUTION_MOVES] = "R X2 U'"
                prefs[DataStoreSessionRepository.KEY_CURRENT_STEP] = 99
                prefs[DataStoreSessionRepository.KEY_ANCHOR_TOP] = "U"
                prefs[DataStoreSessionRepository.KEY_ANCHOR_FRONT] = "D"
                prefs[DataStoreSessionRepository.KEY_PALETTE_ID] = "unknown_palette"
                prefs[DataStoreSessionRepository.KEY_VISUAL_STYLE] = "WIREFRAME_INVALID"
                prefs[DataStoreSessionRepository.KEY_SHOW_MOVE_CAPTIONS] = false
                prefs[DataStoreSessionRepository.KEY_PLAYBACK_SPEED] = Float.NaN
            }

            val recovered = repo.readSnapshot()
            assertEquals(FaceletCube.blankWithLockedCenters(), recovered.faceletCube)
            assertEquals(emptyList<Move>(), recovered.solutionMoves)
            assertFalse(recovered.hasActiveSolution)
            assertEquals(0, recovered.currentStep)
            assertEquals(OrientationAnchor(), recovered.anchor)
            assertEquals(ColorPalette.Standard.id, recovered.paletteId)
            assertEquals(CubeVisualStyle.CLASSIC_STICKERED, recovered.visualStyle)
            assertEquals(false, recovered.showMoveCaptions)
            assertEquals(1.0f, recovered.playbackSpeed, 0.0f)

            // 2. Illegal character in 54-char string, invalid face name, speed below min, negative step.
            dataStore.edit { prefs ->
                prefs[DataStoreSessionRepository.KEY_CUBE_FACELETS_54] = "Z".repeat(54)
                prefs[DataStoreSessionRepository.KEY_SOLUTION_MOVES] = "R U"
                prefs[DataStoreSessionRepository.KEY_CURRENT_STEP] = -5
                prefs[DataStoreSessionRepository.KEY_ANCHOR_TOP] = "Q"
                prefs[DataStoreSessionRepository.KEY_ANCHOR_FRONT] = "F"
                prefs[DataStoreSessionRepository.KEY_PLAYBACK_SPEED] = 0.1f
            }

            val clampedLow = repo.readSnapshot()
            assertEquals(FaceletCube.blankWithLockedCenters(), clampedLow.faceletCube)
            assertEquals(Move.parseSequence("R U"), clampedLow.solutionMoves)
            assertEquals(0, clampedLow.currentStep)
            assertEquals(OrientationAnchor(), clampedLow.anchor)
            assertEquals(0.5f, clampedLow.playbackSpeed, 0.0f)

            // 3. Speed above max & current_step above moves.size & infinite speed.
            dataStore.edit { prefs ->
                prefs[DataStoreSessionRepository.KEY_CURRENT_STEP] = 10
                prefs[DataStoreSessionRepository.KEY_PLAYBACK_SPEED] = 5.0f
            }

            val clampedHigh = repo.readSnapshot()
            assertEquals(2, clampedHigh.currentStep)
            assertEquals(2.0f, clampedHigh.playbackSpeed, 0.0f)

            dataStore.edit { prefs ->
                prefs[DataStoreSessionRepository.KEY_PLAYBACK_SPEED] = Float.POSITIVE_INFINITY
            }
            assertEquals(1.0f, repo.readSnapshot().playbackSpeed, 0.0f)
        } finally {
            dsScope.cancel()
            dsJob.join()
        }
    }

    @Test
    fun clearSolutionResetsMovesAndStepWhilePreservingCubeAndPreferences() = runTest {
        val file = newDataStoreFile("clear_solution.preferences_pb")
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dsJob = SupervisorJob()
        val dsScope = CoroutineScope(dsJob + dispatcher)
        try {
            val dataStore = createDataStore(file, dsScope)
            val repo = createRepository(dataStore, dispatcher, dsScope, debounceMs = 300L)

            val paintedCube = FaceletCube.blankWithLockedCenters().withSticker(0, FaceId.F)
            val saved = CubeSessionSnapshot(
                faceletCube = paintedCube,
                solutionMoves = Move.parseSequence("F R U R' U' F'"),
                currentStep = 3,
                anchor = OrientationAnchor(top = FaceId.R, front = FaceId.F),
                paletteId = ColorPalette.ColorblindSafe.id,
                visualStyle = CubeVisualStyle.STICKERLESS,
                showMoveCaptions = false,
                playbackSpeed = 1.75f,
            )
            repo.saveImmediate(saved)

            // Schedule a stale debounced save that must be canceled by clearSolution().
            repo.scheduleSave(saved.copy(currentStep = 5))
            repo.clearSolution()
            advanceTimeBy(500L)
            runCurrent()

            val after = repo.readSnapshot()
            assertEquals(emptyList<Move>(), after.solutionMoves)
            assertFalse(after.hasActiveSolution)
            assertEquals(0, after.currentStep)
            assertEquals(paintedCube, after.faceletCube)
            assertEquals(OrientationAnchor(top = FaceId.R, front = FaceId.F), after.anchor)
            assertEquals(ColorPalette.ColorblindSafe.id, after.paletteId)
            assertEquals(CubeVisualStyle.STICKERLESS, after.visualStyle)
            assertEquals(false, after.showMoveCaptions)
            assertEquals(1.75f, after.playbackSpeed, 0.0f)
        } finally {
            dsScope.cancel()
            dsJob.join()
        }
    }
}
