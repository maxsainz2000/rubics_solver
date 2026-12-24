package com.offlinecube.solver.feature.solve

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.RotateLeft
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ClosedCaptionOff
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.core.cube.TurnAmount
import com.offlinecube.solver.core.gl.CubeGLSurfaceView
import com.offlinecube.solver.core.gl.CubeInteractionMode
import com.offlinecube.solver.core.gl.CubeSceneState
import com.offlinecube.solver.core.solver.SolverStatus
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val StudioBackdrop = Color(0xFF0E1117)
private val GlassSurface = Color(0xE0161B22)
private val GlassSurfaceElevated = Color(0xEB1C232D)
private val GlassBorder = Color(0xFF30363D)
private val AccentCyan = Color(0xFF3DC2FF)
private val DoubleTurnAmber = Color(0xFFFFB82E)
private val SolvedEmerald = Color(0xFF2EA043)
private val ErrorCoral = Color(0xFFFF5C6A)
private val TextPrimary = Color(0xFFF0F6FC)
private val TextSecondary = Color(0xFF9EAAB8)

private val SpeedPresets = listOf(0.5f, 1.0f, 1.5f, 2.0f)

/**
 * Stateful Compose entry point hosting the full-bleed OpenGL ES 3.0 [CubeGLSurfaceView],
 * orientation HUD, floating `×2 · 180°` badge, move captions, and playback deck.
 */
@Composable
fun SolveScreen(
    viewModel: SolveViewModel,
    onEditCube: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val currentOnIntent by rememberUpdatedState(viewModel::onIntent)
    val currentOnEditCube by rememberUpdatedState(onEditCube)

    // Keep one CubeGLSurfaceView instance across all recompositions.
    val glView = remember(context) {
        CubeGLSurfaceView(context)
    }

    DisposableEffect(glView, lifecycleOwner) {
        glView.onCameraViewChanged = { label ->
            currentOnIntent(SolveIntent.OnCameraViewLabelChanged(label))
        }
        glView.onDoubleTurnBadgeProjected = { badge ->
            currentOnIntent(SolveIntent.OnDoubleTurnBadgeProjected(badge))
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glView.onResume()
                Lifecycle.Event.ON_PAUSE -> glView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView.onCameraViewChanged = null
            glView.onDoubleTurnBadgeProjected = null
            glView.onPause()
        }
    }

    LaunchedEffect(viewModel, glView) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SolveEffect.AnimateMove -> {
                    glView.enqueueMoveAnimation(
                        move = effect.move,
                        playbackSpeed = effect.playbackSpeed,
                        onComplete = { currentOnIntent(SolveIntent.OnTurnAnimationCompleted) },
                    )
                }

                is SolveEffect.OrbitToFace -> {
                    glView.orbitToFace(effect.face)
                }

                SolveEffect.ResetCamera -> {
                    glView.resetCamera()
                }

                SolveEffect.NavigateToEdit -> {
                    currentOnEditCube()
                }
            }
        }
    }

    SolveScreenContent(
        uiState = uiState,
        onIntent = viewModel::onIntent,
        onRetrySolve = viewModel::retrySolve,
        glSurfaceContent = { sceneState ->
            AndroidView(
                factory = { glView },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    view.updateSceneState(sceneState)
                },
            )
        },
        modifier = modifier,
    )
}

/**
 * Stateless presentation layer for the guided solver screen.
 */
@Composable
fun SolveScreenContent(
    uiState: SolveUiState,
    onIntent: (SolveIntent) -> Unit,
    onRetrySolve: () -> Unit,
    glSurfaceContent: @Composable (CubeSceneState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentFaceletCube = remember(uiState.stepStates, uiState.currentStep) {
        uiState.currentFaceletCube
    }
    val sceneState = remember(
        currentFaceletCube,
        uiState.palette,
        uiState.visualStyle,
        uiState.anchor,
        uiState.activeMove,
        uiState.isAnimatingTurn,
        uiState.isSolved,
    ) {
        CubeSceneState(
            faceletCube = currentFaceletCube,
            palette = uiState.palette,
            visualStyle = uiState.visualStyle,
            anchor = uiState.anchor,
            interactionMode = CubeInteractionMode.SOLVE,
            activeMove = uiState.activeMove,
            enableMotionPreview = !uiState.isAnimatingTurn && !uiState.isSolved,
        )
    }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBackdrop)
            .onSizeChanged { viewportSize = it },
    ) {
        // 1. Full-bleed OpenGL ES 3.0 3D cube viewport (matches projected badge coordinates 1:1)
        glSurfaceContent(sceneState)

        // 2. Floating screen-projected ×2 · 180° pill badge (passthrough — never blocks dragging)
        val projectedBadge = uiState.doubleTurnBadge
        if (projectedBadge != null &&
            projectedBadge.visible &&
            uiState.activeMove?.amount == TurnAmount.HALF_180 &&
            !uiState.isSolved &&
            !uiState.isSolving &&
            uiState.errorMessage == null
        ) {
            ProjectedDoubleTurnBadge(
                badge = projectedBadge,
                viewportSize = viewportSize,
            )
        }

        // 3. Top bar + Persistent Orientation HUD Pill
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SolveTopBar(
                currentStep = uiState.currentStep,
                totalMoves = uiState.moves.size,
                solveTimeMs = uiState.solveTimeMs,
                showMoveCaptions = uiState.showMoveCaptions,
                onEditCube = { onIntent(SolveIntent.EditCube) },
                onResetCamera = { onIntent(SolveIntent.ResetCameraView) },
                onToggleCaptions = { onIntent(SolveIntent.ToggleMoveCaptions) },
                onNewRandomDemo = { onIntent(SolveIntent.NewRandomDemo) },
            )

            OrientationHudRow(
                anchor = uiState.anchor,
                palette = uiState.palette,
                cameraViewLabel = uiState.cameraViewLabel,
            )
        }

        // 4. Solving / Error / Solved overlays + Move Caption + Bottom Playback Deck
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(
                visible = uiState.isSolved && !uiState.isSolving && uiState.errorMessage == null,
                enter = fadeIn() + scaleIn(initialScale = 0.94f),
                exit = fadeOut() + scaleOut(targetScale = 0.94f),
            ) {
                SolvedCelebrationCard(
                    moveCount = uiState.moves.size,
                    onReplayFromStart = { onIntent(SolveIntent.ScrubToStep(0)) },
                    onNewRandomDemo = { onIntent(SolveIntent.NewRandomDemo) },
                    onEditCube = { onIntent(SolveIntent.EditCube) },
                )
            }

            val activeMove = uiState.activeMove
            AnimatedVisibility(
                visible = uiState.showMoveCaptions &&
                    activeMove != null &&
                    !uiState.isSolved &&
                    !uiState.isSolving &&
                    uiState.errorMessage == null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                if (activeMove != null) {
                    MoveCaptionBanner(
                        move = activeMove,
                        anchor = uiState.anchor,
                        palette = uiState.palette,
                    )
                }
            }

            PlaybackDeck(
                currentStep = uiState.currentStep,
                totalMoves = uiState.moves.size,
                isPlaying = uiState.isPlaying,
                isAnimatingTurn = uiState.isAnimatingTurn,
                isSolving = uiState.isSolving,
                hasError = uiState.errorMessage != null,
                playbackSpeed = uiState.playbackSpeed,
                onScrubToStep = { onIntent(SolveIntent.ScrubToStep(it)) },
                onReplay = { onIntent(SolveIntent.ReplayCurrentMove) },
                onPrevious = { onIntent(SolveIntent.PreviousStep) },
                onTogglePlayPause = { onIntent(SolveIntent.TogglePlayPause) },
                onNext = { onIntent(SolveIntent.NextStep) },
                onSetSpeed = { onIntent(SolveIntent.SetPlaybackSpeed(it)) },
            )
        }

        // 5. Center modal status overlay while solving or on error
        if (uiState.isSolving) {
            SolvingOverlay(
                solverStatus = uiState.solverStatus,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (uiState.errorMessage != null) {
            ErrorOverlay(
                message = uiState.errorMessage,
                onRetry = onRetrySolve,
                onEditCube = { onIntent(SolveIntent.EditCube) },
                onNewDemo = { onIntent(SolveIntent.NewRandomDemo) },
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

@Composable
private fun SolveTopBar(
    currentStep: Int,
    totalMoves: Int,
    solveTimeMs: Long,
    showMoveCaptions: Boolean,
    onEditCube: () -> Unit,
    onResetCamera: () -> Unit,
    onToggleCaptions: () -> Unit,
    onNewRandomDemo: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            color = GlassSurface,
            shape = CircleShape,
            border = BorderStroke(1.dp, GlassBorder),
        ) {
            IconButton(
                onClick = onEditCube,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Edit Cube",
                    tint = TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Step progress pill
        Surface(
            color = GlassSurface,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.weight(1f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "Step $currentStep / $totalMoves",
                    color = TextPrimary,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (solveTimeMs > 0L) {
                    Text(
                        text = " • ${solveTimeMs} ms",
                        color = AccentCyan,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }
        }

        // Reset View, Captions Toggle, New Demo
        Surface(
            color = GlassSurface,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, GlassBorder),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 2.dp),
            ) {
                IconButton(
                    onClick = onResetCamera,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CenterFocusStrong,
                        contentDescription = "Reset View",
                        tint = TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onToggleCaptions,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = if (showMoveCaptions) {
                            Icons.Rounded.ClosedCaption
                        } else {
                            Icons.Rounded.ClosedCaptionOff
                        },
                        contentDescription = if (showMoveCaptions) "Hide Captions" else "Show Captions",
                        tint = if (showMoveCaptions) AccentCyan else TextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onNewRandomDemo,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Casino,
                        contentDescription = "New Demo",
                        tint = TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OrientationHudRow(
    anchor: OrientationAnchor,
    palette: ColorPalette,
    cameraViewLabel: String,
) {
    val topColorName = palette.colorNames[anchor.top] ?: anchor.top.notation
    val frontColorName = palette.colorNames[anchor.front] ?: anchor.front.notation
    val topArgb = palette.faceColorsArgb[anchor.top] ?: 0xFFFFFFFFL
    val frontArgb = palette.faceColorsArgb[anchor.front] ?: 0xFF19A94FL

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            color = GlassSurface,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, GlassBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(topArgb))
                        .border(0.5.dp, Color.White.copy(alpha = 0.4f), CircleShape),
                )
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(frontArgb))
                        .border(0.5.dp, Color.White.copy(alpha = 0.4f), CircleShape),
                )
                Text(
                    text = "Hold: $topColorName Top · $frontColorName Front",
                    color = TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        AnimatedVisibility(
            visible = cameraViewLabel != SolveUiState.DEFAULT_CAMERA_VIEW_LABEL,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            val sideIcon: ImageVector = when (cameraViewLabel) {
                "Left" -> Icons.AutoMirrored.Rounded.RotateLeft
                "Right" -> Icons.AutoMirrored.Rounded.RotateRight
                "Back" -> Icons.Rounded.Explore
                else -> Icons.Rounded.Visibility
            }
            Surface(
                color = AccentCyan.copy(alpha = 0.16f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.65f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = sideIcon,
                        contentDescription = null,
                        tint = AccentCyan,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Viewing: $cameraViewLabel side",
                        color = AccentCyan,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProjectedDoubleTurnBadge(
    badge: ProjectedBadge,
    viewportSize: IntSize,
) {
    val density = LocalDensity.current
    val marginPx = with(density) { 12.dp.roundToPx() }
    val topSafePx = with(density) { 112.dp.roundToPx() }
    val bottomSafePx = with(density) { 248.dp.roundToPx() }
    var badgeSize by remember { mutableStateOf(IntSize.Zero) }

    val estW = if (badgeSize.width > 0) badgeSize.width else with(density) { 92.dp.roundToPx() }
    val estH = if (badgeSize.height > 0) badgeSize.height else with(density) { 30.dp.roundToPx() }

    val rawX = (badge.xPx - estW / 2f).roundToInt()
    val rawY = (badge.yPx - estH / 2f).roundToInt()

    val clampedX = if (viewportSize.width > 0) {
        rawX.coerceIn(marginPx, max(marginPx, viewportSize.width - estW - marginPx))
    } else {
        rawX
    }
    val clampedY = if (viewportSize.height > 0) {
        val maxY = max(topSafePx, viewportSize.height - estH - bottomSafePx)
        rawY.coerceIn(topSafePx, maxY)
    } else {
        rawY
    }

    Surface(
        modifier = Modifier
            .offset { IntOffset(clampedX, clampedY) }
            .onSizeChanged { badgeSize = it },
        color = DoubleTurnAmber,
        shape = RoundedCornerShape(50),
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
    ) {
        Text(
            text = badge.text,
            color = Color(0xFF14181F),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun MoveCaptionBanner(
    move: Move,
    anchor: OrientationAnchor,
    palette: ColorPalette,
) {
    val isHalfTurn = move.amount == TurnAmount.HALF_180
    val accent = if (isHalfTurn) DoubleTurnAmber else AccentCyan
    val faceColorArgb = palette.faceColorsArgb[move.face] ?: 0xFFFFFFFFL
    val isDefaultAnchor = anchor == OrientationAnchor()
    val gripToken = move.gripSingmaster(anchor)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = GlassSurfaceElevated,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Prominent Singmaster token pill
            Surface(
                color = accent.copy(alpha = 0.16f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
            ) {
                Text(
                    text = gripToken,
                    color = accent,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 20.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(faceColorArgb))
                            .border(0.75.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                    )
                    Text(
                        text = if (isHalfTurn) "Double turn · 180°" else "Quarter turn · 90°",
                        color = accent,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!isDefaultAnchor) {
                        Surface(
                            color = Color.White.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = "phys: ${move.singmaster}",
                                color = TextSecondary,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                Text(
                    text = move.plainEnglish(anchor, palette),
                    color = TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SolvedCelebrationCard(
    moveCount: Int,
    onReplayFromStart: () -> Unit,
    onNewRandomDemo: () -> Unit,
    onEditCube: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = GlassSurfaceElevated,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, SolvedEmerald.copy(alpha = 0.65f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = SolvedEmerald,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = "Cube Solved!",
                    color = TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            Text(
                text = if (moveCount == 0) {
                    "Your cube is already in the solved state."
                } else {
                    "Completed in $moveCount ${if (moveCount == 1) "move" else "moves"}."
                },
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (moveCount > 0) {
                    OutlinedButton(
                        onClick = onReplayFromStart,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        border = BorderStroke(1.dp, GlassBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Replay", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }
                Button(
                    onClick = onNewRandomDemo,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SolvedEmerald,
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Casino,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("New Demo", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onEditCube,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, GlassBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Edit Cube", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun PlaybackDeck(
    currentStep: Int,
    totalMoves: Int,
    isPlaying: Boolean,
    isAnimatingTurn: Boolean,
    isSolving: Boolean,
    hasError: Boolean,
    playbackSpeed: Float,
    onScrubToStep: (Int) -> Unit,
    onReplay: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onSetSpeed: (Float) -> Unit,
) {
    val controlsReady = !isSolving && !hasError
    val canStepBack = controlsReady && totalMoves > 0 && currentStep > 0 && !isAnimatingTurn
    val canStepForward = controlsReady && totalMoves > 0 && currentStep < totalMoves && !isAnimatingTurn
    val canReplay = controlsReady && totalMoves > 0 && !isAnimatingTurn
    val canPlayPause = controlsReady && totalMoves > 0 && (isPlaying || currentStep < totalMoves)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = GlassSurface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, GlassBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Timeline scrubber
            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                Slider(
                    value = currentStep.coerceIn(0, max(0, totalMoves)).toFloat(),
                    onValueChange = { raw ->
                        val target = raw.roundToInt()
                        if (target != currentStep) {
                            onScrubToStep(target)
                        }
                    },
                    valueRange = 0f..max(1, totalMoves).toFloat(),
                    enabled = controlsReady && totalMoves > 0,
                    colors = SliderDefaults.colors(
                        thumbColor = AccentCyan,
                        activeTrackColor = AccentCyan,
                        inactiveTrackColor = Color(0xFF2D3542),
                        disabledThumbColor = TextSecondary.copy(alpha = 0.4f),
                        disabledActiveTrackColor = TextSecondary.copy(alpha = 0.3f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "0",
                        color = TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        text = "$totalMoves",
                        color = TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            // Transport controls: Replay, Previous, Play/Pause, Next
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                FilledTonalIconButton(
                    onClick = onReplay,
                    enabled = canReplay,
                    modifier = Modifier.size(46.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Color(0xFF232A35),
                        contentColor = TextPrimary,
                        disabledContainerColor = Color(0xFF1A1F27),
                        disabledContentColor = TextSecondary.copy(alpha = 0.4f),
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Replay,
                        contentDescription = "Replay Current Move",
                        modifier = Modifier.size(22.dp),
                    )
                }

                FilledTonalIconButton(
                    onClick = onPrevious,
                    enabled = canStepBack,
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Color(0xFF232A35),
                        contentColor = TextPrimary,
                        disabledContainerColor = Color(0xFF1A1F27),
                        disabledContentColor = TextSecondary.copy(alpha = 0.4f),
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous Step",
                        modifier = Modifier.size(26.dp),
                    )
                }

                FilledIconButton(
                    onClick = onTogglePlayPause,
                    enabled = canPlayPause,
                    modifier = Modifier.size(60.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = AccentCyan,
                        contentColor = Color(0xFF0A121C),
                        disabledContainerColor = Color(0xFF26303D),
                        disabledContentColor = TextSecondary.copy(alpha = 0.45f),
                    ),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(32.dp),
                    )
                }

                FilledTonalIconButton(
                    onClick = onNext,
                    enabled = canStepForward,
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Color(0xFF232A35),
                        contentColor = TextPrimary,
                        disabledContainerColor = Color(0xFF1A1F27),
                        disabledContentColor = TextSecondary.copy(alpha = 0.4f),
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next Step",
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            // Playback speed selector pills (0.5×, 1.0×, 1.5×, 2.0×)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpeedPresets.forEach { preset ->
                    val selected = abs(playbackSpeed - preset) < 0.05f
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(enabled = controlsReady) { onSetSpeed(preset) },
                        color = if (selected) AccentCyan.copy(alpha = 0.2f) else Color(0xFF1E242E),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selected) AccentCyan else GlassBorder,
                        ),
                    ) {
                        Text(
                            text = formatSpeedLabel(preset),
                            color = if (selected) AccentCyan else TextSecondary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SolvingOverlay(
    solverStatus: SolverStatus,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.padding(horizontal = 32.dp),
        color = GlassSurfaceElevated,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, GlassBorder),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                color = AccentCyan,
                strokeWidth = 3.dp,
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = "Solving cube…",
                color = TextPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (solverStatus is SolverStatus.Initializing) {
                val pct = (solverStatus.progress.coerceIn(0f, 1f) * 100f).roundToInt()
                val note = if (pct > 0) {
                    "Warming up offline solver tables ($pct%)…"
                } else {
                    "Warming up offline solver tables…"
                }
                Text(
                    text = note,
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ErrorOverlay(
    message: String,
    onRetry: () -> Unit,
    onEditCube: () -> Unit,
    onNewDemo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        color = GlassSurfaceElevated,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, ErrorCoral.copy(alpha = 0.65f)),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = ErrorCoral,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = "Unable to Solve",
                color = TextPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = message,
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onEditCube,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, GlassBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                ) {
                    Text("Edit Cube", maxLines = 1)
                }
                Button(
                    onClick = onRetry,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentCyan,
                        contentColor = Color(0xFF0A121C),
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Retry", maxLines = 1)
                }
            }
            OutlinedButton(
                onClick = onNewDemo,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, GlassBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Casino,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Try Random Demo Scramble", maxLines = 1)
            }
        }
    }
}

private fun formatSpeedLabel(speed: Float): String {
    val tenths = (speed * 10f).roundToInt()
    val whole = tenths / 10
    val frac = tenths % 10
    return "$whole.${frac}×"
}
