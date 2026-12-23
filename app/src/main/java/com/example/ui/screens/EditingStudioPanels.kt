package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.AspectRatioPreset
import com.example.domain.ColorGradeParams
import com.example.domain.ColorGradePreset
import com.example.domain.DeviceEncoderCapabilities
import com.example.domain.EditPlan
import com.example.domain.FpsPreset
import com.example.domain.ResolutionPreset
import com.example.domain.TextAlignment
import com.example.domain.TextAnimation
import com.example.domain.TextFontStyle
import com.example.domain.TextOverlayLayer
import com.example.domain.TimelineSegmentEdit
import com.example.domain.VideoCodecOption
import com.example.domain.formatTimecode
import com.example.media.ColorAndAudioMath
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictEmerald

@Composable
internal fun StudioSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    suffix: String = "",
    onChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(
                "${"%.2f".format(value)}$suffix",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

@Composable
internal fun ColourGradingPanel(
    plan: EditPlan,
    onUpdateEditPlan: ((EditPlan) -> EditPlan) -> Unit
) {
    val g = plan.colorGrade
    fun updateGrade(t: (ColorGradeParams) -> ColorGradeParams) {
        onUpdateEditPlan { cur ->
            val next = t(cur.colorGrade)
            cur.copy(
                colorGrade = next,
                exposureOffset = next.exposure,
                contrastFactor = next.contrast,
                saturationFactor = next.saturation,
                warmthOffset = next.temperature,
                sharpenAmount = next.sharpness
            )
        }
    }

    StudioCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(
                "GPU Colour Grading",
                "Burned into exported MP4 via OpenGL ES 2.0 shader • Preserves skin tones & detail"
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ColorGradePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = g.preset == preset,
                        onClick = { updateGrade { ColorGradeParams.forPreset(preset) } },
                        label = { Text(preset.title) }
                    )
                }
            }
            Text(g.preset.styleHint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Skin-Tone Protection", style = MaterialTheme.typography.titleSmall)
                    Text("Dampens hue/saturation shift on warm skin hues", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = g.skinToneProtect, onCheckedChange = { s -> updateGrade { it.copy(skinToneProtect = s) } })
            }

            StudioSliderRow("Exposure (EV)", g.exposure, -1f..1f) { v -> updateGrade { it.copy(exposure = v) } }
            StudioSliderRow("Brightness", g.brightness, -0.5f..0.5f) { v -> updateGrade { it.copy(brightness = v) } }
            StudioSliderRow("Contrast", g.contrast, 0.6f..1.5f) { v -> updateGrade { it.copy(contrast = v) } }
            StudioSliderRow("Highlights", g.highlights, -1f..1f) { v -> updateGrade { it.copy(highlights = v) } }
            StudioSliderRow("Shadows", g.shadows, -1f..1f) { v -> updateGrade { it.copy(shadows = v) } }
            StudioSliderRow("Temperature (WB)", g.temperature, -1f..1f) { v -> updateGrade { it.copy(temperature = v) } }
            StudioSliderRow("Tint (G / M)", g.tint, -1f..1f) { v -> updateGrade { it.copy(tint = v) } }
            StudioSliderRow("Saturation", g.saturation, 0.4f..1.6f) { v -> updateGrade { it.copy(saturation = v) } }
            StudioSliderRow("Vibrance", g.vibrance, -1f..1f) { v -> updateGrade { it.copy(vibrance = v) } }
            StudioSliderRow("Gamma Curve", g.gamma, 0.6f..1.6f) { v -> updateGrade { it.copy(gamma = v) } }
            StudioSliderRow("Micro-Sharpness", g.sharpness, 0f..1f) { v -> updateGrade { it.copy(sharpness = v) } }

            OutlinedButton(
                onClick = { updateGrade { ColorGradeParams() } },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Reset Colour Grade to Natural")
            }
        }
    }
}

@Composable
internal fun TimelinePanel(
    plan: EditPlan,
    sourceDurationMs: Long,
    onUpdateEditPlan: ((EditPlan) -> EditPlan) -> Unit,
    onScanPhase2Proposals: () -> Unit,
    onToggleProposal: (String) -> Unit,
    onApplyApprovedProposals: () -> Unit
) {
    val dur = sourceDurationMs.coerceAtLeast(1000L)
    val segs = if (plan.segments.isNotEmpty()) plan.segments else listOf(
        TimelineSegmentEdit(id = "default_seg", startMs = 0L, endMs = dur, label = "Main Clip")
    )
    val outDurMs = ColorAndAudioMath.computeTimelineOutputDurationMs(segs, dur)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Phase 2 Intelligent Proposed Edit Plan (review before destructive cuts!)
        StudioCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    "Phase 2 Edit Proposals",
                    "Review & approve cuts before changing your timeline — intentional pauses are protected",
                    icon = Icons.Outlined.AutoFixHigh
                )
                OutlinedButton(
                    onClick = onScanPhase2Proposals,
                    modifier = Modifier.fillMaxWidth().testTag("auto_improve_btn")
                ) {
                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Generate Plan from Phase 2 Analysis")
                }

                if (plan.proposedActions.isNotEmpty()) {
                    plan.proposedActions.forEach { act ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = act.approved,
                                onCheckedChange = { onToggleProposal(act.id) }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    act.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (act.destructive) VerdictAmber else VerdictEmerald
                                )
                                Text(act.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Button(
                        onClick = onApplyApprovedProposals,
                        modifier = Modifier.fillMaxWidth().testTag("apply_proposals_btn")
                    ) {
                        Text("Apply Approved Edits (${plan.proposedActions.count { it.approved }})")
                    }
                }
            }
        }

        // Multi-segment cutting, joining, speed & reordering
        StudioCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(
                    "Multi-Segment Timeline",
                    "Estimated export duration: ${formatTimecode(outDurMs)} • ${segs.count { it.enabled }} active shot(s)"
                )

                segs.forEachIndexed { idx, seg ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Switch(
                                    checked = seg.enabled,
                                    onCheckedChange = { en ->
                                        onUpdateEditPlan { cur ->
                                            val list = if (cur.segments.isNotEmpty()) cur.segments else segs
                                            cur.copy(segments = list.mapIndexed { i, s -> if (i == idx) s.copy(enabled = en) else s })
                                        }
                                    }
                                )
                                Spacer(Modifier.width(6.dp))
                                Column {
                                    Text("${idx + 1}. ${seg.label}", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${formatTimecode(seg.startMs)} → ${formatTimecode(seg.endMs)} (${"%.2f".format(seg.speedFactor)}×)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Row {
                                IconButton(
                                    enabled = idx > 0,
                                    onClick = {
                                        onUpdateEditPlan { cur ->
                                            val m = (if (cur.segments.isNotEmpty()) cur.segments else segs).toMutableList()
                                            val tmp = m[idx - 1]; m[idx - 1] = m[idx]; m[idx] = tmp
                                            cur.copy(segments = m)
                                        }
                                    }
                                ) { Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move segment up") }
                                IconButton(
                                    enabled = idx < segs.lastIndex,
                                    onClick = {
                                        onUpdateEditPlan { cur ->
                                            val m = (if (cur.segments.isNotEmpty()) cur.segments else segs).toMutableList()
                                            val tmp = m[idx + 1]; m[idx + 1] = m[idx]; m[idx] = tmp
                                            cur.copy(segments = m)
                                        }
                                    }
                                ) { Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move segment down") }
                                if (segs.size > 1) {
                                    IconButton(
                                        onClick = {
                                            onUpdateEditPlan { cur ->
                                                val m = (if (cur.segments.isNotEmpty()) cur.segments else segs).toMutableList()
                                                m.removeAt(idx)
                                                cur.copy(segments = m)
                                            }
                                        }
                                    ) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete segment") }
                                }
                            }
                        }

                        StudioSliderRow("Start (ms)", seg.startMs.toFloat(), 0f..dur.toFloat()) { v ->
                            onUpdateEditPlan { cur ->
                                val list = if (cur.segments.isNotEmpty()) cur.segments else segs
                                cur.copy(segments = list.mapIndexed { i, s ->
                                    if (i == idx) s.copy(startMs = v.toLong().coerceAtMost((s.endMs - 250L).coerceAtLeast(0L))) else s
                                })
                            }
                        }
                        StudioSliderRow("End (ms)", seg.endMs.toFloat(), 0f..dur.toFloat()) { v ->
                            onUpdateEditPlan { cur ->
                                val list = if (cur.segments.isNotEmpty()) cur.segments else segs
                                cur.copy(segments = list.mapIndexed { i, s ->
                                    if (i == idx) s.copy(endMs = v.toLong().coerceAtLeast(s.startMs + 250L)) else s
                                })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sp ->
                                FilterChip(
                                    selected = kotlin.math.abs(seg.speedFactor - sp) < 0.02f,
                                    onClick = {
                                        onUpdateEditPlan { cur ->
                                            val list = if (cur.segments.isNotEmpty()) cur.segments else segs
                                            cur.copy(segments = list.mapIndexed { i, s -> if (i == idx) s.copy(speedFactor = sp) else s })
                                        }
                                    },
                                    label = { Text("${sp}×") }
                                )
                            }
                        }
                        if (idx < segs.lastIndex) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onUpdateEditPlan { cur ->
                                val list = (if (cur.segments.isNotEmpty()) cur.segments else segs).toMutableList()
                                val target = list.last()
                                if (target.endMs - target.startMs >= 800L) {
                                    val mid = (target.startMs + target.endMs) / 2L
                                    list[list.lastIndex] = target.copy(endMs = mid)
                                    list.add(TimelineSegmentEdit(startMs = mid, endMs = target.endMs, label = "Shot ${list.size + 1}"))
                                }
                                cur.copy(segments = list)
                            }
                        }
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Split Last")
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onUpdateEditPlan { cur ->
                                val list = (if (cur.segments.isNotEmpty()) cur.segments else segs) +
                                    TimelineSegmentEdit(startMs = 0L, endMs = dur, label = "Shot ${segs.size + 1}")
                                cur.copy(segments = list)
                            }
                        }
                    ) {
                        Text("Add Full Shot")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            "Seamless Loop Prep (Match In/Out)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Unavailable in current export pipeline (requires visual/audio crossfade compositor).",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = false, enabled = false, onCheckedChange = {})
                }
            }
        }
    }
}

@Composable
internal fun TextOverlaysPanel(
    plan: EditPlan,
    sourceDurationMs: Long,
    onUpdateEditPlan: ((EditPlan) -> EditPlan) -> Unit
) {
    val dur = sourceDurationMs.coerceAtLeast(1000L).toFloat()
    StudioCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                "Text Overlays (Burned into MP4)",
                "GPU/Canvas rendered with exact start/end timestamps • Never auto-added"
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Instagram Reels Safe-Zone Guide", style = MaterialTheme.typography.titleSmall)
                Switch(checked = plan.showSafeZones, onCheckedChange = { s -> onUpdateEditPlan { it.copy(showSafeZones = s) } })
            }
            Button(
                onClick = {
                    val newLayer = TextOverlayLayer(
                        text = "Your Hook Here",
                        startMs = 0L,
                        endMs = minOf(3000L, sourceDurationMs.coerceAtLeast(1000L))
                    )
                    onUpdateEditPlan { it.copy(textLayers = it.textLayers + newLayer) }
                },
                modifier = Modifier.fillMaxWidth().testTag("add_text_layer_btn")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Add Text Layer")
            }

            if (plan.textLayers.isEmpty()) {
                Text(
                    "No text layers configured. Export remains completely clean without watermarks or automatic captions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            plan.textLayers.forEachIndexed { idx, layer ->
                fun updateLayer(t: (TextOverlayLayer) -> TextOverlayLayer) {
                    onUpdateEditPlan { cur ->
                        cur.copy(textLayers = cur.textLayers.mapIndexed { i, l -> if (i == idx) t(l) else l })
                    }
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Layer ${idx + 1}", style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = {
                        onUpdateEditPlan { cur -> cur.copy(textLayers = cur.textLayers.filterIndexed { i, _ -> i != idx }) }
                    }) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove text layer")
                    }
                }
                OutlinedTextField(
                    value = layer.text,
                    onValueChange = { txt -> updateLayer { it.copy(text = txt) } },
                    label = { Text("Overlay Text") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Visible: ${formatTimecode(layer.startMs)} → ${formatTimecode(layer.endMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                StudioSliderRow("Start (ms)", layer.startMs.toFloat(), 0f..dur) { v ->
                    updateLayer { it.copy(startMs = v.toLong().coerceAtMost((it.endMs - 200L).coerceAtLeast(0L))) }
                }
                StudioSliderRow("End (ms)", layer.endMs.toFloat(), 0f..dur) { v ->
                    updateLayer { it.copy(endMs = v.toLong().coerceAtLeast(it.startMs + 200L)) }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextFontStyle.entries.forEach { fs ->
                        FilterChip(selected = layer.fontStyle == fs, onClick = { updateLayer { it.copy(fontStyle = fs) } }, label = { Text(fs.label) })
                    }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextAlignment.entries.forEach { al ->
                        FilterChip(selected = layer.alignment == al, onClick = { updateLayer { it.copy(alignment = al) } }, label = { Text(al.label) })
                    }
                    TextAnimation.entries.forEach { an ->
                        FilterChip(selected = layer.animation == an, onClick = { updateLayer { it.copy(animation = an) } }, label = { Text(an.label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("White" to 0xFFFFFFFFL, "Gold" to 0xFFFFD54FL, "Noir" to 0xFF121212L, "Rose" to 0xFFFF8A80L).forEach { (lbl, argb) ->
                        FilterChip(selected = layer.colorArgb == argb, onClick = { updateLayer { it.copy(colorArgb = argb) } }, label = { Text(lbl) })
                    }
                }
                StudioSliderRow("Font Size (sp)", layer.fontSizeSp, 14f..54f) { v -> updateLayer { it.copy(fontSizeSp = v) } }
                StudioSliderRow("Opacity", layer.opacity, 0.1f..1f) { v -> updateLayer { it.copy(opacity = v) } }
                StudioSliderRow("Position Y", layer.posY, 0.10f..0.88f) { v -> updateLayer { it.copy(posY = v) } }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Bold", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = layer.isBold, onCheckedChange = { b -> updateLayer { it.copy(isBold = b) } })
                    Text("BG Pill", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = layer.backgroundEnabled, onCheckedChange = { bg -> updateLayer { it.copy(backgroundEnabled = bg) } })
                    Text("Shadow", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = layer.shadowEnabled, onCheckedChange = { sh -> updateLayer { it.copy(shadowEnabled = sh) } })
                }
            }
        }
    }
}

@Composable
internal fun AudioEditPanel(
    plan: EditPlan,
    onUpdateEditPlan: ((EditPlan) -> EditPlan) -> Unit,
    onPickMusic: () -> Unit,
    onClearMusic: () -> Unit
) {
    val a = plan.audioConfig
    fun updateAudio(t: (com.example.domain.AudioEditConfig) -> com.example.domain.AudioEditConfig) {
        onUpdateEditPlan { cur ->
            val next = t(cur.audioConfig)
            cur.copy(audioConfig = next, muteAudio = next.silentExport)
        }
    }

    StudioCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Audio Processing & Mixing", "Real 16-bit PCM DSP executed during Media3 export")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Complete Silent Export", style = MaterialTheme.typography.titleSmall)
                Switch(checked = a.silentExport, onCheckedChange = { s -> updateAudio { it.copy(silentExport = s) } })
            }
            if (!a.silentExport) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Preserve Original Audio Track", style = MaterialTheme.typography.titleSmall)
                    Switch(checked = a.preserveOriginalAudio, onCheckedChange = { p -> updateAudio { it.copy(preserveOriginalAudio = p) } })
                }
                StudioSliderRow("Original Volume", a.originalVolume, 0f..2f, "×") { v -> updateAudio { it.copy(originalVolume = v) } }
                StudioSliderRow("Fade-In (ms)", a.fadeInMs.toFloat(), 0f..3000f) { v -> updateAudio { it.copy(fadeInMs = v.toLong()) } }
                StudioSliderRow("Fade-Out (ms)", a.fadeOutMs.toFloat(), 0f..3000f) { v -> updateAudio { it.copy(fadeOutMs = v.toLong()) } }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Peak Normalize (-1 dBFS)", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = a.peakNormalize, onCheckedChange = { n -> updateAudio { it.copy(peakNormalize = n) } })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Soft Limiter / Clipping Guard", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = a.preventClipping, onCheckedChange = { c -> updateAudio { it.copy(preventClipping = c) } })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("80Hz High-Pass Rumble Filter", style = MaterialTheme.typography.bodySmall)
                        Text("Real DSP low-cut (not neural speech denoising)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = a.highPassNoiseFilter, onCheckedChange = { h -> updateAudio { it.copy(highPassNoiseFilter = h) } })
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text("Background Music Track (Optional)", style = MaterialTheme.typography.titleSmall)
                if (a.musicUriString == null) {
                    OutlinedButton(onClick = onPickMusic, modifier = Modifier.fillMaxWidth().testTag("import_music_btn")) {
                        Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Background Music")
                    }
                } else {
                    Text("Loaded: ${a.musicDisplayName}", style = MaterialTheme.typography.bodySmall, color = VerdictEmerald)
                    StudioSliderRow("Music Volume", a.musicVolume, 0f..2f, "×") { v -> updateAudio { it.copy(musicVolume = v) } }
                    StudioSliderRow("Music Start (ms)", a.musicStartMs.toFloat(), 0f..maxOf(a.musicEndMs, 30_000L).toFloat()) { v ->
                        updateAudio { it.copy(musicStartMs = v.toLong().coerceAtLeast(0L)) }
                    }
                    OutlinedButton(onClick = onClearMusic, modifier = Modifier.fillMaxWidth()) {
                        Text("Remove Background Music")
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExportSettingsPanel(
    plan: EditPlan,
    encoderCaps: DeviceEncoderCapabilities?,
    srcWidth: Int,
    srcHeight: Int,
    onUpdateEditPlan: ((EditPlan) -> EditPlan) -> Unit
) {
    val s = plan.exportSettings
    fun updateSettings(t: (com.example.domain.ExportSettings) -> com.example.domain.ExportSettings) {
        onUpdateEditPlan { cur ->
            val next = t(cur.exportSettings)
            cur.copy(exportSettings = next, rotationDegrees = next.rotationDegrees)
        }
    }
    val (outW, outH) = ColorAndAudioMath.computeOutputDimensions(srcWidth, srcHeight, s)

    StudioCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Export Specifications", "Target output: ${outW}×${outH} (${s.aspectRatio.label}) • Source preserved")
            Text("Aspect Ratio (Reels default 9:16)", style = MaterialTheme.typography.labelMedium)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AspectRatioPreset.entries.forEach { ar ->
                    FilterChip(selected = s.aspectRatio == ar, onClick = { updateSettings { it.copy(aspectRatio = ar) } }, label = { Text(ar.label) })
                }
            }
            Text("Resolution (Conventional resize — AI super-res is Phase 4)", style = MaterialTheme.typography.labelMedium)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ResolutionPreset.entries.forEach { res ->
                    FilterChip(selected = s.resolution == res, onClick = { updateSettings { it.copy(resolution = res) } }, label = { Text(res.label) })
                }
            }
            Text("Frame Rate (Conventional conversion — AI interpolation is Phase 4)", style = MaterialTheme.typography.labelMedium)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FpsPreset.entries.forEach { fps ->
                    FilterChip(selected = s.fps == fps, onClick = { updateSettings { it.copy(fps = fps) } }, label = { Text(fps.label) })
                }
            }
            Text("Video Codec", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoCodecOption.entries.forEach { codec ->
                    FilterChip(selected = s.videoCodec == codec, onClick = { updateSettings { it.copy(videoCodec = codec) } }, label = { Text(codec.label) })
                }
            }
            Text("Rotation", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 90, 180, 270).forEach { deg ->
                    FilterChip(selected = s.rotationDegrees == deg, onClick = { updateSettings { it.copy(rotationDegrees = deg) } }, label = { Text("${deg}°") })
                }
            }
            StudioSliderRow("Bitrate Override (0 = Auto)", s.bitrateMbps, 0f..50f, " Mbps") { v ->
                updateSettings { it.copy(bitrateMbps = v) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Auto Phase 2 Check After Export", style = MaterialTheme.typography.titleSmall)
                Switch(checked = s.autoInspectAfterExport, onCheckedChange = { a -> updateSettings { it.copy(autoInspectAfterExport = a) } })
            }
            if (encoderCaps != null) {
                Text(
                    "Device Encoders: ${encoderCaps.summary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
