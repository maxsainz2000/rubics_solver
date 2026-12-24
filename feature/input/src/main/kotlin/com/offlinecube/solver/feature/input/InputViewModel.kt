package com.offlinecube.solver.feature.input

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeValidator
import com.offlinecube.solver.core.cube.CubieCube
import com.offlinecube.solver.core.cube.DemoScrambler
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.ValidationResult
import com.offlinecube.solver.core.storage.CubeSessionSnapshot
import com.offlinecube.solver.core.storage.SessionRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * MVI ViewModel managing the shared 54-sticker [FaceletCube], live color swatch counts,
 * 4-stage validation diagnostics, camera focus effects, external scan draft handoffs,
 * and debounced offline persistence via [SessionRepository].
 */
class InputViewModel(
    private val sessionRepository: SessionRepository,
    inputSourceRegistry: CubeInputSourceRegistry,
    private val validator: CubeValidator = CubeValidator,
    private val scrambler: DemoScrambler = DemoScrambler,
    solverStatusFlow: StateFlow<Boolean>? = null,
) : ViewModel() {

    private var baseSnapshot: CubeSessionSnapshot = CubeSessionSnapshot()
    private var hasUserMutatedBeforeRestore: Boolean = false

    private val _uiState = MutableStateFlow(
        InputUiState(
            availableInputSources = inputSourceRegistry.sources.map { it.metadata },
            solverReady = solverStatusFlow?.value ?: false,
        ),
    )
    val uiState: StateFlow<InputUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<InputEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<InputEffect> = _effects.asSharedFlow()

    init {
        viewModelScope.launch {
            val snapshot = sessionRepository.readSnapshot()
            baseSnapshot = snapshot
            if (!hasUserMutatedBeforeRestore) {
                _uiState.update { current ->
                    current.copy(
                        cube = snapshot.faceletCube,
                        colorCounts = snapshot.faceletCube.colorCounts(),
                        palette = ColorPalette.fromId(snapshot.paletteId),
                        visualStyle = snapshot.visualStyle,
                        anchor = snapshot.anchor,
                    )
                }
            }
        }
        if (solverStatusFlow != null) {
            viewModelScope.launch {
                solverStatusFlow.collect { ready ->
                    _uiState.update { it.copy(solverReady = ready) }
                }
            }
        }
    }

    fun onIntent(intent: InputIntent) {
        when (intent) {
            is InputIntent.PaintSticker -> paintSticker(intent.faceletIndex)
            is InputIntent.SelectColor -> _uiState.update { it.copy(selectedColor = intent.color) }
            is InputIntent.SetViewMode -> _uiState.update { it.copy(viewMode = intent.mode) }
            is InputIntent.SetPalette -> updateAndSave { copy(palette = intent.palette) }
            is InputIntent.SetVisualStyle -> updateAndSave { copy(visualStyle = intent.style) }
            is InputIntent.SetAnchor -> {
                updateAndSave { copy(anchor = intent.anchor) }
                _effects.tryEmit(InputEffect.ResetCamera)
            }
            is InputIntent.FocusIssue -> focusIssue(intent)
            InputIntent.LoadDemoScramble -> loadDemoScramble()
            InputIntent.ResetToSolved -> replaceCube(FaceletCube.solved())
            InputIntent.ClearToCenters -> replaceCube(FaceletCube.blankWithLockedCenters())
            InputIntent.SubmitForSolve -> submitForSolve()
            is InputIntent.ApplyExternalDraft -> applyExternalDraft(intent.draft)
            is InputIntent.SetCentersLocked -> _uiState.update { it.copy(centersLocked = intent.locked) }
            is InputIntent.UpdateCameraViewLabel -> _uiState.update { it.copy(cameraViewLabel = intent.label) }
        }
    }

    private fun paintSticker(faceletIndex: Int) {
        if (faceletIndex !in 0..53) return
        val current = _uiState.value
        if (current.centersLocked && faceletIndex in FaceId.CENTER_INDICES) {
            return
        }
        val nextCube = current.cube.withSticker(faceletIndex, current.selectedColor)
        val nextLowConfidence = current.lowConfidenceFacelets - faceletIndex
        updateAndSave(clearSolution = true) {
            copy(
                cube = nextCube,
                colorCounts = nextCube.colorCounts(),
                lowConfidenceFacelets = nextLowConfidence,
                validationIssues = emptyList(),
                highlightedFacelets = emptySet(),
            )
        }
    }

    private fun focusIssue(intent: InputIntent.FocusIssue) {
        val targets = intent.issue.highlightedFacelets
        if (targets.isEmpty()) return
        _uiState.update { it.copy(viewMode = InputViewMode.CUBE_3D) }
        _effects.tryEmit(InputEffect.OrbitToFacelets(targets))
    }

    private fun loadDemoScramble() {
        val scrambled = CubieCube.solved()
            .applyAll(scrambler.generate())
            .toFaceletCube()
        replaceCube(scrambled)
    }

    private fun replaceCube(nextCube: FaceletCube) {
        updateAndSave(clearSolution = true) {
            copy(
                cube = nextCube,
                colorCounts = nextCube.colorCounts(),
                validationIssues = emptyList(),
                highlightedFacelets = emptySet(),
                lowConfidenceFacelets = emptySet(),
            )
        }
    }

    private fun applyExternalDraft(draft: CubeDraftResult) {
        val confidences = draft.stickerConfidences
        val lowConfidence = if (confidences != null) {
            buildSet {
                val limit = minOf(confidences.size, 54)
                for (index in 0 until limit) {
                    if (index !in FaceId.CENTER_INDICES && confidences[index] < LOW_CONFIDENCE_THRESHOLD) {
                        add(index)
                    }
                }
            }
        } else {
            emptySet()
        }
        updateAndSave(clearSolution = true) {
            copy(
                cube = draft.facelets,
                colorCounts = draft.facelets.colorCounts(),
                lowConfidenceFacelets = lowConfidence,
                validationIssues = emptyList(),
                highlightedFacelets = emptySet(),
            )
        }
    }

    private fun submitForSolve() {
        val current = _uiState.value
        when (val result = validator.validate(current.cube)) {
            is ValidationResult.Invalid -> {
                val highlighted = result.issues.flatMapTo(LinkedHashSet()) { it.highlightedFacelets }
                _uiState.update {
                    it.copy(
                        validationIssues = result.issues,
                        highlightedFacelets = highlighted,
                    )
                }
                val firstTargets = result.issues.firstOrNull { it.highlightedFacelets.isNotEmpty() }
                    ?.highlightedFacelets
                if (!firstTargets.isNullOrEmpty()) {
                    _effects.tryEmit(InputEffect.OrbitToFacelets(firstTargets))
                }
            }

            is ValidationResult.Valid -> {
                _uiState.update {
                    it.copy(
                        validationIssues = emptyList(),
                        highlightedFacelets = emptySet(),
                    )
                }
                val snapshotToSave = current.toSnapshot(clearSolution = true)
                baseSnapshot = snapshotToSave
                hasUserMutatedBeforeRestore = true
                viewModelScope.launch {
                    sessionRepository.saveImmediate(snapshotToSave)
                    _effects.emit(InputEffect.NavigateToSolve(current.cube, current.anchor))
                }
            }
        }
    }

    private fun updateAndSave(
        clearSolution: Boolean = false,
        transform: InputUiState.() -> InputUiState,
    ) {
        hasUserMutatedBeforeRestore = true
        var updatedState: InputUiState? = null
        _uiState.update { current ->
            current.transform().also { updatedState = it }
        }
        val state = updatedState ?: return
        val snapshot = state.toSnapshot(clearSolution = clearSolution)
        baseSnapshot = snapshot
        sessionRepository.scheduleSave(snapshot)
    }

    private fun InputUiState.toSnapshot(clearSolution: Boolean): CubeSessionSnapshot =
        baseSnapshot.copy(
            faceletCube = cube,
            solutionMoves = if (clearSolution) emptyList() else baseSnapshot.solutionMoves,
            currentStep = if (clearSolution) 0 else baseSnapshot.currentStep,
            anchor = anchor,
            paletteId = palette.id,
            visualStyle = visualStyle,
        )

    companion object {
        const val LOW_CONFIDENCE_THRESHOLD: Float = 0.65f
    }
}
