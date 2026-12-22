package com.example.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.AudioAnalysisResult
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
fun AudioMusicScreen(
    uiState: StudioUiState,
    onPickVideo: () -> Unit,
    onPickCustomAudio: () -> Unit
) {
    val audio = uiState.audioAnalysis
    val report = uiState.activeReport

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Audio & Music",
                subtitle = "Measured PCM waveform, loudness, clipping & Song Advisor",
                icon = Icons.Outlined.GraphicEq
            )
        }

        item {
            if (audio == null) {
                EmptyStatePanel(
                    title = "No audio inspected yet",
                    description = "Analyze a video to extract real PCM waveform levels, peak/RMS dBFS, clipping %, and silence segments. Silent videos are never penalized.",
                    actionLabel = "Select Video",
                    onAction = onPickVideo,
                    icon = Icons.Outlined.GraphicEq
                )
            } else {
                AudioTelemetryCard(title = "Video Audio Track", audio = audio)
            }
        }

        // Custom authorized track waveform analyzer
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("Authorized Music Track", "Analyze your own licensed track for waveform & beat cues")
                    OutlinedButton(
                        onClick = onPickCustomAudio,
                        modifier = Modifier.fillMaxWidth().testTag("pick_custom_audio_btn")
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(uiState.customAudioName ?: "Load Authorized Audio File")
                    }
                    uiState.customAudioAnalysis?.let { ca ->
                        WaveformCanvas(bars = ca.waveformBars)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("Peak", ca.peakDbfs?.let { "$it dB" } ?: "N/A", Modifier.weight(1f))
                            MetricTile("RMS", ca.rmsDbfs?.let { "$it dB" } ?: "N/A", Modifier.weight(1f))
                            MetricTile("Clipping", ca.clippingPct?.let { "$it%" } ?: "N/A", Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (report != null) {
            if (report.audioDialogueNotes.isNotBlank() || report.transcriptSummary.isNotBlank()) {
                item {
                    StudioCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Dialogue & Lip-Sync Assessment", style = MaterialTheme.typography.titleMedium)
                            if (report.audioDialogueNotes.isNotBlank()) {
                                Text(report.audioDialogueNotes, style = MaterialTheme.typography.bodySmall)
                            }
                            if (report.transcriptSummary.isNotBlank()) {
                                Text("TRANSCRIPT / AUDIO NOTE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(report.transcriptSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (report.songRecommendations.isNotEmpty()) {
                item {
                    SectionHeader(
                        "Song Advisor",
                        "Mood-matched suggestions (no copyrighted downloads or fake trending claims)",
                        Icons.Outlined.LibraryMusic
                    )
                }
                items(report.songRecommendations) { song ->
                    StudioCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(song.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                                Text(song.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(song.artistOrFilm, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Mood: ${song.moodSuitability}", style = MaterialTheme.typography.bodySmall)
                            Text("Beat-sync: ${song.beatSyncPlacement}", style = MaterialTheme.typography.labelSmall, color = VerdictEmerald)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioTelemetryCard(title: String, audio: AudioAnalysisResult) {
    StudioCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(title, audio.measurementNote)
            if (!audio.hasAudio) {
                Text("Silent video — no audio track detected. Intentional silence is not penalized.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                WaveformCanvas(bars = audio.waveformBars)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        "Peak",
                        audio.peakDbfs?.let { "$it dBFS" } ?: "N/A",
                        Modifier.weight(1f),
                        accentColor = if ((audio.peakDbfs ?: -99.0) > -0.5) VerdictCrimson else VerdictEmerald
                    )
                    MetricTile("RMS Loud.", audio.rmsDbfs?.let { "$it dBFS" } ?: "N/A", Modifier.weight(1f))
                    MetricTile(
                        "Clipping",
                        audio.clippingPct?.let { "$it%" } ?: "N/A",
                        Modifier.weight(1f),
                        accentColor = if ((audio.clippingPct ?: 0.0) > 0.2) VerdictAmber else VerdictEmerald
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("Noise Floor", audio.noiseFloorDbfs?.let { "$it dB" } ?: "N/A", Modifier.weight(1f))
                    MetricTile(
                        "Est. SNR",
                        audio.snrEstimateDb?.let { "$it dB" } ?: "N/A",
                        Modifier.weight(1f),
                        accentColor = if (audio.snrEstimateDb != null && audio.snrEstimateDb < 10.0) VerdictAmber else MaterialTheme.colorScheme.onSurface
                    )
                    MetricTile(
                        "Abrupt Cuts",
                        "${audio.abruptTransitionCount}",
                        Modifier.weight(1f),
                        accentColor = if (audio.abruptTransitionCount > 2) VerdictAmber else VerdictEmerald
                    )
                }
                if (audio.speechClarityNote.isNotBlank()) {
                    Text(audio.speechClarityNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "Lip-Sync: ${if (audio.lipSyncVerified) "Verified" else "Unverified"} — ${audio.lipSyncNote}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (audio.lipSyncVerified) VerdictEmerald else VerdictAmber
                )
                if (audio.abruptTransitionTimestampsMs.isNotEmpty()) {
                    Text(
                        "Abrupt jumps: " + audio.abruptTransitionTimestampsMs.take(6).joinToString(", ") { formatTimecode(it) },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (audio.silenceSegments.isNotEmpty()) {
                    Text("DETECTED SILENCE SEGMENTS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    audio.silenceSegments.forEach { seg ->
                        Text(
                            "${formatTimecode(seg.startMs)} – ${formatTimecode(seg.endMs)} • ${seg.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WaveformCanvas(bars: List<Float>) {
    if (bars.isEmpty()) return
    val primary = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.secondary
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(74.dp)
            .padding(vertical = 4.dp)
    ) {
        val count = bars.size
        val step = size.width / count.toFloat()
        val barW = (step * 0.62f).coerceAtLeast(2f)
        bars.forEachIndexed { idx, amp ->
            val h = (amp.coerceIn(0.05f, 1f) * size.height)
            val x = idx * step + (step - barW) / 2f
            val y = (size.height - h) / 2f
            drawRoundRect(
                color = if (amp > 0.85f) accent else primary,
                topLeft = Offset(x, y),
                size = Size(barW, h),
                cornerRadius = CornerRadius(4f, 4f)
            )
        }
    }
}
