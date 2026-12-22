package com.example.domain

import java.util.UUID

enum class AspectRatioPreset(val label: String, val ratioW: Int, val ratioH: Int) {
    PORTRAIT_9_16("9:16", 9, 16),
    PORTRAIT_4_5("4:5", 4, 5),
    LANDSCAPE_16_9("16:9", 16, 9),
    ORIGINAL("Original", 0, 0)
}

enum class ResolutionPreset(val label: String, val shortSidePx: Int) {
    ORIGINAL("Original", 0),
    P1080("1080p", 1080),
    P1440("1440p", 1440),
    P2160("2160p (4K)", 2160)
}

enum class FpsPreset(val label: String, val targetFps: Int) {
    ORIGINAL("Original", 0),
    FPS_30("30 FPS", 30),
    FPS_60("60 FPS", 60)
}

enum class VideoCodecOption(val label: String, val mimeType: String) {
    H264_AVC("H.264 (MP4)", "video/avc"),
    H265_HEVC("H.265 (HEVC)", "video/hevc")
}

enum class ColorGradePreset(val title: String, val styleHint: String) {
    NATURAL("Natural", "Zero colour shift (bypass GPU grade)"),
    SMARTPHONE_PRO("Vibrant Pro", "Balanced flagship smartphone contrast, clarity & natural skin"),
    ROMANTIC_SOFT("Romantic", "Warm golden highlights, gentle lift & preserved skin tones"),
    CINEMATIC_NOIR("Ruhi Noir", "Rich shadow depth, subtle cool-mid contrast & velvet highlights"),
    FASHION_EDITORIAL("Fashion", "Crisp fabric detail, clean neutral whites & controlled vibrance"),
    EMOTIONAL_WARM("Emotional", "Intimate warm balance, lifted shadows & natural skin glow"),
    AFFILIATE_CRISP("Affiliate", "Clean bright product tones, neutral WB & micro-sharpness")
}

data class ColorGradeParams(
    val preset: ColorGradePreset = ColorGradePreset.NATURAL,
    val exposure: Float = 0f,           // -1f..1f (EV stops-scaled)
    val brightness: Float = 0f,         // -0.5f..0.5f
    val contrast: Float = 1f,           // 0.6f..1.5f
    val highlights: Float = 0f,         // -1f..1f
    val shadows: Float = 0f,            // -1f..1f
    val temperature: Float = 0f,        // -1f..1f (cool..warm)
    val tint: Float = 0f,               // -1f..1f (green..magenta)
    val saturation: Float = 1f,         // 0.4f..1.6f
    val vibrance: Float = 0f,           // -1f..1f
    val gamma: Float = 1f,              // 0.6f..1.6f
    val sharpness: Float = 0f,          // 0f..1f
    val skinToneProtect: Boolean = true
) {
    fun isIdentity(): Boolean {
        return kotlin.math.abs(exposure) < 0.005f &&
            kotlin.math.abs(brightness) < 0.005f &&
            kotlin.math.abs(contrast - 1f) < 0.005f &&
            kotlin.math.abs(highlights) < 0.005f &&
            kotlin.math.abs(shadows) < 0.005f &&
            kotlin.math.abs(temperature) < 0.005f &&
            kotlin.math.abs(tint) < 0.005f &&
            kotlin.math.abs(saturation - 1f) < 0.005f &&
            kotlin.math.abs(vibrance) < 0.005f &&
            kotlin.math.abs(gamma - 1f) < 0.005f &&
            sharpness < 0.005f
    }

    companion object {
        fun forPreset(preset: ColorGradePreset): ColorGradeParams = when (preset) {
            ColorGradePreset.NATURAL -> ColorGradeParams(preset = preset)
            ColorGradePreset.SMARTPHONE_PRO -> ColorGradeParams(
                preset = preset,
                exposure = 0.06f,
                contrast = 1.08f,
                highlights = -0.10f,
                shadows = 0.14f,
                temperature = 0.06f,
                saturation = 1.06f,
                vibrance = 0.14f,
                gamma = 0.98f,
                sharpness = 0.18f,
                skinToneProtect = true
            )
            ColorGradePreset.ROMANTIC_SOFT -> ColorGradeParams(
                preset = preset,
                exposure = 0.08f,
                brightness = 0.02f,
                contrast = 0.98f,
                highlights = -0.12f,
                shadows = 0.20f,
                temperature = 0.16f,
                tint = 0.06f,
                saturation = 1.02f,
                vibrance = 0.10f,
                gamma = 1.04f,
                sharpness = 0.08f,
                skinToneProtect = true
            )
            ColorGradePreset.CINEMATIC_NOIR -> ColorGradeParams(
                preset = preset,
                exposure = -0.04f,
                contrast = 1.14f,
                highlights = -0.16f,
                shadows = -0.08f,
                temperature = -0.06f,
                tint = 0.02f,
                saturation = 0.94f,
                vibrance = 0.12f,
                gamma = 0.94f,
                sharpness = 0.22f,
                skinToneProtect = true
            )
            ColorGradePreset.FASHION_EDITORIAL -> ColorGradeParams(
                preset = preset,
                exposure = 0.04f,
                contrast = 1.10f,
                highlights = -0.08f,
                shadows = 0.08f,
                temperature = -0.02f,
                saturation = 0.98f,
                vibrance = 0.16f,
                sharpness = 0.28f,
                skinToneProtect = true
            )
            ColorGradePreset.EMOTIONAL_WARM -> ColorGradeParams(
                preset = preset,
                exposure = 0.03f,
                contrast = 1.05f,
                highlights = -0.14f,
                shadows = 0.18f,
                temperature = 0.18f,
                saturation = 1.0f,
                vibrance = 0.08f,
                gamma = 1.03f,
                sharpness = 0.10f,
                skinToneProtect = true
            )
            ColorGradePreset.AFFILIATE_CRISP -> ColorGradeParams(
                preset = preset,
                exposure = 0.10f,
                brightness = 0.02f,
                contrast = 1.09f,
                highlights = -0.06f,
                shadows = 0.16f,
                temperature = 0.02f,
                saturation = 1.05f,
                vibrance = 0.12f,
                sharpness = 0.24f,
                skinToneProtect = true
            )
        }
    }
}

data class TimelineSegmentEdit(
    val id: String = UUID.randomUUID().toString().take(8),
    val startMs: Long,
    val endMs: Long,
    val speedFactor: Float = 1f,        // 0.5f..2.0f
    val enabled: Boolean = true,
    val label: String = "Segment",
    val reason: String = "",
    val isAutoSuggested: Boolean = false
)

data class ProposedEditAction(
    val id: String,
    val title: String,
    val detail: String,
    val category: String,
    val startMs: Long,
    val endMs: Long,
    val destructive: Boolean = true,
    val approved: Boolean = false
)

enum class TextFontStyle(val label: String) {
    SANS_CLEAN("Sans Clean"),
    SERIF_EDITORIAL("Serif Editorial"),
    BOLD_DISPLAY("Display Bold"),
    MONO_TECH("Mono")
}

enum class TextAlignment(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right")
}

enum class TextAnimation(val label: String) {
    NONE("None"),
    FADE_IN_OUT("Fade"),
    SLIDE_UP("Slide Up")
}

data class TextOverlayLayer(
    val id: String = UUID.randomUUID().toString().take(8),
    val text: String,
    val startMs: Long = 0L,
    val endMs: Long = 3000L,
    val fontStyle: TextFontStyle = TextFontStyle.SANS_CLEAN,
    val fontSizeSp: Float = 26f,
    val isBold: Boolean = true,
    val colorArgb: Long = 0xFFFFFFFFL,
    val opacity: Float = 1f,            // 0.1f..1f
    val posX: Float = 0.5f,             // 0..1 normalized
    val posY: Float = 0.20f,            // 0..1 normalized (Top-Safe default)
    val alignment: TextAlignment = TextAlignment.CENTER,
    val backgroundEnabled: Boolean = true,
    val backgroundColorArgb: Long = 0x99000000L,
    val shadowEnabled: Boolean = true,
    val animation: TextAnimation = TextAnimation.FADE_IN_OUT
)

data class AudioEditConfig(
    val preserveOriginalAudio: Boolean = true,
    val silentExport: Boolean = false,
    val originalVolume: Float = 1f,     // 0f..2f
    val musicUriString: String? = null,
    val musicDisplayName: String = "",
    val musicStartMs: Long = 0L,
    val musicEndMs: Long = 0L,          // 0 = full track
    val musicVolume: Float = 0.45f,     // 0f..2f
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L,
    val peakNormalize: Boolean = false,
    val preventClipping: Boolean = true,
    val highPassNoiseFilter: Boolean = false // Real 80Hz high-pass rumble/hum filter (NOT neural denoising)
) {
    fun requiresAudioProcessing(): Boolean {
        return silentExport ||
            kotlin.math.abs(originalVolume - 1f) > 0.01f ||
            musicUriString != null ||
            fadeInMs > 0L ||
            fadeOutMs > 0L ||
            peakNormalize ||
            highPassNoiseFilter
    }
}

data class ExportSettings(
    val aspectRatio: AspectRatioPreset = AspectRatioPreset.PORTRAIT_9_16,
    val resolution: ResolutionPreset = ResolutionPreset.ORIGINAL,
    val fps: FpsPreset = FpsPreset.ORIGINAL,
    val videoCodec: VideoCodecOption = VideoCodecOption.H264_AVC,
    val bitrateMbps: Float = 0f,        // 0f = auto high quality
    val rotationDegrees: Int = 0,       // 0, 90, 180, 270
    val autoInspectAfterExport: Boolean = true
)

data class DeviceEncoderCapabilities(
    val h264Supported: Boolean,
    val h264MaxWidth: Int,
    val h264MaxHeight: Int,
    val h264Supports60Fps: Boolean,
    val hevcSupported: Boolean,
    val hevcMaxWidth: Int,
    val hevcMaxHeight: Int,
    val hevcSupports60Fps: Boolean,
    val summary: String
)

data class ExportInspectionComparison(
    val exportedFilePath: String,
    val integrityVerified: Boolean,
    val originalMeta: VideoTechnicalMetadata,
    val exportedMeta: VideoTechnicalMetadata,
    val originalTemporal: LocalTemporalSummary?,
    val exportedTemporal: LocalTemporalSummary?,
    val originalAudio: AudioAnalysisResult?,
    val exportedAudio: AudioAnalysisResult?,
    val scoreTarget: Double,
    val audioSyncStatus: String,
    val checksPassed: List<String>,
    val remainingDefects: List<String>,
    val unsupportedMeasurements: List<String>
)
