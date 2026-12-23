package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.EditPlan
import com.example.domain.EnhancementConfig
import com.example.domain.ModelSlotId
import com.example.domain.StudioDestination
import com.example.domain.TimelineSegmentEdit
import com.example.domain.formatBytes
import com.example.domain.formatTimecode
import com.example.ui.StudioUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.components.VideoPlayerBox
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictEmerald

private enum class EditTab(val label: String) {
    COLOUR("Colour"),
    TIMELINE("Timeline"),
    TEXT("Text"),
    AUDIO("Audio"),
    ENHANCE("Enhance"),
    EXPORT("Export")
}

@Composable
fun EditingStudioScreen(
    uiState: StudioUiState,
    onPickVideo: () -> Unit,
    onPickMusic: () -> Unit,
    onClearMusic: () -> Unit,
    onUpdateEditPlan: ((EditPlan) -> EditPlan) -> Unit,
    onUndoEditPlan: () -> Unit = {},
    onAutoImprove: () -> Unit,
    onToggleProposal: (String) -> Unit,
    onApplyApprovedProposals: () -> Unit,
    onExportMp4: () -> Unit,
    onCancelExport: () -> Unit,
    onShareExport: (String) -> Unit,
    onSaveExportMp4: (String) -> Unit = {},
    onUpdateEnhancementConfig: ((EnhancementConfig) -> EnhancementConfig) -> Unit,
    onRefreshDeviceProfile: () -> Unit,
    onImportModel: (ModelSlotId) -> Unit,
    onRemoveModel: (ModelSlotId) -> Unit,
    onEnhanceVideo: () -> Unit,
    onCancelEnhancement: () -> Unit,
    onNavigate: (StudioDestination) -> Unit
) {
    val uri = uiState.selectedVideoUri
    val meta = uiState.currentMetadata
    val plan = uiState.editPlan
    var activeTab by remember { mutableStateOf(EditTab.COLOUR) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Editing Studio",
                subtitle = "Phase 3 & 4 • Media3 GPU Editing, Denoise, Detail, Interpolation & ONNX Runtime",
                icon = Icons.Outlined.AutoFixHigh
            )
        }

        if (uri == null || meta == null) {
            item {
                EmptyStatePanel(
                    title = "Load a video to edit",
                    description = "Apply real GPU colour grading, skin-tone protection, multi-segment cuts, timed text burn-in, audio mixing, and export verified MP4s without altering your original source file.",
                    actionLabel = "Select Video",
                    onAction = onPickVideo,
                    icon = Icons.Outlined.AutoFixHigh
                )
            }
            return@LazyColumn
        }

        item {
            VideoPlayerBox(uriString = uri, editPlan = plan)
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EditTab.entries.forEach { tab ->
                        FilterChip(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            label = { Text(tab.label) },
                            modifier = Modifier.testTag("edit_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }
            if (plan.note.isNotBlank()) {
                Text(
                    plan.note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }

        item {
            when (activeTab) {
                EditTab.COLOUR -> ColourGradingPanel(plan = plan, onUpdateEditPlan = onUpdateEditPlan)
                EditTab.TIMELINE -> TimelinePanel(
                    plan = plan,
                    sourceDurationMs = meta.durationMs,
                    onUpdateEditPlan = onUpdateEditPlan,
                    onScanPhase2Proposals = onAutoImprove,
                    onToggleProposal = onToggleProposal,
                    onApplyApprovedProposals = onApplyApprovedProposals
                )
                EditTab.TEXT -> TextOverlaysPanel(
                    plan = plan,
                    sourceDurationMs = meta.durationMs,
                    onUpdateEditPlan = onUpdateEditPlan
                )
                EditTab.AUDIO -> AudioEditPanel(
                    plan = plan,
                    onUpdateEditPlan = onUpdateEditPlan,
                    onPickMusic = onPickMusic,
                    onClearMusic = onClearMusic
                )
                EditTab.ENHANCE -> EnhancementStudioPanel(
                    uiState = uiState,
                    sourceFps = meta.averageFps,
                    onUpdateConfig = onUpdateEnhancementConfig,
                    onRefreshDeviceProfile = onRefreshDeviceProfile,
                    onImportModel = onImportModel,
                    onRemoveModel = onRemoveModel,
                    onEnhanceVideo = onEnhanceVideo,
                    onCancelEnhancement = onCancelEnhancement,
                    onShareEnhanced = onShareExport,
                    onSaveEnhanced = onSaveExportMp4,
                    onNavigate = onNavigate
                )
                EditTab.EXPORT -> ExportSettingsPanel(
                    plan = plan,
                    encoderCaps = uiState.encoderCapabilities,
                    srcWidth = meta.width,
                    srcHeight = meta.height,
                    onUpdateEditPlan = onUpdateEditPlan
                )
            }
        }

        // Persistent Export & Verification Card
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Media3 MP4 Export & Verify", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = onUndoEditPlan,
                                enabled = uiState.canUndoEditPlan,
                                modifier = Modifier.testTag("undo_edit_plan_btn")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo last edit", modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Undo")
                            }
                            OutlinedButton(onClick = {
                                onUpdateEditPlan {
                                    EditPlan(
                                        trimStartMs = 0L,
                                        trimEndMs = meta.durationMs,
                                        segments = listOf(TimelineSegmentEdit(startMs = 0L, endMs = meta.durationMs, label = "Main Clip"))
                                    )
                                }
                            }) { Text("Reset") }
                        }
                    }

                    if (uiState.isExporting || uiState.isVerifyingExport) {
                        val frac = uiState.exportProgressFraction
                        if (frac != null) {
                            LinearProgressIndicator(progress = { frac.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(uiState.exportProgressText.ifBlank { "Rendering MP4..." }, style = MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(onClick = onCancelExport, modifier = Modifier.testTag("cancel_export_btn")) {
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
                            Text("Export & Verify MP4")
                        }
                    }

                    uiState.latestExport?.let { exp ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = VerdictEmerald, modifier = Modifier.size(18.dp))
                            Text("${exp.exportMode}: ${exp.fileName}", style = MaterialTheme.typography.titleSmall, color = VerdictEmerald)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("Resolution", "${exp.width}×${exp.height}", Modifier.weight(1f))
                            MetricTile("Duration", formatTimecode(exp.durationMs), Modifier.weight(1f))
                            MetricTile("Size", formatBytes(exp.fileSizeBytes), Modifier.weight(1f))
                        }
                        Text(exp.verificationNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        exp.comparison?.let { cmp ->
                            if (cmp.remainingDefects.isNotEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = VerdictAmber, modifier = Modifier.size(16.dp))
                                    Text("${cmp.remainingDefects.size} post-export item(s) to review", style = MaterialTheme.typography.labelMedium, color = VerdictAmber)
                                }
                                cmp.remainingDefects.forEach { d ->
                                    Text("• $d", style = MaterialTheme.typography.bodySmall, color = VerdictAmber)
                                }
                            } else {
                                Text(
                                    "✓ Phase 2 local checks passed (${cmp.audioSyncStatus})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = VerdictEmerald
                                )
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onNavigate(StudioDestination.COMPARE) },
                                modifier = Modifier.weight(1f).testTag("open_compare_btn")
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Compare")
                            }
                            OutlinedButton(
                                onClick = { onSaveExportMp4(exp.filePath) },
                                modifier = Modifier.weight(1f).testTag("save_mp4_button")
                            ) {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save MP4")
                            }
                            Button(
                                onClick = { onShareExport(exp.filePath) },
                                modifier = Modifier.weight(1f).testTag("share_mp4_button")
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Share")
                            }
                        }
                    }
                }
            }
        }
    }
}
