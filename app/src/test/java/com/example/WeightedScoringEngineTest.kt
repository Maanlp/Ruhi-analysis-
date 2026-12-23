package com.example

import com.example.domain.AnalysisMode
import com.example.domain.AudioAnalysisResult
import com.example.domain.CategoryScore
import com.example.domain.CriticalQualityGate
import com.example.domain.QualityCategory
import com.example.domain.VerdictType
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.WeightedScoringEngine
import com.example.domain.formatBytes
import com.example.domain.formatTimecode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeightedScoringEngineTest {

    private fun sampleMetadata() = VideoTechnicalMetadata(
        uriString = "content://media/video/1",
        displayName = "reel_take1.mp4",
        mimeType = "video/mp4",
        fileSizeBytes = 12_582_912L,
        durationMs = 15_000L,
        width = 1080,
        height = 1920,
        rotationDegrees = 0,
        displayAspectRatio = "9:16",
        averageFps = 30.0,
        estimatedFrameCount = 450,
        isVfrDetected = false,
        videoCodec = "video/avc",
        audioCodec = "audio/mp4a-latm",
        videoBitrateBps = 6_000_000L,
        audioBitrateBps = 128_000L,
        colorStandard = "BT.709 (Rec.709)",
        colorTransfer = "SDR (BT.1886)",
        colorRange = "Limited",
        isHdr = false,
        audioSampleRateHz = 48_000,
        audioChannelCount = 2,
        hasAudio = true,
        keyframeCountMeasured = 15,
        corruptedSampleCount = 0,
        measuredBlackFrames = 0,
        measuredFrozenFrames = 0,
        measuredDuplicateFrames = 0,
        measuredSceneChanges = 4,
        timingIrregularityCount = 0
    )

    @Test
    fun `default weights sum to 100 percent`() {
        val weights = WeightedScoringEngine.defaultWeights()
        assertEquals(QualityCategory.entries.size, weights.size)
        val total = weights.values.sum()
        assertEquals(100.0, total, 0.001)
    }

    @Test
    fun `calculateWeightedScore ignores non-finite scores and weights`() {
        val scores = listOf(
            CategoryScore("photorealism", "Photorealism", 9.0, 50.0, true, "High", "Clean"),
            CategoryScore("motion", "Motion", Double.NaN, 25.0, true, "Low", "Corrupted"),
            CategoryScore("technical", "Technical", 8.0, 25.0, true, "High", "Good")
        )
        val result = WeightedScoringEngine.calculateWeightedScore(scores, mapOf("technical" to Double.POSITIVE_INFINITY))
        assertTrue("Result must be finite, got $result", result.isFinite())
        assertEquals(9.0, result, 0.001)
    }

    @Test
    fun `calculateWeightedScore normalizes proportionally when categories are NA`() {
        val scores = listOf(
            CategoryScore("photorealism", "Photorealism", 8.0, 20.0, true, "High", "Clean"),
            CategoryScore("hook", "Hook", 10.0, 20.0, true, "High", "Strong"),
            CategoryScore("audio", "Audio", null, 5.0, false, "N/A", "Silent clip")
        )
        val result = WeightedScoringEngine.calculateWeightedScore(scores, mapOf("photorealism" to 20.0, "hook" to 20.0, "audio" to 5.0))
        assertEquals(9.0, result, 0.001)

        val norm = WeightedScoringEngine.normalizedWeights(scores, mapOf("photorealism" to 20.0, "hook" to 20.0, "audio" to 5.0))
        assertEquals(50.0, norm["photorealism"] ?: 0.0, 0.1)
        assertEquals(50.0, norm["hook"] ?: 0.0, 0.1)
        assertTrue("audio" !in norm)
    }

    @Test
    fun `calculateWeightedScore clamps out of range scores and handles empty`() {
        val scores = listOf(
            CategoryScore("a", "A", 14.0, 50.0, true, "High", ""),
            CategoryScore("b", "B", -3.0, 50.0, true, "High", "")
        )
        assertEquals(5.0, WeightedScoringEngine.calculateWeightedScore(scores, emptyMap()), 0.001)
        assertEquals(0.0, WeightedScoringEngine.calculateWeightedScore(emptyList(), emptyMap()), 0.001)
    }

    @Test
    fun `resolveVerdict enforces thresholds and critical gate overrides`() {
        val gate = CriticalQualityGate(
            id = "hand_warp",
            title = "Severe Hand Deformation",
            triggered = true,
            confidence = "High",
            evidenceNote = "Six fingers at 00:04.20",
            userOverridden = false
        )

        val (blocked, blockedReason) = WeightedScoringEngine.resolveVerdict(9.8, 9.5, listOf(gate))
        assertEquals(VerdictType.BLOCKED_CRITICAL, blocked)
        assertTrue(blockedReason.contains("Severe Hand Deformation"))

        val (readyAfterOverride, _) = WeightedScoringEngine.resolveVerdict(9.8, 9.5, listOf(gate.copy(userOverridden = true)))
        assertEquals(VerdictType.READY, readyAfterOverride)

        assertEquals(VerdictType.MINOR_EDITS, WeightedScoringEngine.resolveVerdict(8.8, 9.5, emptyList()).first)
        assertEquals(VerdictType.MAJOR_REEDIT, WeightedScoringEngine.resolveVerdict(7.4, 9.5, emptyList()).first)
        assertEquals(VerdictType.REGENERATE, WeightedScoringEngine.resolveVerdict(6.2, 9.5, emptyList()).first)
        assertEquals(VerdictType.READY, WeightedScoringEngine.resolveVerdict(9.0, 9.0, emptyList()).first)
    }

    @Test
    fun `metadata effective dimensions swap under 90 and 270 rotation`() {
        val base = sampleMetadata().copy(width = 1920, height = 1080, rotationDegrees = 0)
        assertEquals("Landscape", base.orientationLabel)
        assertEquals(1920, base.effectiveWidth)
        assertEquals(1080, base.effectiveHeight)

        val rotated = base.copy(rotationDegrees = 90)
        assertEquals("Portrait", rotated.orientationLabel)
        assertEquals(1080, rotated.effectiveWidth)
        assertEquals(1920, rotated.effectiveHeight)
    }

    @Test
    fun `format helpers produce deterministic strings`() {
        assertEquals("00:00.00", formatTimecode(-500L))
        assertEquals("01:05.25", formatTimecode(65_250L))
        assertEquals("512 B", formatBytes(512L))
        assertEquals("2.0 KB", formatBytes(2048L))
        assertEquals("1.50 MB", formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("2.00 GB", formatBytes(2L * 1024L * 1024L * 1024L))
    }

    @Test
    fun `full frame analysis mode is configured with bounded gemini submission`() {
        assertEquals("Full Frame Analysis", AnalysisMode.FULL_FRAME.title)
        assertEquals(16, AnalysisMode.FULL_FRAME.maxGeminiFrames)
    }

    @Test
    fun `silent video audio exclusion does not penalize weighted score`() {
        val silentScores = listOf(
            CategoryScore("photorealism", "Photorealism", 9.6, 50.0, true, "High", "Sharp"),
            CategoryScore("audio", "Audio & Dialogue", 0.0, 50.0, false, "N/A", "Intentionally silent")
        )
        val result = WeightedScoringEngine.calculateWeightedScore(
            silentScores,
            mapOf("photorealism" to 50.0, "audio" to 50.0)
        )
        assertEquals(9.6, result, 0.001)
    }

    @Test
    fun `audio analysis defaults keep lip sync unverified`() {
        val audio = AudioAnalysisResult(
            hasAudio = true,
            durationMs = 10_000L,
            peakDbfs = -3.0,
            rmsDbfs = -18.0,
            clippingPct = 0.0,
            silenceSegments = emptyList(),
            waveformBars = listOf(0.2f, 0.5f, 0.3f),
            measurementNote = "Clean level"
        )
        assertFalse(audio.lipSyncVerified)
        assertFalse(audio.isIntentionallySilent)
    }
}
