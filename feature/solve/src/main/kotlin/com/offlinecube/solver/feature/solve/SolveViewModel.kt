package com.offlinecube.solver.feature.solve

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeValidator
import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.DemoScrambler
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.TurnAmount
import com.offlinecube.solver.core.cube.ValidationResult
import com.offlinecube.solver.core.gl.ProjectedArrowBadge
import com.offlinecube.solver.core.solver.CubeSolver
import com.offlinecube.solver.core.storage.CubeSessionSnapshot
import com.offlinecube.solver.core.storage.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * MVI state machine driving the 3D guided cube solver and playback deck.
 *
 * Precomputes `stepStates` of length `moves.size + 1` so Prev/Next/Replay/Scrub operate in
 * `O(1)` time without drift. Coordinates cube orientation through physical `FaceId` moves:
 * - [CubieCube] transitions and [CubeSolver] solutions use physical `FaceId` coordinates.
 * - `CubeRenderer` applies `anchorModelToWorldMatrix(anchor)` so `anchor.top` faces `+Y`
 *   and `anchor.front` faces `+Z`.
 * - `CameraChoreographer.orbitToFace(move.face, anchor)` and [Move.gripSingmaster] /
 *   [Move.plainEnglish] project physical moves directly into the user's holding grip.
 */
class SolveViewModel(
    private val initialCube: FaceletCube?,
    private val cubeSolver: CubeSolver,
    private val sessionRepository: SessionRepository,
    private val scrambler: DemoScrambler = DemoScrambler,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SolveUiState(solverStatus = cubeSolver.status.value))
    val uiState: StateFlow<SolveUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<SolveEffect>(extraBufferCapacity = EFFECT_BUFFER_CAPACITY)
    val effects: SharedFlow<SolveEffect> = _effects.asSharedFlow()

    private var baseCubeFacelets: FaceletCube? = initialCube
    private var baseCubieCube: CubieCube? = null

    private var solveJob: Job? = null
    private var autoPlayJob: Job? = null

    private var pendingTargetStep: Int? = null
    private var pendingAnimationKind: PendingAnimationKind = PendingAnimationKind.NONE

    private enum class PendingAnimationKind {
        NONE,
        FORWARD,
        BACKWARD,
        REPLAY,
    }

    init {
        viewModelScope.launch {
            cubeSolver.status.collect { status ->
                _uiState.update { it.copy(solverStatus = status) }
            }
        }
        initializeSession()
    }

    /** Processes a user action or renderer callback. */
    fun onIntent(intent: SolveIntent) {
        when (intent) {
            SolveIntent.NextStep -> handleNextStep()
            SolveIntent.PreviousStep -> handlePreviousStep()
            SolveIntent.ReplayCurrentMove -> handleReplayCurrentMove()
            SolveIntent.TogglePlayPause -> handleTogglePlayPause()
            is SolveIntent.ScrubToStep -> handleScrubToStep(intent.step)
            is SolveIntent.SetPlaybackSpeed -> handleSetPlaybackSpeed(intent.speed)
            SolveIntent.ToggleMoveCaptions -> handleToggleMoveCaptions()
            SolveIntent.ResetCameraView -> emitEffect(SolveEffect.ResetCamera)
            SolveIntent.EditCube -> handleEditCube()
            SolveIntent.NewRandomDemo -> handleNewRandomDemo()
            SolveIntent.OnTurnAnimationCompleted -> handleTurnAnimationCompleted()
            is SolveIntent.OnCameraViewLabelChanged -> handleCameraViewLabelChanged(intent.label)
            is SolveIntent.OnDoubleTurnBadgeProjected -> handleDoubleTurnBadgeProjected(intent.badge)
        }
    }

    /** Retries solving the current validated cube after a transient solver failure. */
    fun retrySolve() {
        val existingCubie = baseCubieCube
        val existingFacelets = baseCubeFacelets
        if (existingCubie != null && existingFacelets != null) {
            solveCubie(existingCubie, existingFacelets)
            return
        }
        initializeSession()
    }

    private fun initializeSession() {
        solveJob?.cancel()
        solveJob = viewModelScope.launch {
            _uiState.update { it.copy(isSolving = true, errorMessage = null) }
            val snapshot = sessionRepository.readSnapshot()
            val clampedSpeed = normalizeSpeed(snapshot.playbackSpeed)
            _uiState.update {
                it.copy(
                    anchor = snapshot.anchor,
                    palette = ColorPalette.fromId(snapshot.paletteId),
                    visualStyle = snapshot.visualStyle,
                    showMoveCaptions = snapshot.showMoveCaptions,
                    playbackSpeed = clampedSpeed,
                )
            }

            // Fast session restore: rebuild stepStates directly without re-running the solver.
            if (initialCube == null && snapshot.hasActiveSolution) {
                val restored = tryRestoreSavedSolution(snapshot)
                if (restored) {
                    return@launch
                }
            }

            val targetFacelets = initialCube ?: snapshot.faceletCube
            baseCubeFacelets = targetFacelets
            when (val validation = CubeValidator.validate(targetFacelets)) {
                is ValidationResult.Invalid -> {
                    val primaryIssue = validation.issues.firstOrNull()
                    _uiState.update {
                        it.copy(
                            isSolving = false,
                            isSolved = false,
                            stepStates = emptyList(),
                            moves = emptyList(),
                            currentStep = 0,
                            doubleTurnBadge = null,
                            errorMessage = primaryIssue?.title ?: "Cube configuration is invalid.",
                        )
                    }
                }

                is ValidationResult.Valid -> {
                    val cubie = validation.cubieCube
                    baseCubieCube = cubie
                    if (cubie.isSolved()) {
                        val solvedStates = listOf(CubieCube.solved())
                        _uiState.update {
                            it.copy(
                                stepStates = solvedStates,
                                moves = emptyList(),
                                currentStep = 0,
                                isPlaying = false,
                                isAnimatingTurn = false,
                                isSolved = true,
                                solveTimeMs = 0L,
                                doubleTurnBadge = null,
                                isSolving = false,
                                errorMessage = null,
                            )
                        }
                        persistSnapshot()
                    } else {
                        solveCubieInternal(cubie, targetFacelets)
                    }
                }
            }
        }
    }

    private fun tryRestoreSavedSolution(snapshot: CubeSessionSnapshot): Boolean {
        val validation = CubeValidator.validate(snapshot.faceletCube)
        if (validation !is ValidationResult.Valid) {
            return false
        }
        val baseCubie = validation.cubieCube
        val moves = snapshot.solutionMoves
        val precomputed = precomputeStepStates(baseCubie, moves)
        // Guard against stale or mismatched persisted move sequences.
        if (!precomputed.last().isSolved()) {
            return false
        }
        val restoredStep = snapshot.currentStep.coerceIn(0, moves.size)
        val solved = moves.isEmpty() || restoredStep == moves.size
        baseCubeFacelets = snapshot.faceletCube
        baseCubieCube = baseCubie
        pendingTargetStep = null
        pendingAnimationKind = PendingAnimationKind.NONE

        _uiState.update {
            it.copy(
                stepStates = precomputed,
                moves = moves,
                currentStep = restoredStep,
                isPlaying = false,
                isAnimatingTurn = false,
                isSolved = solved,
                solveTimeMs = 0L,
                doubleTurnBadge = null,
                isSolving = false,
                errorMessage = null,
            )
        }
        moves.getOrNull(restoredStep)?.let { nextMove ->
            emitEffect(SolveEffect.OrbitToFace(nextMove.face))
        }
        return true
    }

    private fun solveCubie(cubie: CubieCube, facelets: FaceletCube) {
        solveJob?.cancel()
        solveJob = viewModelScope.launch {
            solveCubieInternal(cubie, facelets)
        }
    }

    private suspend fun solveCubieInternal(cubie: CubieCube, facelets: FaceletCube) {
        stopAutoPlay()
        pendingTargetStep = null
        pendingAnimationKind = PendingAnimationKind.NONE
        baseCubeFacelets = facelets
        baseCubieCube = cubie

        _uiState.update {
            it.copy(
                isSolving = true,
                isPlaying = false,
                isAnimatingTurn = false,
                isSolved = false,
                doubleTurnBadge = null,
                errorMessage = null,
            )
        }

        if (cubie.isSolved()) {
            _uiState.update {
                it.copy(
                    stepStates = listOf(CubieCube.solved()),
                    moves = emptyList(),
                    currentStep = 0,
                    solveTimeMs = 0L,
                    isSolved = true,
                    isSolving = false,
                    errorMessage = null,
                )
            }
            persistSnapshot()
            return
        }

        val solveOutcome = try {
            cubeSolver.solve(cubie)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

        solveOutcome
            .onSuccess { result ->
                val stepStates = precomputeStepStates(cubie, result.moves)
                val solved = result.moves.isEmpty() || stepStates.size == 1
                _uiState.update {
                    it.copy(
                        stepStates = stepStates,
                        moves = result.moves,
                        currentStep = 0,
                        isPlaying = false,
                        isAnimatingTurn = false,
                        solveTimeMs = result.solveTimeMs,
                        isSolved = solved,
                        doubleTurnBadge = null,
                        isSolving = false,
                        errorMessage = null,
                    )
                }
                persistSnapshot()
                result.moves.firstOrNull()?.let { firstMove ->
                    emitEffect(SolveEffect.OrbitToFace(firstMove.face))
                }
            }
            .onFailure { cause ->
                _uiState.update {
                    it.copy(
                        isSolving = false,
                        isPlaying = false,
                        isAnimatingTurn = false,
                        errorMessage = cause.message ?: "Unable to solve cube.",
                    )
                }
            }
    }

    private fun handleNextStep() {
        val state = _uiState.value
        if (state.isSolving || state.isAnimatingTurn || state.currentStep >= state.moves.size) return
        val move = state.moves[state.currentStep]
        val targetStep = state.currentStep + 1
        pendingTargetStep = targetStep
        pendingAnimationKind = PendingAnimationKind.FORWARD
        _uiState.update {
            it.copy(
                isAnimatingTurn = true,
                doubleTurnBadge = null,
            )
        }
        emitEffect(
            SolveEffect.AnimateMove(
                move = move,
                playbackSpeed = state.playbackSpeed,
                targetStep = targetStep,
            ),
        )
    }

    private fun handlePreviousStep() {
        stopAutoPlay()
        val state = _uiState.value
        if (state.isSolving || state.isAnimatingTurn || state.currentStep <= 0) return
        val targetStep = state.currentStep - 1
        val inverseMove = state.moves[targetStep].inverse
        pendingTargetStep = targetStep
        pendingAnimationKind = PendingAnimationKind.BACKWARD
        _uiState.update {
            it.copy(
                isPlaying = false,
                isAnimatingTurn = true,
                doubleTurnBadge = null,
            )
        }
        emitEffect(SolveEffect.OrbitToFace(inverseMove.face))
        emitEffect(
            SolveEffect.AnimateMove(
                move = inverseMove,
                playbackSpeed = state.playbackSpeed,
                targetStep = targetStep,
            ),
        )
    }

    private fun handleReplayCurrentMove() {
        stopAutoPlay()
        val state = _uiState.value
        if (state.isSolving || state.isAnimatingTurn || state.moves.isEmpty()) return

        val replayIndex = if (state.currentStep < state.moves.size) {
            state.currentStep
        } else {
            state.moves.size - 1
        }
        val move = state.moves[replayIndex]
        val steppedBackFromSolved = replayIndex != state.currentStep

        pendingTargetStep = replayIndex
        pendingAnimationKind = PendingAnimationKind.REPLAY
        _uiState.update {
            it.copy(
                currentStep = replayIndex,
                isPlaying = false,
                isAnimatingTurn = true,
                isSolved = false,
                doubleTurnBadge = null,
            )
        }
        if (steppedBackFromSolved) {
            persistSnapshot()
        }
        emitEffect(SolveEffect.OrbitToFace(move.face))
        emitEffect(
            SolveEffect.AnimateMove(
                move = move,
                playbackSpeed = state.playbackSpeed,
                targetStep = replayIndex,
            ),
        )
    }

    private fun handleTurnAnimationCompleted() {
        val state = _uiState.value
        val target = pendingTargetStep
        if (!state.isAnimatingTurn && target == null) return

        val previousStep = state.currentStep
        val kind = pendingAnimationKind
        pendingTargetStep = null
        pendingAnimationKind = PendingAnimationKind.NONE

        val newStep = (target ?: state.currentStep).coerceIn(0, state.moves.size)
        val solved = state.moves.isEmpty() || newStep == state.moves.size
        val keepPlaying = state.isPlaying && !solved
        if (state.isPlaying && solved) {
            cancelAutoPlayJobOnly()
        }

        val nextMove = state.moves.getOrNull(newStep)
        _uiState.update {
            it.copy(
                currentStep = newStep,
                isAnimatingTurn = false,
                isSolved = solved,
                isPlaying = keepPlaying,
                doubleTurnBadge = if (nextMove?.amount == TurnAmount.HALF_180) it.doubleTurnBadge else null,
            )
        }

        if (newStep != previousStep) {
            persistSnapshot()
        }
        if (kind != PendingAnimationKind.REPLAY && nextMove != null && newStep != previousStep) {
            emitEffect(SolveEffect.OrbitToFace(nextMove.face))
        }
    }

    private fun handleTogglePlayPause() {
        val state = _uiState.value
        if (state.isSolving) return
        if (state.isPlaying) {
            stopAutoPlay()
            return
        }
        if (state.moves.isEmpty() || state.currentStep >= state.moves.size) {
            return
        }

        _uiState.update { it.copy(isPlaying = true) }
        autoPlayJob?.cancel()
        autoPlayJob = viewModelScope.launch {
            while (isActive) {
                val current = _uiState.value
                if (!current.isPlaying || current.isSolving) break
                if (current.currentStep >= current.moves.size) {
                    stopAutoPlay()
                    break
                }
                if (!current.isAnimatingTurn) {
                    handleNextStep()
                }
                // Wait until the renderer reports completion or playback is paused/cancelled.
                uiState.first { !it.isAnimatingTurn || !it.isPlaying }

                val after = _uiState.value
                if (!after.isPlaying || after.currentStep >= after.moves.size) {
                    if (after.isPlaying && after.currentStep >= after.moves.size) {
                        stopAutoPlay()
                    }
                    break
                }
                val beatMs = (AUTO_PLAY_BEAT_PAUSE_MS / normalizeSpeed(after.playbackSpeed)).toLong()
                delay(beatMs)
            }
        }
    }

    private fun handleScrubToStep(step: Int) {
        stopAutoPlay()
        val state = _uiState.value
        if (state.isSolving) return
        pendingTargetStep = null
        pendingAnimationKind = PendingAnimationKind.NONE

        val clamped = step.coerceIn(0, state.moves.size)
        val solved = state.moves.isEmpty() || clamped == state.moves.size
        _uiState.update {
            it.copy(
                currentStep = clamped,
                isPlaying = false,
                isAnimatingTurn = false,
                isSolved = solved,
                doubleTurnBadge = null,
            )
        }
        persistSnapshot()
        state.moves.getOrNull(clamped)?.let { move ->
            emitEffect(SolveEffect.OrbitToFace(move.face))
        }
    }

    private fun handleSetPlaybackSpeed(speed: Float) {
        val clamped = normalizeSpeed(speed)
        if (_uiState.value.playbackSpeed == clamped) return
        _uiState.update { it.copy(playbackSpeed = clamped) }
        persistSnapshot()
    }

    private fun handleToggleMoveCaptions() {
        _uiState.update { it.copy(showMoveCaptions = !it.showMoveCaptions) }
        persistSnapshot()
    }

    private fun handleEditCube() {
        stopAutoPlay()
        solveJob?.cancel()
        pendingTargetStep = null
        pendingAnimationKind = PendingAnimationKind.NONE
        viewModelScope.launch {
            sessionRepository.clearSolution()
            emitEffect(SolveEffect.NavigateToEdit)
        }
    }

    private fun handleNewRandomDemo() {
        stopAutoPlay()
        val demoMoves = scrambler.generate(length = DEMO_SCRAMBLE_LENGTH)
        val scrambledCubie = CubieCube.solved().applyAll(demoMoves)
        val scrambledFacelets = scrambledCubie.toFaceletCube()
        solveCubie(scrambledCubie, scrambledFacelets)
    }

    private fun handleCameraViewLabelChanged(label: String) {
        if (_uiState.value.cameraViewLabel == label) return
        _uiState.update { it.copy(cameraViewLabel = label) }
    }

    private fun handleDoubleTurnBadgeProjected(badge: ProjectedArrowBadge?) {
        val state = _uiState.value
        val active = state.activeMove
        val converted = if (
            badge != null &&
            badge.visible &&
            active?.amount == TurnAmount.HALF_180
        ) {
            ProjectedBadge(
                text = badge.text,
                xPx = badge.xPx,
                yPx = badge.yPx,
                visible = badge.visible,
            )
        } else {
            null
        }
        if (state.doubleTurnBadge != converted) {
            _uiState.update { it.copy(doubleTurnBadge = converted) }
        }
    }

    private fun stopAutoPlay() {
        cancelAutoPlayJobOnly()
        if (_uiState.value.isPlaying) {
            _uiState.update { it.copy(isPlaying = false) }
        }
    }

    private fun cancelAutoPlayJobOnly() {
        autoPlayJob?.cancel()
        autoPlayJob = null
    }

    private fun emitEffect(effect: SolveEffect) {
        _effects.tryEmit(effect)
    }

    private fun persistSnapshot() {
        val state = _uiState.value
        val cubeToSave = baseCubeFacelets
            ?: state.stepStates.firstOrNull()?.toFaceletCube()
            ?: FaceletCube.blankWithLockedCenters()
        sessionRepository.scheduleSave(
            CubeSessionSnapshot(
                faceletCube = cubeToSave,
                solutionMoves = state.moves,
                currentStep = state.currentStep.coerceIn(0, state.moves.size),
                anchor = state.anchor,
                paletteId = state.palette.id,
                visualStyle = state.visualStyle,
                showMoveCaptions = state.showMoveCaptions,
                playbackSpeed = normalizeSpeed(state.playbackSpeed),
            ),
        )
    }

    private fun normalizeSpeed(raw: Float): Float {
        if (!raw.isFinite()) return SolveUiState.DEFAULT_PLAYBACK_SPEED
        return raw.coerceIn(SolveUiState.MIN_PLAYBACK_SPEED, SolveUiState.MAX_PLAYBACK_SPEED)
    }

    override fun onCleared() {
        cancelAutoPlayJobOnly()
        solveJob?.cancel()
        super.onCleared()
    }

    companion object {
        const val DEMO_SCRAMBLE_LENGTH: Int = 20
        const val AUTO_PLAY_BEAT_PAUSE_MS: Long = 260L
        private const val EFFECT_BUFFER_CAPACITY: Int = 64

        /** Builds the `O(1)` scrub cache of length `moves.size + 1`. */
        fun precomputeStepStates(
            initialCubie: CubieCube,
            moves: List<Move>,
        ): List<CubieCube> {
            val states = ArrayList<CubieCube>(moves.size + 1)
            var current = initialCubie
            states.add(current)
            for (move in moves) {
                current = current.apply(move)
                states.add(current)
            }
            return states
        }
    }
}
