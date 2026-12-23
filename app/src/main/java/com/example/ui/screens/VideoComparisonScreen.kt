package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.data.local.ProjectEntity
import com.example.domain.EditPlan
import com.example.domain.EnhancementResult
import com.example.domain.ExportInspectionComparison
import com.example.domain.RenderPlanResolver
import com.example.domain.ResolvedRenderPlan
import com.example.domain.StudioDestination
import com.example.domain.ThreeWayComparison
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.formatBytes
import com.example.domain.formatTimecode
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictCrimson
import com.example.ui.theme.VerdictEmerald
import kotlinx.coroutines.delay
import java.io.File

private enum class CompareSort(val label: String) {
    OVERALL("Overall"),
    HOOK("Hook"),
    REALISM("Realism"),
    MOTION("Motion"),
    RETENTION("Retention")
}

@Composable
fun VideoComparisonScreen(
    projects: List<ProjectEntity>,
    minAcceptableScore: Double = 9.5,
    originalVideoUri: String? = null,
    exportedFilePath: String? = null,
    exportComparison: ExportInspectionComparison? = null,
    latestEnhancement: EnhancementResult? = null,
    editPlan: EditPlan? = null,
    sourceMeta: VideoTechnicalMetadata? = null,
    onNavigate: (StudioDestination) -> Unit
) {
    var sortBy by remember { mutableStateOf(CompareSort.OVERALL) }
    val sorted = remember(projects, sortBy) {
        when (sortBy) {
            CompareSort.OVERALL -> projects.sortedByDescending { it.originalScore }
            CompareSort.HOOK -> projects.sortedByDescending { it.hookScore ?: -1.0 }
            CompareSort.REALISM -> projects.sortedByDescending { it.photorealismScore ?: -1.0 }
            CompareSort.MOTION -> projects.sortedByDescending { it.motionScore ?: -1.0 }
            CompareSort.RETENTION -> projects.sortedByDescending { it.retentionScore ?: -1.0 }
        }
    }

    val hasExported = !exportedFilePath.isNullOrBlank() && File(exportedFilePath).exists()
    val hasEnhanced = latestEnhancement != null && File(latestEnhancement.filePath).exists()
    var compareTargetEnhanced by remember(hasEnhanced, hasExported) { mutableStateOf(hasEnhanced && !hasExported) }
    val activeRightPath = when {
        compareTargetEnhanced && hasEnhanced -> latestEnhancement.filePath
        hasExported -> exportedFilePath
        hasEnhanced -> latestEnhancement.filePath
        else -> null
    }
    val activeRightLabel = if (activeRightPath != null && activeRightPath == latestEnhancement?.filePath) {
        "ENHANCED EXPORT"
    } else {
        "EDITED EXPORT"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Video Comparison",
                subtitle = "Synchronized Original vs Edited/Enhanced playback + 3-way verified metrics",
                icon = Icons.AutoMirrored.Outlined.CompareArrows
            )
        }

        // Toggle between Edited & Enhanced in synchronized dual player when both exist
        if (hasExported && hasEnhanced) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !compareTargetEnhanced,
                        onClick = { compareTargetEnhanced = false },
                        label = { Text("Original vs Edited") }
                    )
                    FilterChip(
                        selected = compareTargetEnhanced,
                        onClick = { compareTargetEnhanced = true },
                        label = { Text("Original vs Enhanced") }
                    )
                }
            }
        }

        // Phase 3 / 4 Synchronized Dual ExoPlayer + Verified Metric Table
        if (!originalVideoUri.isNullOrBlank() && !activeRightPath.isNullOrBlank()) {
            item {
                SynchronizedComparisonSection(
                    originalUri = originalVideoUri,
                    exportedPath = activeRightPath,
                    rightLabel = activeRightLabel,
                    comparison = if (activeRightLabel == "EDITED EXPORT") exportComparison else null,
                    resolvedPlan = remember(editPlan, sourceMeta) {
                        if (editPlan != null) RenderPlanResolver.resolve(editPlan, sourceMeta) else null
                    }
                )
            }
        }

        // Phase 4 Honest 3-Way Comparison Table (Original vs Edited vs Enhanced)
        latestEnhancement?.threeWayComparison?.let { threeWay ->
            item {
                ThreeWayComparisonCard(threeWay = threeWay)
            }
        }

        if (projects.isEmpty() && activeRightPath.isNullOrBlank()) {
            item {
                EmptyStatePanel(
                    title = "No analyzed videos to compare",
                    description = "Export an edited or enhanced MP4 for synchronized comparison, or analyze two or more takes to rank them side-by-side.",
                    actionLabel = "Analyze a Video",
                    onAction = { onNavigate(StudioDestination.ANALYZE) },
                    icon = Icons.AutoMirrored.Outlined.CompareArrows
                )
            }
            return@LazyColumn
        }

        if (projects.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompareSort.entries.forEach { opt ->
                        FilterChip(
                            selected = sortBy == opt,
                            onClick = { sortBy = opt },
                            label = { Text("Sort: ${opt.label}") }
                        )
                    }
                }
            }

            val winner = sorted.firstOrNull()
            if (winner != null && sorted.size > 1) {
                item {
                    StudioCard {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Outlined.EmojiEvents, contentDescription = null, tint = VerdictEmerald, modifier = Modifier.size(28.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("STRONGEST CANDIDATE (${sortBy.label.uppercase()})", style = MaterialTheme.typography.labelSmall, color = VerdictEmerald)
                                Text(winner.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "Score ${"%.2f".format(winner.originalScore)}/10 • ${winner.criticalIssueCount} critical gate(s) • ${winner.verdict}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            itemsIndexed(sorted, key = { _, p -> p.id }) { idx, proj ->
                StudioCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center
                            ) {
                                val f = proj.thumbnailPath?.let(::File)?.takeIf(File::exists)
                                if (f != null) {
                                    AsyncImage(model = f, contentDescription = proj.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                } else {
                                    Icon(Icons.Outlined.PlayCircleOutline, contentDescription = null)
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "#${idx + 1}  ${proj.title}",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${proj.resolutionLabel} • ${proj.fpsLabel} • ${formatTimecode(proj.durationMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = (if (proj.criticalIssueCount > 0) VerdictCrimson else VerdictEmerald).copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "%.2f".format(proj.originalScore),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (proj.criticalIssueCount > 0) VerdictCrimson else VerdictEmerald,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MetricTile("Realism", proj.photorealismScore?.let { "%.1f".format(it) } ?: "N/A", Modifier.weight(1f))
                            MetricTile("Hook", proj.hookScore?.let { "%.1f".format(it) } ?: "N/A", Modifier.weight(1f))
                            MetricTile("Motion", proj.motionScore?.let { "%.1f".format(it) } ?: "N/A", Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MetricTile("Identity", proj.identityScore?.let { "%.1f".format(it) } ?: "N/A", Modifier.weight(1f))
                            MetricTile("Retention", proj.retentionScore?.let { "%.1f".format(it) } ?: "N/A", Modifier.weight(1f))
                            MetricTile(
                                "Critical",
                                "${proj.criticalIssueCount}",
                                Modifier.weight(1f),
                                accentColor = if (proj.criticalIssueCount > 0) VerdictCrimson else VerdictEmerald
                            )
                        }
                        Text(
                            proj.verdict,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (proj.originalScore >= minAcceptableScore && proj.criticalIssueCount == 0) VerdictEmerald else VerdictAmber
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SynchronizedComparisonSection(
    originalUri: String,
    exportedPath: String,
    rightLabel: String,
    comparison: ExportInspectionComparison?,
    resolvedPlan: ResolvedRenderPlan?
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var maxDurationMs by remember { mutableLongStateOf(1_000L) }

    val origPlayer = remember(originalUri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.parse(originalUri)))
            repeatMode = ExoPlayer.REPEAT_MODE_ALL
            prepare()
        }
    }
    val editPlayer = remember(exportedPath) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(exportedPath))))
            repeatMode = ExoPlayer.REPEAT_MODE_ALL
            volume = 0f // Keep original audible by default to avoid phase echo
            prepare()
        }
    }

    var listenEdited by remember { mutableStateOf(false) }
    LaunchedEffect(listenEdited) {
        origPlayer.volume = if (listenEdited) 0f else 1f
        editPlayer.volume = if (listenEdited) 1f else 0f
    }

    DisposableEffect(origPlayer, editPlayer) {
        onDispose {
            origPlayer.release()
            editPlayer.release()
        }
    }

    LaunchedEffect(isPlaying, origPlayer, editPlayer) {
        if (isPlaying) {
            runCatching { origPlayer.play(); editPlayer.play() }
            while (isPlaying) {
                val origDur = runCatching { origPlayer.duration }.getOrDefault(0L)
                val editDur = runCatching { editPlayer.duration }.getOrDefault(0L)
                val d = maxOf(origDur, editDur).coerceAtLeast(1000L)
                maxDurationMs = d
                val curOrig = runCatching { origPlayer.currentPosition }.getOrDefault(0L)
                positionMs = curOrig.coerceIn(0L, d)
                delay(120L)
            }
        } else {
            runCatching { origPlayer.pause(); editPlayer.pause() }
        }
    }

    StudioCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader("Original vs Edited (Synchronized)", "Dual ExoPlayer lockstep preview + Phase 2 measured delta")

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("ORIGINAL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
                        AndroidView(
                            factory = { ctx -> PlayerView(ctx).apply { useController = false; player = origPlayer } },
                            update = { it.player = origPlayer },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(rightLabel, style = MaterialTheme.typography.labelSmall, color = VerdictEmerald)
                    Box(modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
                        AndroidView(
                            factory = { ctx -> PlayerView(ctx).apply { useController = false; player = editPlayer } },
                            update = { it.player = editPlayer },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { isPlaying = !isPlaying }) {
                    Icon(if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text(if (isPlaying) "Pause" else "Sync Play")
                }
                FilterChip(selected = !listenEdited, onClick = { listenEdited = false }, label = { Text("Orig Audio") })
                FilterChip(selected = listenEdited, onClick = { listenEdited = true }, label = { Text("Edit Audio") })
            }

            Slider(
                value = positionMs.toFloat().coerceIn(0f, maxDurationMs.toFloat()),
                onValueChange = { v ->
                    val sourceTargetMs = v.toLong()
                    positionMs = sourceTargetMs
                    val origDur = runCatching { origPlayer.duration }.getOrDefault(0L).coerceAtLeast(0L)
                    val editDur = runCatching { editPlayer.duration }.getOrDefault(0L).coerceAtLeast(0L)
                    val mappedEditMs = resolvedPlan?.sourceTimeToOutputMs(sourceTargetMs) ?: sourceTargetMs
                    runCatching {
                        origPlayer.seekTo(sourceTargetMs.coerceAtMost(origDur))
                        editPlayer.seekTo(mappedEditMs.coerceIn(0L, editDur))
                    }
                },
                valueRange = 0f..maxDurationMs.toFloat()
            )
            if (resolvedPlan != null && resolvedPlan.segments.isNotEmpty()) {
                val mappedPreview = resolvedPlan.sourceTimeToOutputMs(positionMs)
                Text(
                    "Seek: orig ${formatTimecode(positionMs)} → edit ${mappedPreview?.let(::formatTimecode) ?: "cut out"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text("Seek position: ${formatTimecode(positionMs)} / ${formatTimecode(maxDurationMs)}", style = MaterialTheme.typography.labelSmall)

            if (comparison != null) {
                HorizontalDivider()
                Text("Verified Technical Comparison", style = MaterialTheme.typography.titleSmall)
                CompareRow("Resolution", "${comparison.originalMeta.effectiveWidth}×${comparison.originalMeta.effectiveHeight}", "${comparison.exportedMeta.effectiveWidth}×${comparison.exportedMeta.effectiveHeight}")
                CompareRow("Duration", formatTimecode(comparison.originalMeta.durationMs), formatTimecode(comparison.exportedMeta.durationMs))
                CompareRow("Frame Rate", comparison.originalMeta.averageFps?.let { "%.1f".format(it) } ?: "N/A", comparison.exportedMeta.averageFps?.let { "%.1f".format(it) } ?: "N/A")
                CompareRow("File Size", formatBytes(comparison.originalMeta.fileSizeBytes), formatBytes(comparison.exportedMeta.fileSizeBytes))
                CompareRow("Black Frames", "${comparison.originalMeta.measuredBlackFrames}", "${comparison.exportedMeta.measuredBlackFrames}")
                CompareRow("Audio Sync", "Source", comparison.audioSyncStatus)
                if (comparison.originalTemporal != null && comparison.exportedTemporal != null) {
                    CompareRow("Avg Sharpness", "%.1f".format(comparison.originalTemporal.avgSharpness), "%.1f".format(comparison.exportedTemporal.avgSharpness))
                    CompareRow("Avg Blockiness", "%.2f".format(comparison.originalTemporal.avgBlockiness), "%.2f".format(comparison.exportedTemporal.avgBlockiness))
                    CompareRow("Flicker Events", "${comparison.originalTemporal.flickerEventCount}", "${comparison.exportedTemporal.flickerEventCount}")
                    CompareRow("Warmth (R-B)", "%.2f".format(comparison.originalTemporal.avgWarmthIndex), "%.2f".format(comparison.exportedTemporal.avgWarmthIndex))
                }
                comparison.checksPassed.forEach { ok ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = VerdictEmerald, modifier = Modifier.size(15.dp))
                        Text(ok, style = MaterialTheme.typography.bodySmall, color = VerdictEmerald)
                    }
                }
                comparison.remainingDefects.forEach { warn ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = VerdictAmber, modifier = Modifier.size(15.dp))
                        Text(warn, style = MaterialTheme.typography.bodySmall, color = VerdictAmber)
                    }
                }
                comparison.unsupportedMeasurements.forEach { note ->
                    Text("Note: $note", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CompareRow(label: String, orig: String, edit: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(orig, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(edit, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ThreeWayComparisonCard(threeWay: ThreeWayComparison) {
    StudioCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(
                "3-Way Verified Comparison",
                "Measured Phase 2 inspector results (Original | Edited | Enhanced)"
            )
            FourColRow("Metric", "Original", "Edited", "Enhanced", isHeader = true)
            FourColRow(
                "Res",
                "${threeWay.originalMeta.effectiveWidth}×${threeWay.originalMeta.effectiveHeight}",
                threeWay.editedMeta?.let { "${it.effectiveWidth}×${it.effectiveHeight}" } ?: "—",
                "${threeWay.enhancedMeta.effectiveWidth}×${threeWay.enhancedMeta.effectiveHeight}"
            )
            FourColRow(
                "FPS",
                threeWay.originalMeta.averageFps?.let { "%.1f".format(it) } ?: "N/A",
                threeWay.editedMeta?.averageFps?.let { "%.1f".format(it) } ?: "—",
                threeWay.enhancedMeta.averageFps?.let { "%.1f".format(it) } ?: "N/A"
            )
            FourColRow(
                "Size",
                formatBytes(threeWay.originalMeta.fileSizeBytes),
                threeWay.editedMeta?.let { formatBytes(it.fileSizeBytes) } ?: "—",
                formatBytes(threeWay.enhancedMeta.fileSizeBytes)
            )
            FourColRow(
                "Black",
                "${threeWay.originalMeta.measuredBlackFrames}",
                threeWay.editedMeta?.measuredBlackFrames?.toString() ?: "—",
                "${threeWay.enhancedMeta.measuredBlackFrames}"
            )
            if (threeWay.originalTemporal != null && threeWay.enhancedTemporal != null) {
                FourColRow(
                    "Noise",
                    "%.2f".format(threeWay.originalTemporal.avgNoiseEstimate),
                    threeWay.editedTemporal?.let { "%.2f".format(it.avgNoiseEstimate) } ?: "—",
                    "%.2f".format(threeWay.enhancedTemporal.avgNoiseEstimate)
                )
                FourColRow(
                    "Block",
                    "%.2f".format(threeWay.originalTemporal.avgBlockiness),
                    threeWay.editedTemporal?.let { "%.2f".format(it.avgBlockiness) } ?: "—",
                    "%.2f".format(threeWay.enhancedTemporal.avgBlockiness)
                )
                FourColRow(
                    "Sharp",
                    "%.1f".format(threeWay.originalTemporal.avgSharpness),
                    threeWay.editedTemporal?.let { "%.1f".format(it.avgSharpness) } ?: "—",
                    "%.1f".format(threeWay.enhancedTemporal.avgSharpness)
                )
                FourColRow(
                    "Flicker",
                    "${threeWay.originalTemporal.flickerEventCount}",
                    threeWay.editedTemporal?.flickerEventCount?.toString() ?: "—",
                    "${threeWay.enhancedTemporal.flickerEventCount}"
                )
            }
            Text("Audio Sync: ${threeWay.audioSyncStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (threeWay.measuredImprovements.isNotEmpty()) {
                HorizontalDivider()
                threeWay.measuredImprovements.forEach { msg ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = VerdictEmerald, modifier = Modifier.size(15.dp))
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = VerdictEmerald)
                    }
                }
            }
            if (threeWay.remainingDefects.isNotEmpty()) {
                threeWay.remainingDefects.forEach { msg ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = VerdictAmber, modifier = Modifier.size(15.dp))
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = VerdictAmber)
                    }
                }
            }
            if (threeWay.unverifiedMeasurements.isNotEmpty()) {
                HorizontalDivider()
                Text("Unverified / Honest Disclosures", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                threeWay.unverifiedMeasurements.forEach { note ->
                    Text("• $note", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun FourColRow(label: String, c1: String, c2: String, c3: String, isHeader: Boolean = false) {
    val weight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = weight, modifier = Modifier.weight(0.9f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(c1, style = MaterialTheme.typography.labelSmall, fontWeight = weight, modifier = Modifier.weight(1f))
        Text(c2, style = MaterialTheme.typography.labelSmall, fontWeight = weight, modifier = Modifier.weight(1f))
        Text(c3, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = if (isHeader) MaterialTheme.colorScheme.onSurface else VerdictEmerald, modifier = Modifier.weight(1f))
    }
}
