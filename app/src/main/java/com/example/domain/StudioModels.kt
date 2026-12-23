package com.example.domain

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

enum class StudioDestination(val route: String, val label: String) {
    DASHBOARD("dashboard", "Dashboard"),
    ANALYZE("analyze_video", "Analyze"),
    FRAMES("frame_inspector", "Frames"),
    REFERENCES("character_references", "Refs"),
    COMPARE("video_comparison", "Compare"),
    EDIT("editing_studio", "Studio"),
    AUDIO("audio_music", "Audio"),
    INSTAGRAM("instagram_intelligence", "IG Intel"),
    PROMPTS("prompt_studio", "Prompts"),
    HISTORY("project_history", "History"),
    SETTINGS("settings", "Settings")
}

enum class AnalysisMode(val title: String, val subtitle: String, val defaultFps: Float, val maxGeminiFrames: Int) {
    QUICK("Quick Analysis", "Metadata, sequential scan, hook & core quality", 1f, 6),
    DEEP_PRO("Deep Professional", "Comprehensive visual, motion, audio, realism & editing audit", 2f, 12),
    FULL_FRAME("Full Frame Analysis", "Inspects EVERY decoded frame locally via MediaCodec + sampled Gemini AI", 30f, 16),
    FORENSIC("Forensic Frame", "Dense extraction, anomaly checks, crops & temporal artifacts", 5f, 16),
    INSTAGRAM_READY("Instagram Readiness", "3s hook, storytelling, pacing, loop & publish gate", 2f, 10)
}

enum class ProcessingPreset(val title: String, val description: String, val useExpertModel: Boolean, val maxFrameCap: Int) {
    ECONOMY("Economy", "Fast model, compact frame sample, lowest latency", false, 8),
    BALANCED("Balanced", "Expert model with smart anomaly-weighted sampling", true, 14),
    EXPERT("Expert", "Highest-accuracy inspection with maximum safe frames", true, 20)
}

enum class SamplingOption(val label: String, val fps: Float, val isSceneAdaptive: Boolean = false) {
    FPS_1("1 FPS", 1f),
    FPS_2("2 FPS", 2f),
    FPS_5("5 FPS", 5f),
    FPS_10("10 FPS", 10f),
    SCENE_CHANGE("Scene Change", 2f, true),
    ADAPTIVE("Adaptive", 3f, true)
}

enum class ReportLanguage(val code: String, val label: String) {
    ROMAN_HINGLISH("hi-en", "Roman Hinglish"),
    HINDI("hi", "Hindi"),
    ENGLISH("en", "English")
}

enum class IssueSeverity(val label: String, val rank: Int) {
    CRITICAL("Critical", 4),
    MAJOR("Major", 3),
    MODERATE("Moderate", 2),
    MINOR("Minor", 1)
}

enum class ReferenceCategory(val title: String, val shortLabel: String) {
    FRONT_FACE("Front Facial Close-Up", "Front Face"),
    THREE_QUARTER("Three-Quarter Profile", "3/4 Profile"),
    SIDE_FACE("Side Facial Profile", "Side Face"),
    FULL_FRONT("Full-Body Front", "Full Front"),
    FULL_SIDE("Full-Body Side", "Full Side"),
    BACK("Back Reference", "Back"),
    OUTFIT("Outfit Reference", "Outfit"),
    HAIRSTYLE("Hairstyle Reference", "Hair"),
    JEWELLERY("Jewellery & Accessories", "Jewellery")
}

enum class AnalysisStage(val index: Int, val label: String) {
    VALIDATING(1, "Validating video"),
    METADATA(2, "Reading technical metadata"),
    EXTRACTING_FRAMES(3, "Extracting frames"),
    DETECTING_SCENES(4, "Detecting scenes & anomalies"),
    AUDIO(5, "Analyzing audio & levels"),
    REFERENCES(6, "Comparing character references"),
    VISUAL_QUALITY(7, "Inspecting visual quality"),
    MOTION(8, "Inspecting motion & timing"),
    HOOK_PACING(9, "Evaluating hook & pacing"),
    SCORING(10, "Calculating weighted scores"),
    RECOMMENDATIONS(11, "Preparing recommendations"),
    REPORT(12, "Generating final report")
}

enum class VerdictType(val label: String) {
    READY("Ready to Upload"),
    BLOCKED_CRITICAL("Blocked: Critical Gate"),
    MINOR_EDITS("Minor Improvements Required"),
    MAJOR_REEDIT("Major Re-Edit Required"),
    REGENERATE("Consider Regeneration / Replacement")
}

enum class QualityCategory(val key: String, val label: String, val defaultWeight: Double) {
    PHOTOREALISM("photorealism", "Photorealism & Natural Appearance", 20.0),
    HOOK("hook", "Opening Hook (First 3s)", 15.0),
    MOTION("motion", "Anatomy, Motion & Physics", 15.0),
    CHARACTER("character", "Character Consistency", 10.0),
    RETENTION("retention", "Retention Potential", 10.0),
    TECHNICAL("technical", "Technical Video Quality", 10.0),
    COLOR("color", "Colour Grading & Lighting", 5.0),
    CAMERA("camera", "Camera & Composition", 5.0),
    AUDIO("audio", "Audio & Lip Sync", 5.0),
    ENDING("ending", "Ending & Replay Potential", 5.0)
}

data class VideoTechnicalMetadata(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val displayAspectRatio: String,
    val averageFps: Double?,
    val estimatedFrameCount: Int?,
    val isVfrDetected: Boolean?,
    val videoCodec: String?,
    val audioCodec: String?,
    val videoBitrateBps: Long?,
    val audioBitrateBps: Long?,
    val colorStandard: String?,
    val colorTransfer: String?,
    val colorRange: String?,
    val isHdr: Boolean,
    val audioSampleRateHz: Int?,
    val audioChannelCount: Int?,
    val hasAudio: Boolean,
    val keyframeCountMeasured: Int?,
    val corruptedSampleCount: Int,
    val measuredBlackFrames: Int,
    val measuredFrozenFrames: Int,
    val measuredDuplicateFrames: Int,
    val measuredSceneChanges: Int,
    val timingIrregularityCount: Int,
    val containerNote: String = "Measured via Android MediaMetadataRetriever & MediaExtractor"
) {
    val orientationLabel: String
        get() {
            val effW = if (rotationDegrees == 90 || rotationDegrees == 270) height else width
            val effH = if (rotationDegrees == 90 || rotationDegrees == 270) width else height
            return when {
                effW <= 0 || effH <= 0 -> "Unknown"
                effH > effW -> "Portrait"
                effW > effH -> "Landscape"
                else -> "Square"
            }
        }

    val effectiveWidth: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) height else width

    val effectiveHeight: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) width else height
}

data class ExtractedFrame(
    val index: Int,
    val timestampMs: Long,
    val filePath: String,
    val width: Int,
    val height: Int,
    val luminanceMean: Float,       // 0..255 measured
    val contrastStdDev: Float,      // measured
    val saturationMean: Float,      // 0..1 measured
    val highlightClipPct: Float,    // 0..100 measured
    val shadowCrushPct: Float,      // 0..100 measured
    val sharpnessScore: Float,      // gradient energy variance proxy
    val motionDeltaFromPrev: Float, // 0..255 MAD measured
    val isBlackFrame: Boolean,
    val isFrozenFrame: Boolean,
    val isDuplicateFrame: Boolean,
    val isSceneChange: Boolean,
    val submittedToGemini: Boolean = false,
    val noiseEstimate: Float = 0f,
    val blockinessScore: Float = 0f,
    val warmthIndex: Float = 0f,
    val flickerDelta: Float = 0f,
    val isBlurryFrame: Boolean = false,
    val isExposureJump: Boolean = false,
    val decodedFrameIndex: Int = index
)

/**
 * Lightweight per-decoded-frame record (no Bitmap reference) used for Full Frame Analysis.
 */
data class TemporalFrameSample(
    val decodedIndex: Int,
    val timestampMs: Long,
    val luminanceMean: Float,
    val contrastStdDev: Float,
    val saturationMean: Float,
    val highlightClipPct: Float,
    val shadowCrushPct: Float,
    val sharpnessScore: Float,
    val noiseEstimate: Float,
    val blockinessScore: Float,
    val warmthIndex: Float,
    val motionDeltaFromPrev: Float,
    val flickerDelta: Float,
    val isBlackFrame: Boolean,
    val isDuplicateFrame: Boolean,
    val isFrozenFrame: Boolean,
    val isSceneChange: Boolean,
    val isBlurryFrame: Boolean,
    val isExposureJump: Boolean
)

data class FrameDefectMarker(
    val id: String,
    val timestampMs: Long,
    val endMs: Long,
    val category: String,
    val type: String,
    val severity: IssueSeverity,
    val evidence: String,
    val decodedFrameIndex: Int
)

data class LocalTemporalSummary(
    val decodedFrameCount: Int,
    val inspectedFrameCount: Int,
    val skippedFrameCount: Int,
    val processingTimeMs: Long,
    val decoderName: String,
    val usedSequentialMediaCodec: Boolean,
    val blackFrameTimestampsMs: List<Long>,
    val frozenSegmentsCount: Int,
    val duplicateFramesCount: Int,
    val flickerEventCount: Int,
    val blurryFrameCount: Int,
    val blockyFrameCount: Int,
    val exposureShiftCount: Int,
    val sceneCutTimestampsMs: List<Long>,
    val avgLuminance: Float,
    val avgContrast: Float,
    val avgSaturation: Float,
    val avgSharpness: Float,
    val avgNoiseEstimate: Float,
    val avgBlockiness: Float,
    val avgWarmthIndex: Float,
    val dynamicRangeProxy: Float,
    val limitations: List<String>
)

data class AudioSegment(
    val startMs: Long,
    val endMs: Long,
    val label: String
)

data class AudioAnalysisResult(
    val hasAudio: Boolean,
    val durationMs: Long,
    val peakDbfs: Double?,
    val rmsDbfs: Double?,
    val clippingPct: Double?,
    val silenceSegments: List<AudioSegment>,
    val waveformBars: List<Float>,
    val measurementNote: String,
    val noiseFloorDbfs: Double? = null,
    val snrEstimateDb: Double? = null,
    val abruptTransitionCount: Int = 0,
    val abruptTransitionTimestampsMs: List<Long> = emptyList(),
    val speechClarityNote: String = "",
    val lipSyncVerified: Boolean = false,
    val lipSyncNote: String = "Unverified — dedicated audiovisual lip-sync model required.",
    val isIntentionallySilent: Boolean = false
)

data class CategoryScore(
    val key: String,
    val label: String,
    val score: Double?, // null if uninspected or not applicable
    val weightPercent: Double,
    val applicable: Boolean,
    val confidence: String,
    val summary: String
)

data class TimestampedIssue(
    val id: String,
    val category: String,
    val startMs: Long,
    val endMs: Long,
    val representativeFrameIndex: Int?,
    val severity: IssueSeverity,
    val confidence: String,
    val description: String,
    val whyItMatters: String,
    val recommendedSolution: String,
    val repairableByEditing: Boolean,
    val regenerationMayBeNeeded: Boolean,
    val furtherInspectionNeeded: Boolean
)

data class CriticalQualityGate(
    val id: String,
    val title: String,
    val triggered: Boolean,
    val confidence: String,
    val evidenceNote: String,
    val userOverridden: Boolean = false
)

data class TimelineSegment(
    val startMs: Long,
    val endMs: Long,
    val engagementLevel: String, // Low, Medium, High (predicted)
    val label: String,
    val recommendation: String
)

data class HookEvaluation(
    val score: Double,
    val strongestTimestampMs: Long,
    val weakestTimestampMs: Long,
    val recommendedStartMs: Long,
    val alternativeOpening: String,
    val textHookSuggestions: List<String>,
    val reasonsToContinue: List<String>,
    val reasonsToSkip: List<String>
)

data class SongRecommendation(
    val title: String,
    val artistOrFilm: String,
    val category: String,
    val moodSuitability: String,
    val beatSyncPlacement: String
)

data class GenerationPromptBundle(
    val platformPreset: String,
    val masterPrompt: String,
    val actionOnlyPrompt: String,
    val jsonPrompt: String,
    val correctivePrompt: String,
    val regenerationRecommendation: String
)

data class InspectionCoverage(
    val totalSourceFramesEstimated: Int?,
    val extractedFrames: Int,
    val cvEvaluatedFrames: Int,
    val geminiEvaluatedFrames: Int,
    val coveragePercentEstimated: Double?,
    val skippedFrames: Int = 0,
    val processingTimeMs: Long = 0L,
    val decoderUsed: String = "MediaMetadataRetriever",
    val usedSequentialMediaCodec: Boolean = false,
    val identityModelAvailable: Boolean = false,
    val lipSyncModelAvailable: Boolean = false,
    val opticalFlowMethod: String = "64×64 luminance/block temporal delta (dense optical flow model not bundled)",
    val limitations: List<String> = emptyList()
)

data class AnalysisReport(
    val projectId: String,
    val analyzedAtMillis: Long,
    val modelUsed: String,
    val analysisMode: AnalysisMode,
    val reportLanguage: ReportLanguage,
    val ruhiNoirMode: Boolean,
    val affiliateMode: Boolean,
    val metadata: VideoTechnicalMetadata,
    val coverage: InspectionCoverage,
    val categoryScores: List<CategoryScore>,
    val overallWeightedScore: Double,
    val minAcceptableScore: Double,
    val verdict: VerdictType,
    val verdictReason: String,
    val executiveSummary: String,
    val detailedReport: String,
    val photorealismNotes: String,
    val characterConsistencyNotes: String,
    val anatomyPhysicsNotes: String,
    val cameraCinematographyNotes: String,
    val colorGradingRecommendations: String,
    val audioDialogueNotes: String,
    val transcriptSummary: String,
    val affiliateNotes: String,
    val hookEvaluation: HookEvaluation?,
    val issues: List<TimestampedIssue>,
    val criticalGates: List<CriticalQualityGate>,
    val timelineSegments: List<TimelineSegment>,
    val songRecommendations: List<SongRecommendation>,
    val promptBundle: GenerationPromptBundle?,
    val apiUsageNote: String,
    val temporalSummary: LocalTemporalSummary? = null,
    val defectMarkers: List<FrameDefectMarker> = emptyList(),
    val prioritizedEditPlan: List<String> = emptyList(),
    val identityVerificationStatus: String = "Visual comparison via Gemini only — no on-device face-embedding model bundled; no fabricated similarity %.",
    val lipSyncVerificationStatus: String = "Unverified — dedicated audiovisual lip-sync model required."
)

data class EditPlan(
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val removeBlackFrames: Boolean = false,
    val removeFrozenPauses: Boolean = false,
    val exposureOffset: Float = 0f,     // -1f..1f (legacy mirror of colorGrade.exposure)
    val contrastFactor: Float = 1f,     // 0.6f..1.5f
    val saturationFactor: Float = 1f,   // 0.4f..1.6f
    val warmthOffset: Float = 0f,       // -1f..1f
    val sharpenAmount: Float = 0f,      // 0f..1f
    val speedFactor: Float = 1f,        // 0.5f..2f
    val rotationDegrees: Int = 0,       // 0, 90, 180, 270
    val audioGainDb: Float = 0f,        // -12f..6f
    val muteAudio: Boolean = false,
    val showSafeZones: Boolean = false,
    val textOverlay: String = "",
    val textOverlayPosition: String = "Top-Safe",
    val note: String = "",
    // Phase 3 non-destructive professional editing engine state
    val colorGrade: ColorGradeParams = ColorGradeParams(),
    val segments: List<TimelineSegmentEdit> = emptyList(),
    val textLayers: List<TextOverlayLayer> = emptyList(),
    val audioConfig: AudioEditConfig = AudioEditConfig(),
    val exportSettings: ExportSettings = ExportSettings(),
    val proposedActions: List<ProposedEditAction> = emptyList(),
    val loopPrep: Boolean = false,
    val beatMarkersMs: List<Long> = emptyList(),
    val hookTargetMs: Long = 3000L
)

data class ExportConfig(
    val resolutionPreset: String = "Original",
    val fpsPreset: String = "Original",
    val customWidth: Int = 1080,
    val customHeight: Int = 1920,
    val highQuality: Boolean = true
)

data class ExportResult(
    val filePath: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val exportMode: String,
    val verificationNote: String,
    val fps: Double? = null,
    val bitrateBps: Long? = null,
    val videoCodec: String? = null,
    val burnedInColorGrade: Boolean = false,
    val burnedInTextCount: Int = 0,
    val audioProcessed: Boolean = false,
    val hasMixedMusic: Boolean = false,
    val comparison: ExportInspectionComparison? = null
)

data class InstagramInsightInput(
    val views: Long? = null,
    val reach: Long? = null,
    val avgWatchTimeSec: Double? = null,
    val shares: Long? = null,
    val saves: Long? = null,
    val likes: Long? = null,
    val comments: Long? = null,
    val follows: Long? = null,
    val replayRatePct: Double? = null,
    val skipRatePct: Double? = null
)

object WeightedScoringEngine {
    fun defaultWeights(): Map<String, Double> =
        QualityCategory.entries.associate { it.key to it.defaultWeight }

    fun calculateWeightedScore(
        scores: List<CategoryScore>,
        customWeights: Map<String, Double>
    ): Double {
        var weightedSum = 0.0
        var totalActiveWeight = 0.0
        for (cat in scores) {
            if (!cat.applicable || cat.score == null || !cat.score.isFinite()) continue
            val w = customWeights[cat.key] ?: cat.weightPercent
            if (!w.isFinite() || w <= 0.0) continue
            weightedSum += cat.score.coerceIn(0.0, 10.0) * w
            totalActiveWeight += w
        }
        if (totalActiveWeight <= 0.0 || !weightedSum.isFinite()) return 0.0
        return ((weightedSum / totalActiveWeight) * 100.0).roundToInt() / 100.0
    }

    fun normalizedWeights(
        scores: List<CategoryScore>,
        customWeights: Map<String, Double>
    ): Map<String, Double> {
        val active = scores.filter { it.applicable && it.score != null }
        val sum = active.sumOf { customWeights[it.key] ?: it.weightPercent }.coerceAtLeast(0.0001)
        return active.associate {
            val raw = customWeights[it.key] ?: it.weightPercent
            it.key to ((raw / sum) * 1000.0).roundToInt() / 10.0
        }
    }

    fun resolveVerdict(
        overallScore: Double,
        minAcceptableScore: Double,
        gates: List<CriticalQualityGate>
    ): Pair<VerdictType, String> {
        val activeCritical = gates.filter { it.triggered && !it.userOverridden }
        if (activeCritical.isNotEmpty()) {
            val names = activeCritical.joinToString(", ") { it.title }
            return VerdictType.BLOCKED_CRITICAL to "Upload blocked by ${activeCritical.size} critical gate(s): $names."
        }
        return when {
            overallScore >= minAcceptableScore ->
                VerdictType.READY to "Meets threshold (${"%.2f".format(overallScore)} / ${"%.1f".format(minAcceptableScore)}) with no unresolved critical gates."
            overallScore >= 8.5 ->
                VerdictType.MINOR_EDITS to "Below upload target (${"%.1f".format(minAcceptableScore)}). Minor polish and targeted trims recommended."
            overallScore >= 7.0 ->
                VerdictType.MAJOR_REEDIT to "Major re-edit needed before publishing to improve hook, pacing, or visual coherence."
            else ->
                VerdictType.REGENERATE to "Core defects limit editing repairability. Consider regenerating or reshooting."
        }
    }

    fun reportToJson(report: AnalysisReport): String {
        val root = JSONObject()
        root.put("projectId", report.projectId)
        root.put("analyzedAtMillis", report.analyzedAtMillis)
        root.put("modelUsed", report.modelUsed)
        root.put("analysisMode", report.analysisMode.name)
        root.put("reportLanguage", report.reportLanguage.code)
        root.put("ruhiNoirMode", report.ruhiNoirMode)
        root.put("affiliateMode", report.affiliateMode)
        root.put("overallWeightedScore", report.overallWeightedScore)
        root.put("minAcceptableScore", report.minAcceptableScore)
        root.put("verdict", report.verdict.name)
        root.put("verdictReason", report.verdictReason)
        root.put("executiveSummary", report.executiveSummary)
        root.put("detailedReport", report.detailedReport)
        root.put("apiUsageNote", report.apiUsageNote)

        val meta = JSONObject().apply {
            put("displayName", report.metadata.displayName)
            put("durationMs", report.metadata.durationMs)
            put("width", report.metadata.effectiveWidth)
            put("height", report.metadata.effectiveHeight)
            put("rotationDegrees", report.metadata.rotationDegrees)
            put("aspectRatio", report.metadata.displayAspectRatio)
            put("averageFps", report.metadata.averageFps ?: JSONObject.NULL)
            put("isVfrDetected", report.metadata.isVfrDetected ?: JSONObject.NULL)
            put("videoCodec", report.metadata.videoCodec ?: JSONObject.NULL)
            put("audioCodec", report.metadata.audioCodec ?: JSONObject.NULL)
            put("fileSizeBytes", report.metadata.fileSizeBytes)
            put("isHdr", report.metadata.isHdr)
            put("measuredBlackFrames", report.metadata.measuredBlackFrames)
            put("measuredFrozenFrames", report.metadata.measuredFrozenFrames)
            put("measuredDuplicateFrames", report.metadata.measuredDuplicateFrames)
            put("measuredSceneChanges", report.metadata.measuredSceneChanges)
            put("measurementSource", report.metadata.containerNote)
        }
        root.put("measuredMetadata", meta)

        val cov = JSONObject().apply {
            put("totalSourceFramesEstimated", report.coverage.totalSourceFramesEstimated ?: JSONObject.NULL)
            put("extractedFrames", report.coverage.extractedFrames)
            put("cvEvaluatedFrames", report.coverage.cvEvaluatedFrames)
            put("geminiEvaluatedFrames", report.coverage.geminiEvaluatedFrames)
            put("skippedFrames", report.coverage.skippedFrames)
            put("processingTimeMs", report.coverage.processingTimeMs)
            put("decoderUsed", report.coverage.decoderUsed)
            put("usedSequentialMediaCodec", report.coverage.usedSequentialMediaCodec)
            put("coveragePercentEstimated", report.coverage.coveragePercentEstimated ?: JSONObject.NULL)
            put("identityModelAvailable", report.coverage.identityModelAvailable)
            put("lipSyncModelAvailable", report.coverage.lipSyncModelAvailable)
            put("opticalFlowMethod", report.coverage.opticalFlowMethod)
        }
        root.put("inspectionCoverage", cov)
        root.put("identityVerificationStatus", report.identityVerificationStatus)
        root.put("lipSyncVerificationStatus", report.lipSyncVerificationStatus)

        if (report.prioritizedEditPlan.isNotEmpty()) {
            val planArr = JSONArray()
            report.prioritizedEditPlan.forEach { planArr.put(it) }
            root.put("prioritizedEditPlan", planArr)
        }

        val scoresArr = JSONArray()
        report.categoryScores.forEach {
            scoresArr.put(JSONObject().apply {
                put("key", it.key)
                put("label", it.label)
                put("score", it.score ?: JSONObject.NULL)
                put("weightPercent", it.weightPercent)
                put("applicable", it.applicable)
                put("confidence", it.confidence)
                put("summary", it.summary)
            })
        }
        root.put("categoryScores", scoresArr)

        val issuesArr = JSONArray()
        report.issues.forEach {
            issuesArr.put(JSONObject().apply {
                put("id", it.id)
                put("category", it.category)
                put("startMs", it.startMs)
                put("endMs", it.endMs)
                put("severity", it.severity.name)
                put("confidence", it.confidence)
                put("description", it.description)
                put("whyItMatters", it.whyItMatters)
                put("recommendedSolution", it.recommendedSolution)
                put("repairableByEditing", it.repairableByEditing)
                put("regenerationMayBeNeeded", it.regenerationMayBeNeeded)
                put("furtherInspectionNeeded", it.furtherInspectionNeeded)
            })
        }
        root.put("timestampedIssues", issuesArr)

        val gatesArr = JSONArray()
        report.criticalGates.forEach {
            gatesArr.put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("triggered", it.triggered)
                put("confidence", it.confidence)
                put("evidenceNote", it.evidenceNote)
                put("userOverridden", it.userOverridden)
            })
        }
        root.put("criticalQualityGates", gatesArr)

        return root.toString(2)
    }
}

fun formatTimecode(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val millis = (safe % 1000L) / 10L
    return "%02d:%02d.%02d".format(mins, secs, millis)
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.2f MB".format(mb)
    val gb = mb / 1024.0
    return "%.2f GB".format(gb)
}
