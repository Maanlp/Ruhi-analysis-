package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.ai.GeminiAnalysisService
import com.example.domain.AnalysisMode
import com.example.domain.AudioAnalysisResult
import com.example.domain.CategoryScore
import com.example.domain.ExtractedFrame
import com.example.domain.IssueSeverity
import com.example.domain.ProcessingPreset
import com.example.domain.QualityCategory
import com.example.domain.ReportLanguage
import com.example.domain.TemporalFrameSample
import com.example.domain.TimestampedIssue
import com.example.domain.VerdictType
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.WeightedScoringEngine
import com.example.media.FrameMetricsAnalyzer
import com.example.media.FrameSelectionPlanner
import com.example.media.VideoEditingEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase6FrameSelectionAndReportingTest {

    private fun sampleAt(
        decodedIndex: Int,
        timestampMs: Long,
        isSceneChange: Boolean = false,
        isBlack: Boolean = false,
        isExposureJump: Boolean = false,
        flickerDelta: Float = 0f,
        isBlurry: Boolean = false
    ) = TemporalFrameSample(
        decodedIndex = decodedIndex,
        timestampMs = timestampMs,
        luminanceMean = if (isBlack) 2f else 128f,
        contrastStdDev = 40f,
        saturationMean = 0.45f,
        highlightClipPct = 1f,
        shadowCrushPct = 2f,
        sharpnessScore = if (isBlurry) 4f else 35f,
        noiseEstimate = 0.08f,
        blockinessScore = 0.1f,
        warmthIndex = 0.05f,
        motionDeltaFromPrev = if (isSceneChange) 62f else 4f,
        flickerDelta = flickerDelta,
        isBlackFrame = isBlack,
        isDuplicateFrame = false,
        isFrozenFrame = false,
        isSceneChange = isSceneChange,
        isBlurryFrame = isBlurry,
        isExposureJump = isExposureJump
    )

    private fun frameAt(
        index: Int,
        decodedIndex: Int,
        timestampMs: Long,
        isSceneChange: Boolean = false,
        isExactDecoded: Boolean = true,
        retrievalMethod: String = "mediacodec_sequential",
        filePath: String = "/tmp/frame_$decodedIndex.jpg"
    ) = ExtractedFrame(
        index = index,
        timestampMs = timestampMs,
        filePath = filePath,
        width = 720,
        height = 1280,
        luminanceMean = 120f,
        contrastStdDev = 38f,
        saturationMean = 0.4f,
        highlightClipPct = 1f,
        shadowCrushPct = 1f,
        sharpnessScore = 30f,
        motionDeltaFromPrev = if (isSceneChange) 58f else 5f,
        isBlackFrame = false,
        isFrozenFrame = false,
        isDuplicateFrame = false,
        isSceneChange = isSceneChange,
        decodedFrameIndex = decodedIndex,
        isExactDecoded = isExactDecoded,
        retrievalMethod = retrievalMethod
    )

    private fun baseMetadata(durationMs: Long = 10_000L, fps: Double = 24.0) = VideoTechnicalMetadata(
        uriString = "content://media/external/video/media/1",
        displayName = "sample_clip.mp4",
        mimeType = "video/mp4",
        fileSizeBytes = 12_000_000L,
        durationMs = durationMs,
        width = 1080,
        height = 1920,
        rotationDegrees = 0,
        displayAspectRatio = "9:16",
        averageFps = fps,
        estimatedFrameCount = ((durationMs / 1000.0) * fps).toInt(),
        isVfrDetected = false,
        videoCodec = "video/avc",
        audioCodec = "audio/mp4a-latm",
        videoBitrateBps = 8_000_000L,
        audioBitrateBps = 128_000L,
        colorStandard = "BT.709",
        colorTransfer = "SDR",
        colorRange = "Limited",
        isHdr = false,
        audioSampleRateHz = 48000,
        audioChannelCount = 2,
        hasAudio = true,
        keyframeCountMeasured = 5,
        corruptedSampleCount = 0,
        measuredBlackFrames = 0,
        measuredFrozenFrames = 0,
        measuredDuplicateFrames = 0,
        measuredSceneChanges = 3,
        timingIrregularityCount = 0
    )

    @Test
    fun tenSecond24FpsClip_selectsAllCutPairsAndEndpointsWithinBudget16() {
        val cuts = setOf(71, 108, 192)
        val samples = (0 until 240).map { i ->
            sampleAt(
                decodedIndex = i,
                timestampMs = (i * 1000L) / 24L,
                isSceneChange = i in cuts
            )
        }
        val plan = FrameSelectionPlanner.planSelection(samples, cap = 16)

        assertEquals(16, plan.selectedDecodedIndices.size)
        assertEquals(plan.selectedDecodedIndices.size, plan.selectedDecodedIndices.distinct().size)
        assertTrue("Selected timestamps must be chronological", plan.selectedTimestampsMs.zipWithNext().all { (a, b) -> a <= b })
        assertTrue("Must contain start endpoint 0", 0 in plan.selectedDecodedIndices)
        assertTrue("Must contain end endpoint 239", 239 in plan.selectedDecodedIndices)
        // Required cut pairs: 70/71, 107/108, 191/192
        listOf(70, 71, 107, 108, 191, 192).forEach { idx ->
            assertTrue("Missing cut pair frame $idx in ${plan.selectedDecodedIndices}", idx in plan.selectedDecodedIndices)
        }
        assertEquals(3, plan.totalCutCount)
        assertTrue(plan.uncoveredCutTimestampsMs.isEmpty())
        assertTrue(plan.cutPairs.all { it.includedInGemini && it.beforeFrameAvailable && it.afterFrameAvailable })
    }

    @Test
    fun twoFpsClip_budget12_includesPairsAroundThreeFourHalfAndEightSeconds() {
        // 2fps from 0..10s = 21 frames (every 500ms); cuts at 3000ms, 4500ms, 8000ms
        val cutTimes = setOf(3000L, 4500L, 8000L)
        val samples = (0..20).map { i ->
            val ts = i * 500L
            sampleAt(decodedIndex = i, timestampMs = ts, isSceneChange = ts in cutTimes)
        }
        val plan = FrameSelectionPlanner.planSelection(samples, cap = 12)
        assertEquals(12, plan.selectedTimestampsMs.size)
        listOf(2500L, 3000L, 4000L, 4500L, 7500L, 8000L).forEach { ts ->
            assertTrue("Expected timestamp $ts in ${plan.selectedTimestampsMs}", ts in plan.selectedTimestampsMs)
        }
        assertTrue(plan.uncoveredCutTimestampsMs.isEmpty())
    }

    @Test
    fun openingHookDoesNotStarveLaterCutsAnd180msSpacingNeverDropsCut() {
        // Dense frames inside 0..3000ms plus two cuts within 120ms of each other AND late cuts at 4.5s & 8.0s
        val samples = mutableListOf<TemporalFrameSample>()
        var d = 0
        for (t in 0L..3000L step 150L) {
            samples.add(sampleAt(d++, t))
        }
        samples.add(sampleAt(d++, 4450L))
        samples.add(sampleAt(d++, 4500L, isSceneChange = true))
        samples.add(sampleAt(d++, 4620L, isSceneChange = true)) // 120ms after previous cut (< 180ms!)
        for (t in 5000L..7500L step 500L) {
            samples.add(sampleAt(d++, t))
        }
        samples.add(sampleAt(d++, 7950L))
        samples.add(sampleAt(d++, 8000L, isSceneChange = true))
        for (t in 8500L..10000L step 500L) {
            samples.add(sampleAt(d++, t))
        }

        val plan = FrameSelectionPlanner.planSelection(samples, cap = 12)
        val hookCount = plan.selectedTimestampsMs.count { it in 1L..3000L }
        assertTrue("Hook should not starve clip (got $hookCount frames in 0..3s)", hookCount <= 4)
        assertTrue("Must keep 4500ms cut", 4500L in plan.selectedTimestampsMs)
        assertTrue("Must keep close cut at 4620ms despite <180ms spacing", 4620L in plan.selectedTimestampsMs)
        assertTrue("Must keep 8000ms cut pair", 7950L in plan.selectedTimestampsMs && 8000L in plan.selectedTimestampsMs)
    }

    @Test
    fun edgeCases_emptyZeroCapNoCutsExcessCutsAndDuplicates() {
        val emptyPlan = FrameSelectionPlanner.planSelection(emptyList(), 10)
        assertTrue(emptyPlan.selectedSampleIndices.isEmpty())

        val zeroCap = FrameSelectionPlanner.planSelection(listOf(sampleAt(0, 0L)), 0)
        assertTrue(zeroCap.selectedSampleIndices.isEmpty())

        // No cuts: evenly covers timeline
        val noCuts = (0..100).map { sampleAt(it, it * 100L) }
        val noCutPlan = FrameSelectionPlanner.planSelection(noCuts, cap = 8)
        assertEquals(8, noCutPlan.selectedTimestampsMs.size)
        assertEquals(0, noCutPlan.totalCutCount)
        assertTrue(noCutPlan.selectedTimestampsMs.last() == 10_000L)

        // Excess cuts with small budget: evenly distributed and uncovered cuts reported
        val excess = (0..20).map { sampleAt(it, it * 500L, isSceneChange = it in setOf(2, 5, 8, 11, 14, 17, 19)) }
        val excessPlan = FrameSelectionPlanner.planSelection(excess, cap = 6)
        assertEquals(6, excessPlan.selectedDecodedIndices.size)
        assertEquals(7, excessPlan.totalCutCount)
        assertTrue("Some cuts must be explicitly marked uncovered", excessPlan.uncoveredCutTimestampsMs.isNotEmpty())
        assertEquals(
            excessPlan.totalCutCount,
            excessPlan.cutPairs.count { it.includedInGemini } + excessPlan.uncoveredCutTimestampsMs.size
        )

        // Duplicate timestamps handled cleanly without crash or dup decoded entry
        val dupSamples = listOf(
            sampleAt(0, 0L),
            sampleAt(0, 0L),
            sampleAt(1, 500L, isSceneChange = true),
            sampleAt(2, 1000L)
        )
        val dupPlan = FrameSelectionPlanner.planSelection(dupSamples, cap = 4)
        assertEquals(3, dupPlan.selectedDecodedIndices.size)
    }

    @Test
    fun temporalSummary_tracksExactCutCountTruncationAndFallbackFlags() {
        // 70 cuts (> 64 list cap) -> exact totalSceneCutCount preserved & sceneCutListTruncated = true
        val samples = (0..140).map { i ->
            sampleAt(decodedIndex = i, timestampMs = i * 100L, isSceneChange = i > 0 && i % 2 == 0)
        }
        val (summary, _) = FrameMetricsAnalyzer.buildTemporalSummary(
            samples = samples,
            decodedFrameCount = samples.size,
            skippedFrameCount = 3,
            processingTimeMs = 120L,
            decoderName = "MediaMetadataRetriever (fallback)",
            usedSequentialMediaCodec = false,
            decoderFallbackReason = "Decoder YUV unavailable",
            decodeTruncated = true,
            decodeTruncationReason = "Stopped early before EOS"
        )
        assertEquals(70, summary.totalSceneCutCount)
        assertTrue(summary.sceneCutListTruncated)
        assertEquals(64, summary.sceneCutTimestampsMs.size)
        assertTrue(summary.decoderFallbackUsed)
        assertTrue(summary.decodeTruncated)
        assertTrue(summary.limitations.any { it.contains("70 scene cuts") })
        assertTrue(summary.limitations.any { it.contains("Stopped early") })
        assertTrue(summary.limitations.any { it.contains("Decoder YUV unavailable") })
    }

    @Test
    fun scoreBasedMajorReeditExplainsShortfallsWithoutInventingIssues() {
        val scores = listOf(
            CategoryScore("photorealism", "Photorealism & Natural Appearance", 7.5, 25.0, true, "Medium", "Minor softness"),
            CategoryScore("hook", "Opening Hook (First 3s)", 7.2, 20.0, true, "Medium", "Slow opening"),
            CategoryScore("motion", "Anatomy, Motion & Physics", 8.0, 20.0, true, "Medium", "OK"),
            CategoryScore("technical", "Technical Video Quality", 8.2, 20.0, true, "High", "Clean"),
            CategoryScore("color", "Colour Grading & Lighting", 8.5, 15.0, true, "Medium", "Good")
        )
        val minorOnly = listOf(
            TimestampedIssue(
                id = "ISS-01",
                category = "Hook",
                startMs = 0L,
                endMs = 1000L,
                representativeFrameIndex = 0,
                severity = IssueSeverity.MINOR,
                confidence = "Medium",
                description = "Calm intro",
                whyItMatters = "Retention risk",
                recommendedSolution = "Trim 0.5s",
                repairableByEditing = true,
                regenerationMayBeNeeded = false,
                furtherInspectionNeeded = false
            )
        )
        val (verdict, reason) = WeightedScoringEngine.resolveVerdict(
            overallScore = 7.8,
            minAcceptableScore = 9.5,
            gates = emptyList(),
            categoryScores = scores,
            issues = minorOnly
        )
        assertEquals(VerdictType.MAJOR_REEDIT, verdict)
        assertTrue("Expected score-based explanation: $reason", reason.contains("Score-based recommendation"))
        assertTrue("Expected largest shortfall category named: $reason", reason.contains("Photorealism") || reason.contains("Opening Hook"))
    }

    @Test
    fun parseAndValidateReport_honestAudioCutsTimestampsAndJsonSanitization() {
        val service = GeminiAnalysisService()
        val frames = listOf(
            frameAt(0, 0, 0L),
            frameAt(1, 5, 2950L, isExactDecoded = false, retrievalMethod = "approximate_seek_fallback"),
            frameAt(2, 6, 3000L, isSceneChange = true),
            frameAt(3, 12, 6000L, isSceneChange = true),
            frameAt(4, 20, 10000L)
        )
        val submitted = listOf(frames[0], frames[1], frames[2], frames[4]) // Cut at 6000ms intentionally NOT submitted
        val scoresJson = JSONArray().apply {
            QualityCategory.entries.forEach { cat ->
                put(JSONObject().apply {
                    put("key", cat.key)
                    put("score", 7.8)
                    put("applicable", true)
                    put("confidence", "Medium")
                    put("summary", "Reviewed from /data/user/0/com.aistudio.ruhinoir.xkqvmw/cache/frame_0.jpg")
                })
            }
        }
        val raw = JSONObject().apply {
            put("executiveSummary", "Solid visual clip with API token=abcdefghijklmnopqrstuvwxyz123456")
            put("detailedReport", "Full notes at /storage/emulated/0/DCIM/test.mp4")
            put("scores", scoresJson)
            put("issues", JSONArray().apply {
                put(JSONObject().apply {
                    put("category", "Motion")
                    put("startMs", 5200) // outside submitted frames (3000 and 10000)
                    put("endMs", 5400)
                    put("severity", "MINOR")
                    put("confidence", "High")
                    put("description", "Check hand pose")
                    put("whyItMatters", "Brief glance")
                    put("recommendedSolution", "Inspect locally")
                })
            })
            put("cutReviews", JSONArray().apply {
                put(JSONObject().apply {
                    put("cutTimestampMs", 3000)
                    put("classification", "deliberate_cut")
                    put("observation", "Camera angle change only; pose matches.")
                    put("confidence", "Medium")
                    put("recommendedFix", "No fix needed")
                })
            })
            put("criticalGates", JSONArray())
        }.toString()

        val silentAudio = AudioAnalysisResult(
            hasAudio = false,
            durationMs = 10_000L,
            peakDbfs = null,
            rmsDbfs = null,
            clippingPct = null,
            silenceSegments = emptyList(),
            waveformBars = emptyList(),
            measurementNote = "No audio track.",
            isIntentionallySilent = true,
            speechStatus = "non_speech"
        )
        val report = service.parseAndValidateReport(
            rawJson = raw,
            projectId = "proj-p6",
            modelUsed = "test-double",
            mode = AnalysisMode.DEEP_PRO,
            preset = ProcessingPreset.BALANCED,
            language = ReportLanguage.ROMAN_HINGLISH,
            ruhiNoirMode = true,
            affiliateMode = false,
            metadata = baseMetadata(),
            frames = frames,
            audioResult = silentAudio,
            totalExtracted = frames.size,
            submittedFrames = submitted,
            customWeights = WeightedScoringEngine.defaultWeights(),
            minAcceptableScore = 9.5,
            temporalSummary = null,
            defectMarkers = emptyList()
        )

        // Lip-sync N/A for confirmed non-speech + audio excluded from weighted denominator
        assertTrue(report.lipSyncVerificationStatus.startsWith("N/A"))
        val audioCat = report.categoryScores.first { it.key == "audio" }
        assertFalse(audioCat.applicable)

        // Both cuts retained: 3000ms reviewed as deliberate_cut with approx seek honesty; 6000ms retained pending_review
        assertEquals(2, report.cutReviews.size)
        val cut1 = report.cutReviews.first { it.cutTimestampMs == 3000L }
        assertEquals("deliberate_cut", cut1.classification)
        assertEquals("contains_approximate_seek", cut1.retrievalAccuracy)
        val cut2 = report.cutReviews.first { it.cutTimestampMs == 6000L }
        assertEquals("pending_review", cut2.classification)
        assertFalse(cut2.submittedToGemini)

        // Issue timestamp outside submitted window gets flagged for further inspection
        assertTrue(report.issues.first().furtherInspectionNeeded)
        assertEquals("Low", report.issues.first().confidence)
        assertTrue(report.scoreBasedRecommendation)
        assertEquals(1, report.coverage.approximateFrameCount)
        assertEquals(listOf(0L, 2950L, 3000L, 10000L), report.coverage.geminiSubmittedTimestampsMs)

        // Unknown speech audio must mark lip sync Unverified
        val unknownSpeechReport = service.parseAndValidateReport(
            rawJson = raw,
            projectId = "proj-p6-audio",
            modelUsed = "test-double",
            mode = AnalysisMode.FULL_FRAME,
            preset = ProcessingPreset.EXPERT,
            language = ReportLanguage.ENGLISH,
            ruhiNoirMode = true,
            affiliateMode = false,
            metadata = baseMetadata(),
            frames = frames,
            audioResult = silentAudio.copy(hasAudio = true, isIntentionallySilent = false, speechStatus = "unknown"),
            totalExtracted = frames.size,
            submittedFrames = submitted,
            customWeights = WeightedScoringEngine.defaultWeights(),
            minAcceptableScore = 9.5,
            temporalSummary = null,
            defectMarkers = emptyList()
        )
        assertTrue(unknownSpeechReport.lipSyncVerificationStatus.startsWith("Unverified"))

        // JSON parity & redaction
        val jsonStr = WeightedScoringEngine.reportToJson(report)
        val parsed = JSONObject(jsonStr)
        listOf(
            "projectId", "analyzedAtMillis", "modelUsed", "analysisMode", "reportLanguage",
            "overallWeightedScore", "minAcceptableScore", "verdict", "verdictReason",
            "executiveSummary", "detailedReport", "measuredMetadata", "inspectionCoverage",
            "categoryScores", "timestampedIssues", "criticalQualityGates",
            // Phase 6 additions
            "processingPreset", "geminiSubmittedTimestampsMs", "cutReviews", "totalSceneCutCount",
            "sceneCutListTruncated", "decoderFallbackUsed", "decodeTruncated", "approximateFrameCount",
            "scoreShortfallSummary", "scoreBasedRecommendation", "audioQualityLimitations"
        ).forEach { key ->
            assertTrue("Missing JSON key: $key", parsed.has(key))
        }
        assertFalse("Must redact /data/ path", jsonStr.contains("/data/user/0"))
        assertFalse("Must redact /storage/ path", jsonStr.contains("/storage/emulated/0"))
        assertFalse("Must redact token value", jsonStr.contains("abcdefghijklmnopqrstuvwxyz123456"))

        // PDF shared report model parity, Roman Hinglish preservation, and sanitization verification
        val app = ApplicationProvider.getApplicationContext<Application>()
        val editor = VideoEditingEngine(app)
        val longReport = report.copy(
            executiveSummary = "Video achha hai, bas opening hook thoda aur sharp karo. " + "X".repeat(220),
            detailedReport = List(45) { i -> "Line ${i + 1}: Cut review aur grading audit detail in Roman Hinglish." }.joinToString("\n")
        )
        val pdfLines = editor.buildPdfReportLines(longReport).joinToString("\n") { it.second }
        assertTrue("PDF must include preset label", pdfLines.contains("Preset: Balanced"))
        assertTrue("PDF must include Roman Hinglish summary", pdfLines.contains("opening hook thoda aur sharp karo"))
        assertTrue("PDF must include score-based recommendation", pdfLines.contains("Score-based recommendation"))
        assertTrue("PDF must include Gemini submitted timestamps", pdfLines.contains("Gemini Submitted Timestamps:"))
        assertTrue("PDF must include cut reviews", pdfLines.contains("Measured Cuts & Continuity Reviews"))
        assertTrue("PDF must include audio limitations", pdfLines.contains("Audio Limitations:"))
        assertFalse("PDF must redact /data/ path", pdfLines.contains("/data/user/0"))
        assertFalse("PDF must redact /storage/ path", pdfLines.contains("/storage/emulated/0"))
        assertFalse("PDF must redact token value", pdfLines.contains("abcdefghijklmnopqrstuvwxyz123456"))
    }
}
