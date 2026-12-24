package com.offlinecube.solver.feature.camera

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.feature.input.CubeDraftResult
import java.util.concurrent.Executors
import kotlin.math.roundToInt

private val ScannerBg = Color(0xFF0E1117)
private val ScannerCard = Color(0xD9161B22)
private val ScannerBorder = Color(0xFF30363D)
private val AccentBlue = Color(0xFF58A6FF)
private val AccentGreen = Color(0xFF2ECC71)
private val AccentAmber = Color(0xFFF5A623)

/**
 * Full-screen offline CameraX 1.7.0 guided 6-face cube scanner screen.
 *
 * Handles runtime `CAMERA` permission, binds `Preview` + `ImageAnalysis`
 * (`STRATEGY_KEEP_ONLY_LATEST`), displays live CIELAB glare-trimmed preview dots inside a 3×3
 * reticle with a 5-segment stability ring, guides the user through `F -> R -> B -> L -> U -> D`
 * relative to [anchor], and emits a balanced [CubeDraftResult] when complete.
 */
@Composable
fun CameraScanScreen(
    anchor: OrientationAnchor,
    palette: ColorPalette,
    onResult: (CubeDraftResult) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionRequested by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        permissionRequested = true
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !permissionRequested) {
            permissionRequested = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val controller = remember(anchor, palette) {
        CameraScanController(
            anchor = anchor,
            palette = palette,
        )
    }
    val uiState by controller.uiState.collectAsState()
    val completedDraft by controller.completedDraft.collectAsState()

    LaunchedEffect(completedDraft) {
        completedDraft?.let { draft -> onResult(draft) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ScannerBg),
    ) {
        if (!hasCameraPermission) {
            CameraPermissionFallback(
                onRetry = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                onBackToManual = onCancel,
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
            )
        } else {
            CameraScannerContent(
                uiState = uiState,
                controller = controller,
                onCancel = onCancel,
            )
        }
    }
}

@Composable
private fun CameraScannerContent(
    uiState: CameraScanUiState,
    controller: CameraScanController,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    val analysisExecutor = remember {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "cube-camera-analyzer").apply { isDaemon = true }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            analysisExecutor.shutdown()
        }
    }

    LaunchedEffect(lifecycleOwner, controller) {
        val cameraProvider = try {
            ProcessCameraProvider.awaitInstance(context)
        } catch (t: Throwable) {
            cameraError = "Unable to initialize camera: ${t.message ?: "unknown error"}"
            return@LaunchedEffect
        }
        cameraProviderRef = cameraProvider

        val preview = Preview.Builder()
            .build()
            .also { useCase ->
                useCase.setSurfaceProvider { request ->
                    surfaceRequest = request
                }
            }

        val imageAnalysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .build()
            .also { analysis ->
                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    try {
                        val extracted = GlareTrimmedColorExtractor.extractFaceSample(imageProxy)
                        controller.onFrameSampled(
                            labColors = extracted.labColors,
                            rgbPreviews = extracted.rgbPreviews,
                        )
                    } catch (t: Throwable) {
                        controller.setError("Frame analysis skipped: ${t.message ?: "error"}")
                    } finally {
                        imageProxy.close()
                    }
                }
            }

        try {
            cameraProvider.unbindAll()
            val camera = cameraProvider.bindToLifecycle(
                lifecycleOwner = lifecycleOwner,
                cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageAnalysis,
            )
            boundCamera = camera
            cameraError = null
        } catch (t: Throwable) {
            cameraError = "No compatible rear camera available."
            controller.setError(cameraError)
        }
    }

    DisposableEffect(lifecycleOwner) {
        onDispose {
            boundCamera?.cameraControl?.enableTorch(false)
            cameraProviderRef?.unbindAll()
        }
    }

    val hasFlash = boundCamera?.cameraInfo?.hasFlashUnit() == true
    LaunchedEffect(boundCamera, uiState.torchEnabled, hasFlash) {
        if (hasFlash) {
            boundCamera?.cameraControl?.enableTorch(uiState.torchEnabled)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // CameraX 1.7.0 Compose Preview surface
        val request = surfaceRequest
        if (request != null) {
            CameraXViewfinder(
                surfaceRequest = request,
                modifier = Modifier.fillMaxSize(),
                alignment = Alignment.Center,
                contentScale = ContentScale.Crop,
            )
        }

        // Translucent 3×3 alignment reticle with live stability ring and sampled color dots
        ReticleOverlay(
            steadyCount = uiState.steadyFrameCount,
            requiredCount = uiState.requiredSteadyFrames,
            livePreviewRgb = uiState.livePreviewRgb,
            isInCooldown = uiState.isInTransitionCooldown,
            modifier = Modifier.fillMaxSize(),
        )

        // Foreground HUD chrome
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar: Cancel + 6-face progress strip + Torch toggle
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(ScannerCard)
                            .border(1.dp, ScannerBorder, CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel scan",
                            tint = Color.White,
                        )
                    }

                    Text(
                        text = if (uiState.isComplete) {
                            "Scan Complete"
                        } else {
                            "Face ${uiState.currentStepIndex + 1} of 6 · ${uiState.currentColorName}"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )

                    IconButton(
                        onClick = { controller.toggleTorch() },
                        enabled = hasFlash || boundCamera == null,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                if (uiState.torchEnabled) AccentAmber.copy(alpha = 0.25f) else ScannerCard,
                            )
                            .border(
                                width = 1.dp,
                                color = if (uiState.torchEnabled) AccentAmber else ScannerBorder,
                                shape = CircleShape,
                            ),
                    ) {
                        Icon(
                            imageVector = if (uiState.torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = if (uiState.torchEnabled) "Disable torch" else "Enable torch",
                            tint = if (uiState.torchEnabled) AccentAmber else Color.White,
                        )
                    }
                }

                // 6-face sequence strip: F R B L U D
                FaceProgressStrip(
                    uiState = uiState,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Animated flip-direction instruction card
                FlipInstructionCard(
                    uiState = uiState,
                    cameraError = cameraError,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Bottom bar: stability status + Undo / Capture / Recapture
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    color = ScannerCard,
                    shape = RoundedCornerShape(999.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, ScannerBorder),
                ) {
                    Text(
                        text = when {
                            uiState.isProcessingFinalResult -> "Balancing 54 stickers…"
                            uiState.isInTransitionCooldown -> "Face captured! Rotate to next face…"
                            uiState.steadyFrameCount > 0 ->
                                "Hold steady · ${uiState.steadyFrameCount}/${uiState.requiredSteadyFrames}"
                            else -> "Align all 9 stickers inside the grid"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.isInTransitionCooldown) AccentGreen else Color(0xFFD0D7DE),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { controller.undoLastFace() },
                        enabled = uiState.canUndo,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = ScannerCard,
                            contentColor = Color.White,
                            disabledContentColor = Color.White.copy(alpha = 0.35f),
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Undo")
                    }

                    Button(
                        onClick = { controller.captureCurrentFaceNow() },
                        enabled = !uiState.isComplete &&
                            !uiState.isProcessingFinalResult &&
                            uiState.livePreviewRgb.size == 9,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentBlue,
                            contentColor = Color(0xFF0B1117),
                        ),
                        modifier = Modifier.size(68.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CameraAlt,
                            contentDescription = "Capture face now",
                            modifier = Modifier.size(28.dp),
                        )
                    }

                    OutlinedButton(
                        onClick = { controller.recaptureCurrentFace() },
                        enabled = !uiState.isComplete && !uiState.isProcessingFinalResult,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = ScannerCard,
                            contentColor = Color.White,
                            disabledContentColor = Color.White.copy(alpha = 0.35f),
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Reset")
                    }
                }
            }
        }
    }
}

@Composable
private fun FaceProgressStrip(
    uiState: CameraScanUiState,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(ScannerCard)
            .border(1.dp, ScannerBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (slot in ScanFaceSlot.SEQUENCE) {
            val faceId = slot.targetFace(uiState.anchor)
            val swatchArgb = uiState.palette.faceColorsArgb[faceId] ?: 0xFF888888L
            val isCompleted = slot in uiState.completedSlots
            val isCurrent = slot == uiState.currentSlot

            val borderColor = when {
                isCurrent -> AccentBlue
                isCompleted -> AccentGreen
                else -> ScannerBorder
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isCurrent) AccentBlue.copy(alpha = 0.16f) else Color.Transparent,
                    )
                    .border(
                        width = if (isCurrent) 1.5.dp else 1.dp,
                        color = borderColor,
                        shape = RoundedCornerShape(10.dp),
                    )
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(swatchArgb))
                        .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isCompleted) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Captured",
                            tint = Color(0xFF0E1117),
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
                Text(
                    text = slot.shortCode,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    color = if (isCurrent || isCompleted) Color.White else Color(0xFF8B949E),
                )
            }
        }
    }
}

@Composable
private fun FlipInstructionCard(
    uiState: CameraScanUiState,
    cameraError: String?,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "flipPrompt")
    val nudge by infiniteTransition.animateFloat(
        initialValue = -6f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "flipNudge",
    )

    Surface(
        color = ScannerCard,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = if (cameraError != null) Color(0xFFF85149) else ScannerBorder,
        ),
        modifier = modifier,
    ) {
        AnimatedContent(
            targetState = (cameraError ?: uiState.flipInstruction) to
                (uiState.currentSlot?.flipDirection ?: FlipDirection.NONE),
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "flipInstruction",
        ) { (text, direction) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (direction != FlipDirection.NONE && cameraError == null) {
                    val icon = when (direction) {
                        FlipDirection.ROTATE_LEFT -> Icons.AutoMirrored.Filled.ArrowBack
                        FlipDirection.TILT_DOWN -> Icons.Default.ArrowDownward
                        FlipDirection.TILT_UP -> Icons.Default.ArrowUpward
                        FlipDirection.NONE -> Icons.Default.CameraAlt
                    }
                    val offset = when (direction) {
                        FlipDirection.ROTATE_LEFT -> IntOffset(nudge.roundToInt(), 0)
                        FlipDirection.TILT_DOWN, FlipDirection.TILT_UP -> IntOffset(0, nudge.roundToInt())
                        FlipDirection.NONE -> IntOffset.Zero
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(AccentBlue.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier
                                .size(18.dp)
                                .offset { offset },
                        )
                    }
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (cameraError != null) Color(0xFFFFA198) else Color.White,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ReticleOverlay(
    steadyCount: Int,
    requiredCount: Int,
    livePreviewRgb: List<RgbSample>,
    isInCooldown: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val side = size.minDimension * 0.66f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val rect = Rect(left, top, left + side, top + side)
        val cornerRadius = CornerRadius(24f, 24f)

        // Subtle outer scrim leaving the 3×3 square crystal clear
        val scrimPath = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addRoundRect(RoundRect(rect, cornerRadius))
        }
        drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.48f))

        // Stability ring segments around the reticle (0..requiredCount)
        val totalSegments = requiredCount.coerceAtLeast(1)
        val segRingPad = 14f
        val ringRect = Rect(
            left - segRingPad,
            top - segRingPad,
            left + side + segRingPad,
            top + side + segRingPad,
        )
        val ringSize = Size(ringRect.width, ringRect.height)
        val gapDeg = 6f
        val sweepDeg = (360f / totalSegments) - gapDeg
        val ringColor = if (isInCooldown || steadyCount >= totalSegments) AccentGreen else AccentBlue

        for (i in 0 until totalSegments) {
            val startDeg = -90f + i * (360f / totalSegments) + gapDeg / 2f
            val active = isInCooldown || i < steadyCount
            drawArc(
                color = if (active) ringColor else Color.White.copy(alpha = 0.22f),
                startAngle = startDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = ringRect.topLeft,
                size = ringSize,
                style = Stroke(width = 7f, cap = StrokeCap.Round),
            )
        }

        // Outer reticle frame
        drawRoundRect(
            color = if (isInCooldown) AccentGreen else Color.White.copy(alpha = 0.85f),
            topLeft = rect.topLeft,
            size = rect.size,
            cornerRadius = cornerRadius,
            style = Stroke(width = 3f),
        )

        // 3×3 inner grid and live sampled preview dots
        val cellSize = side / 3f
        val gridStroke = Color.White.copy(alpha = 0.55f)
        for (i in 1..2) {
            val x = left + cellSize * i
            val y = top + cellSize * i
            drawLine(gridStroke, Offset(x, top), Offset(x, top + side), strokeWidth = 2f)
            drawLine(gridStroke, Offset(left, y), Offset(left + side, y), strokeWidth = 2f)
        }

        for (row in 0 until 3) {
            for (col in 0 until 3) {
                val cellIndex = row * 3 + col
                val cx = left + (col + 0.5f) * cellSize
                val cy = top + (row + 0.5f) * cellSize

                // Inner 40% crop guide rectangle
                val innerSize = cellSize * 0.40f
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.35f),
                    topLeft = Offset(cx - innerSize / 2f, cy - innerSize / 2f),
                    size = Size(innerSize, innerSize),
                    cornerRadius = CornerRadius(8f, 8f),
                    style = Stroke(width = 1.5f),
                )

                // Live extracted median preview dot
                val preview = livePreviewRgb.getOrNull(cellIndex)
                if (preview != null) {
                    val dotRadius = cellSize * 0.14f
                    drawCircle(
                        color = Color(preview.r, preview.g, preview.b),
                        radius = dotRadius,
                        center = Offset(cx, cy),
                    )
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.55f),
                        radius = dotRadius,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.5f),
                    )
                }
            }
        }
    }
}

@Composable
private fun CameraPermissionFallback(
    onRetry: () -> Unit,
    onBackToManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(AccentBlue.copy(alpha = 0.15f))
                .border(1.dp, AccentBlue.copy(alpha = 0.45f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = null,
                tint = AccentBlue,
                modifier = Modifier.size(34.dp),
            )
        }

        Spacer(Modifier.height(20.dp))

        Text(
            text = "Camera Access Needed",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = "Offline Cube Solver uses your camera strictly on-device to read the 6 faces of your cube. Zero images leave your phone and no internet permission exists.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFF9EA7B3),
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(28.dp))

        Button(
            onClick = onRetry,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AccentBlue,
                contentColor = Color(0xFF0E1117),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            Text("Retry Camera Permission", fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(12.dp))

        OutlinedButton(
            onClick = onBackToManual,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            Text("Back to Manual Paint", fontWeight = FontWeight.Medium)
        }
    }
}
