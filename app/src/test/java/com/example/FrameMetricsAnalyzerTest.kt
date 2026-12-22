package com.example

import com.example.domain.TemporalFrameSample
import com.example.media.FrameMetricsAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FrameMetricsAnalyzerTest {

    private val size = FrameMetricsAnalyzer.GRID_SIZE

    private fun solidGrid(r: Int, g: Int, b: Int): IntArray {
        val packed = ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
        return IntArray(size * size) { packed }
    }

    private fun grayGrid(fn: (x: Int, y: Int) -> Int): IntArray {
        val out = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val v = fn(x, y).coerceIn(0, 255)
                out[y * size + x] = (v shl 16) or (v shl 8) or v
            }
        }
        return out
    }

    @Test
    fun `detects black frame with low luminance and contrast`() {
        val m = FrameMetricsAnalyzer.analyzeRgbGrid(solidGrid(3, 3, 3), frameIndex = 0)
        assertTrue(m.isBlackFrame)
        assertTrue(m.shadowCrushPct > 99f)
        assertFalse(m.isBlurryFrame)
        assertFalse(m.isFrozenFrame)
    }

    @Test
    fun `detects highlight clipping and shadow crush percentages`() {
        val bright = FrameMetricsAnalyzer.analyzeRgbGrid(solidGrid(252, 252, 252))
        assertTrue(bright.highlightClipPct > 99f)
        assertEquals(0f, bright.shadowCrushPct, 0.001f)
        assertFalse(bright.isBlackFrame)

        val split = grayGrid { x, _ -> if (x < size / 2) 0 else 255 }
        val splitMetrics = FrameMetricsAnalyzer.analyzeRgbGrid(split)
        assertEquals(50f, splitMetrics.shadowCrushPct, 1f)
        assertEquals(50f, splitMetrics.highlightClipPct, 1f)
    }

    @Test
    fun `warmth index differentiates warm and cool frames`() {
        val warm = FrameMetricsAnalyzer.analyzeRgbGrid(solidGrid(220, 140, 80))
        val cool = FrameMetricsAnalyzer.analyzeRgbGrid(solidGrid(80, 140, 220))
        val neutral = FrameMetricsAnalyzer.analyzeRgbGrid(solidGrid(128, 128, 128))
        assertTrue("Expected positive warmth, got ${warm.warmthIndex}", warm.warmthIndex > 0.3f)
        assertTrue("Expected negative warmth, got ${cool.warmthIndex}", cool.warmthIndex < -0.3f)
        assertEquals(0f, neutral.warmthIndex, 0.001f)
    }

    @Test
    fun `detects duplicate and frozen frames on identical sequences`() {
        val g = grayGrid { x, y -> (x * 3 + y * 2) % 255 }
        val f0 = FrameMetricsAnalyzer.analyzeRgbGrid(g, frameIndex = 0)
        val f1 = FrameMetricsAnalyzer.analyzeRgbGrid(
            g,
            prevGray = f0.grayGrid,
            prevDeltaLuma = 0f,
            prevMeanLuma = f0.luminanceMean,
            frameIndex = 1
        )
        assertEquals(0f, f1.motionDelta, 0.001f)
        assertTrue(f1.isDuplicateFrame)
        assertTrue(f1.isFrozenFrame)
        assertFalse(f1.isSceneChange)
    }

    @Test
    fun `sharpness distinguishes checkerboard from smooth gradient and flags blur`() {
        val checkerboard = grayGrid { x, y -> if ((x + y) % 2 == 0) 200 else 50 }
        val smoothGradient = grayGrid { x, _ -> 40 + (x * 160) / size }

        val sharpM = FrameMetricsAnalyzer.analyzeRgbGrid(checkerboard)
        val smoothM = FrameMetricsAnalyzer.analyzeRgbGrid(smoothGradient)

        assertTrue(sharpM.sharpnessScore > smoothM.sharpnessScore * 5f)
        assertFalse(sharpM.isBlurryFrame)
        assertTrue("Smooth high-contrast gradient should flag soft/blurry, got sharp=${smoothM.sharpnessScore}, std=${smoothM.contrastStdDev}", smoothM.isBlurryFrame)
    }

    @Test
    fun `noise estimate is higher on noisy flat region than uniform frame`() {
        val uniform = solidGrid(128, 128, 128)
        val rng = Random(42)
        val noisy = grayGrid { _, _ -> 128 + rng.nextInt(-6, 7) }

        val uniformM = FrameMetricsAnalyzer.analyzeRgbGrid(uniform)
        val noisyM = FrameMetricsAnalyzer.analyzeRgbGrid(noisy)

        assertEquals(0f, uniformM.noiseEstimate, 0.001f)
        assertTrue("Expected higher noise estimate on noisy frame, got ${noisyM.noiseEstimate}", noisyM.noiseEstimate > 1.5f)
    }

    @Test
    fun `blockiness score detects 8x8 macroblock boundaries`() {
        val uniform = solidGrid(120, 120, 120)
        val blocky = grayGrid { x, _ -> if ((x / 8) % 2 == 0) 80 else 180 }

        val uniformM = FrameMetricsAnalyzer.analyzeRgbGrid(uniform)
        val blockyM = FrameMetricsAnalyzer.analyzeRgbGrid(blocky)

        assertEquals(0f, uniformM.blockinessScore, 0.001f)
        assertTrue("Expected elevated 8x8 blockiness score, got ${blockyM.blockinessScore}", blockyM.blockinessScore > 0.35f)
    }

    @Test
    fun `detects sign-reversing temporal flicker without scene cut`() {
        val f0 = FrameMetricsAnalyzer.analyzeRgbGrid(solidGrid(110, 110, 110), frameIndex = 0)
        val f1 = FrameMetricsAnalyzer.analyzeRgbGrid(
            solidGrid(125, 125, 125),
            prevGray = f0.grayGrid,
            prevDeltaLuma = 0f,
            prevMeanLuma = f0.luminanceMean,
            frameIndex = 1
        )
        val delta1 = f1.luminanceMean - f0.luminanceMean
        val f2 = FrameMetricsAnalyzer.analyzeRgbGrid(
            solidGrid(105, 105, 105),
            prevGray = f1.grayGrid,
            prevDeltaLuma = delta1,
            prevMeanLuma = f1.luminanceMean,
            frameIndex = 2
        )

        assertFalse(f2.isSceneChange)
        assertTrue("Expected flickerDelta > 14, got ${f2.flickerDelta}", f2.flickerDelta > 14f)
        assertTrue(f2.isFlickerSpike)
    }

    @Test
    fun `scene change suppresses flicker and exposure jump false positives`() {
        val f0 = FrameMetricsAnalyzer.analyzeRgbGrid(solidGrid(40, 40, 40), frameIndex = 0)
        val f1 = FrameMetricsAnalyzer.analyzeRgbGrid(
            solidGrid(180, 180, 180),
            prevGray = f0.grayGrid,
            prevDeltaLuma = -20f,
            prevMeanLuma = f0.luminanceMean,
            frameIndex = 1
        )
        assertTrue(f1.isSceneChange)
        assertFalse(f1.isFlickerSpike)
        assertFalse(f1.isExposureJump)
    }

    @Test
    fun `buildTemporalSummary handles empty input safely`() {
        val (summary, markers) = FrameMetricsAnalyzer.buildTemporalSummary(
            samples = emptyList(),
            decodedFrameCount = 0,
            skippedFrameCount = 3,
            processingTimeMs = 120L,
            decoderName = "c2.test.decoder",
            usedSequentialMediaCodec = true
        )
        assertEquals(0, summary.inspectedFrameCount)
        assertEquals(3, summary.skippedFrameCount)
        assertTrue(markers.isEmpty())
        assertTrue(summary.limitations.any { it.contains("No frames could be decoded") })
    }

    @Test
    fun `buildTemporalSummary aggregates counts markers dynamic range and limitations`() {
        val samples = listOf(
            TemporalFrameSample(
                decodedIndex = 0, timestampMs = 0L, luminanceMean = 5f, contrastStdDev = 2f,
                saturationMean = 0f, sharpnessScore = 1f, noiseEstimate = 0f, blockinessScore = 0f,
                warmthIndex = 0f, motionDeltaFromPrev = 0f, flickerDelta = 0f, highlightClipPct = 0f,
                shadowCrushPct = 100f, isBlackFrame = true, isDuplicateFrame = false,
                isFrozenFrame = false, isSceneChange = false, isBlurryFrame = false, isExposureJump = false
            ),
            TemporalFrameSample(
                decodedIndex = 1, timestampMs = 100L, luminanceMean = 120f, contrastStdDev = 30f,
                saturationMean = 0.2f, sharpnessScore = 5f, noiseEstimate = 1f, blockinessScore = 0.5f,
                warmthIndex = 0.1f, motionDeltaFromPrev = 40f, flickerDelta = 0f, highlightClipPct = 15f,
                shadowCrushPct = 0f, isBlackFrame = false, isDuplicateFrame = false,
                isFrozenFrame = true, isSceneChange = true, isBlurryFrame = true, isExposureJump = false
            ),
            TemporalFrameSample(
                decodedIndex = 2, timestampMs = 600L, luminanceMean = 100f, contrastStdDev = 30f,
                saturationMean = 0.2f, sharpnessScore = 15f, noiseEstimate = 1f, blockinessScore = 0.1f,
                warmthIndex = 0.1f, motionDeltaFromPrev = 2f, flickerDelta = 18f, highlightClipPct = 0f,
                shadowCrushPct = 0f, isBlackFrame = false, isDuplicateFrame = true,
                isFrozenFrame = true, isSceneChange = false, isBlurryFrame = false, isExposureJump = true
            ),
            TemporalFrameSample(
                decodedIndex = 3, timestampMs = 700L, luminanceMean = 110f, contrastStdDev = 30f,
                saturationMean = 0.2f, sharpnessScore = 15f, noiseEstimate = 1f, blockinessScore = 0.1f,
                warmthIndex = 0.1f, motionDeltaFromPrev = 12f, flickerDelta = 0f, highlightClipPct = 0f,
                shadowCrushPct = 0f, isBlackFrame = false, isDuplicateFrame = false,
                isFrozenFrame = false, isSceneChange = false, isBlurryFrame = false, isExposureJump = false
            )
        )

        val (summary, markers) = FrameMetricsAnalyzer.buildTemporalSummary(
            samples = samples,
            decodedFrameCount = 5,
            skippedFrameCount = 1,
            processingTimeMs = 840L,
            decoderName = "OMX.test.avc",
            usedSequentialMediaCodec = true
        )

        assertEquals(5, summary.decodedFrameCount)
        assertEquals(4, summary.inspectedFrameCount)
        assertEquals(1, summary.skippedFrameCount)
        assertEquals(1, summary.blackFrameTimestampsMs.size)
        assertEquals(1, summary.frozenSegmentsCount)
        assertEquals(1, summary.duplicateFramesCount)
        assertEquals(1, summary.flickerEventCount)
        assertEquals(1, summary.blurryFrameCount)
        assertEquals(1, summary.blockyFrameCount)
        assertEquals(1, summary.exposureShiftCount)
        assertEquals(1, summary.sceneCutTimestampsMs.size)
        assertEquals(115f, summary.dynamicRangeProxy, 0.01f)
        assertTrue(markers.any { it.type == "Black Frame" })
        assertTrue(markers.any { it.type == "Frozen Segment" })
        assertTrue(markers.any { it.type == "Luminance Flicker" })
        assertTrue(markers.any { it.type == "Exposure Jump" })
        assertTrue(summary.limitations.any { it.contains("face-embedding", ignoreCase = true) })
        assertTrue(summary.limitations.any { it.contains("Lip-sync", ignoreCase = true) })
        assertTrue(summary.limitations.any { it.contains("1 frame(s) were skipped") })
    }
}
