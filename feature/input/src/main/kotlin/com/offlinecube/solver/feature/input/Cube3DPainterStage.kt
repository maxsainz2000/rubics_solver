package com.offlinecube.solver.feature.input

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.core.gl.CubeGLSurfaceView
import com.offlinecube.solver.core.gl.CubeInteractionMode
import com.offlinecube.solver.core.gl.CubeSceneState

/** One-shot camera command queued for [Cube3DPainterStage]. */
internal data class PendingCameraCommand(
    val id: Long,
    val effect: InputEffect,
)

/**
 * Hosts [CubeGLSurfaceView] safely inside Jetpack Compose without recreating it on recomposition,
 * forwarding `ON_RESUME` / `ON_PAUSE` from [LocalLifecycleOwner] and overlaying the orientation HUD.
 */
@Composable
internal fun Cube3DPainterStage(
    cube: FaceletCube,
    palette: ColorPalette,
    visualStyle: CubeVisualStyle,
    anchor: OrientationAnchor,
    highlightedFacelets: Set<Int>,
    lowConfidenceFacelets: Set<Int>,
    cameraViewLabel: String,
    pendingCameraCommand: PendingCameraCommand?,
    onCameraCommandConsumed: (Long) -> Unit,
    onStickerTapped: (Int) -> Unit,
    onCameraViewChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnStickerTapped by rememberUpdatedState(onStickerTapped)
    val currentOnCameraViewChanged by rememberUpdatedState(onCameraViewChanged)
    val currentOnConsumed by rememberUpdatedState(onCameraCommandConsumed)

    // Created once per stage lifetime — never recreated on recomposition (Blueprint Section 9.2 #4).
    val glView = remember(context) {
        CubeGLSurfaceView(context).apply {
            this.onStickerTapped = { idx -> currentOnStickerTapped(idx) }
            this.onCameraViewChanged = { label -> currentOnCameraViewChanged(label) }
        }
    }

    DisposableEffect(lifecycleOwner, glView) {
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
            glView.onPause()
        }
    }

    val sceneState = remember(
        cube,
        palette,
        visualStyle,
        anchor,
        highlightedFacelets,
        lowConfidenceFacelets,
    ) {
        CubeSceneState(
            faceletCube = cube,
            palette = palette,
            visualStyle = visualStyle,
            anchor = anchor,
            highlightedFacelets = highlightedFacelets,
            lowConfidenceFacelets = lowConfidenceFacelets,
            activeMove = null,
            enableMotionPreview = false,
            interactionMode = CubeInteractionMode.PAINT,
        )
    }

    LaunchedEffect(glView, pendingCameraCommand) {
        val command = pendingCameraCommand ?: return@LaunchedEffect
        when (val effect = command.effect) {
            is InputEffect.OrbitToFacelets -> glView.orbitToFacelets(effect.facelets)
            InputEffect.ResetCamera -> glView.resetCamera()
            is InputEffect.NavigateToSolve -> Unit
        }
        currentOnConsumed(command.id)
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = { glView },
            update = { view ->
                view.updateSceneState(sceneState)
            },
            modifier = Modifier.fillMaxSize(),
        )

        OrientationHudOverlay(
            anchor = anchor,
            palette = palette,
            cameraViewLabel = cameraViewLabel,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp),
        )
    }
}

@Composable
internal fun OrientationHudOverlay(
    anchor: OrientationAnchor,
    palette: ColorPalette,
    cameraViewLabel: String,
    modifier: Modifier = Modifier,
) {
    val topColor = palette.colorNames[anchor.top] ?: anchor.top.notation
    val frontColor = palette.colorNames[anchor.front] ?: anchor.front.notation

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            color = Color(0xFF161B22).copy(alpha = 0.86f),
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, Color(0xFF2D3646)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Explore,
                    contentDescription = null,
                    tint = Color(0xFF58A6FF),
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "Hold: $topColor Top · $frontColor Front",
                    color = Color(0xFFE6EDF3),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (cameraViewLabel.isNotBlank() && !cameraViewLabel.equals("Front", ignoreCase = true)) {
            Surface(
                color = Color(0xFF1F6FEB).copy(alpha = 0.22f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, Color(0xFF58A6FF).copy(alpha = 0.45f)),
            ) {
                Text(
                    text = "Viewing: $cameraViewLabel side",
                    color = Color(0xFFA5D6FF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
    }
}
