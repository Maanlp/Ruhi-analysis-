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
import com.example.domain.ExportInspectionComparison
import com.example.domain.StudioDestination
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

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Video Comparison",
                subtitle = "Synchronized Original vs Edited playback + multi-take ranking",
                icon = Icons.AutoMirrored.Outlined.CompareArrows
            )
        }

        // Phase 3 Synchronized Original vs Edited Dual ExoPlayer + Verified Metric Table
        if (!originalVideoUri.isNullOrBlank() && !exportedFilePath.isNullOrBlank() && File(exportedFilePath).exists()) {
            item {
                SynchronizedComparisonSection(
                    originalUri = originalVideoUri,
                    exportedPath = exportedFilePath,
                    comparison = exportComparison
                )
            }
        }

        if (projects.isEmpty() && exportedFilePath.isNullOrBlank()) {
            item {
                EmptyStatePanel(
                    title = "No analyzed videos to compare",
                    description = "Export an edited MP4 for synchronized Original vs Edited comparison, or analyze two or more takes to rank them side-by-side.",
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
    comparison: ExportInspectionComparison?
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

    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            origPlayer.play()
            editPlayer.play()
            while (isPlaying) {
                val d = maxOf(origPlayer.duration, editPlayer.duration).coerceAtLeast(1000L)
                maxDurationMs = d
                positionMs = origPlayer.currentPosition.coerceIn(0L, d)
                delay(120L)
            }
        } else {
            origPlayer.pause()
            editPlayer.pause()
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
                    Text("EDITED EXPORT", style = MaterialTheme.typography.labelSmall, color = VerdictEmerald)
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
                    val target = v.toLong()
                    positionMs = target
                    origPlayer.seekTo(target.coerceAtMost(origPlayer.duration.coerceAtLeast(0L)))
                    editPlayer.seekTo(target.coerceAtMost(editPlayer.duration.coerceAtLeast(0L)))
                },
                valueRange = 0f..maxDurationMs.toFloat()
            )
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
