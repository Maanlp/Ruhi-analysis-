package com.example

import com.example.domain.EnhancementConfig
import com.example.domain.EnhancementPreset
import com.example.domain.LocalTemporalSummary
import com.example.domain.VideoTechnicalMetadata
import com.example.enhancement.MotionAwareFrameInterpolator
import com.example.enhancement.SpectralAudioDenoiser
import com.example.enhancement.VideoEnhancementEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class Phase4EnhancementMathTest {

    @Test
    fun `all enhancement presets enforce strong skin protection against plastic smoothing`() {
        EnhancementPreset.entries.forEach { preset ->
            val cfg = EnhancementConfig.forPreset(preset)
            assertTrue(
                "Preset ${preset.name} skinProtectionStrength should be >= 0.80f, got ${cfg.skinProtectionStrength}",
                cfg.skinProtectionStrength >= 0.80f
            )
            assertTrue(cfg.spatialDenoiseStrength in 0f..1f)
            assertTrue(cfg.temporalDenoiseStrength in 0f..1f)
            assertTrue(cfg.deblockingStrength in 0f..1f)
            assertTrue(cfg.detailStrength in 0f..1f)
        }
    }

    @Test
    fun `FFT forward and inverse round-trip preserves signal accurately`() {
        val n = SpectralAudioDenoiser.FFT_SIZE
        val orig = DoubleArray(n) { i ->
            0.5 * sin(2.0 * PI * 7 * i / n) + 0.25 * sin(2.0 * PI * 23 * i / n)
        }
        val re = orig.copyOf()
        val im = DoubleArray(n)

        SpectralAudioDenoiser.fft(re, im, inverse = false)
        SpectralAudioDenoiser.fft(re, im, inverse = true)

        var maxErr = 0.0
        for (i in 0 until n) {
            maxErr = maxOf(maxErr, abs(re[i] - orig[i]))
            assertTrue("Expected near-zero imaginary residue at $i, got ${im[i]}", abs(im[i]) < 1e-4)
        }
        assertTrue("FFT round-trip error too large: $maxErr", maxErr < 1e-4)
    }

    @Test
    fun `spectral audio denoiser reduces broadband noise while preserving 1kHz speech-band tone and silence`() {
        val sr = 16_000
        val totalSamples = sr // 1 second
        val rng = Random(42)

        // Quiet noisy segment (first 0.5s): low-level broadband white noise
        val quietNoisy = ShortArray(totalSamples) { i ->
            if (i < totalSamples / 2) {
                (rng.nextDouble(-1.0, 1.0) * 1800.0).toInt().toShort()
            } else {
                // Second half: 1kHz speech-band sine + light noise
                val tone = sin(2.0 * PI * 1000.0 * i / sr) * 14000.0
                val n = rng.nextDouble(-1.0, 1.0) * 600.0
                (tone + n).toInt().toShort()
            }
        }
        val cleaned = SpectralAudioDenoiser.denoiseMonoPcm(quietNoisy, sr, strength = 0.85f)

        val rmsOrigQuiet = rms(quietNoisy, 2000, totalSamples / 2 - 500)
        val rmsCleanQuiet = rms(cleaned, 2000, totalSamples / 2 - 500)
        assertTrue(
            "Expected denoiser to lower quiet noise floor (orig=$rmsOrigQuiet, clean=$rmsCleanQuiet)",
            rmsCleanQuiet < rmsOrigQuiet * 0.80
        )

        val rmsOrigTone = rms(quietNoisy, totalSamples / 2 + 1000, totalSamples - 500)
        val rmsCleanTone = rms(cleaned, totalSamples / 2 + 1000, totalSamples - 500)
        assertTrue(
            "Expected denoiser to preserve 1kHz speech-band tone energy (orig=$rmsOrigTone, clean=$rmsCleanTone)",
            rmsCleanTone > rmsOrigTone * 0.70
        )

        // Silence safety check
        val silence = ShortArray(1024)
        val cleanSilence = SpectralAudioDenoiser.denoiseMonoPcm(silence, sr, strength = 1.0f)
        assertTrue("Silence output must stay zero", cleanSilence.all { it == 0.toShort() })
    }

    @Test
    fun `motion-aware interpolation synthesizes real intermediate frame at midpoint instead of duplicating`() {
        val w = 32
        val h = 32
        val prev = IntArray(w * h) { 0xFF101010.toInt() }
        val next = IntArray(w * h) { 0xFF101010.toInt() }

        // Moving bright square shifting right by 4 pixels (x=6..14 -> x=10..18)
        for (y in 10 until 20) {
            for (x in 6 until 14) prev[y * w + x] = 0xFFFFFFFF.toInt()
            for (x in 10 until 18) next[y * w + x] = 0xFFFFFFFF.toInt()
        }

        val synth = MotionAwareFrameInterpolator.synthesizeIntermediateFrame(
            prevPx = prev,
            nextPx = next,
            width = w,
            height = h,
            t = 0.5f,
            blockSize = 8,
            searchRadius = 4
        )
        assertEquals(w * h, synth.pixels.size)
        assertFalse("Smooth block motion must not trigger scene-cut copy", synth.isSceneCutCopy)
        assertFalse("Synthesized midpoint frame must differ from prev", synth.pixels.contentEquals(prev))
        assertFalse("Synthesized midpoint frame must differ from next", synth.pixels.contentEquals(next))
    }

    @Test
    fun `motion-aware interpolation triggers scene-cut guard on hard cut and occlusion fallback on chaotic frames`() {
        val w = 32
        val h = 32
        val dark = IntArray(w * h) { 0xFF000000.toInt() }
        val bright = IntArray(w * h) { 0xFFFFFFFF.toInt() }

        val cutRes = MotionAwareFrameInterpolator.synthesizeIntermediateFrame(dark, bright, w, h, t = 0.5f)
        assertTrue("Hard black->white cut must trigger scene-cut guard", cutRes.isSceneCutCopy)

        // Localized chaotic high-motion patch within steady background (globalMad < 32, local SAD > 26)
        val rng = Random(7)
        val a = IntArray(w * h) { 0xFF808080.toInt() }
        val b = IntArray(w * h) { 0xFF808080.toInt() }
        for (y in 8 until 24) {
            for (x in 8 until 24) {
                val va = if (((x + y) % 2) == 0) 30 else 220
                val vb = rng.nextInt(10, 245)
                a[y * w + x] = (0xFF shl 24) or (va shl 16) or (va shl 8) or va
                b[y * w + x] = (0xFF shl 24) or (vb shl 16) or (vb shl 8) or vb
            }
        }
        val chaotic = MotionAwareFrameInterpolator.synthesizeIntermediateFrame(a, b, w, h, t = 0.5f, blockSize = 8, searchRadius = 2)
        assertFalse("Localized motion patch must not trigger global scene-cut guard", chaotic.isSceneCutCopy)
        assertTrue("Chaotic mismatch patch should trigger high-motion fallback blocks", chaotic.highMotionFallbackCount > 0)
    }

    @Test
    fun `buildThreeWayComparison reports measured improvements and honest unverified disclosures`() {
        val baseMeta = dummyMeta(width = 1080, height = 1920, blackFrames = 0)
        val origTemp = dummyTemporal(noise = 4.2f, blockiness = 0.65f, sharpness = 18f, flicker = 3)
        val enhTemp = dummyTemporal(noise = 2.1f, blockiness = 0.25f, sharpness = 26f, flicker = 0)

        val cmp = VideoEnhancementEngine.buildThreeWayComparison(
            originalMeta = baseMeta,
            editedMeta = baseMeta,
            enhancedMeta = baseMeta,
            originalTemporal = origTemp,
            editedTemporal = origTemp,
            enhancedTemporal = enhTemp,
            originalAudio = null,
            enhancedAudio = null,
            scoreTarget = 9.5,
            usedOnnxSr = false,
            usedMotionInterp = false
        )

        assertTrue(cmp.measuredImprovements.any { it.contains("Noise estimate reduced") })
        assertTrue(cmp.measuredImprovements.any { it.contains("blockiness reduced") })
        assertTrue(cmp.measuredImprovements.any { it.contains("sharpness increased") })
        assertTrue(cmp.measuredImprovements.any { it.contains("Flicker events reduced") })
        assertTrue(cmp.unverifiedMeasurements.any { it.contains("ONNX Super-Resolution") })
        assertTrue(cmp.unverifiedMeasurements.any { it.contains("MobileFaceNet/ArcFace") })
        assertTrue(cmp.unverifiedMeasurements.any { it.contains("9.5") })
    }

    private fun rms(data: ShortArray, from: Int, to: Int): Double {
        var sumSq = 0.0
        val count = (to - from).coerceAtLeast(1)
        for (i in from until to) {
            val d = data[i].toDouble()
            sumSq += d * d
        }
        return sqrt(sumSq / count)
    }

    private fun dummyMeta(width: Int, height: Int, blackFrames: Int) = VideoTechnicalMetadata(
        uriString = "file:///tmp/x.mp4",
        displayName = "x.mp4",
        mimeType = "video/mp4",
        fileSizeBytes = 1024L,
        durationMs = 4000L,
        width = width,
        height = height,
        rotationDegrees = 0,
        displayAspectRatio = "9:16",
        averageFps = 30.0,
        estimatedFrameCount = 120,
        isVfrDetected = false,
        videoCodec = "video/avc",
        audioCodec = null,
        videoBitrateBps = null,
        audioBitrateBps = null,
        colorStandard = null,
        colorTransfer = null,
        colorRange = null,
        isHdr = false,
        audioSampleRateHz = null,
        audioChannelCount = null,
        hasAudio = false,
        keyframeCountMeasured = 4,
        corruptedSampleCount = 0,
        measuredBlackFrames = blackFrames,
        measuredFrozenFrames = 0,
        measuredDuplicateFrames = 0,
        measuredSceneChanges = 0,
        timingIrregularityCount = 0
    )

    private fun dummyTemporal(noise: Float, blockiness: Float, sharpness: Float, flicker: Int) = LocalTemporalSummary(
        decodedFrameCount = 60,
        inspectedFrameCount = 60,
        skippedFrameCount = 0,
        processingTimeMs = 150L,
        decoderName = "test",
        usedSequentialMediaCodec = true,
        blackFrameTimestampsMs = emptyList(),
        frozenSegmentsCount = 0,
        duplicateFramesCount = 0,
        flickerEventCount = flicker,
        blurryFrameCount = 0,
        blockyFrameCount = 0,
        exposureShiftCount = 0,
        sceneCutTimestampsMs = emptyList(),
        avgLuminance = 120f,
        avgContrast = 40f,
        avgSaturation = 0.3f,
        avgSharpness = sharpness,
        avgNoiseEstimate = noise,
        avgBlockiness = blockiness,
        avgWarmthIndex = 5f,
        dynamicRangeProxy = 180f,
        limitations = emptyList()
    )
}
