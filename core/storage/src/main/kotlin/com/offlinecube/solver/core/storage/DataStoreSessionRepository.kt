package com.offlinecube.solver.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Process-wide Preferences DataStore backing [DataStoreSessionRepository]. */
val Context.cubeSessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "cube_session")

/**
 * [SessionRepository] backed by Jetpack DataStore Preferences (`1.3.0`) with debounced writes
 * and defensive recovery for malformed or out-of-range persisted values.
 */
class DataStoreSessionRepository(
    private val dataStore: DataStore<Preferences>,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
) : SessionRepository {

    private val saveLock = Any()
    private var pendingSaveJob: Job? = null

    override val sessionFlow: Flow<CubeSessionSnapshot> = dataStore.data
        .catch { cause ->
            if (cause is IOException) {
                emit(emptyPreferences())
            } else {
                throw cause
            }
        }
        .map(::decodeSnapshot)

    override suspend fun readSnapshot(): CubeSessionSnapshot = sessionFlow.first()

    override fun scheduleSave(snapshot: CubeSessionSnapshot) {
        synchronized(saveLock) {
            pendingSaveJob?.cancel()
            lateinit var job: Job
            job = scope.launch {
                try {
                    delay(debounceMs)
                    writeSnapshot(snapshot)
                } finally {
                    synchronized(saveLock) {
                        if (pendingSaveJob === job) {
                            pendingSaveJob = null
                        }
                    }
                }
            }
            pendingSaveJob = job
        }
    }

    override suspend fun saveImmediate(snapshot: CubeSessionSnapshot) {
        cancelPendingSave()
        writeSnapshot(snapshot)
    }

    override suspend fun clearSolution() {
        cancelPendingSave()
        withContext(ioDispatcher) {
            dataStore.edit { prefs ->
                prefs[KEY_SOLUTION_MOVES] = ""
                prefs[KEY_CURRENT_STEP] = 0
            }
        }
    }

    private fun cancelPendingSave() {
        synchronized(saveLock) {
            pendingSaveJob?.cancel()
            pendingSaveJob = null
        }
    }

    private suspend fun writeSnapshot(snapshot: CubeSessionSnapshot) {
        val clampedStep = snapshot.currentStep.coerceIn(0, snapshot.solutionMoves.size)
        val clampedSpeed = normalizeSpeed(snapshot.playbackSpeed)
        val encodedMoves = snapshot.solutionMoves.joinToString(separator = " ") { it.singmaster }
        val encodedCube = snapshot.faceletCube.encode54WithUnknowns()

        withContext(ioDispatcher) {
            dataStore.edit { prefs ->
                prefs[KEY_CUBE_FACELETS_54] = encodedCube
                prefs[KEY_SOLUTION_MOVES] = encodedMoves
                prefs[KEY_CURRENT_STEP] = clampedStep
                prefs[KEY_ANCHOR_TOP] = snapshot.anchor.top.name
                prefs[KEY_ANCHOR_FRONT] = snapshot.anchor.front.name
                prefs[KEY_PALETTE_ID] = snapshot.paletteId
                prefs[KEY_VISUAL_STYLE] = snapshot.visualStyle.name
                prefs[KEY_SHOW_MOVE_CAPTIONS] = snapshot.showMoveCaptions
                prefs[KEY_PLAYBACK_SPEED] = clampedSpeed
            }
        }
    }

    private fun decodeSnapshot(prefs: Preferences): CubeSessionSnapshot {
        val faceletCube = decodeCube(prefs[KEY_CUBE_FACELETS_54])
        val moves = decodeMoves(prefs[KEY_SOLUTION_MOVES])
        val currentStep = (prefs[KEY_CURRENT_STEP] ?: 0).coerceIn(0, moves.size)
        val anchor = decodeAnchor(prefs[KEY_ANCHOR_TOP], prefs[KEY_ANCHOR_FRONT])
        val paletteId = prefs[KEY_PALETTE_ID]
            ?.takeIf { it.isNotBlank() }
            ?.let { ColorPalette.fromId(it).id }
            ?: ColorPalette.Standard.id
        val visualStyle = decodeVisualStyle(prefs[KEY_VISUAL_STYLE])
        val showMoveCaptions = prefs[KEY_SHOW_MOVE_CAPTIONS] ?: true
        val playbackSpeed = normalizeSpeed(prefs[KEY_PLAYBACK_SPEED])

        return CubeSessionSnapshot(
            faceletCube = faceletCube,
            solutionMoves = moves,
            currentStep = currentStep,
            anchor = anchor,
            paletteId = paletteId,
            visualStyle = visualStyle,
            showMoveCaptions = showMoveCaptions,
            playbackSpeed = playbackSpeed,
        )
    }

    private fun decodeCube(raw: String?): FaceletCube {
        if (raw.isNullOrBlank()) return FaceletCube.blankWithLockedCenters()
        return try {
            FaceletCube.decode54WithUnknowns(raw)
        } catch (_: IllegalArgumentException) {
            FaceletCube.blankWithLockedCenters()
        }
    }

    private fun decodeMoves(raw: String?): List<Move> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            Move.parseSequence(raw)
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun decodeAnchor(rawTop: String?, rawFront: String?): OrientationAnchor {
        val top = rawTop?.let { name -> FaceId.entries.firstOrNull { it.name == name } }
            ?: return OrientationAnchor()
        val front = rawFront?.let { name -> FaceId.entries.firstOrNull { it.name == name } }
            ?: return OrientationAnchor()
        return if (top != front && top != front.opposite) {
            OrientationAnchor(top = top, front = front)
        } else {
            OrientationAnchor()
        }
    }

    private fun decodeVisualStyle(raw: String?): CubeVisualStyle {
        if (raw.isNullOrBlank()) return CubeVisualStyle.CLASSIC_STICKERED
        return CubeVisualStyle.entries.firstOrNull { it.name == raw }
            ?: CubeVisualStyle.CLASSIC_STICKERED
    }

    private fun normalizeSpeed(raw: Float?): Float {
        if (raw == null || !raw.isFinite()) return DEFAULT_PLAYBACK_SPEED
        return raw.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 300L
        const val MIN_PLAYBACK_SPEED: Float = 0.5f
        const val MAX_PLAYBACK_SPEED: Float = 2.0f
        const val DEFAULT_PLAYBACK_SPEED: Float = 1.0f

        val KEY_CUBE_FACELETS_54: Preferences.Key<String> = stringPreferencesKey("cube_facelets_54")
        val KEY_SOLUTION_MOVES: Preferences.Key<String> = stringPreferencesKey("solution_moves")
        val KEY_CURRENT_STEP: Preferences.Key<Int> = intPreferencesKey("current_step")
        val KEY_ANCHOR_TOP: Preferences.Key<String> = stringPreferencesKey("anchor_top")
        val KEY_ANCHOR_FRONT: Preferences.Key<String> = stringPreferencesKey("anchor_front")
        val KEY_PALETTE_ID: Preferences.Key<String> = stringPreferencesKey("palette_id")
        val KEY_VISUAL_STYLE: Preferences.Key<String> = stringPreferencesKey("visual_style")
        val KEY_SHOW_MOVE_CAPTIONS: Preferences.Key<Boolean> = booleanPreferencesKey("show_move_captions")
        val KEY_PLAYBACK_SPEED: Preferences.Key<Float> = floatPreferencesKey("playback_speed")
    }
}
