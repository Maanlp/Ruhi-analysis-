package com.example.domain

enum class EnhancementPreset(val title: String, val subtitle: String) {
    NATURAL_SMARTPHONE("Natural Smartphone", "Balanced skin pores, hair & micro-detail (iPhone 17 Pro Max-style aesthetic target)"),
    PREMIUM_CINEMATIC("Premium Cinematic", "Motion-gated temporal denoise, deblocking & velvet shadow detail"),
    FASHION_AFFILIATE("Fashion & Affiliate", "Crisp fabric/embroidery/jewellery edges with zero skin haloing"),
    LOW_LIGHT_RESTORATION("Low-Light Restore", "Stronger spatial + temporal denoising & flicker calming"),
    MAXIMUM_DETAIL("Maximum Detail", "Highest safe detail & deblocking with strict skin-tone preservation"),
    CUSTOM("Custom", "Manual GPU denoise, detail, interpolation & audio DSP controls")
}

enum class PerformanceMode(
    val title: String,
    val description: String,
    val tileSizePx: Int,
    val blockSearchRadius: Int,
    val maxFpsCap: Int
) {
    FAST("Fast", "Low thermal load, 256px tiles, fast block search", 256, 2, 30),
    BALANCED("Balanced", "Recommended mobile trade-off, 384px tiles", 384, 3, 60),
    PROFESSIONAL("Professional", "High-precision 512px tiles & tighter ghost guard", 512, 4, 60),
    MAXIMUM_QUALITY("Maximum Quality", "Highest precision tiles & full search (heavier battery/heat)", 512, 5, 60)
}

enum class ModelSlotId(
    val displayName: String,
    val expectedFileName: String,
    val licenseName: String,
    val licenseNote: String,
    val recommendedMinRamMb: Int,
    val purpose: String,
    val inputSpec: String
) {
    SUPER_RESOLUTION(
        displayName = "Super-Resolution (Real-ESRGAN Lite)",
        expectedFileName = "real_esrgan_x4_fp16.onnx",
        licenseName = "BSD-3-Clause",
        licenseNote = "Verify upstream weights license before commercial redistribution.",
        recommendedMinRamMb = 4096,
        purpose = "Genuine neural 2×/4× spatial super-resolution via tiled ONNX Runtime inference.",
        inputSpec = "NCHW float32 RGB [1,3,H,W] -> [1,3,sH,sW]"
    ),
    FRAME_INTERPOLATION(
        displayName = "Neural Interpolation (RIFE v4.6 Lite)",
        expectedFileName = "rife_v46_lite.onnx",
        licenseName = "MIT",
        licenseNote = "Open-source neural optical flow; optional alternative to built-in block-matching CV.",
        recommendedMinRamMb = 4096,
        purpose = "Neural intermediate-frame synthesis for smoother 30/60 FPS conversion.",
        inputSpec = "NCHW float32 paired frames [1,6,H,W] -> [1,3,H,W]"
    ),
    VIDEO_DENOISER(
        displayName = "Neural Video Denoiser (FastDVDnet Lite)",
        expectedFileName = "fastdvdnet_lite.onnx",
        licenseName = "GPL-3.0 / Research",
        licenseNote = "Check GPL/research terms before shipping in closed-source builds.",
        recommendedMinRamMb = 4096,
        purpose = "Optional neural spatio-temporal denoiser alongside built-in GPU shader denoiser.",
        inputSpec = "NCHW float32 multi-frame stack -> [1,3,H,W]"
    ),
    FACE_EMBEDDING(
        displayName = "Face Identity Embedding (MobileFaceNet / ArcFace)",
        expectedFileName = "mobilefacenet_arcface.onnx",
        licenseName = "MIT (weights vary)",
        licenseNote = "Some pretrained ArcFace datasets restrict commercial use; verify weights source.",
        recommendedMinRamMb = 3072,
        purpose = "Enables genuine on-device cosine-similarity identity drift checks (no fabricated %).",
        inputSpec = "NCHW float32 aligned face [1,3,112,112] -> [1,512]"
    )
}

data class InstalledModelStatus(
    val slot: ModelSlotId,
    val isInstalled: Boolean,
    val isValidated: Boolean,
    val localPath: String? = null,
    val fileSizeBytes: Long = 0L,
    val inputNames: List<String> = emptyList(),
    val outputNames: List<String> = emptyList(),
    val sha256Hex: String? = null,
    val inputShapeDesc: String? = null,
    val outputShapeDesc: String? = null,
    val statusMessage: String
)

data class EnhancementDeviceProfile(
    val cpuCores: Int,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val isLowRamDevice: Boolean,
    val freeStorageMb: Long,
    val glEsVersion: String,
    val vulkanSupported: Boolean,
    val nnapiAvailable: Boolean,
    val thermalStatus: String,
    val thermalThrottled: Boolean,
    val recommendedMode: PerformanceMode,
    val encoderSummary: String
)

data class EnhancementConfig(
    val preset: EnhancementPreset = EnhancementPreset.NATURAL_SMARTPHONE,
    val performanceMode: PerformanceMode = PerformanceMode.BALANCED,
    // Genuine GPU Spatial + Temporal Computational Photography
    val enableSpatialDenoise: Boolean = true,
    val spatialDenoiseStrength: Float = 0.25f,     // 0f..1f (bilateral edge-preserving)
    val enableTemporalDenoise: Boolean = true,
    val temporalDenoiseStrength: Float = 0.30f,    // 0f..1f (motion-gated FBO feedback)
    val enableDeblocking: Boolean = true,
    val deblockingStrength: Float = 0.25f,         // 0f..1f (8x8 macroblock smoother)
    val enableDetailEnhancement: Boolean = true,
    val detailStrength: Float = 0.30f,             // 0f..1f (skin-protected micro-detail)
    val skinProtectionStrength: Float = 0.85f,     // 0f..1f (prevents plastic skin & halos)
    // Genuine Audio Spectral Denoiser (overlapping 256-pt Hann FFT Wiener gate)
    val enableSpectralAudioDenoise: Boolean = false,
    val audioDenoiseStrength: Float = 0.40f,       // 0f..1f
    // Genuine Motion-Aware Frame Interpolation (Classical Block-Matching CV)
    val enableFrameInterpolation: Boolean = false,
    val interpolationTargetFps: Int = 30,          // 30 or 60
    // Optional ONNX Neural Super-Resolution (disabled unless validated .onnx model installed!)
    val enableOnnxSuperRes: Boolean = false,
    val targetResolution: ResolutionPreset = ResolutionPreset.P1080,
    val autoVerifyAfterEnhancement: Boolean = true
) {
    companion object {
        fun forPreset(preset: EnhancementPreset): EnhancementConfig = when (preset) {
            EnhancementPreset.NATURAL_SMARTPHONE -> EnhancementConfig(
                preset = preset,
                enableSpatialDenoise = true, spatialDenoiseStrength = 0.22f,
                enableTemporalDenoise = true, temporalDenoiseStrength = 0.25f,
                enableDeblocking = true, deblockingStrength = 0.22f,
                enableDetailEnhancement = true, detailStrength = 0.28f,
                skinProtectionStrength = 0.88f
            )
            EnhancementPreset.PREMIUM_CINEMATIC -> EnhancementConfig(
                preset = preset,
                enableSpatialDenoise = true, spatialDenoiseStrength = 0.32f,
                enableTemporalDenoise = true, temporalDenoiseStrength = 0.42f,
                enableDeblocking = true, deblockingStrength = 0.35f,
                enableDetailEnhancement = true, detailStrength = 0.22f,
                skinProtectionStrength = 0.90f
            )
            EnhancementPreset.FASHION_AFFILIATE -> EnhancementConfig(
                preset = preset,
                enableSpatialDenoise = true, spatialDenoiseStrength = 0.18f,
                enableTemporalDenoise = true, temporalDenoiseStrength = 0.22f,
                enableDeblocking = true, deblockingStrength = 0.28f,
                enableDetailEnhancement = true, detailStrength = 0.44f,
                skinProtectionStrength = 0.85f
            )
            EnhancementPreset.LOW_LIGHT_RESTORATION -> EnhancementConfig(
                preset = preset,
                enableSpatialDenoise = true, spatialDenoiseStrength = 0.62f,
                enableTemporalDenoise = true, temporalDenoiseStrength = 0.60f,
                enableDeblocking = true, deblockingStrength = 0.55f,
                enableDetailEnhancement = true, detailStrength = 0.18f,
                skinProtectionStrength = 0.92f
            )
            EnhancementPreset.MAXIMUM_DETAIL -> EnhancementConfig(
                preset = preset,
                enableSpatialDenoise = true, spatialDenoiseStrength = 0.20f,
                enableTemporalDenoise = true, temporalDenoiseStrength = 0.28f,
                enableDeblocking = true, deblockingStrength = 0.40f,
                enableDetailEnhancement = true, detailStrength = 0.58f,
                skinProtectionStrength = 0.84f
            )
            EnhancementPreset.CUSTOM -> EnhancementConfig(preset = preset)
        }
    }
}

data class InterpolationReport(
    val sourceFps: Double,
    val targetFps: Int,
    val sourceFrameCount: Int,
    val outputFrameCount: Int,
    val synthesizedFrameCount: Int,
    val sceneCutGuardsTriggered: Int,
    val highMotionFallbacks: Int,
    val avgMotionConfidence: Float,
    val methodLabel: String,
    val artifactNote: String
)

data class ThreeWayComparison(
    val originalMeta: VideoTechnicalMetadata,
    val editedMeta: VideoTechnicalMetadata?,
    val enhancedMeta: VideoTechnicalMetadata,
    val originalTemporal: LocalTemporalSummary?,
    val editedTemporal: LocalTemporalSummary?,
    val enhancedTemporal: LocalTemporalSummary?,
    val originalAudio: AudioAnalysisResult?,
    val enhancedAudio: AudioAnalysisResult?,
    val targetScore: Double,
    val audioSyncStatus: String,
    val measuredImprovements: List<String>,
    val remainingDefects: List<String>,
    val unverifiedMeasurements: List<String>
)

data class EnhancementResult(
    val filePath: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val measuredFps: Double?,
    val hasAudio: Boolean,
    val methodSummary: String,
    val usedOnnxSuperRes: Boolean,
    val usedMotionInterpolation: Boolean,
    val usedGpuDenoise: Boolean,
    val usedSpectralAudioDenoise: Boolean,
    val interpolationReport: InterpolationReport? = null,
    val processingTimeMs: Long = 0L,
    val peakHeapUsedMb: Long = 0L,
    val thermalWarnings: List<String> = emptyList(),
    val verificationNote: String = "",
    val threeWayComparison: ThreeWayComparison? = null
)
