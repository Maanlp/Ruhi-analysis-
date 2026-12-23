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
    val decodedFrameIndex: Int = index,
    val isExactDecoded: Boolean = true,
    val retrievalMethod: String = "mediacodec_sequential"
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
    val limitations: List<String>,
    val totalSceneCutCount: Int = sceneCutTimestampsMs.size,
    val sceneCutListTruncated: Boolean = false,
    val decoderFallbackUsed: Boolean = !usedSequentialMediaCodec,
    val decoderFallbackReason: String? = null,
    val decodeTruncated: Boolean = false,
    val decodeTruncationReason: String? = null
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
    val isIntentionallySilent: Boolean = false,
    val speechStatus: String = "unknown" // non_speech, speech_detected, unknown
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
    val limitations: List<String> = emptyList(),
    val geminiSubmittedTimestampsMs: List<Long> = emptyList(),
    val cutPairCountTotal: Int = 0,
    val cutPairCountIncluded: Int = 0,
    val uncoveredCutTimestampsMs: List<Long> = emptyList(),
    val decoderFallbackUsed: Boolean = !usedSequentialMediaCodec,
    val decoderFallbackReason: String? = null,
    val decodeTruncated: Boolean = false,
    val selectionNotes: List<String> = emptyList(),
    val approximateFrameCount: Int = 0
)

/**
 * Verifiable continuity review entry kept for every measured scene cut (separate from creative judgments).
 */
data class CutReviewItem(
    val cutIndex: Int,
    val cutTimestampMs: Long,
    val beforeTimestampMs: Long?,
    val afterTimestampMs: Long,
    val beforeFrameIndex: Int?,
    val afterFrameIndex: Int?,
    val pairAvailable: Boolean,
    val submittedToGemini: Boolean,
    val classification: String, // deliberate_cut, possible_continuity_jump, insufficient_evidence, pending_review
    val observation: String,
    val confidence: String,
    val recommendedFix: String,
    val fromGemini: Boolean = false,
    val retrievalAccuracy: String = "exact_decoded"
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
    val lipSyncVerificationStatus: String = "Unverified — dedicated audiovisual lip-sync model required.",
    val processingPresetLabel: String = "",
    val cutReviews: List<CutReviewItem> = emptyList(),
    val scoreShortfallSummary: String = "",
    val scoreBasedRecommendation: Boolean = false,
    val audioQualityLimitations: String = ""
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
            val rawScore = cat.score
            if (!cat.applicable || rawScore == null || !rawScore.isFinite()) continue
            val w = customWeights[cat.key] ?: cat.weightPercent
            if (!w.isFinite() || w <= 0.0) continue
            weightedSum += rawScore.coerceIn(0.0, 10.0) * w
            totalActiveWeight += w
        }
        if (totalActiveWeight <= 0.0 || !weightedSum.isFinite()) return 0.0
        return ((weightedSum / totalActiveWeight) * 100.0).roundToInt() / 100.0
    }

    fun normalizedWeights(
        scores: List<CategoryScore>,
        customWeights: Map<String, Double>
    ): Map<String, Double> {
        val active = scores.filter { cat ->
            val rawScore = cat.score
            val w = customWeights[cat.key] ?: cat.weightPercent
            cat.applicable && rawScore != null && rawScore.isFinite() && w.isFinite() && w > 0.0
        }
        val sum = active.sumOf { customWeights[it.key] ?: it.weightPercent }
        if (!sum.isFinite() || sum <= 0.0) return emptyMap()
        return active.associate {
            val raw = customWeights[it.key] ?: it.weightPercent
            it.key to ((raw / sum) * 1000.0).roundToInt() / 10.0
        }
    }

    fun missingOrInvalidCategories(
        categoryScores: List<CategoryScore>,
        customWeights: Map<String, Double> = emptyMap()
    ): List<String> {
        if (categoryScores.isEmpty()) return QualityCategory.entries.map { it.label }
        val problems = mutableListOf<String>()
        val byKey = categoryScores.associateBy { it.key }
        for (cat in QualityCategory.entries) {
            val entry = byKey[cat.key]
            if (entry == null) {
                problems.add("${cat.label} (missing)")
                continue
            }
            if (entry.applicable) {
                val s = entry.score
                if (s == null || !s.isFinite() || s < 0.0 || s > 10.0) {
                    problems.add("${cat.label} (invalid/unscored)")
                }
            } else {
                val note = entry.summary.lowercase()
                val legitimateExclusion = note.contains("silent") ||
                    note.contains("non-speech") ||
                    note.contains("no audio") ||
                    note.contains("no character") ||
                    note.contains("no reference") ||
                    note.contains("not applicable") ||
                    entry.confidence.equals("N/A", ignoreCase = true)
                val unverified = note.isBlank() ||
                    note.contains("unverified") ||
                    note.contains("not evaluated") ||
                    note.contains("invalid")
                if (unverified || !legitimateExclusion) {
                    problems.add("${cat.label} (unverified)")
                }
            }
        }
        // Check extra entries for non-finite values if present
        for (entry in categoryScores) {
            val s = entry.score
            if (entry.applicable && s != null && (!s.isFinite() || s < 0.0 || s > 10.0)) {
                val label = "${entry.label} (invalid score)"
                if (label !in problems) problems.add(label)
            }
        }
        val activeWeight = categoryScores.sumOf { cat ->
            val s = cat.score
            val w = customWeights[cat.key] ?: cat.weightPercent
            if (cat.applicable && s != null && s.isFinite() && s in 0.0..10.0 && w.isFinite() && w > 0.0) w else 0.0
        }
        if (activeWeight <= 0.0) {
            problems.add("Total active weight is 0%")
        }
        return problems
    }

    fun resolveVerdict(
        overallScore: Double,
        minAcceptableScore: Double,
        gates: List<CriticalQualityGate>,
        categoryScores: List<CategoryScore> = emptyList(),
        issues: List<TimestampedIssue> = emptyList(),
        customWeights: Map<String, Double> = emptyMap(),
        requireCompleteScores: Boolean = categoryScores.isNotEmpty()
    ): Pair<VerdictType, String> {
        val activeCritical = gates.filter { it.triggered && !it.userOverridden }
        if (activeCritical.isNotEmpty()) {
            val names = activeCritical.joinToString(", ") { it.title }
            return VerdictType.BLOCKED_CRITICAL to "Upload blocked by ${activeCritical.size} critical gate(s): $names."
        }
        if (!overallScore.isFinite() || !minAcceptableScore.isFinite()) {
            return VerdictType.MAJOR_REEDIT to "Cannot mark Ready: weighted score or upload threshold is invalid (NaN/Infinity)."
        }
        val completenessIssues = if (requireCompleteScores) {
            missingOrInvalidCategories(categoryScores, customWeights)
        } else emptyList()
        val hasZeroActiveWeight = completenessIssues.any { it.contains("Total active weight is 0%") }
        if (completenessIssues.isNotEmpty() && (overallScore >= minAcceptableScore || hasZeroActiveWeight)) {
            val detail = completenessIssues.take(5).joinToString(", ")
            val suffix = if (completenessIssues.size > 5) " (+${completenessIssues.size - 5} more)" else ""
            val fallbackVerdict = if (hasZeroActiveWeight || overallScore < 8.5) VerdictType.MAJOR_REEDIT else VerdictType.MINOR_EDITS
            return fallbackVerdict to "Incomplete evaluation — cannot mark Ready until all applicable categories are scored: $detail$suffix."
        }

        val maxIssueRank = issues.maxOfOrNull { it.severity.rank } ?: 0
        val shortfall = explainScoreShortfalls(categoryScores, customWeights, minAcceptableScore)
        return when {
            overallScore >= minAcceptableScore ->
                VerdictType.READY to "Meets threshold (${"%.2f".format(overallScore)} / ${"%.1f".format(minAcceptableScore)}) with complete applicable scores and no unresolved critical gates."
            overallScore >= 8.5 ->
                VerdictType.MINOR_EDITS to "Below upload target (${"%.1f".format(minAcceptableScore)}). Minor polish and targeted trims recommended." +
                    if (shortfall.isNotBlank()) " Largest shortfall(s): $shortfall." else ""
            overallScore >= 7.0 -> {
                val scoreBasedOnly = maxIssueRank < IssueSeverity.MAJOR.rank
                if (scoreBasedOnly) {
                    VerdictType.MAJOR_REEDIT to "Score-based recommendation (${"%.2f".format(overallScore)} / ${"%.1f".format(minAcceptableScore)}): no critical or major issues logged; shortfall comes from weighted category scores." +
                        if (shortfall.isNotBlank()) " Largest weighted shortfall(s): $shortfall." else ""
                } else {
                    VerdictType.MAJOR_REEDIT to "Major re-edit needed before publishing to improve hook, pacing, or visual coherence." +
                        if (shortfall.isNotBlank()) " Largest weighted shortfall(s): $shortfall." else ""
                }
            }
            else ->
                VerdictType.REGENERATE to "Core defects or low weighted scores (${"%.2f".format(overallScore)} / 10) limit editing repairability. Consider regenerating or reshooting." +
                    if (shortfall.isNotBlank()) " Largest weighted shortfall(s): $shortfall." else ""
        }
    }

    /**
     * Explains which applicable weighted categories contribute the largest shortfall below [targetScore].
     */
    fun explainScoreShortfalls(
        scores: List<CategoryScore>,
        customWeights: Map<String, Double>,
        targetScore: Double,
        limit: Int = 3
    ): String {
        val active = scores.filter { it.applicable && it.score != null && (customWeights[it.key] ?: it.weightPercent) > 0.0 }
        if (active.isEmpty()) return ""
        val totalW = active.sumOf { customWeights[it.key] ?: it.weightPercent }.coerceAtLeast(0.0001)
        val contributions = active.mapNotNull { cat ->
            val s = cat.score ?: return@mapNotNull null
            val gap = (targetScore - s).coerceAtLeast(0.0)
            if (gap <= 0.01) return@mapNotNull null
            val normW = (customWeights[cat.key] ?: cat.weightPercent) / totalW
            Triple(cat.label, s, gap * normW)
        }.sortedByDescending { it.third }.take(limit)
        if (contributions.isEmpty()) return ""
        return contributions.joinToString("; ") { (label, score, weightedDrop) ->
            "$label ${"%.1f".format(score)} (−${"%.2f".format(weightedDrop)} pts)"
        }
    }

    /**
     * Removes local filesystem paths, debug tokens, or credential-like substrings from exported report text.
     */
    fun sanitizeReportText(text: String): String {
        if (text.isBlank()) return text
        return text
            .replace(Regex("/(data|storage|sdcard|cache|emulated|proc|system)/[^\\s\"',;)]+"), "[redacted-path]")
            .replace(Regex("AIza[0-9A-Za-z\\-_]{20,}"), "[redacted-key]")
            .replace(Regex("(?i)(bearer\\s+|token[=:]\\s*|secret[=:]\\s*)[A-Za-z0-9._\\-]{12,}"), "$1[redacted]")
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
        root.put("verdictReason", sanitizeReportText(report.verdictReason))
        root.put("executiveSummary", sanitizeReportText(report.executiveSummary))
        root.put("detailedReport", sanitizeReportText(report.detailedReport))
        root.put("apiUsageNote", sanitizeReportText(report.apiUsageNote))
        root.put("processingPreset", report.processingPresetLabel)
        root.put("scoreShortfallSummary", sanitizeReportText(report.scoreShortfallSummary))
        root.put("scoreBasedRecommendation", report.scoreBasedRecommendation)
        root.put("audioQualityLimitations", sanitizeReportText(report.audioQualityLimitations))
        root.put("photorealismNotes", sanitizeReportText(report.photorealismNotes))
        root.put("characterConsistencyNotes", sanitizeReportText(report.characterConsistencyNotes))
        root.put("anatomyPhysicsNotes", sanitizeReportText(report.anatomyPhysicsNotes))
        root.put("cameraCinematographyNotes", sanitizeReportText(report.cameraCinematographyNotes))
        root.put("colorGradingRecommendations", sanitizeReportText(report.colorGradingRecommendations))
        root.put("audioDialogueNotes", sanitizeReportText(report.audioDialogueNotes))

        val meta = JSONObject().apply {
            put("displayName", sanitizeReportText(report.metadata.displayName))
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

        val submittedArr = JSONArray().apply { report.coverage.geminiSubmittedTimestampsMs.forEach { put(it) } }
        val uncoveredArr = JSONArray().apply { report.coverage.uncoveredCutTimestampsMs.forEach { put(it) } }
        val selectionNotesArr = JSONArray().apply { report.coverage.selectionNotes.forEach { put(sanitizeReportText(it)) } }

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
            put("geminiSubmittedTimestampsMs", submittedArr)
            put("cutPairCountTotal", report.coverage.cutPairCountTotal)
            put("cutPairCountIncluded", report.coverage.cutPairCountIncluded)
            put("uncoveredCutTimestampsMs", uncoveredArr)
            put("decoderFallbackUsed", report.coverage.decoderFallbackUsed)
            put("decoderFallbackReason", report.coverage.decoderFallbackReason?.let { sanitizeReportText(it) } ?: JSONObject.NULL)
            put("decodeTruncated", report.coverage.decodeTruncated)
            put("approximateFrameCount", report.coverage.approximateFrameCount)
            put("selectionNotes", selectionNotesArr)
        }
        root.put("inspectionCoverage", cov)
        root.put("geminiSubmittedTimestampsMs", submittedArr)
        root.put("uncoveredCutTimestampsMs", uncoveredArr)
        root.put("decoderFallbackUsed", report.coverage.decoderFallbackUsed)
        root.put("decoderFallbackReason", report.coverage.decoderFallbackReason?.let { sanitizeReportText(it) } ?: JSONObject.NULL)
        root.put("decodeTruncated", report.coverage.decodeTruncated)
        root.put("approximateFrameCount", report.coverage.approximateFrameCount)
        root.put("totalSceneCutCount", report.temporalSummary?.totalSceneCutCount ?: report.metadata.measuredSceneChanges)
        root.put("sceneCutListTruncated", report.temporalSummary?.sceneCutListTruncated ?: false)
        root.put("identityVerificationStatus", report.identityVerificationStatus)
        root.put("lipSyncVerificationStatus", report.lipSyncVerificationStatus)

        val cutsArr = JSONArray()
        report.cutReviews.forEach { c ->
            cutsArr.put(JSONObject().apply {
                put("cutIndex", c.cutIndex)
                put("cutTimestampMs", c.cutTimestampMs)
                put("beforeTimestampMs", c.beforeTimestampMs ?: JSONObject.NULL)
                put("afterTimestampMs", c.afterTimestampMs)
                put("beforeFrameIndex", c.beforeFrameIndex ?: JSONObject.NULL)
                put("afterFrameIndex", c.afterFrameIndex ?: JSONObject.NULL)
                put("pairAvailable", c.pairAvailable)
                put("submittedToGemini", c.submittedToGemini)
                put("classification", c.classification)
                put("observation", sanitizeReportText(c.observation))
                put("confidence", c.confidence)
                put("recommendedFix", sanitizeReportText(c.recommendedFix))
                put("fromGemini", c.fromGemini)
                put("retrievalAccuracy", c.retrievalAccuracy)
            })
        }
        root.put("cutReviews", cutsArr)

        if (report.prioritizedEditPlan.isNotEmpty()) {
            val planArr = JSONArray()
            report.prioritizedEditPlan.forEach { planArr.put(sanitizeReportText(it)) }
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
                put("summary", sanitizeReportText(it.summary))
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
                put("description", sanitizeReportText(it.description))
                put("whyItMatters", sanitizeReportText(it.whyItMatters))
                put("recommendedSolution", sanitizeReportText(it.recommendedSolution))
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
                put("evidenceNote", sanitizeReportText(it.evidenceNote))
                put("userOverridden", it.userOverridden)
            })
        }
        root.put("criticalQualityGates", gatesArr)

        return root.toString(2)
    }

    fun reportFromJson(json: String, fallbackVideoUri: String = ""): AnalysisReport? {
        if (json.isBlank()) return null
        return runCatching {
            val root = JSONObject(json)
            val projectId = root.optString("projectId").takeIf { it.isNotBlank() } ?: return@runCatching null
            val metaObj = root.optJSONObject("measuredMetadata") ?: JSONObject()
            val covObj = root.optJSONObject("inspectionCoverage") ?: JSONObject()
            val width = metaObj.optInt("width", 0).coerceAtLeast(0)
            val height = metaObj.optInt("height", 0).coerceAtLeast(0)
            val rotation = metaObj.optInt("rotationDegrees", 0)
            val swapped = rotation == 90 || rotation == 270
            val metadata = VideoTechnicalMetadata(
                uriString = fallbackVideoUri,
                displayName = metaObj.optString("displayName", "Restored Video"),
                mimeType = metaObj.optString("mimeType", "video/mp4"),
                fileSizeBytes = metaObj.optLong("fileSizeBytes", 0L),
                durationMs = metaObj.optLong("durationMs", 0L),
                width = if (swapped) height else width,
                height = if (swapped) width else height,
                rotationDegrees = rotation,
                displayAspectRatio = metaObj.optString("aspectRatio", if (width > 0 && height > 0) "${width}x${height}" else "Unknown"),
                averageFps = if (metaObj.has("averageFps") && !metaObj.isNull("averageFps")) metaObj.optDouble("averageFps") else null,
                estimatedFrameCount = if (covObj.has("totalSourceFramesEstimated") && !covObj.isNull("totalSourceFramesEstimated")) covObj.optInt("totalSourceFramesEstimated") else null,
                isVfrDetected = if (metaObj.has("isVfrDetected") && !metaObj.isNull("isVfrDetected")) metaObj.optBoolean("isVfrDetected") else null,
                videoCodec = if (metaObj.has("videoCodec") && !metaObj.isNull("videoCodec")) metaObj.optString("videoCodec") else null,
                audioCodec = if (metaObj.has("audioCodec") && !metaObj.isNull("audioCodec")) metaObj.optString("audioCodec") else null,
                videoBitrateBps = null,
                audioBitrateBps = null,
                colorStandard = null,
                colorTransfer = null,
                colorRange = null,
                isHdr = metaObj.optBoolean("isHdr", false),
                audioSampleRateHz = null,
                audioChannelCount = null,
                hasAudio = !metaObj.isNull("audioCodec") && metaObj.optString("audioCodec").isNotBlank(),
                keyframeCountMeasured = null,
                corruptedSampleCount = 0,
                measuredBlackFrames = metaObj.optInt("measuredBlackFrames", 0),
                measuredFrozenFrames = metaObj.optInt("measuredFrozenFrames", 0),
                measuredDuplicateFrames = metaObj.optInt("measuredDuplicateFrames", 0),
                measuredSceneChanges = metaObj.optInt("measuredSceneChanges", 0),
                timingIrregularityCount = 0,
                containerNote = metaObj.optString("measurementSource", "Restored from saved project report.")
            )

            fun readLongList(arr: JSONArray?): List<Long> {
                if (arr == null) return emptyList()
                return (0 until arr.length()).map { arr.optLong(it, 0L) }
            }
            fun readStrList(arr: JSONArray?): List<String> {
                if (arr == null) return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }

            val coverage = InspectionCoverage(
                totalSourceFramesEstimated = if (covObj.has("totalSourceFramesEstimated") && !covObj.isNull("totalSourceFramesEstimated")) covObj.optInt("totalSourceFramesEstimated") else null,
                extractedFrames = covObj.optInt("extractedFrames", 0),
                cvEvaluatedFrames = covObj.optInt("cvEvaluatedFrames", 0),
                geminiEvaluatedFrames = covObj.optInt("geminiEvaluatedFrames", 0),
                coveragePercentEstimated = if (covObj.has("coveragePercentEstimated") && !covObj.isNull("coveragePercentEstimated")) covObj.optDouble("coveragePercentEstimated") else null,
                skippedFrames = covObj.optInt("skippedFrames", 0),
                processingTimeMs = covObj.optLong("processingTimeMs", 0L),
                decoderUsed = covObj.optString("decoderUsed", "Saved Report"),
                usedSequentialMediaCodec = covObj.optBoolean("usedSequentialMediaCodec", false),
                identityModelAvailable = covObj.optBoolean("identityModelAvailable", false),
                lipSyncModelAvailable = covObj.optBoolean("lipSyncModelAvailable", false),
                opticalFlowMethod = covObj.optString("opticalFlowMethod", ""),
                geminiSubmittedTimestampsMs = readLongList(covObj.optJSONArray("geminiSubmittedTimestampsMs") ?: root.optJSONArray("geminiSubmittedTimestampsMs")),
                cutPairCountTotal = covObj.optInt("cutPairCountTotal", 0),
                cutPairCountIncluded = covObj.optInt("cutPairCountIncluded", 0),
                uncoveredCutTimestampsMs = readLongList(covObj.optJSONArray("uncoveredCutTimestampsMs") ?: root.optJSONArray("uncoveredCutTimestampsMs")),
                decoderFallbackUsed = covObj.optBoolean("decoderFallbackUsed", false),
                decoderFallbackReason = covObj.optString("decoderFallbackReason").takeIf { it.isNotBlank() && it != "null" },
                decodeTruncated = covObj.optBoolean("decodeTruncated", false),
                selectionNotes = readStrList(covObj.optJSONArray("selectionNotes")),
                approximateFrameCount = covObj.optInt("approximateFrameCount", 0)
            )

            val scores = mutableListOf<CategoryScore>()
            val scoresArr = root.optJSONArray("categoryScores")
            if (scoresArr != null) {
                for (i in 0 until scoresArr.length()) {
                    val o = scoresArr.optJSONObject(i) ?: continue
                    val scoreVal = if (o.has("score") && !o.isNull("score")) o.optDouble("score").takeIf { it.isFinite() } else null
                    scores.add(
                        CategoryScore(
                            key = o.optString("key"),
                            label = o.optString("label"),
                            score = scoreVal,
                            weightPercent = o.optDouble("weightPercent", 0.0),
                            applicable = o.optBoolean("applicable", scoreVal != null),
                            confidence = o.optString("confidence", "Medium"),
                            summary = o.optString("summary", "")
                        )
                    )
                }
            }

            val issues = mutableListOf<TimestampedIssue>()
            val issuesArr = root.optJSONArray("timestampedIssues")
            if (issuesArr != null) {
                for (i in 0 until issuesArr.length()) {
                    val o = issuesArr.optJSONObject(i) ?: continue
                    val sev = runCatching { IssueSeverity.valueOf(o.optString("severity", "MINOR")) }.getOrDefault(IssueSeverity.MINOR)
                    issues.add(
                        TimestampedIssue(
                            id = o.optString("id", "ISS-${i + 1}"),
                            category = o.optString("category", "General"),
                            startMs = o.optLong("startMs", 0L),
                            endMs = o.optLong("endMs", 0L),
                            representativeFrameIndex = null,
                            severity = sev,
                            confidence = o.optString("confidence", "Medium"),
                            description = o.optString("description", ""),
                            whyItMatters = o.optString("whyItMatters", ""),
                            recommendedSolution = o.optString("recommendedSolution", ""),
                            repairableByEditing = o.optBoolean("repairableByEditing", false),
                            regenerationMayBeNeeded = o.optBoolean("regenerationMayBeNeeded", false),
                            furtherInspectionNeeded = o.optBoolean("furtherInspectionNeeded", false)
                        )
                    )
                }
            }

            val gates = mutableListOf<CriticalQualityGate>()
            val gatesArr = root.optJSONArray("criticalQualityGates")
            if (gatesArr != null) {
                for (i in 0 until gatesArr.length()) {
                    val o = gatesArr.optJSONObject(i) ?: continue
                    gates.add(
                        CriticalQualityGate(
                            id = o.optString("id", "GATE-$i"),
                            title = o.optString("title", "Quality Gate"),
                            triggered = o.optBoolean("triggered", false),
                            confidence = o.optString("confidence", "Medium"),
                            evidenceNote = o.optString("evidenceNote", ""),
                            userOverridden = o.optBoolean("userOverridden", false)
                        )
                    )
                }
            }

            val cuts = mutableListOf<CutReviewItem>()
            val cutsArr = root.optJSONArray("cutReviews")
            if (cutsArr != null) {
                for (i in 0 until cutsArr.length()) {
                    val o = cutsArr.optJSONObject(i) ?: continue
                    cuts.add(
                        CutReviewItem(
                            cutIndex = o.optInt("cutIndex", i),
                            cutTimestampMs = o.optLong("cutTimestampMs", 0L),
                            beforeTimestampMs = if (o.has("beforeTimestampMs") && !o.isNull("beforeTimestampMs")) o.optLong("beforeTimestampMs") else null,
                            afterTimestampMs = o.optLong("afterTimestampMs", 0L),
                            beforeFrameIndex = if (o.has("beforeFrameIndex") && !o.isNull("beforeFrameIndex")) o.optInt("beforeFrameIndex") else null,
                            afterFrameIndex = if (o.has("afterFrameIndex") && !o.isNull("afterFrameIndex")) o.optInt("afterFrameIndex") else null,
                            pairAvailable = o.optBoolean("pairAvailable", false),
                            submittedToGemini = o.optBoolean("submittedToGemini", false),
                            classification = o.optString("classification", "pending_review"),
                            observation = o.optString("observation", ""),
                            confidence = o.optString("confidence", "Low"),
                            recommendedFix = o.optString("recommendedFix", ""),
                            fromGemini = o.optBoolean("fromGemini", false),
                            retrievalAccuracy = o.optString("retrievalAccuracy", "exact_decoded")
                        )
                    )
                }
            }

            val mode = runCatching { AnalysisMode.valueOf(root.optString("analysisMode", AnalysisMode.DEEP_PRO.name)) }
                .getOrDefault(AnalysisMode.DEEP_PRO)
            val langCode = root.optString("reportLanguage", ReportLanguage.ROMAN_HINGLISH.code)
            val language = ReportLanguage.entries.firstOrNull { it.code == langCode } ?: ReportLanguage.ROMAN_HINGLISH
            val verdict = runCatching { VerdictType.valueOf(root.optString("verdict", VerdictType.MINOR_EDITS.name)) }
                .getOrDefault(VerdictType.MINOR_EDITS)

            AnalysisReport(
                projectId = projectId,
                analyzedAtMillis = root.optLong("analyzedAtMillis", 0L),
                modelUsed = root.optString("modelUsed", "Saved"),
                analysisMode = mode,
                reportLanguage = language,
                ruhiNoirMode = root.optBoolean("ruhiNoirMode", true),
                affiliateMode = root.optBoolean("affiliateMode", false),
                metadata = metadata,
                coverage = coverage,
                categoryScores = scores,
                overallWeightedScore = root.optDouble("overallWeightedScore", 0.0).takeIf { it.isFinite() } ?: 0.0,
                minAcceptableScore = root.optDouble("minAcceptableScore", 9.5).takeIf { it.isFinite() } ?: 9.5,
                verdict = verdict,
                verdictReason = root.optString("verdictReason", ""),
                executiveSummary = root.optString("executiveSummary", ""),
                detailedReport = root.optString("detailedReport", ""),
                photorealismNotes = root.optString("photorealismNotes", ""),
                characterConsistencyNotes = root.optString("characterConsistencyNotes", ""),
                anatomyPhysicsNotes = root.optString("anatomyPhysicsNotes", ""),
                cameraCinematographyNotes = root.optString("cameraCinematographyNotes", ""),
                colorGradingRecommendations = root.optString("colorGradingRecommendations", ""),
                audioDialogueNotes = root.optString("audioDialogueNotes", ""),
                transcriptSummary = root.optString("transcriptSummary", ""),
                affiliateNotes = root.optString("affiliateNotes", ""),
                hookEvaluation = null,
                issues = issues,
                criticalGates = gates,
                timelineSegments = emptyList(),
                songRecommendations = emptyList(),
                promptBundle = null,
                apiUsageNote = root.optString("apiUsageNote", "Restored from local Room project history."),
                prioritizedEditPlan = readStrList(root.optJSONArray("prioritizedEditPlan")),
                identityVerificationStatus = root.optString("identityVerificationStatus", ""),
                lipSyncVerificationStatus = root.optString("lipSyncVerificationStatus", ""),
                processingPresetLabel = root.optString("processingPreset", ""),
                cutReviews = cuts,
                scoreShortfallSummary = root.optString("scoreShortfallSummary", ""),
                scoreBasedRecommendation = root.optBoolean("scoreBasedRecommendation", false),
                audioQualityLimitations = root.optString("audioQualityLimitations", "")
            )
        }.getOrNull()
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
