package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.EnhancementConfig
import com.example.domain.EnhancementPreset
import com.example.domain.ModelSlotId
import com.example.domain.PerformanceMode
import com.example.domain.ResolutionPreset
import com.example.domain.StudioDestination
import com.example.domain.formatBytes
import com.example.domain.formatTimecode
import com.example.ui.StudioUiState
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictCrimson
import com.example.ui.theme.VerdictEmerald

@Composable
internal fun EnhancementStudioPanel(
    uiState: StudioUiState,
    sourceFps: Double?,
    onUpdateConfig: ((EnhancementConfig) -> EnhancementConfig) -> Unit,
    onRefreshDeviceProfile: () -> Unit,
    onImportModel: (ModelSlotId) -> Unit,
    onRemoveModel: (ModelSlotId) -> Unit,
    onEnhanceVideo: () -> Unit,
    onCancelEnhancement: () -> Unit,
    onShareEnhanced: (String) -> Unit,
    onSaveEnhanced: (String) -> Unit = {},
    onNavigate: (StudioDestination) -> Unit
) {
    val cfg = uiState.enhancementConfig
    val profile = uiState.deviceProfile
    val srStatus = uiState.modelStatuses.firstOrNull { it.slot == ModelSlotId.SUPER_RESOLUTION }
    val srReady = srStatus?.isValidated == true
    val safeSrcFps = sourceFps ?: 30.0

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Device Capability & Thermal Readiness Card
        StudioCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader(
                        "Device & Thermal Profile",
                        "Adaptive on-device hardware capability check",
                        icon = Icons.Outlined.Memory
                    )
                }
                if (profile != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricTile("CPU Cores", "${profile.cpuCores}", Modifier.weight(1f))
                        MetricTile("RAM Free", "${profile.availableRamMb} MB", Modifier.weight(1f))
                        MetricTile("Storage", "${profile.freeStorageMb} MB", Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricTile("Graphics", "GLES ${profile.glEsVersion}", Modifier.weight(1f))
                        MetricTile("NNAPI", if (profile.nnapiAvailable) "Ready" else "CPU", Modifier.weight(1f))
                        MetricTile(
                            "Thermal",
                            profile.thermalStatus,
                            Modifier.weight(1f),
                            accentColor = if (profile.thermalThrottled) VerdictAmber else VerdictEmerald
                        )
                    }
                    Text(
                        "Vulkan: ${if (profile.vulkanSupported) "Supported" else "Unavailable"} • Recommended: ${profile.recommendedMode.title}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (profile.thermalThrottled) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = VerdictAmber, modifier = Modifier.size(16.dp))
                            Text("Thermal throttling detected — Fast or Balanced mode advised.", style = MaterialTheme.typography.labelSmall, color = VerdictAmber)
                        }
                    }
                }
                OutlinedButton(
                    onClick = onRefreshDeviceProfile,
                    modifier = Modifier.testTag("refresh_device_profile_btn")
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Refresh Hardware Status")
                }
            }
        }

        // 2. Enhancement Presets & Performance Mode
        StudioCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    "Enhancement Presets",
                    "Computational photography targets (iPhone 17 Pro Max-style aesthetic reference only)"
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EnhancementPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = cfg.preset == preset,
                            onClick = {
                                onUpdateConfig { cur ->
                                    EnhancementConfig.forPreset(preset).copy(
                                        performanceMode = cur.performanceMode,
                                        enableSpectralAudioDenoise = cur.enableSpectralAudioDenoise,
                                        audioDenoiseStrength = cur.audioDenoiseStrength,
                                        enableFrameInterpolation = cur.enableFrameInterpolation,
                                        interpolationTargetFps = cur.interpolationTargetFps,
                                        enableOnnxSuperRes = cur.enableOnnxSuperRes && srReady,
                                        targetResolution = cur.targetResolution,
                                        autoVerifyAfterEnhancement = cur.autoVerifyAfterEnhancement
                                    )
                                }
                            },
                            label = { Text(preset.title) },
                            modifier = Modifier.testTag("enhance_preset_${preset.name.lowercase()}")
                        )
                    }
                }
                Text(cfg.preset.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                HorizontalDivider()
                Text("Performance Mode", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PerformanceMode.entries.forEach { mode ->
                        FilterChip(
                            selected = cfg.performanceMode == mode,
                            onClick = { onUpdateConfig { it.copy(performanceMode = mode) } },
                            label = { Text(mode.title) }
                        )
                    }
                }
                Text(cfg.performanceMode.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // 3. GPU Spatial + Temporal Denoise, Deblocking & Skin-Protected Detail
        StudioCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    "GPU Denoise, Deblock & Detail",
                    "Real OpenGL ES 2.0 shaders — bilateral spatial, FBO motion-gated temporal & 8×8 deblock"
                )
                EnhanceSwitchRow(
                    title = "Spatial Edge-Preserving Denoise",
                    subtitle = "9-tap bilateral filter reducing shadow chroma/luma grain",
                    checked = cfg.enableSpatialDenoise,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, enableSpatialDenoise = v) } }
                )
                if (cfg.enableSpatialDenoise) {
                    StudioSliderRow("Spatial Strength", cfg.spatialDenoiseStrength, 0f..1f) { v ->
                        onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, spatialDenoiseStrength = v) }
                    }
                }

                EnhanceSwitchRow(
                    title = "Temporal Motion-Gated Denoise",
                    subtitle = "Offscreen FBO feedback; cuts out on fast motion to prevent ghosting",
                    checked = cfg.enableTemporalDenoise,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, enableTemporalDenoise = v) } }
                )
                if (cfg.enableTemporalDenoise) {
                    StudioSliderRow("Temporal Strength", cfg.temporalDenoiseStrength, 0f..1f) { v ->
                        onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, temporalDenoiseStrength = v) }
                    }
                }

                EnhanceSwitchRow(
                    title = "8×8 Macroblock Deblocking",
                    subtitle = "Smooths compression block boundaries while keeping true edges",
                    checked = cfg.enableDeblocking,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, enableDeblocking = v) } }
                )
                if (cfg.enableDeblocking) {
                    StudioSliderRow("Deblocking Strength", cfg.deblockingStrength, 0f..1f) { v ->
                        onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, deblockingStrength = v) }
                    }
                }

                EnhanceSwitchRow(
                    title = "Natural Micro-Detail Enhancement",
                    subtitle = "Restores hair, fabric & jewellery without halos or plastic skin",
                    checked = cfg.enableDetailEnhancement,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, enableDetailEnhancement = v) } }
                )
                if (cfg.enableDetailEnhancement) {
                    StudioSliderRow("Detail Strength", cfg.detailStrength, 0f..1f) { v ->
                        onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, detailStrength = v) }
                    }
                }
                StudioSliderRow("Skin-Tone Protection", cfg.skinProtectionStrength, 0f..1f) { v ->
                    onUpdateConfig { it.copy(preset = EnhancementPreset.CUSTOM, skinProtectionStrength = v) }
                }
            }
        }

        // 4. Audio Spectral Denoise & Motion-Aware Frame Interpolation
        StudioCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    "Audio DSP & Frame Interpolation",
                    "Real overlapping FFT spectral denoiser & classical CV motion-compensated synthesis"
                )
                EnhanceSwitchRow(
                    title = "STFT Spectral Audio Denoiser",
                    subtitle = "256-pt Hann FFT Wiener gate with musical-noise guard & 80Hz rumble cut",
                    checked = cfg.enableSpectralAudioDenoise,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(enableSpectralAudioDenoise = v) } }
                )
                if (cfg.enableSpectralAudioDenoise) {
                    StudioSliderRow("Audio Denoise Strength", cfg.audioDenoiseStrength, 0f..1f) { v ->
                        onUpdateConfig { it.copy(audioDenoiseStrength = v) }
                    }
                }

                HorizontalDivider()
                EnhanceSwitchRow(
                    title = "Motion-Aware Frame Interpolation",
                    subtitle = "Block-matching CV synthesis (NOT neural RIFE). Scene-cut & occlusion safe.",
                    checked = cfg.enableFrameInterpolation,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(enableFrameInterpolation = v) } }
                )
                if (cfg.enableFrameInterpolation) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 60).forEach { fps ->
                            FilterChip(
                                selected = cfg.interpolationTargetFps == fps,
                                onClick = { onUpdateConfig { it.copy(interpolationTargetFps = fps) } },
                                label = { Text("${fps} FPS") }
                            )
                        }
                    }
                    val fpsTooLow = cfg.interpolationTargetFps <= safeSrcFps + 2.0
                    Text(
                        if (fpsTooLow) {
                            "Source is already ~${"%.1f".format(safeSrcFps)} FPS; select a higher target FPS to synthesize intermediate frames."
                        } else {
                            "Will synthesize real intermediate frames from ~${"%.1f".format(safeSrcFps)} → ${cfg.interpolationTargetFps} FPS (Classical Block-Matching CV)."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (fpsTooLow) VerdictAmber else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider()
                Text("Target Output Resolution", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(ResolutionPreset.ORIGINAL, ResolutionPreset.P1080, ResolutionPreset.P1440, ResolutionPreset.P2160).forEach { res ->
                        FilterChip(
                            selected = cfg.targetResolution == res,
                            onClick = { onUpdateConfig { it.copy(targetResolution = res) } },
                            label = { Text(res.label) }
                        )
                    }
                }
                Text(
                    if (srReady && cfg.enableOnnxSuperRes) {
                        "ONNX neural super-resolution enabled for upscaling."
                    } else {
                        "Resolution scaling uses conventional GPU Presentation + detail shader (NOT labeled as AI super-resolution)."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (srReady && cfg.enableOnnxSuperRes) VerdictEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 5. Honest ONNX Runtime Neural Model Manager
        StudioCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(
                    "ONNX Neural Model Manager",
                    "Runtime ready (onnxruntime-android 1.32.0). No fake weights bundled."
                )

                EnhanceSwitchRow(
                    title = "Enable ONNX Super-Resolution",
                    subtitle = if (srReady) "Validated Real-ESRGAN model installed" else "Disabled — import a validated .onnx SR model below first",
                    checked = cfg.enableOnnxSuperRes && srReady,
                    enabled = srReady,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(enableOnnxSuperRes = v) } }
                )

                ModelSlotId.entries.forEach { slot ->
                    val status = uiState.modelStatuses.firstOrNull { it.slot == slot }
                    val valid = status?.isValidated == true
                    val isWired = slot == ModelSlotId.SUPER_RESOLUTION
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    if (valid && isWired) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = if (valid && isWired) VerdictEmerald else VerdictAmber,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(slot.displayName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                            if (!isWired) {
                                Text(
                                    "Inactive — inference wiring pending (validated files stored locally only, not executed in pipeline)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VerdictAmber
                                )
                            }
                            Text(
                                "${slot.licenseName} • Min ${slot.recommendedMinRamMb}MB RAM • ${slot.inputSpec}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                status?.statusMessage ?: "Not installed",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (valid && isWired) VerdictEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            status?.sha256Hex?.let { digest ->
                                Text(
                                    "SHA-256: ${digest.take(12)}…${digest.takeLast(8)} • ${formatBytes(status.fileSizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row {
                            IconButton(
                                onClick = { onImportModel(slot) },
                                modifier = Modifier.testTag("import_model_${slot.name.lowercase()}")
                            ) {
                                Icon(Icons.Outlined.UploadFile, contentDescription = "Import ${slot.displayName}")
                            }
                            if (status?.isInstalled == true) {
                                IconButton(onClick = { onRemoveModel(slot) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove ${slot.displayName}", tint = VerdictCrimson)
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Text(
                    "Model setup: Save a compatible float32 NCHW .onnx file (≤500 MB) to your device and tap the upload icon above. Each imported file is verified with ONNX Runtime and SHA-256 hashed locally; incompatible or corrupt files are rejected automatically. No download URLs or fake weights are bundled.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 6. Privacy Notice + Execute / Cancel / Results Card
        StudioCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.PrivacyTip, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(
                        "100% On-Device Enhancement • Zero automatic cloud uploads or hidden API charges.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (uiState.isEnhancing) {
                    val frac = uiState.enhanceProgressFraction
                    if (frac != null) {
                        LinearProgressIndicator(progress = { frac.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(uiState.enhanceProgressText.ifBlank { "Enhancing video..." }, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(onClick = onCancelEnhancement, modifier = Modifier.testTag("cancel_enhance_btn")) {
                            Text("Cancel")
                        }
                    }
                } else {
                    Button(
                        onClick = onEnhanceVideo,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("enhance_mp4_button")
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Enhance & Verify MP4")
                    }
                }

                uiState.latestEnhancement?.let { enh ->
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = VerdictEmerald, modifier = Modifier.size(18.dp))
                        Text("Enhanced: ${enh.fileName}", style = MaterialTheme.typography.titleSmall, color = VerdictEmerald)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricTile("Resolution", "${enh.width}×${enh.height}", Modifier.weight(1f))
                        MetricTile("Duration", formatTimecode(enh.durationMs), Modifier.weight(1f))
                        MetricTile("Size", formatBytes(enh.fileSizeBytes), Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricTile("FPS", enh.measuredFps?.let { "%.1f".format(it) } ?: "N/A", Modifier.weight(1f))
                        MetricTile("Time", "${"%.1f".format(enh.processingTimeMs / 1000.0)}s", Modifier.weight(1f))
                        MetricTile("Peak Heap", "${enh.peakHeapUsedMb} MB", Modifier.weight(1f))
                    }
                    Text(enh.verificationNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    enh.interpolationReport?.let { ir ->
                        Text(
                            "Interpolation: ${ir.synthesizedFrameCount} synthesized frame(s) • ${ir.sceneCutGuardsTriggered} scene-cut guard(s) • ${ir.highMotionFallbacks} fallback block(s) • Method: ${ir.methodLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    enh.thermalWarnings.forEach { w ->
                        Text("⚠ $w", style = MaterialTheme.typography.labelSmall, color = VerdictAmber)
                    }
                    enh.threeWayComparison?.let { tw ->
                        tw.measuredImprovements.forEach { imp ->
                            Text("✓ $imp", style = MaterialTheme.typography.bodySmall, color = VerdictEmerald)
                        }
                        tw.remainingDefects.forEach { def ->
                            Text("• $def", style = MaterialTheme.typography.bodySmall, color = VerdictAmber)
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onNavigate(StudioDestination.COMPARE) },
                            modifier = Modifier.weight(1f).testTag("open_3way_compare_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Compare")
                        }
                        OutlinedButton(
                            onClick = { onSaveEnhanced(enh.filePath) },
                            modifier = Modifier.weight(1f).testTag("save_enhanced_mp4_btn")
                        ) {
                            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save MP4")
                        }
                        Button(
                            onClick = { onShareEnhanced(enh.filePath) },
                            modifier = Modifier.weight(1f).testTag("share_enhanced_mp4_btn")
                        ) {
                            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Share")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EnhanceSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
