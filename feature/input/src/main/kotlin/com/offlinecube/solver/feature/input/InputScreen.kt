package com.offlinecube.solver.feature.input

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.ValidationIssue

private val DarkCanvas = Color(0xFF0E1117)
private val PanelSurface = Color(0xFF161B22)
private val PanelBorder = Color(0xFF262E3B)
private val PrimaryText = Color(0xFFF0F6FC)
private val SecondaryText = Color(0xFF8B949E)
private val AccentBlue = Color(0xFF1F6FEB)
private val AccentBlueBright = Color(0xFF58A6FF)
private val SuccessGreen = Color(0xFF3FB950)
private val ErrorRed = Color(0xFFF85149)
private val AmberWarning = Color(0xFFF0B429)

/**
 * Dark-first `#0E1117` Material 3 screen for painting a 3×3 Rubik's Cube in either interactive
 * 3D OpenGL mode or flat 2D unfolded cross net mode, with live `9/9` swatch counters,
 * diagnostic validation cards, plug-in input source buttons, and a Solve CTA.
 */
@Composable
fun InputScreen(
    viewModel: InputViewModel,
    onNavigateToSolve: (FaceletCube) -> Unit,
    onLaunchInputSource: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showSettings by remember { mutableStateOf(false) }
    var nextCommandId by remember { mutableLongStateOf(1L) }
    var pendingCameraCommand by remember { mutableStateOf<PendingCameraCommand?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is InputEffect.NavigateToSolve -> onNavigateToSolve(effect.cube)
                is InputEffect.OrbitToFacelets,
                InputEffect.ResetCamera,
                -> {
                    val id = nextCommandId++
                    pendingCameraCommand = PendingCameraCommand(id = id, effect = effect)
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DarkCanvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        InputTopBar(
            viewMode = state.viewMode,
            onViewModeChange = { viewModel.onIntent(InputIntent.SetViewMode(it)) },
            onResetCamera = {
                val id = nextCommandId++
                pendingCameraCommand = PendingCameraCommand(id = id, effect = InputEffect.ResetCamera)
            },
            onOpenSettings = { showSettings = true },
        )

        // Center Stage (3D OpenGL cube or 2D unfolded cross net)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (state.viewMode) {
                InputViewMode.CUBE_3D -> {
                    Cube3DPainterStage(
                        cube = state.cube,
                        palette = state.palette,
                        visualStyle = state.visualStyle,
                        anchor = state.anchor,
                        highlightedFacelets = state.highlightedFacelets,
                        lowConfidenceFacelets = state.lowConfidenceFacelets,
                        cameraViewLabel = state.cameraViewLabel,
                        pendingCameraCommand = pendingCameraCommand,
                        onCameraCommandConsumed = { consumedId ->
                            if (pendingCameraCommand?.id == consumedId) {
                                pendingCameraCommand = null
                            }
                        },
                        onStickerTapped = { idx -> viewModel.onIntent(InputIntent.PaintSticker(idx)) },
                        onCameraViewChanged = { label ->
                            viewModel.onIntent(InputIntent.UpdateCameraViewLabel(label))
                        },
                    )
                }

                InputViewMode.NET_2D -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        OrientationHudOverlay(
                            anchor = state.anchor,
                            palette = state.palette,
                            cameraViewLabel = "Front",
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(top = 8.dp),
                        )
                        Cube2DNetCanvas(
                            cube = state.cube,
                            palette = state.palette,
                            centersLocked = state.centersLocked,
                            highlightedFacelets = state.highlightedFacelets,
                            lowConfidenceFacelets = state.lowConfidenceFacelets,
                            onStickerTapped = { idx -> viewModel.onIntent(InputIntent.PaintSticker(idx)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Subtle hint chip when Phase 2 scanner left low-confidence stickers to verify
            if (state.lowConfidenceFacelets.isNotEmpty() && state.validationIssues.isEmpty()) {
                Surface(
                    color = AmberWarning.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                ) {
                    Text(
                        text = "${state.lowConfidenceFacelets.size} amber sticker(s) need quick review",
                        color = AmberWarning,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }

        // Conditional diagnostic validation banner
        AnimatedVisibility(
            visible = state.validationIssues.isNotEmpty(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            DiagnosticBanner(
                issues = state.validationIssues,
                onIssueClick = { issue -> viewModel.onIntent(InputIntent.FocusIssue(issue)) },
            )
        }

        // Bottom swatch bar + optional plug-in buttons + Solve CTA
        BottomInputDock(
            state = state,
            onSelectColor = { face -> viewModel.onIntent(InputIntent.SelectColor(face)) },
            onLaunchInputSource = onLaunchInputSource,
            onSubmitForSolve = { viewModel.onIntent(InputIntent.SubmitForSolve) },
        )
    }

    if (showSettings) {
        InputSettingsSheet(
            state = state,
            onIntent = viewModel::onIntent,
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun InputTopBar(
    viewMode: InputViewMode,
    onViewModeChange: (InputViewMode) -> Unit,
    onResetCamera: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Surface(
        color = DarkCanvas,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Cube Solver",
                color = PrimaryText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SingleChoiceSegmentedButtonRow {
                    val modes = listOf(
                        InputViewMode.CUBE_3D to "3D",
                        InputViewMode.NET_2D to "2D",
                    )
                    modes.forEachIndexed { idx, (mode, label) ->
                        SegmentedButton(
                            selected = viewMode == mode,
                            onClick = { onViewModeChange(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
                            icon = {},
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = AccentBlueBright.copy(alpha = 0.22f),
                                activeContentColor = AccentBlueBright,
                                activeBorderColor = AccentBlueBright.copy(alpha = 0.55f),
                                inactiveContainerColor = PanelSurface,
                                inactiveContentColor = SecondaryText,
                                inactiveBorderColor = PanelBorder,
                            ),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                if (viewMode == InputViewMode.CUBE_3D) {
                    IconButton(onClick = onResetCamera) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reset 3D view",
                            tint = PrimaryText,
                        )
                    }
                }

                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Cube settings",
                        tint = PrimaryText,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticBanner(
    issues: List<ValidationIssue>,
    onIssueClick: (ValidationIssue) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        issues.forEach { issue ->
            Surface(
                color = ErrorRed.copy(alpha = 0.14f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.55f)),
                modifier = Modifier
                    .widthIn(min = 210.dp, max = 300.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onIssueClick(issue) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = ErrorRed,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(18.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = issue.title,
                            color = Color(0xFFFFB4B0),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = issue.fixHint,
                            color = Color(0xFFE6EDF3).copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomInputDock(
    state: InputUiState,
    onSelectColor: (FaceId) -> Unit,
    onLaunchInputSource: (String) -> Unit,
    onSubmitForSolve: () -> Unit,
) {
    Surface(
        color = PanelSurface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        border = BorderStroke(1.dp, PanelBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 6 tactile color swatch pills with live count/9 badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FaceId.entries.forEach { face ->
                    val count = state.colorCounts[face] ?: 0
                    ColorSwatchPill(
                        face = face,
                        palette = state.palette,
                        count = count,
                        selected = state.selectedColor == face,
                        onClick = { onSelectColor(face) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Action row: plug-in input sources (e.g. Phase 2 Camera) + primary Solve CTA
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.availableInputSources.forEach { source ->
                    FilledTonalIconButton(
                        onClick = { onLaunchInputSource(source.id) },
                        shape = RoundedCornerShape(14.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color(0xFF21262D),
                            contentColor = PrimaryText,
                        ),
                        modifier = Modifier.size(50.dp),
                    ) {
                        Icon(
                            imageVector = if (source.requiresCameraPermission) {
                                Icons.Rounded.CameraAlt
                            } else {
                                Icons.Rounded.Extension
                            },
                            contentDescription = source.label,
                        )
                    }
                }

                Button(
                    onClick = onSubmitForSolve,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentBlue,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.solverReady) "Solve Cube" else "Solve",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorSwatchPill(
    face: FaceId,
    palette: ColorPalette,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val swatchColor = Color(palette.faceColorsArgb[face] ?: 0xFF888888L)
    val isComplete = count == 9
    val isOver = count > 9
    val badgeBg = when {
        isOver -> ErrorRed
        isComplete -> SuccessGreen
        else -> Color(0xFF0E1117)
    }
    val badgeFg = when {
        isOver -> Color.White
        isComplete -> Color(0xFF0D1117)
        else -> PrimaryText
    }
    val ringColor = when {
        selected -> AccentBlueBright
        isOver -> ErrorRed.copy(alpha = 0.7f)
        else -> PanelBorder
    }

    Surface(
        color = if (selected) AccentBlueBright.copy(alpha = 0.14f) else DarkCanvas,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(if (selected) 2.dp else 1.dp, ringColor),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(swatchColor)
                    .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    val iconTint = if (swatchColor.luminance() > 0.45f) {
                        Color(0xFF0E1117)
                    } else {
                        Color.White
                    }
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Selected ${palette.colorNames[face] ?: face.notation}",
                        tint = iconTint,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Surface(
                color = badgeBg,
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(
                    text = "$count/9",
                    color = badgeFg,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}
