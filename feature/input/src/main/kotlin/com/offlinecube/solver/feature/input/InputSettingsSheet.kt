package com.offlinecube.solver.feature.input

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.OrientationAnchor

private val SheetBg = Color(0xFF161B22)
private val SheetCardBg = Color(0xFF0E1117)
private val SheetBorder = Color(0xFF2B3444)
private val SheetTextPrimary = Color(0xFFF0F6FC)
private val SheetTextSecondary = Color(0xFF8B949E)
private val SheetAccent = Color(0xFF58A6FF)

/**
 * Settings modal sheet for palette selection, stickered/stickerless style,
 * holding orientation anchor (`OrientationAnchor.ALL_24`), center lock toggle, and quick actions.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun InputSettingsSheet(
    state: InputUiState,
    onIntent: (InputIntent) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SheetBg,
        contentColor = SheetTextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                text = "Cube Settings",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = SheetTextPrimary,
            )

            // Palette selector
            SectionHeader("Color Palette")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ColorPalette.ALL_PRESETS.forEach { preset ->
                    PaletteOptionRow(
                        palette = preset,
                        selected = state.palette.id == preset.id,
                        onClick = { onIntent(InputIntent.SetPalette(preset)) },
                    )
                }
            }

            HorizontalDivider(color = SheetBorder)

            // Visual style toggle
            SectionHeader("Visual Style")
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val styles = listOf(
                    CubeVisualStyle.CLASSIC_STICKERED to "Classic Stickered",
                    CubeVisualStyle.STICKERLESS to "Modern Stickerless",
                )
                styles.forEachIndexed { idx, (style, label) ->
                    SegmentedButton(
                        selected = state.visualStyle == style,
                        onClick = { onIntent(InputIntent.SetVisualStyle(style)) },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = styles.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = SheetAccent.copy(alpha = 0.22f),
                            activeContentColor = SheetAccent,
                            activeBorderColor = SheetAccent.copy(alpha = 0.6f),
                            inactiveContainerColor = SheetCardBg,
                            inactiveContentColor = SheetTextSecondary,
                            inactiveBorderColor = SheetBorder,
                        ),
                    ) {
                        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            HorizontalDivider(color = SheetBorder)

            // Holding Orientation Anchor picker
            val topName = state.palette.colorNames[state.anchor.top] ?: state.anchor.top.notation
            val frontName = state.palette.colorNames[state.anchor.front] ?: state.anchor.front.notation
            val rightName = state.palette.colorNames[state.anchor.right] ?: state.anchor.right.notation

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader("Holding Orientation")
                Surface(
                    color = SheetAccent.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, SheetAccent.copy(alpha = 0.35f)),
                ) {
                    Text(
                        text = "Hold: $topName Top · $frontName Front  (Right: $rightName)",
                        color = Color(0xFFA5D6FF),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }

                Text(
                    text = "Top Face",
                    fontSize = 12.sp,
                    color = SheetTextSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FaceId.entries.forEach { topCandidate ->
                        val selected = state.anchor.top == topCandidate
                        AnchorFaceChip(
                            face = topCandidate,
                            palette = state.palette,
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    val nextAnchor = if (
                                        state.anchor.front != topCandidate &&
                                        state.anchor.front != topCandidate.opposite
                                    ) {
                                        OrientationAnchor(top = topCandidate, front = state.anchor.front)
                                    } else {
                                        OrientationAnchor.ALL_24.first { it.top == topCandidate }
                                    }
                                    onIntent(InputIntent.SetAnchor(nextAnchor))
                                }
                            },
                        )
                    }
                }

                Text(
                    text = "Front Face (orthogonal)",
                    fontSize = 12.sp,
                    color = SheetTextSecondary,
                )
                val validFronts = OrientationAnchor.ALL_24
                    .filter { it.top == state.anchor.top }
                    .map { it.front }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    validFronts.forEach { frontCandidate ->
                        val selected = state.anchor.front == frontCandidate
                        AnchorFaceChip(
                            face = frontCandidate,
                            palette = state.palette,
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    onIntent(
                                        InputIntent.SetAnchor(
                                            OrientationAnchor(top = state.anchor.top, front = frontCandidate),
                                        ),
                                    )
                                }
                            },
                        )
                    }
                }
            }

            HorizontalDivider(color = SheetBorder)

            // Center lock switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (state.centersLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = null,
                        tint = if (state.centersLocked) SheetAccent else SheetTextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = "Lock Centers",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = SheetTextPrimary,
                        )
                        Text(
                            text = "Prevent accidental changes to the 6 center stickers",
                            fontSize = 11.sp,
                            color = SheetTextSecondary,
                        )
                    }
                }
                Switch(
                    checked = state.centersLocked,
                    onCheckedChange = { onIntent(InputIntent.SetCentersLocked(it)) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Color(0xFF1F6FEB),
                    ),
                )
            }

            HorizontalDivider(color = SheetBorder)

            // Quick actions
            SectionHeader("Quick Actions")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickActionButton(
                    icon = Icons.Rounded.Shuffle,
                    label = "Random Demo Scramble",
                    onClick = {
                        onIntent(InputIntent.LoadDemoScramble)
                        onDismiss()
                    },
                )
                QuickActionButton(
                    icon = Icons.Rounded.CheckCircle,
                    label = "Reset to Solved",
                    onClick = {
                        onIntent(InputIntent.ResetToSolved)
                        onDismiss()
                    },
                )
                QuickActionButton(
                    icon = Icons.Rounded.ClearAll,
                    label = "Clear to Centers",
                    onClick = {
                        onIntent(InputIntent.ClearToCenters)
                        onDismiss()
                    },
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = SheetTextSecondary,
    )
}

@Composable
private fun PaletteOptionRow(
    palette: ColorPalette,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) SheetAccent.copy(alpha = 0.14f) else SheetCardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (selected) SheetAccent else SheetBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = palette.displayName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = SheetTextPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FaceId.entries.forEach { face ->
                        val color = Color(palette.faceColorsArgb[face] ?: 0xFF888888L)
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(color)
                                .border(0.75.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                        )
                    }
                }
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected",
                    tint = SheetAccent,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun AnchorFaceChip(
    face: FaceId,
    palette: ColorPalette,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val swatchColor = Color(palette.faceColorsArgb[face] ?: 0xFF888888L)
    val label = palette.colorNames[face] ?: face.notation
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(swatchColor)
                    .border(0.75.dp, Color.White.copy(alpha = 0.35f), CircleShape),
            )
        },
        label = {
            Text(text = label, fontSize = 12.sp)
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = SheetCardBg,
            labelColor = SheetTextSecondary,
            selectedContainerColor = SheetAccent.copy(alpha = 0.22f),
            selectedLabelColor = SheetTextPrimary,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = SheetBorder,
            selectedBorderColor = SheetAccent,
        ),
    )
}

@Composable
private fun QuickActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, SheetBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = SheetTextPrimary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                color = SheetTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
