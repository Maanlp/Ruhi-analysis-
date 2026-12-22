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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.InstagramInsightInput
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

@Composable
fun InstagramIntelligenceScreen(
    uiState: StudioUiState,
    onJumpToTimestamp: (Long) -> Unit,
    onUpdateInsights: ((InstagramInsightInput) -> InstagramInsightInput) -> Unit,
    onNavigate: (StudioDestination) -> Unit
) {
    var verifiedMode by remember { mutableStateOf(false) }
    val report = uiState.activeReport

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Instagram Intelligence",
                subtitle = "Creative hook evaluation vs genuine imported insights",
                icon = Icons.Outlined.Insights
            )
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !verifiedMode,
                    onClick = { verifiedMode = false },
                    label = { Text("Creative Analysis") },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = verifiedMode,
                    onClick = { verifiedMode = true },
                    label = { Text("Verified Insights") },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (!verifiedMode) {
            if (report == null) {
                item {
                    EmptyStatePanel(
                        title = "No reel analyzed yet",
                        description = "Run analysis to evaluate the first-3-second hook, predicted engagement timeline, strongest opening frame, and replay/loop potential.",
                        actionLabel = "Analyze a Video",
                        onAction = { onNavigate(StudioDestination.ANALYZE) },
                        icon = Icons.Outlined.Insights
                    )
                }
            } else {
                report.hookEvaluation?.let { hook ->
                    item {
                        StudioCard {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionHeader("First 3 Seconds Hook Analyzer", "Creative evaluation (no fabricated viewer data)")
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MetricTile(
                                        "Hook Score",
                                        "${"%.1f".format(hook.score)}/10",
                                        Modifier.weight(1f),
                                        accentColor = if (hook.score >= 8.5) VerdictEmerald else VerdictAmber
                                    )
                                    MetricTile(
                                        "Strongest",
                                        formatTimecode(hook.strongestTimestampMs),
                                        Modifier.weight(1f).clickable { onJumpToTimestamp(hook.strongestTimestampMs) },
                                        tag = "Tap to view"
                                    )
                                    MetricTile(
                                        "Rec. Start",
                                        formatTimecode(hook.recommendedStartMs),
                                        Modifier.weight(1f).clickable { onJumpToTimestamp(hook.recommendedStartMs) },
                                        tag = "Tap to view"
                                    )
                                }
                                if (hook.alternativeOpening.isNotBlank()) {
                                    Text("ALTERNATIVE OPENING", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    Text(hook.alternativeOpening, style = MaterialTheme.typography.bodySmall)
                                }
                                if (hook.textHookSuggestions.isNotEmpty()) {
                                    Text("TEXT HOOK IDEAS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    hook.textHookSuggestions.forEach { idea ->
                                        Text("• $idea", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                if (hook.reasonsToContinue.isNotEmpty()) {
                                    Text("WHY VIEWERS CONTINUE", style = MaterialTheme.typography.labelSmall, color = VerdictEmerald)
                                    hook.reasonsToContinue.forEach { r -> Text("• $r", style = MaterialTheme.typography.bodySmall) }
                                }
                                if (hook.reasonsToSkip.isNotEmpty()) {
                                    Text("SKIP RISK FACTORS", style = MaterialTheme.typography.labelSmall, color = VerdictCrimson)
                                    hook.reasonsToSkip.forEach { r -> Text("• $r", style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                        }
                    }
                }

                if (report.timelineSegments.isNotEmpty()) {
                    item {
                        SectionHeader(
                            "Predicted Engagement Potential",
                            "Labeled as creative estimate — NOT actual Instagram retention"
                        )
                    }
                    item {
                        StudioCard {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                // Compact visual engagement timeline bar
                                Row(
                                    modifier = Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(6.dp)),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    report.timelineSegments.forEach { seg ->
                                        val col = when (seg.engagementLevel.lowercase()) {
                                            "high" -> VerdictEmerald
                                            "low" -> VerdictCrimson
                                            else -> VerdictAmber
                                        }
                                        val span = (seg.endMs - seg.startMs).coerceAtLeast(100L).toFloat()
                                        Box(
                                            modifier = Modifier
                                                .weight(span)
                                                .fillMaxSize()
                                                .background(col)
                                                .clickable { onJumpToTimestamp(seg.startMs) }
                                        )
                                    }
                                }
                                Text(
                                    "Green: High • Amber: Medium • Rose: Low (predicted creative potential)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    items(report.timelineSegments) { seg ->
                        val col = when (seg.engagementLevel.lowercase()) {
                            "high" -> VerdictEmerald
                            "low" -> VerdictCrimson
                            else -> VerdictAmber
                        }
                        StudioCard(modifier = Modifier.clickable { onJumpToTimestamp(seg.startMs) }) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(seg.label, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                                    Text("${formatTimecode(seg.startMs)}–${formatTimecode(seg.endMs)} • ${seg.engagementLevel}", style = MaterialTheme.typography.labelSmall, color = col)
                                }
                                Text(seg.recommendation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        } else {
            item {
                val ins = uiState.verifiedInsights
                StudioCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(
                            "Manual Verified Insights Import",
                            "Enter genuine metrics from Instagram Professional Dashboard. No scraping or passwords."
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                "Direct Instagram Graph API sync requires Meta App credentials & OAuth configuration not bundled in this client build. Leave any unavailable metric blank.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberField("Views", ins.views?.toString() ?: "", Modifier.weight(1f)) { t -> onUpdateInsights { it.copy(views = t.toLongOrNull()) } }
                            NumberField("Reach", ins.reach?.toString() ?: "", Modifier.weight(1f)) { t -> onUpdateInsights { it.copy(reach = t.toLongOrNull()) } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberField("Shares", ins.shares?.toString() ?: "", Modifier.weight(1f)) { t -> onUpdateInsights { it.copy(shares = t.toLongOrNull()) } }
                            NumberField("Saves", ins.saves?.toString() ?: "", Modifier.weight(1f)) { t -> onUpdateInsights { it.copy(saves = t.toLongOrNull()) } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberField("Avg Watch (s)", ins.avgWatchTimeSec?.toString() ?: "", Modifier.weight(1f)) { t -> onUpdateInsights { it.copy(avgWatchTimeSec = t.toDoubleOrNull()) } }
                            NumberField("Skip Rate (%)", ins.skipRatePct?.toString() ?: "", Modifier.weight(1f)) { t -> onUpdateInsights { it.copy(skipRatePct = t.toDoubleOrNull()) } }
                        }

                        // Derived ratios only when real data provided
                        val saveRate = if (ins.saves != null && ins.reach != null && ins.reach > 0) (ins.saves.toDouble() / ins.reach) * 100.0 else null
                        val shareRate = if (ins.shares != null && ins.reach != null && ins.reach > 0) (ins.shares.toDouble() / ins.reach) * 100.0 else null
                        if (saveRate != null || shareRate != null) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetricTile("Save / Reach", saveRate?.let { "${"%.2f".format(it)}%" } ?: "Unavailable", Modifier.weight(1f))
                                MetricTile("Share / Reach", shareRate?.let { "${"%.2f".format(it)}%" } ?: "Unavailable", Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}
