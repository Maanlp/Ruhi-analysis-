package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.local.ProjectEntity
import com.example.domain.StudioDestination
import com.example.domain.formatTimecode
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictCrimson
import com.example.ui.theme.VerdictEmerald
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProjectHistoryScreen(
    projects: List<ProjectEntity>,
    minAcceptableScore: Double = 9.5,
    onRestoreProject: (String) -> Unit = {},
    onDeleteProject: (ProjectEntity) -> Unit,
    onClearAllData: () -> Unit,
    onNavigate: (StudioDestination) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val dateFmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()) }

    val filtered = remember(projects, query) {
        if (query.isBlank()) projects else projects.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.verdict.contains(query, ignoreCase = true) ||
                it.analysisMode.contains(query, ignoreCase = true)
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all local data?") },
            text = {
                Text(
                    "Deletes app-private local data only:\n" +
                        "• files/refs (reference images)\n" +
                        "• cache/frames (extracted inspection frames)\n" +
                        "• cache/exports (temporary exported MP4s)\n" +
                        "• Room DB (ruhi_noir_studio.db) & app preferences\n\n" +
                        "MP4 copies you saved externally via Save MP4 or Share are never erased."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { confirmClear = false; onClearAllData() },
                    colors = ButtonDefaults.textButtonColors(contentColor = VerdictCrimson)
                ) { Text("Clear All") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Project History",
                subtitle = "Private on-device Room database (${projects.size} saved)",
                icon = Icons.Outlined.History
            )
        }

        if (projects.isNotEmpty()) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    label = { Text("Search projects or verdict") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("history_search_input")
                )
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyStatePanel(
                    title = if (projects.isEmpty()) "No saved projects yet" else "No matches found",
                    description = "Analyzed videos and structured reports are automatically saved locally on your device. Videos are never permanently copied without your consent.",
                    actionLabel = "Analyze a Video",
                    onAction = { onNavigate(StudioDestination.ANALYZE) },
                    icon = Icons.Outlined.History
                )
            }
        } else {
            items(filtered, key = { it.id }) { proj ->
                StudioCard(
                    modifier = Modifier
                        .clickable { onRestoreProject(proj.id) }
                        .testTag("restore_project_${proj.id}")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(58.dp)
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

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(proj.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${proj.analysisMode} • v${proj.version} • ${dateFmt.format(Date(proj.updatedAtMs))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${proj.resolutionLabel} • ${formatTimecode(proj.durationMs)} • ${proj.verdict} • Tap to restore",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (proj.originalScore >= minAcceptableScore && proj.criticalIssueCount == 0) VerdictEmerald else VerdictAmber,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text("%.1f".format(proj.originalScore), style = MaterialTheme.typography.headlineSmall)
                            IconButton(onClick = { onDeleteProject(proj) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${proj.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            item {
                OutlinedButton(
                    onClick = { confirmClear = true },
                    modifier = Modifier.fillMaxWidth().testTag("clear_all_data_btn"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VerdictCrimson)
                ) {
                    Text("Clear All Local Data & Cache")
                }
            }
        }
    }
}
