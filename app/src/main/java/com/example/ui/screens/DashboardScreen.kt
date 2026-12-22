package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BurstMode
import androidx.compose.material.icons.outlined.FaceRetouchingNatural
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.ProjectEntity
import com.example.data.local.StudioSettings
import com.example.domain.StudioDestination
import com.example.domain.formatTimecode
import com.example.ui.StudioUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.ScoreRing
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.components.VerdictBadge
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictEmerald
import java.io.File

private data class QuickModuleItem(
    val dest: StudioDestination,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

@Composable
fun DashboardScreen(
    uiState: StudioUiState,
    settings: StudioSettings,
    projects: List<ProjectEntity>,
    referenceCount: Int,
    onNavigate: (StudioDestination) -> Unit,
    onPickVideo: () -> Unit
) {
    val modules = listOf(
        QuickModuleItem(StudioDestination.FRAMES, "Frame Inspector", "Zoom, CV metrics & crops", Icons.Outlined.BurstMode),
        QuickModuleItem(StudioDestination.REFERENCES, "Character Refs", "$referenceCount saved portraits", Icons.Outlined.FaceRetouchingNatural),
        QuickModuleItem(StudioDestination.COMPARE, "Video Compare", "Rank & side-by-side audit", Icons.AutoMirrored.Outlined.CompareArrows),
        QuickModuleItem(StudioDestination.EDIT, "Editing Studio", "Trim, grade & MP4 export", Icons.Outlined.AutoFixHigh),
        QuickModuleItem(StudioDestination.AUDIO, "Audio & Music", "PCM levels & song advisor", Icons.Outlined.GraphicEq),
        QuickModuleItem(StudioDestination.INSTAGRAM, "IG Intelligence", "Hook & insights mode", Icons.Outlined.Insights),
        QuickModuleItem(StudioDestination.PROMPTS, "Prompt Studio", "Veo & Flow master prompts", Icons.Outlined.AutoAwesome),
        QuickModuleItem(StudioDestination.HISTORY, "Project History", "${projects.size} local reports", Icons.Outlined.History),
        QuickModuleItem(StudioDestination.SETTINGS, "Settings", "Weights, theme & privacy", Icons.Outlined.Settings)
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Studio Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(216.dp)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(Color(0xFF0C0E12))
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_studio_hero),
                    contentDescription = "Ruhi Noir cinema grading lens studio",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color(0xEE0C0E12),
                                    Color(0xCC0C0E12),
                                    Color(0x440C0E12)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "REEL INTELLIGENCE PRO",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFD6E0FF),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        if (uiState.ruhiNoirMode) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)
                            ) {
                                Text(
                                    text = "RUHI NOIR",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFE4D8FF),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "RUHI NOIR",
                            style = MaterialTheme.typography.displaySmall,
                            color = Color.White
                        )
                        Text(
                            text = "Pre-publish video inspection, frame forensics, realism audit & lossless MP4 studio.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD0D7E6),
                            maxLines = 2
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onPickVideo,
                            modifier = Modifier.testTag("dashboard_upload_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Load Reel")
                        }
                        OutlinedButton(
                            onClick = { onNavigate(StudioDestination.ANALYZE) },
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier.testTag("dashboard_open_analyzer")
                        ) {
                            Text("Analyzer")
                        }
                    }
                }
            }
        }

        // Real Studio Status Strip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Target Gate",
                    value = "${"%.1f".format(settings.minAcceptableScore)}/10",
                    accentColor = VerdictEmerald,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Projects",
                    value = projects.size.toString(),
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Language",
                    value = settings.defaultLanguage.label.substringBefore(" "),
                    tag = settings.processingPreset.title,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Active Report Summary (Real data only)
        item {
            val report = uiState.activeReport
            if (report != null) {
                StudioCard(
                    modifier = Modifier.clickable { onNavigate(StudioDestination.ANALYZE) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        ScoreRing(
                            score = report.overallWeightedScore,
                            size = 78.dp,
                            minTarget = report.minAcceptableScore
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = report.metadata.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            VerdictBadge(report.verdict)
                            Text(
                                text = "${report.metadata.effectiveWidth}×${report.metadata.effectiveHeight} • ${formatTimecode(report.metadata.durationMs)} • ${report.coverage.geminiEvaluatedFrames} frames inspected",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                EmptyStatePanel(
                    title = "No active reel inspected",
                    description = "Select an MP4, MOV, or WebM video from your device to measure real technical metadata, inspect extracted frames, and run Gemini multimodal analysis.",
                    actionLabel = "Select Video",
                    onAction = onPickVideo,
                    icon = Icons.Outlined.PlayCircleOutline
                )
            }
        }

        // Studio Modules Grid
        item {
            SectionHeader(
                title = "Studio Modules",
                subtitle = "11 integrated inspection & optimization tools"
            )
        }

        items(modules.chunked(2)) { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowItems.forEach { mod ->
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onNavigate(mod.dest) }
                            .testTag("module_${mod.dest.route}"),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = mod.icon,
                                    contentDescription = mod.title,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = mod.title,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = mod.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (rowItems.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        // Recent Projects (only when real projects exist)
        if (projects.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Recent Inspections",
                    subtitle = "Saved locally on this device",
                    trailing = {
                        Text(
                            text = "See all",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { onNavigate(StudioDestination.HISTORY) }
                                .padding(horizontal = 8.dp, vertical = 12.dp)
                        )
                    }
                )
            }
            items(projects.take(3), key = { it.id }) { proj ->
                StudioCard(
                    modifier = Modifier.clickable { onNavigate(StudioDestination.HISTORY) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val thumbFile = proj.thumbnailPath?.let(::File)?.takeIf(File::exists)
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center
                        ) {
                            if (thumbFile != null) {
                                AsyncImage(
                                    model = thumbFile,
                                    contentDescription = proj.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Outlined.PlayCircleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = proj.title,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${proj.resolutionLabel} • ${proj.fpsLabel} • ${formatTimecode(proj.durationMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = proj.verdict,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (proj.originalScore >= settings.minAcceptableScore) VerdictEmerald else VerdictAmber
                            )
                        }
                        Text(
                            text = "%.1f".format(proj.originalScore),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}
