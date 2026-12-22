package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.automirrored.outlined.NavigateBefore
import androidx.compose.material.icons.automirrored.outlined.NavigateNext
import androidx.compose.material.icons.outlined.BurstMode
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.domain.StudioDestination
import com.example.domain.formatTimecode
import com.example.ui.StudioUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictCrimson
import com.example.ui.theme.VerdictEmerald
import java.io.File

private enum class CropPreset(val label: String, val scale: Float, val pivotY: Float) {
    FULL("Full Frame", 1f, 0.5f),
    FACE("Face / Upper", 2.2f, 0.22f),
    HANDS("Hands / Mid", 2.2f, 0.58f),
    DETAIL("Fabric / Lower", 2.4f, 0.80f)
}

@Composable
fun FrameInspectorScreen(
    uiState: StudioUiState,
    onSelectFrame: (Int) -> Unit,
    onSetCompareFrame: (Int?) -> Unit,
    onNavigate: (StudioDestination) -> Unit
) {
    val frames = uiState.extractedFrames
    if (frames.isEmpty()) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SectionHeader("Frame Inspector", "True extracted frames with CV telemetry", Icons.Outlined.BurstMode)
            EmptyStatePanel(
                title = "No frames extracted yet",
                description = "Run an analysis on your selected video to decode actual timestamped frames, measure sharpness/exposure/motion deltas, and inspect face or hand crops.",
                actionLabel = "Go to Analyze",
                onAction = { onNavigate(StudioDestination.ANALYZE) },
                icon = Icons.Outlined.BurstMode
            )
        }
        return
    }

    val activeIdx = uiState.selectedFrameIndex.coerceIn(0, frames.lastIndex)
    val frame = frames[activeIdx]
    val compareFrame = uiState.compareFrameIndex?.let { frames.getOrNull(it) }

    var zoomScale by remember(activeIdx) { mutableFloatStateOf(1f) }
    var offsetX by remember(activeIdx) { mutableFloatStateOf(0f) }
    var offsetY by remember(activeIdx) { mutableFloatStateOf(0f) }
    var activeCrop by remember { mutableStateOf(CropPreset.FULL) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Frame Inspector",
                subtitle = "${frames.size} decoded frames • ${frames.count { it.submittedToGemini }} sent to Gemini",
                icon = Icons.Outlined.BurstMode
            )
        }

        // Coverage disclosure strip
        item {
            val estTotal = uiState.currentMetadata?.estimatedFrameCount
            val covText = if (estTotal != null && estTotal > 0) {
                "~${"%.1f".format((frames.count { it.submittedToGemini }.toDouble() / estTotal) * 100.0)}% semantic"
            } else "Partial sample"
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("Source Est.", estTotal?.toString() ?: "N/A", Modifier.weight(1f))
                MetricTile("Extracted", frames.size.toString(), Modifier.weight(1f))
                MetricTile("Gemini Eval", frames.count { it.submittedToGemini }.toString(), Modifier.weight(1f), tag = covText)
            }
        }

        // Crop presets + compare toggle
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CropPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = activeCrop == preset,
                        onClick = {
                            activeCrop = preset
                            zoomScale = preset.scale
                            offsetX = 0f
                            offsetY = 0f
                        },
                        label = { Text(preset.label) }
                    )
                }
                FilterChip(
                    selected = compareFrame != null,
                    onClick = {
                        if (compareFrame == null) {
                            onSetCompareFrame((activeIdx + 1).coerceAtMost(frames.lastIndex))
                        } else {
                            onSetCompareFrame(null)
                        }
                    },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (compareFrame == null) "Compare" else "Single") }
                )
            }
        }

        // Viewport (Single Zoomable OR Side-by-Side)
        item {
            if (compareFrame == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .clip(MaterialTheme.shapes.large)
                        .background(Color.Black)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                        .pointerInput(activeIdx) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                zoomScale = (zoomScale * zoom).coerceIn(1f, 5f)
                                if (zoomScale > 1f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f; offsetY = 0f
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = File(frame.filePath),
                        contentDescription = "Frame ${frame.index} at ${formatTimecode(frame.timestampMs)}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoomScale,
                                scaleY = zoomScale,
                                translationX = offsetX,
                                translationY = offsetY,
                                transformOrigin = TransformOrigin(0.5f, activeCrop.pivotY)
                            )
                    )
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.7f)
                    ) {
                        Text(
                            text = "#${frame.index} • ${formatTimecode(frame.timestampMs)} • ${"%.1f".format(zoomScale)}x",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    if (frame.submittedToGemini) {
                        Surface(
                            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                            shape = RoundedCornerShape(6.dp),
                            color = VerdictEmerald.copy(alpha = 0.85f)
                        ) {
                            Text(
                                text = "GEMINI EVAL",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Black,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { zoomScale = 1f; offsetX = 0f; offsetY = 0f; activeCrop = CropPreset.FULL },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).testTag("reset_zoom_btn")
                    ) {
                        Icon(Icons.Outlined.ZoomOutMap, contentDescription = "Reset zoom", tint = Color.White)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("A" to frame, "B" to compareFrame).forEach { (tag, f) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clip(MaterialTheme.shapes.medium)
                                .background(Color.Black)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                        ) {
                            AsyncImage(
                                model = File(f.filePath),
                                contentDescription = "Compare frame $tag",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            Text(
                                text = "$tag • ${formatTimecode(f.timestampMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(6.dp)
                                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }

        // Frame stepping controls
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = { onSelectFrame(activeIdx - 1) },
                    enabled = activeIdx > 0,
                    modifier = Modifier.testTag("prev_frame_btn")
                ) {
                    Icon(Icons.AutoMirrored.Outlined.NavigateBefore, contentDescription = "Previous frame")
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Frame ${activeIdx + 1} / ${frames.size}  (${formatTimecode(frame.timestampMs)})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    val flags = buildList {
                        if (frame.isBlackFrame) add("BLACK")
                        if (frame.isDuplicateFrame) add("DUPLICATE")
                        if (frame.isFrozenFrame) add("FROZEN")
                        if (frame.isSceneChange) add("SCENE CUT")
                    }
                    if (flags.isNotEmpty()) {
                        Text(
                            flags.joinToString(" • "),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (frame.isBlackFrame) VerdictCrimson else VerdictAmber
                        )
                    }
                }
                IconButton(
                    onClick = { onSelectFrame(activeIdx + 1) },
                    enabled = activeIdx < frames.lastIndex,
                    modifier = Modifier.testTag("next_frame_btn")
                ) {
                    Icon(Icons.AutoMirrored.Outlined.NavigateNext, contentDescription = "Next frame")
                }
            }
        }

        // Filmstrip selector
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(frames, key = { it.index }) { f ->
                    val selected = f.index == activeIdx
                    val borderCol = when {
                        selected -> MaterialTheme.colorScheme.primary
                        f.isBlackFrame -> VerdictCrimson
                        f.isSceneChange -> VerdictAmber
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(74.dp)
                            .clickable {
                                if (compareFrame != null && f.index != activeIdx) {
                                    onSetCompareFrame(f.index)
                                } else {
                                    onSelectFrame(f.index)
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 74.dp, height = 92.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(if (selected) 2.dp else 1.dp, borderCol, RoundedCornerShape(8.dp))
                        ) {
                            AsyncImage(
                                model = File(f.filePath),
                                contentDescription = "Thumb ${f.index}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            formatTimecode(f.timestampMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Measured Computer Vision Metrics Card
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("Measured CV Frame Telemetry", "Objective pixel metrics (64×64 analysis grid)")
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Luminance", "${"%.0f".format(frame.luminanceMean)}/255", Modifier.weight(1f))
                        MetricTile("Contrast", "%.1f".format(frame.contrastStdDev), Modifier.weight(1f))
                        MetricTile("Saturation", "${"%.0f".format(frame.saturationMean * 100)}%", Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Hi Clip", "${"%.1f".format(frame.highlightClipPct)}%", Modifier.weight(1f), accentColor = if (frame.highlightClipPct > 8f) VerdictAmber else MaterialTheme.colorScheme.onSurface)
                        MetricTile("Shadow Crush", "${"%.1f".format(frame.shadowCrushPct)}%", Modifier.weight(1f))
                        MetricTile("Sharpness", "%.1f".format(frame.sharpnessScore), Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Motion Delta", "%.2f".format(frame.motionDeltaFromPrev), Modifier.weight(1f))
                        MetricTile("Dimensions", "${frame.width}×${frame.height}", Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
