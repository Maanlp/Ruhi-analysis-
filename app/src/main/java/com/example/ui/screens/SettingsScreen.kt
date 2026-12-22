package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.StudioSettings
import com.example.domain.ProcessingPreset
import com.example.domain.QualityCategory
import com.example.domain.ReportLanguage
import com.example.domain.WeightedScoringEngine
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictEmerald

@Composable
fun SettingsScreen(
    settings: StudioSettings,
    onUpdateSettings: ((StudioSettings) -> StudioSettings) -> Unit
) {
    val totalWeight = settings.customWeights.values.sum()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings & Weights",
                subtitle = "Customize theme, report language, upload threshold & capabilities",
                icon = Icons.Outlined.Settings
            )
        }

        // Appearance & Defaults
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Dark Graphite Theme", style = MaterialTheme.typography.titleSmall)
                            Text("Toggle off for crisp light studio theme", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = settings.darkTheme, onCheckedChange = { d -> onUpdateSettings { it.copy(darkTheme = d) } })
                    }

                    Text("Default Report Language", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReportLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = settings.defaultLanguage == lang,
                                onClick = { onUpdateSettings { it.copy(defaultLanguage = lang) } },
                                label = { Text(lang.label, maxLines = 1) }
                            )
                        }
                    }

                    Text("Default Processing Preset", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProcessingPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = settings.processingPreset == preset,
                                onClick = { onUpdateSettings { it.copy(processingPreset = preset) } },
                                label = { Text(preset.title) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Minimum Ready-to-Upload Score", style = MaterialTheme.typography.titleSmall)
                            Text("%.1f / 10".format(settings.minAcceptableScore), style = MaterialTheme.typography.labelMedium, color = VerdictEmerald)
                        }
                        Slider(
                            value = settings.minAcceptableScore.toFloat(),
                            onValueChange = { v -> onUpdateSettings { it.copy(minAcceptableScore = ((v * 2).toInt() / 2.0)) } },
                            valueRange = 6f..10f,
                            steps = 7
                        )
                    }
                }
            }
        }

        // Custom Category Weights
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionHeader("Category Weights", "Active weights auto-normalize during scoring")
                        Text(
                            text = "${"%.0f".format(totalWeight)}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (kotlin.math.abs(totalWeight - 100.0) < 0.5) VerdictEmerald else VerdictAmber
                        )
                    }
                    QualityCategory.entries.forEach { cat ->
                        val w = settings.customWeights[cat.key] ?: cat.defaultWeight
                        Column {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(cat.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                Text("${"%.0f".format(w)}%", style = MaterialTheme.typography.labelMedium)
                            }
                            Slider(
                                value = w.toFloat(),
                                onValueChange = { nv ->
                                    onUpdateSettings { st ->
                                        val map = st.customWeights.toMutableMap()
                                        map[cat.key] = nv.toInt().toDouble()
                                        st.copy(customWeights = map)
                                    }
                                },
                                valueRange = 0f..40f
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { onUpdateSettings { it.copy(customWeights = WeightedScoringEngine.defaultWeights(), minAcceptableScore = 9.5) } },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Reset Default Weights (9.5 Target)")
                    }
                }
            }
        }

        // Privacy & Capabilities Transparency Card
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHeader("Privacy & Runtime Capabilities", "Honest Android engine disclosure", Icons.Outlined.PrivacyTip)
                    Text(
                        "• AI Engine: Firebase AI Logic (gemini-4-hydrogen w/ gemini-3.5-flash-lite failover). Zero client-side API keys.\n" +
                            "• Metadata & Frames: Native Android MediaMetadataRetriever, MediaExtractor & MediaCodec (on-device).\n" +
                            "• Audio Analysis: Real PCM amplitude, RMS, peak, clipping & silence detection (up to 60s).\n" +
                            "• MP4 Export: Lossless MediaMuxer trim/rotate/mute export. Color filters & text overlays are live-previewed non-destructively (pixel burn-in transcoding requires server FFmpeg or Media3 Transformer pipeline).\n" +
                            "• Reports: Real local PDF (PdfDocument) and JSON export via system Share Sheet.\n" +
                            "• Storage: Projects & reference images stay private in Room DB on this device. Uploaded videos are read in-place via Android Photo Picker without broad storage permissions.\n" +
                            "• Instagram Insights: Manual import supported; live Graph API sync requires external Meta OAuth credentials.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
