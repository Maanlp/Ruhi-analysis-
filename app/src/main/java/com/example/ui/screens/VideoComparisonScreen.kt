package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.local.ProjectEntity
import com.example.domain.StudioDestination
import com.example.domain.formatTimecode
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictCrimson
import com.example.ui.theme.VerdictEmerald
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
                subtitle = "Compare analyzed takes & rank strongest reel evidence",
                icon = Icons.AutoMirrored.Outlined.CompareArrows
            )
        }

        if (projects.isEmpty()) {
            item {
                EmptyStatePanel(
                    title = "No analyzed videos to compare",
                    description = "Analyze two or more versions of a reel to compare photorealism, opening hook, motion, consistency, retention potential, and critical issues side-by-side.",
                    actionLabel = "Analyze a Video",
                    onAction = { onNavigate(StudioDestination.ANALYZE) },
                    icon = Icons.AutoMirrored.Outlined.CompareArrows
                )
            }
            return@LazyColumn
        }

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
