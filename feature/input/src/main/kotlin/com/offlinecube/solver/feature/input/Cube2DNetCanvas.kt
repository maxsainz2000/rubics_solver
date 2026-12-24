package com.offlinecube.solver.feature.input

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube

private val UnpaintedTileColor = Color(0xFF1E2430)
private val UnpaintedBorderColor = Color(0xFF3B4454)
private val FacePlateColor = Color(0xFF131720)
private val ErrorPulseColor = Color(0xFFFF4552)
private val LowConfidencePulseColor = Color(0xFFFFC833)

/**
 * Responsive Compose [Canvas] rendering the canonical Section 3.1 unfolded 2D cross net
 * (`U` above `L F R B` above `D`) with exact tap hit-testing via [Cube2DNetHitTest].
 */
@Composable
fun Cube2DNetCanvas(
    cube: FaceletCube,
    palette: ColorPalette,
    centersLocked: Boolean,
    highlightedFacelets: Set<Int>,
    lowConfidenceFacelets: Set<Int>,
    onStickerTapped: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val paddingPx = with(density) { 16.dp.toPx() }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val currentOnTap by rememberUpdatedState(onStickerTapped)
    val textMeasurer = rememberTextMeasurer()

    val layout = remember(canvasSize, paddingPx) {
        if (canvasSize.width > 0 && canvasSize.height > 0) {
            Cube2DNetHitTest.computeLayout(
                widthPx = canvasSize.width.toFloat(),
                heightPx = canvasSize.height.toFloat(),
                paddingPx = paddingPx,
            )
        } else {
            null
        }
    }

    val needsPulse = highlightedFacelets.isNotEmpty() || lowConfidenceFacelets.isNotEmpty()
    val pulseFraction = if (needsPulse) {
        val transition = rememberInfiniteTransition(label = "net_pulse")
        val value by transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 650),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulse_alpha",
        )
        value
    } else {
        0f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { canvasSize = it }
            .semantics { contentDescription = "2D unfolded cube net editor" }
            .pointerInput(layout) {
                if (layout == null) return@pointerInput
                detectTapGestures { offset ->
                    val hitIndex = Cube2DNetHitTest.hitTest(offset.x, offset.y, layout)
                    if (hitIndex != null) {
                        currentOnTap(hitIndex)
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val activeLayout = layout ?: return@Canvas
            val faceCorner = CornerRadius(activeLayout.cellSize * 0.16f)
            val tileCorner = CornerRadius(activeLayout.cellSize * 0.14f)
            val platePadding = activeLayout.tileGap * 0.9f

            // Draw subtle dark backing plates for each 3x3 face
            for (face in FaceId.entries) {
                val fRect = Cube2DNetHitTest.faceRect(face, activeLayout)
                drawRoundRect(
                    color = FacePlateColor,
                    topLeft = Offset(fRect.left - platePadding, fRect.top - platePadding),
                    size = Size(fRect.width + platePadding * 2f, fRect.height + platePadding * 2f),
                    cornerRadius = faceCorner,
                )
            }

            // Draw all 54 stickers
            for (index in 0 until 54) {
                val rect = Cube2DNetHitTest.tileRect(index, activeLayout)
                val topLeft = Offset(rect.left, rect.top)
                val tileSize = Size(rect.width, rect.height)
                val stickerFace = cube[index]
                val isCenter = index in FaceId.CENTER_INDICES

                if (stickerFace != null) {
                    val fillColor = Color(palette.faceColorsArgb[stickerFace] ?: 0xFF888888L)
                    drawRoundRect(
                        color = fillColor,
                        topLeft = topLeft,
                        size = tileSize,
                        cornerRadius = tileCorner,
                    )
                    // Subtle inner highlight bevel
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.16f),
                        topLeft = topLeft,
                        size = tileSize,
                        cornerRadius = tileCorner,
                        style = Stroke(width = 1.dp.toPx()),
                    )

                    if (isCenter) {
                        val faceLetter = FaceId.entries[index / 9].notation
                        val inkColor = if (fillColor.luminance() > 0.45f) {
                            Color(0xFF111827).copy(alpha = 0.85f)
                        } else {
                            Color.White.copy(alpha = 0.92f)
                        }
                        val fontSp = (activeLayout.cellSize / density.density * 0.36f)
                            .coerceIn(9f, 20f).sp
                        val measured = textMeasurer.measure(
                            text = faceLetter,
                            style = TextStyle(
                                color = inkColor,
                                fontSize = fontSp,
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                        val textOffset = Offset(
                            x = rect.centerX - measured.size.width * 0.5f,
                            y = rect.centerY - measured.size.height * 0.5f -
                                if (centersLocked) activeLayout.cellSize * 0.08f else 0f,
                        )
                        drawText(measured, topLeft = textOffset)

                        if (centersLocked) {
                            drawMiniPadlock(
                                centerX = rect.centerX,
                                centerY = rect.bottom - activeLayout.cellSize * 0.22f,
                                sizePx = (activeLayout.cellSize * 0.20f).coerceIn(6f, 14f),
                                color = inkColor,
                            )
                        }
                    }
                } else {
                    drawRoundRect(
                        color = UnpaintedTileColor,
                        topLeft = topLeft,
                        size = tileSize,
                        cornerRadius = tileCorner,
                    )
                    drawRoundRect(
                        color = UnpaintedBorderColor,
                        topLeft = topLeft,
                        size = tileSize,
                        cornerRadius = tileCorner,
                        style = Stroke(width = 1.25.dp.toPx()),
                    )
                    // Small centered hollow dot marking empty slot
                    drawCircle(
                        color = UnpaintedBorderColor,
                        radius = (activeLayout.cellSize * 0.10f).coerceAtLeast(2f),
                        center = Offset(rect.centerX, rect.centerY),
                        style = Stroke(width = 1.25.dp.toPx()),
                    )
                }

                // Low-confidence amber pulsing outline (Phase 2 scan handoff)
                if (index in lowConfidenceFacelets && index !in highlightedFacelets) {
                    val strokeW = (activeLayout.cellSize * 0.09f).coerceIn(2f, 5f)
                    drawRoundRect(
                        color = LowConfidencePulseColor.copy(alpha = 0.22f * pulseFraction),
                        topLeft = topLeft,
                        size = tileSize,
                        cornerRadius = tileCorner,
                    )
                    drawRoundRect(
                        color = LowConfidencePulseColor.copy(alpha = 0.45f + 0.55f * pulseFraction),
                        topLeft = topLeft,
                        size = tileSize,
                        cornerRadius = tileCorner,
                        style = Stroke(width = strokeW),
                    )
                }

                // Validation error pulsing red outline
                if (index in highlightedFacelets) {
                    val strokeW = (activeLayout.cellSize * 0.11f).coerceIn(2.5f, 6f)
                    drawRoundRect(
                        color = ErrorPulseColor.copy(alpha = 0.26f * pulseFraction),
                        topLeft = topLeft,
                        size = tileSize,
                        cornerRadius = tileCorner,
                    )
                    drawRoundRect(
                        color = ErrorPulseColor.copy(alpha = 0.45f + 0.55f * pulseFraction),
                        topLeft = topLeft,
                        size = tileSize,
                        cornerRadius = tileCorner,
                        style = Stroke(width = strokeW),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawMiniPadlock(
    centerX: Float,
    centerY: Float,
    sizePx: Float,
    color: Color,
) {
    val bodyW = sizePx * 0.92f
    val bodyH = sizePx * 0.68f
    val bodyTop = centerY - bodyH * 0.25f
    drawRoundRect(
        color = color,
        topLeft = Offset(centerX - bodyW * 0.5f, bodyTop),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(sizePx * 0.16f),
    )
    val shackleRadius = sizePx * 0.26f
    drawArc(
        color = color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(centerX - shackleRadius, bodyTop - shackleRadius * 1.15f),
        size = Size(shackleRadius * 2f, shackleRadius * 2f),
        style = Stroke(width = (sizePx * 0.16f).coerceAtLeast(1.2f)),
    )
}
