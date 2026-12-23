package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.AnalysisMode
import com.example.domain.AnalysisStage
import com.example.domain.ProcessingPreset
import com.example.domain.ReportLanguage
import com.example.domain.SamplingOption
import com.example.domain.formatBytes
import com.example.domain.formatTimecode
import com.example.ui.StudioUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.ScoreRing
import com.example.ui.components.SectionHeader
import com.example.ui.components.SeverityBadge
import com.example.ui.components.StudioCard
import com.example.ui.components.VerdictBadge
import com.example.ui.components.VideoPlayerBox
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictCrimson
import com.example.ui.theme.VerdictEmerald

@Composable
fun AnalyzeVideoScreen(
    uiState: StudioUiState,
    minAcceptableScore: Double,
    onPickVideo: () -> Unit,
    onClearVideo: () -> Unit,
    onModeChange: (AnalysisMode) -> Unit,
    onSamplingChange: (SamplingOption) -> Unit,
    onPresetChange: (ProcessingPreset) -> Unit,
    onLanguageChange: (ReportLanguage) -> Unit,
    onRuhiNoirToggle: (Boolean) -> Unit,
    onAffiliateToggle: (Boolean) -> Unit,
    onStartAnalysis: () -> Unit,
    onRetryCloudAnalysis: () -> Unit,
    onCancelAnalysis: () -> Unit,
    onJumpToIssue: (Long) -> Unit,
    onToggleGateOverride: (String) -> Unit,
    onExportJson: () -> Unit,
    onExportPdf: () -> Unit
) {
    var showDetailed by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Analyze Video",
                subtitle = "On-device technical inspection + Gemini multimodal audit",
                icon = Icons.Outlined.Analytics
            )
        }

        // Upload / Preview Card
        item {
            val uri = uiState.selectedVideoUri
            if (uri == null) {
                EmptyStatePanel(
                    title = "Upload a video to inspect",
                    description = "Supports MP4, MOV, WebM (portrait, landscape & square). Original file is never modified, compressed, or resized automatically. On-device safety limit: 1 GB.",
                    actionLabel = "Choose from Gallery / Files",
                    onAction = onPickVideo,
                    icon = Icons.Outlined.UploadFile
                )
            } else {
                StudioCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        VideoPlayerBox(uriString = uri)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = uiState.selectedVideoName,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatBytes(uiState.selectedVideoSize)} • Original preserved",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VerdictEmerald
                                )
                            }
                            OutlinedButton(onClick = onPickVideo, modifier = Modifier.testTag("replace_video_btn")) {
                                Text("Replace")
                            }
                            IconButton(onClick = onClearVideo, modifier = Modifier.testTag("clear_video_btn")) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear video")
                            }
                        }

                        // Measured technical metadata preview
                        uiState.currentMetadata?.let { meta ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MetricTile("Resolution", "${meta.effectiveWidth}×${meta.effectiveHeight}", Modifier.weight(1f), tag = meta.orientationLabel)
                                MetricTile("Duration", formatTimecode(meta.durationMs), Modifier.weight(1f), tag = meta.displayAspectRatio)
                                MetricTile("FPS", meta.averageFps?.let { "%.1f".format(it) } ?: "N/A", Modifier.weight(1f), tag = if (meta.isVfrDetected == true) "VFR" else "CFR/Est")
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MetricTile("Video Codec", meta.videoCodec ?: "N/A", Modifier.weight(1f), tag = if (meta.isHdr) "HDR" else "SDR")
                                MetricTile("Audio", if (meta.hasAudio) "${meta.audioCodec ?: "Track"}" else "Silent", Modifier.weight(1f), tag = meta.audioSampleRateHz?.let { "${it / 1000} kHz" })
                                MetricTile("Bitrate", meta.videoBitrateBps?.let { "${"%.1f".format(it / 1_000_000.0)} Mbps" } ?: "N/A", Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        // Analysis Mode & Controls
        if (uiState.selectedVideoUri != null) {
            item {
                StudioCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Analysis Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AnalysisMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = uiState.analysisMode == mode,
                                    onClick = { onModeChange(mode) },
                                    label = { Text(mode.title) },
                                    modifier = Modifier.testTag("mode_${mode.name.lowercase()}")
                                )
                            }
                        }
                        Text(uiState.analysisMode.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        Text("Frame Sampling", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SamplingOption.entries.forEach { opt ->
                                FilterChip(
                                    selected = uiState.samplingOption == opt,
                                    onClick = { onSamplingChange(opt) },
                                    label = { Text(opt.label) }
                                )
                            }
                        }

                        Text("Processing Preset & Model Tier", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ProcessingPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = uiState.processingPreset == preset,
                                    onClick = { onPresetChange(preset) },
                                    label = { Text(preset.title) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Text("Report Language", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReportLanguage.entries.forEach { lang ->
                                FilterChip(
                                    selected = uiState.reportLanguage == lang,
                                    onClick = { onLanguageChange(lang) },
                                    label = { Text(lang.label, maxLines = 1) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Ruhi Noir Consistency Mode", style = MaterialTheme.typography.titleSmall)
                                Text("Preserves skin pores, natural light-pink lips & portrait continuity", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = uiState.ruhiNoirMode, onCheckedChange = onRuhiNoirToggle)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Fashion & Affiliate Mode", style = MaterialTheme.typography.titleSmall)
                                Text("Audits garment visibility, safe zones & CTA clarity", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = uiState.affiliateMode, onCheckedChange = onAffiliateToggle)
                        }

                        // Pre-flight summary
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val isFullFrame = uiState.analysisMode == AnalysisMode.FULL_FRAME
                                val plannedThumbs = when (uiState.processingPreset) {
                                    ProcessingPreset.ECONOMY -> 12
                                    ProcessingPreset.BALANCED -> 24
                                    ProcessingPreset.EXPERT -> if (isFullFrame) 48 else 36
                                }
                                val plannedGemini = minOf(uiState.analysisMode.maxGeminiFrames, uiState.processingPreset.maxFrameCap)
                                Text("PRE-FLIGHT ESTIMATE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(
                                    if (isFullFrame) {
                                        "Mode: Full Frame Analysis • EVERY decoded frame inspected locally via MediaCodec (up to $plannedThumbs thumbnails saved) • Up to $plannedGemini frames sent to Gemini (${if (uiState.processingPreset.useExpertModel) "gemini-4-hydrogen w/ failover" else "gemini-3.5-flash-lite"})."
                                    } else {
                                        "Mode: ${uiState.analysisMode.title} • Sequential MediaCodec scan (${uiState.samplingOption.label}, up to $plannedThumbs thumbnails) • Up to $plannedGemini frames sent to Gemini (${if (uiState.processingPreset.useExpertModel) "gemini-4-hydrogen w/ failover" else "gemini-3.5-flash-lite"})."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (!uiState.pipeline.isRunning) {
                            Button(
                                onClick = onStartAnalysis,
                                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("start_analysis_button")
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Run Full Reel Inspection")
                            }
                        } else {
                            OutlinedButton(
                                onClick = onCancelAnalysis,
                                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("cancel_analysis_button")
                            ) {
                                Icon(Icons.Outlined.Cancel, contentDescription = null, tint = VerdictCrimson)
                                Spacer(Modifier.width(6.dp))
                                Text("Cancel Inspection", color = VerdictCrimson)
                            }
                        }
                    }
                }
            }
        }

        // Live 12-Stage Processing Pipeline
        if (uiState.pipeline.isRunning || uiState.pipeline.completedStages.isNotEmpty()) {
            item {
                StudioCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Processing Pipeline", style = MaterialTheme.typography.titleMedium)
                            if (uiState.pipeline.isRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                        }
                        if (uiState.pipeline.statusDetail.isNotBlank()) {
                            Text(
                                text = uiState.pipeline.statusDetail,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (uiState.pipeline.isRunning && uiState.pipeline.framesTotal > 0 && uiState.pipeline.currentStage == AnalysisStage.EXTRACTING_FRAMES) {
                            LinearProgressIndicator(
                                progress = { uiState.pipeline.framesProcessed.toFloat() / uiState.pipeline.framesTotal.coerceAtLeast(1) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (uiState.pipeline.isRunning) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }

                        AnalysisStage.entries.forEach { stage ->
                            val isDone = stage in uiState.pipeline.completedStages
                            val isFailed = !uiState.pipeline.isRunning && uiState.pipeline.failedStage == stage
                            val isCurrent = uiState.pipeline.isRunning && uiState.pipeline.currentStage == stage
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        isDone -> Icons.Outlined.CheckCircle
                                        isFailed -> Icons.Outlined.WarningAmber
                                        else -> Icons.Outlined.Analytics
                                    },
                                    contentDescription = null,
                                    tint = when {
                                        isDone -> VerdictEmerald
                                        isFailed -> VerdictCrimson
                                        isCurrent -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.outline
                                    },
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (isFailed) "${stage.index}. ${stage.label} (Failed)" else "${stage.index}. ${stage.label}",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = if (isCurrent || isFailed) FontWeight.SemiBold else FontWeight.Normal
                                    ),
                                    color = when {
                                        isFailed -> VerdictCrimson
                                        isDone || isCurrent -> MaterialTheme.colorScheme.onSurface
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }

                        if (!uiState.pipeline.isRunning && uiState.pipeline.failedStage != null && uiState.pipeline.localResultsPreserved) {
                            Spacer(Modifier.height(4.dp))
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = VerdictAmber.copy(alpha = 0.14f)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        "Completed local metadata, extracted frames (${uiState.extractedFrames.size}), CV scan & audio analysis are saved. You can inspect them in Frames/Audio or retry cloud AI directly.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Button(
                                        onClick = onRetryCloudAnalysis,
                                        modifier = Modifier.fillMaxWidth().testTag("retry_analysis_button")
                                    ) {
                                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Retry AI Inspection (Keep Local Results)")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Structured Report Output
        val report = uiState.activeReport
        if (report != null) {
            item {
                StudioCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            ScoreRing(score = report.overallWeightedScore, size = 90.dp, minTarget = minAcceptableScore)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                VerdictBadge(report.verdict)
                                Text(
                                    text = report.verdictReason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Model: ${report.modelUsed} • ${report.reportLanguage.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        // Coverage Transparency Strip (Local vs Gemini)
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    "Mode: ${report.analysisMode.title}" +
                                        (if (report.processingPresetLabel.isNotBlank()) " • Preset: ${report.processingPresetLabel}" else "") +
                                        " • Est. source frames: ${report.coverage.totalSourceFramesEstimated ?: "Unknown"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "Local CV: ${report.coverage.cvEvaluatedFrames} • Saved: ${report.coverage.extractedFrames} • Skipped: ${report.coverage.skippedFrames} • Gemini: ${report.coverage.geminiEvaluatedFrames}",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        report.coverage.coveragePercentEstimated?.let { "~${it}% local" } ?: "Partial",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VerdictAmber
                                    )
                                }
                                Text(
                                    "Decoder: ${report.coverage.decoderUsed} • Time: ${"%.2f".format(report.coverage.processingTimeMs / 1000.0)}s" +
                                        (if (report.coverage.approximateFrameCount > 0) " • Approx seek: ${report.coverage.approximateFrameCount}" else ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (report.coverage.geminiSubmittedTimestampsMs.isNotEmpty()) {
                                    Text(
                                        "Gemini submitted timestamps: " + report.coverage.geminiSubmittedTimestampsMs.joinToString(", ") { formatTimecode(it) },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (report.coverage.decoderFallbackUsed || report.coverage.decodeTruncated) {
                                    Text(
                                        buildList {
                                            if (report.coverage.decoderFallbackUsed) add("Decoder fallback used${report.coverage.decoderFallbackReason?.let { ": $it" } ?: ""}")
                                            if (report.coverage.decodeTruncated) add("Decode truncated before EOS")
                                        }.joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VerdictAmber
                                    )
                                }
                                if (report.coverage.cutPairCountTotal > 0) {
                                    Text(
                                        "Cut pairs: ${report.coverage.cutPairCountIncluded}/${report.coverage.cutPairCountTotal} reviewed by Gemini" +
                                            if (report.coverage.uncoveredCutTimestampsMs.isNotEmpty()) {
                                                " • Uncovered: " + report.coverage.uncoveredCutTimestampsMs.joinToString(", ") { formatTimecode(it) }
                                            } else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (report.coverage.uncoveredCutTimestampsMs.isNotEmpty()) VerdictAmber else VerdictEmerald
                                    )
                                }
                                Text(
                                    "Identity: ${report.identityVerificationStatus}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "Lip-Sync: ${report.lipSyncVerificationStatus}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VerdictAmber
                                )
                                if (report.audioQualityLimitations.isNotBlank()) {
                                    Text(
                                        "Audio Limits: ${report.audioQualityLimitations}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (report.scoreBasedRecommendation) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = VerdictAmber.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    "Score-based recommendation (no Critical/Major issue logged). " +
                                        if (report.scoreShortfallSummary.isNotBlank()) "Largest weighted shortfalls: ${report.scoreShortfallSummary}." else "Check weighted category scores below.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.fillMaxWidth().padding(10.dp)
                                )
                            }
                        } else if (report.scoreShortfallSummary.isNotBlank() && report.overallWeightedScore < minAcceptableScore) {
                            Text(
                                "Largest weighted shortfalls below ${"%.1f".format(minAcceptableScore)}: ${report.scoreShortfallSummary}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Text("Executive Summary", style = MaterialTheme.typography.titleMedium)
                        Text(report.executiveSummary, style = MaterialTheme.typography.bodyMedium)

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onExportPdf, modifier = Modifier.weight(1f).testTag("export_pdf_btn")) {
                                Icon(Icons.Outlined.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Export PDF")
                            }
                            OutlinedButton(onClick = onExportJson, modifier = Modifier.weight(1f).testTag("export_json_btn")) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Export JSON")
                            }
                        }
                    }
                }
            }

            // Measured Temporal & Cinematography Telemetry Card
            report.temporalSummary?.let { ts ->
                item {
                    StudioCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionHeader("Measured Temporal & Cinematography", "Local sequential metrics (separate from AI judgment)")
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetricTile("Black", "${ts.blackFrameTimestampsMs.size}", Modifier.weight(1f), accentColor = if (ts.blackFrameTimestampsMs.isNotEmpty()) VerdictCrimson else VerdictEmerald)
                                MetricTile("Frozen Runs", "${ts.frozenSegmentsCount}", Modifier.weight(1f), accentColor = if (ts.frozenSegmentsCount > 0) VerdictAmber else VerdictEmerald)
                                MetricTile("Flicker", "${ts.flickerEventCount}", Modifier.weight(1f), accentColor = if (ts.flickerEventCount > 0) VerdictAmber else VerdictEmerald)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetricTile("Duplicates", "${ts.duplicateFramesCount}", Modifier.weight(1f))
                                MetricTile("Blur Frames", "${ts.blurryFrameCount}", Modifier.weight(1f))
                                MetricTile(
                                    "Scene Cuts",
                                    if (ts.sceneCutListTruncated) "${ts.totalSceneCutCount}+" else "${ts.totalSceneCutCount}",
                                    Modifier.weight(1f)
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetricTile("Avg Noise", "%.2f".format(ts.avgNoiseEstimate), Modifier.weight(1f))
                                MetricTile("Blockiness", "%.2f".format(ts.avgBlockiness), Modifier.weight(1f))
                                MetricTile("Luma Range", "%.0f".format(ts.dynamicRangeProxy), Modifier.weight(1f))
                            }
                            if (ts.limitations.isNotEmpty()) {
                                Text("ANALYSIS LIMITATIONS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                ts.limitations.forEach { lim ->
                                    Text("• $lim", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            // Cut & Continuity Review Card (every measured cut retained separately from creative judgments)
            if (report.cutReviews.isNotEmpty()) {
                item {
                    StudioCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SectionHeader("Cut & Continuity Review (${report.cutReviews.size})", "Measured cuts kept separately — tap to inspect in Frame Inspector")
                            report.cutReviews.forEach { cut ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth().clickable { onJumpToIssue(cut.cutTimestampMs) }
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(
                                                "Cut #${cut.cutIndex + 1} • ${formatTimecode(cut.cutTimestampMs)} (pair: ${cut.beforeTimestampMs?.let { formatTimecode(it) } ?: "N/A"} → ${formatTimecode(cut.afterTimestampMs)})",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                when (cut.classification) {
                                                    "deliberate_cut" -> "Deliberate"
                                                    "possible_continuity_jump" -> "Check Jump"
                                                    "pending_review" -> "Pending"
                                                    else -> "Unclear"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when (cut.classification) {
                                                    "deliberate_cut" -> VerdictEmerald
                                                    "possible_continuity_jump" -> VerdictAmber
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        }
                                        Text(cut.observation, style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            "Conf: ${cut.confidence} • ${if (cut.submittedToGemini) "Gemini reviewed" else "Local only"} • Fix: ${cut.recommendedFix}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Prioritized Editing Plan
            if (report.prioritizedEditPlan.isNotEmpty()) {
                item {
                    StudioCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SectionHeader("Prioritized Editing Plan", "Ordered by impact on realism & retention")
                            report.prioritizedEditPlan.forEachIndexed { idx, step ->
                                Text("${idx + 1}. $step", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            // Weighted Categories
            item {
                StudioCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader("Weighted Quality Scores", "Proportional weights normalize automatically")
                        report.categoryScores.forEach { cat ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "${cat.label} (${"%.0f".format(cat.weightPercent)}%)",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (cat.applicable && cat.score != null) "%.1f".format(cat.score) else "N/A",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = when {
                                            !cat.applicable || cat.score == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                            cat.score >= minAcceptableScore -> VerdictEmerald
                                            cat.score >= 8.5 -> VerdictAmber
                                            else -> VerdictCrimson
                                        }
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { if (cat.applicable && cat.score != null) (cat.score / 10.0).toFloat() else 0f },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                                )
                                if (cat.summary.isNotBlank()) {
                                    Text(cat.summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            // Critical Quality Gates
            if (report.criticalGates.isNotEmpty()) {
                item {
                    StudioCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SectionHeader("Critical Quality Gates", "Override preserves original audit finding", Icons.Outlined.Shield)
                            report.criticalGates.forEach { gate ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.small)
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (gate.triggered && !gate.userOverridden) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            tint = if (gate.triggered && !gate.userOverridden) VerdictCrimson else VerdictEmerald,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column {
                                            Text(gate.title, style = MaterialTheme.typography.titleSmall)
                                            Text(gate.evidenceNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    if (gate.triggered) {
                                        FilterChip(
                                            selected = gate.userOverridden,
                                            onClick = { onToggleGateOverride(gate.id) },
                                            label = { Text(if (gate.userOverridden) "Overridden" else "Override") }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Timestamped Issues
            if (report.issues.isNotEmpty()) {
                item {
                    SectionHeader("Timestamped Issues (${report.issues.size})", "Tap an issue to inspect frame at timestamp")
                }
                items(report.issues, key = { it.id }) { issue ->
                    StudioCard(modifier = Modifier.clickable { onJumpToIssue(issue.startMs) }) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    SeverityBadge(issue.severity)
                                    Text(issue.category, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                }
                                Text(
                                    "${formatTimecode(issue.startMs)}–${formatTimecode(issue.endMs)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(issue.description, style = MaterialTheme.typography.bodySmall)
                            Text("Why it matters: ${issue.whyItMatters}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Fix: ${issue.recommendedSolution}", style = MaterialTheme.typography.labelSmall, color = VerdictEmerald)
                            Text(
                                text = buildList {
                                    if (issue.repairableByEditing) add("Edit-repairable")
                                    if (issue.regenerationMayBeNeeded) add("May need regen")
                                    if (issue.furtherInspectionNeeded) add("Inspect closer")
                                    add("Conf: ${issue.confidence}")
                                }.joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Expandable Detailed Technical & Creative Report
            item {
                StudioCard {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showDetailed = !showDetailed }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Detailed Multi-Discipline Audit", style = MaterialTheme.typography.titleMedium)
                            Icon(
                                imageVector = if (showDetailed) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = "Toggle detailed report"
                            )
                        }
                        AnimatedVisibility(visible = showDetailed) {
                            Column(
                                modifier = Modifier.padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReportParagraph("Full Analysis", report.detailedReport)
                                ReportParagraph("Photorealism Assessment", report.photorealismNotes)
                                ReportParagraph("Character Continuity", report.characterConsistencyNotes)
                                ReportParagraph("Anatomy, Physics & Motion", report.anatomyPhysicsNotes)
                                ReportParagraph("Camera & Cinematography", report.cameraCinematographyNotes)
                                ReportParagraph("Color Grading & Micro-Detail", report.colorGradingRecommendations)
                                ReportParagraph("Audio & Lip-Sync", report.audioDialogueNotes)
                                if (report.affiliateMode && report.affiliateNotes.isNotBlank()) {
                                    ReportParagraph("Fashion & Affiliate Review", report.affiliateNotes)
                                }
                                Text(report.apiUsageNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportParagraph(title: String, body: String) {
    if (body.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}
