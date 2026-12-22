package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.EditPlan
import com.example.domain.formatBytes
import com.example.domain.formatTimecode
import com.example.ui.StudioUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.components.VideoPlayerBox
import com.example.ui.theme.VerdictEmerald

@Composable
fun EditingStudioScreen(
    uiState: StudioUiState,
    onPickVideo: () -> Unit,
    onUpdateEditPlan: ((EditPlan) -> EditPlan) -> Unit,
    onAutoImprove: () -> Unit,
    onExportMp4: () -> Unit,
    onCancelExport: () -> Unit,
    onShareExport: (String) -> Unit
) {
    val uri = uiState.selectedVideoUri
    val meta = uiState.currentMetadata
    val plan = uiState.editPlan

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Editing Studio",
                subtitle = "Non-destructive preview & lossless MP4 trim/mux export",
                icon = Icons.Outlined.AutoFixHigh
            )
        }

        if (uri == null || meta == null) {
            item {
                EmptyStatePanel(
                    title = "Load a video to edit",
                    description = "Adjust trim in/out points, live colour preview, Instagram safe-zone guides, text overlays, and export a verified trimmed MP4 without altering your original source file.",
                    actionLabel = "Select Video",
                    onAction = onPickVideo,
                    icon = Icons.Outlined.AutoFixHigh
                )
            }
            return@LazyColumn
        }

        item {
            VideoPlayerBox(
                uriString = uri,
                editPlan = plan
            )
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onAutoImprove,
                    modifier = Modifier.weight(1f).testTag("auto_improve_btn")
                ) {
                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Auto Improve Plan")
                }
                OutlinedButton(
                    onClick = { onUpdateEditPlan { EditPlan(trimStartMs = 0L, trimEndMs = meta.durationMs) } },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Reset Edits")
                }
            }
        }

        // Trim Controls (Actually exported in MP4 remux!)
        item {
            val dur = meta.durationMs.coerceAtLeast(1000L).toFloat()
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("Trim & Audio Export", "Applied losslessly during MediaMuxer MP4 export")
                    Text("Trim Start: ${formatTimecode(plan.trimStartMs)}", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = plan.trimStartMs.toFloat().coerceIn(0f, dur),
                        onValueChange = { v ->
                            onUpdateEditPlan { it.copy(trimStartMs = v.toLong().coerceAtMost((it.trimEndMs - 500L).coerceAtLeast(0L))) }
                        },
                        valueRange = 0f..dur
                    )
                    Text("Trim End: ${formatTimecode(if (plan.trimEndMs > 0L) plan.trimEndMs else meta.durationMs)}", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = (if (plan.trimEndMs > 0L) plan.trimEndMs else meta.durationMs).toFloat().coerceIn(0f, dur),
                        onValueChange = { v ->
                            onUpdateEditPlan { it.copy(trimEndMs = v.toLong().coerceAtLeast(it.trimStartMs + 500L)) }
                        },
                        valueRange = 0f..dur
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Mute Audio Track in Export", style = MaterialTheme.typography.titleSmall)
                        Switch(checked = plan.muteAudio, onCheckedChange = { m -> onUpdateEditPlan { it.copy(muteAudio = m) } })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0, 90, 180, 270).forEach { deg ->
                            FilterChip(
                                selected = plan.rotationDegrees == deg,
                                onClick = { onUpdateEditPlan { it.copy(rotationDegrees = deg) } },
                                label = { Text("${deg}°") }
                            )
                        }
                    }
                }
            }
        }

        // Color & Overlay Live Preview Controls
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(
                        "Live Colour & Safe-Zone Preview",
                        "Preserves natural skin tone; non-destructive preview recipe"
                    )
                    SliderRow("Exposure", plan.exposureOffset, -0.8f..0.8f) { v -> onUpdateEditPlan { it.copy(exposureOffset = v) } }
                    SliderRow("Contrast", plan.contrastFactor, 0.7f..1.4f) { v -> onUpdateEditPlan { it.copy(contrastFactor = v) } }
                    SliderRow("Saturation", plan.saturationFactor, 0.5f..1.5f) { v -> onUpdateEditPlan { it.copy(saturationFactor = v) } }
                    SliderRow("Warmth", plan.warmthOffset, -0.6f..0.6f) { v -> onUpdateEditPlan { it.copy(warmthOffset = v) } }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Instagram Reels Safe-Zone Overlay", style = MaterialTheme.typography.titleSmall)
                        Switch(checked = plan.showSafeZones, onCheckedChange = { s -> onUpdateEditPlan { it.copy(showSafeZones = s) } })
                    }

                    OutlinedTextField(
                        value = plan.textOverlay,
                        onValueChange = { txt -> onUpdateEditPlan { it.copy(textOverlay = txt) } },
                        label = { Text("Text Hook Overlay Preview (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Top-Safe", "Center", "Bottom-Safe").forEach { pos ->
                            FilterChip(
                                selected = plan.textOverlayPosition == pos,
                                onClick = { onUpdateEditPlan { it.copy(textOverlayPosition = pos) } },
                                label = { Text(pos) }
                            )
                        }
                    }
                    if (plan.note.isNotBlank()) {
                        Text(plan.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // MP4 Export Action & Verification
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("MP4 Export Engine", "Original resolution & frame rate preserved by default")
                    if (uiState.isExporting) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text(uiState.exportProgressText.ifBlank { "Exporting MP4..." }, style = MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(
                                onClick = onCancelExport,
                                modifier = Modifier.testTag("cancel_export_btn")
                            ) {
                                Text("Cancel")
                            }
                        }
                    } else {
                        Button(
                            onClick = onExportMp4,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("export_mp4_button")
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Export Verified MP4")
                        }
                    }

                    uiState.latestExport?.let { exp ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = VerdictEmerald, modifier = Modifier.size(18.dp))
                            Text("Verified: ${exp.fileName}", style = MaterialTheme.typography.titleSmall, color = VerdictEmerald)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("Resolution", "${exp.width}×${exp.height}", Modifier.weight(1f))
                            MetricTile("Duration", formatTimecode(exp.durationMs), Modifier.weight(1f))
                            MetricTile("Size", formatBytes(exp.fileSizeBytes), Modifier.weight(1f))
                        }
                        Text(exp.verificationNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(
                            onClick = { onShareExport(exp.filePath) },
                            modifier = Modifier.fillMaxWidth().testTag("share_mp4_button")
                        ) {
                            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save / Share Exported MP4")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text("%.2f".format(value), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
