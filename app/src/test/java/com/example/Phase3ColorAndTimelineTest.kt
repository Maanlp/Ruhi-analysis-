package com.example

import com.example.domain.AspectRatioPreset
import com.example.domain.AudioEditConfig
import com.example.domain.ColorGradeParams
import com.example.domain.ColorGradePreset
import com.example.domain.EditPlan
import com.example.domain.ExportSettings
import com.example.domain.FpsPreset
import com.example.domain.FrameDefectMarker
import com.example.domain.IssueSeverity
import com.example.domain.LocalTemporalSummary
import com.example.domain.ResolutionPreset
import com.example.domain.TextAnimation
import com.example.domain.TextOverlayLayer
import com.example.domain.TimelineSegmentEdit
import com.example.domain.VideoCodecOption
import com.example.domain.VideoTechnicalMetadata
import com.example.media.ColorAndAudioMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Phase3ColorAndTimelineTest {

    private fun red(c: Int) = (c shr 16) and 0xFF
    private fun green(c: Int) = (c shr 8) and 0xFF
    private fun blue(c: Int) = c and 0xFF

    private fun sampleMeta(durationMs: Long = 12_000L) = VideoTechnicalMetadata(
        uriString = "content://media/video/99",
        displayName = "ruhi_take.mp4",
        mimeType = "video/mp4",
        fileSizeBytes = 10_000_000L,
        durationMs = durationMs,
        width = 1080,
        height = 1920,
        rotationDegrees = 0,
        displayAspectRatio = "9:16",
        averageFps = 30.0,
        estimatedFrameCount = 360,
        isVfrDetected = false,
        videoCodec = "video/avc",
        audioCodec = "audio/mp4a-latm",
        videoBitrateBps = 8_000_000L,
        audioBitrateBps = 128_000L,
        colorStandard = "BT.709",
        colorTransfer = "SDR",
        colorRange = "Limited",
        isHdr = false,
        audioSampleRateHz = 48_000,
        audioChannelCount = 2,
        hasAudio = true,
        keyframeCountMeasured = 12,
        corruptedSampleCount = 0,
        measuredBlackFrames = 1,
        measuredFrozenFrames = 2,
        measuredDuplicateFrames = 0,
        measuredSceneChanges = 3,
        timingIrregularityCount = 0
    )

    @Test
    fun `identity colour grade leaves pixels untouched`() {
        val identity = ColorGradeParams()
        assertTrue(identity.isIdentity())
        val out = ColorAndAudioMath.gradeRgbPixel(123, 87, 201, identity)
        assertEquals(123, red(out))
        assertEquals(87, green(out))
        assertEquals(201, blue(out))
    }

    @Test
    fun `exposure temperature contrast highlights and shadows alter pixels directionally`() {
        val base = 120
        val brighter = ColorAndAudioMath.gradeRgbPixel(base, base, base, ColorGradeParams(exposure = 0.5f))
        val darker = ColorAndAudioMath.gradeRgbPixel(base, base, base, ColorGradeParams(exposure = -0.5f))
        assertTrue(red(brighter) > base)
        assertTrue(red(darker) < base)

        val warmer = ColorAndAudioMath.gradeRgbPixel(140, 140, 140, ColorGradeParams(temperature = 0.6f))
        val cooler = ColorAndAudioMath.gradeRgbPixel(140, 140, 140, ColorGradeParams(temperature = -0.6f))
        assertTrue(red(warmer) > blue(warmer))
        assertTrue(blue(cooler) > red(cooler))

        val liftedShadow = ColorAndAudioMath.gradeRgbPixel(30, 30, 30, ColorGradeParams(shadows = 0.8f))
        assertTrue(red(liftedShadow) > 40)

        val pulledHighlight = ColorAndAudioMath.gradeRgbPixel(235, 235, 235, ColorGradeParams(highlights = -0.8f))
        assertTrue(red(pulledHighlight) < 225)
    }

    @Test
    fun `skin tone protection dampens saturation spike on warm skin pixels`() {
        val skinR = 210
        val skinG = 158
        val skinB = 132
        val protectedPx = ColorAndAudioMath.gradeRgbPixel(
            skinR, skinG, skinB,
            ColorGradeParams(saturation = 1.6f, skinToneProtect = true)
        )
        val unprotectedPx = ColorAndAudioMath.gradeRgbPixel(
            skinR, skinG, skinB,
            ColorGradeParams(saturation = 1.6f, skinToneProtect = false)
        )
        val protChroma = red(protectedPx) - blue(protectedPx)
        val unprotChroma = red(unprotectedPx) - blue(unprotectedPx)
        assertTrue("Expected skin protection to keep chroma calmer ($protChroma < $unprotChroma)", protChroma < unprotChroma)
    }

    @Test
    fun `preview color matrix matches shader exposure and temperature direction`() {
        val warmBright = ColorGradeParams.forPreset(ColorGradePreset.ROMANTIC_SOFT)
        val m = ColorAndAudioMath.buildPreviewColorMatrix(warmBright)
        assertEquals(20, m.size)
        // Warm matrix boosts red scale relative to blue scale
        assertTrue(m[0] > m[12])
    }

    @Test
    fun `computeOutputDimensions handles aspect ratio resolution rotation and even alignment`() {
        val (w916, h916) = ColorAndAudioMath.computeOutputDimensions(
            1920, 1080,
            ExportSettings(aspectRatio = AspectRatioPreset.PORTRAIT_9_16, resolution = ResolutionPreset.P1080)
        )
        assertEquals(1080, w916)
        assertEquals(1920, h916)
        assertEquals(0, w916 % 2)
        assertEquals(0, h916 % 2)

        val (w45, h45) = ColorAndAudioMath.computeOutputDimensions(
            1080, 1920,
            ExportSettings(aspectRatio = AspectRatioPreset.PORTRAIT_4_5, resolution = ResolutionPreset.P1080)
        )
        assertEquals(1080, w45)
        assertEquals(1350, h45)

        val (w4k, h4k) = ColorAndAudioMath.computeOutputDimensions(
            1080, 1920,
            ExportSettings(aspectRatio = AspectRatioPreset.PORTRAIT_9_16, resolution = ResolutionPreset.P2160)
        )
        assertEquals(2160, w4k)
        assertEquals(3840, h4k)
    }

    @Test
    fun `multi-segment timeline duration and approved cuts compute accurately`() {
        val segs = listOf(
            TimelineSegmentEdit(startMs = 0L, endMs = 4000L, speedFactor = 2f, enabled = true),
            TimelineSegmentEdit(startMs = 4000L, endMs = 6000L, speedFactor = 1f, enabled = false),
            TimelineSegmentEdit(startMs = 6000L, endMs = 9000L, speedFactor = 1f, enabled = true)
        )
        // 4000/2 + 3000/1 = 5000ms
        assertEquals(5000L, ColorAndAudioMath.computeTimelineOutputDurationMs(segs, 10_000L))

        val kept = ColorAndAudioMath.applyApprovedCutsToSegments(
            baseStartMs = 0L,
            baseEndMs = 10_000L,
            cutRanges = listOf(0L to 500L, 4000L to 5000L)
        )
        assertEquals(2, kept.size)
        assertEquals(500L, kept[0].startMs)
        assertEquals(4000L, kept[0].endMs)
        assertEquals(5000L, kept[1].startMs)
        assertEquals(10_000L, kept[1].endMs)
    }

    @Test
    fun `proposed phase 2 plan protects short pauses and never auto-approves destructive cuts`() {
        val markers = listOf(
            FrameDefectMarker("b1", 0L, 200L, "Technical", "Black Frame", IssueSeverity.MAJOR, "Dark", 0),
            FrameDefectMarker("f_short", 2000L, 2400L, "Motion", "Frozen Segment", IssueSeverity.MODERATE, "Short pause", 60),
            FrameDefectMarker("f_long", 5000L, 6200L, "Motion", "Frozen Segment", IssueSeverity.MODERATE, "Long freeze", 150)
        )
        val temp = LocalTemporalSummary(
            360, 360, 0, 1200L, "c2.test", true, listOf(0L), 2, 0, 0, 0, 0, 0, emptyList(),
            avgLuminance = 80f, avgContrast = 30f, avgSaturation = 0.2f, avgSharpness = 12f,
            avgNoiseEstimate = 1f, avgBlockiness = 0.1f, avgWarmthIndex = 0f, dynamicRangeProxy = 90f,
            limitations = emptyList()
        )
        val actions = ColorAndAudioMath.buildProposedActionsFromPhase2(sampleMeta(), temp, markers, null)
        assertTrue(actions.all { !it.approved })
        assertTrue(actions.any { it.category == "Black Frame" })
        assertTrue("Long freeze should be proposed", actions.any { it.startMs == 5000L })
        assertFalse("Short 400ms pause must be preserved", actions.any { it.startMs == 2000L })
    }

    @Test
    fun `text layer animation handles timestamp bounds fade and slide up`() {
        val fade = TextOverlayLayer(text = "Ruhi Noir", startMs = 1000L, endMs = 3000L, opacity = 1f, animation = TextAnimation.FADE_IN_OUT)
        assertNull(ColorAndAudioMath.computeTextLayerAnimation(fade, 500L))
        assertNull(ColorAndAudioMath.computeTextLayerAnimation(fade, 3500L))
        val mid = ColorAndAudioMath.computeTextLayerAnimation(fade, 2000L)
        assertNotNull(mid)
        assertEquals(1f, mid!!.first, 0.01f)
        val enter = ColorAndAudioMath.computeTextLayerAnimation(fade, 1100L)!!
        assertTrue(enter.first in 0.05f..0.6f)

        val slide = fade.copy(animation = TextAnimation.SLIDE_UP)
        val slideEnter = ColorAndAudioMath.computeTextLayerAnimation(slide, 1050L)!!
        assertTrue(slideEnter.second > 0.01f)
    }

    @Test
    fun `audio DSP handles silent export volume fade clipping guard and 80Hz high pass`() {
        val silent = ShortArray(100) { 12000 }
        ColorAndAudioMath.processPcmSamples(silent, 100, 1, 48_000, 0L, 100L, AudioEditConfig(silentExport = true))
        assertTrue(silent.all { it == 0.toShort() })

        // Extreme boost triggers soft clipping guard below hard Int16 max distortion
        val hot = ShortArray(32) { 25000 }
        ColorAndAudioMath.processPcmSamples(hot, 32, 1, 48_000, 0L, 32L, AudioEditConfig(originalVolume = 2.0f, preventClipping = true))
        assertTrue(hot.all { it in 28_000..32_766 })

        // Fade-in starts at 0 and rises toward steady level
        val fadeBuf = ShortArray(4800) { 10000 }
        ColorAndAudioMath.processPcmSamples(fadeBuf, 4800, 1, 48_000, 0L, 48_000L, AudioEditConfig(fadeInMs = 100L))
        assertEquals(0, fadeBuf[0].toInt())
        assertTrue(fadeBuf[4799] > fadeBuf[500])

        // 80Hz high-pass attenuates pure DC offset over time
        val dc = ShortArray(4800) { 10000 }
        val hpState = FloatArray(1)
        val hpPrev = FloatArray(1)
        ColorAndAudioMath.processPcmSamples(dc, 4800, 1, 48_000, 0L, 4800L, AudioEditConfig(highPassNoiseFilter = true), hpState = hpState, hpPrevIn = hpPrev)
        assertTrue("Expected DC offset attenuated, got tail=${dc.last()}", abs(dc.last().toInt()) < 3000)

        // Peak normalization gain
        val g = ColorAndAudioMath.computePeakNormalizationGain(-7.0)
        assertTrue(g in 1.9f..2.1f)
    }

    @Test
    fun `lossless remux eligibility accurately routes edits to Media3`() {
        val clean = EditPlan(
            trimStartMs = 0L,
            trimEndMs = 5000L,
            exportSettings = ExportSettings(aspectRatio = AspectRatioPreset.ORIGINAL, resolution = ResolutionPreset.ORIGINAL, fps = FpsPreset.ORIGINAL, videoCodec = VideoCodecOption.H264_AVC)
        )
        assertTrue(ColorAndAudioMath.canUseLosslessRemux(clean, 5000L))
        assertFalse(ColorAndAudioMath.canUseLosslessRemux(clean.copy(colorGrade = ColorGradeParams.forPreset(ColorGradePreset.CINEMATIC_NOIR)), 5000L))
        assertFalse(ColorAndAudioMath.canUseLosslessRemux(clean.copy(textLayers = listOf(TextOverlayLayer(text = "Hook"))), 5000L))
        assertFalse(ColorAndAudioMath.canUseLosslessRemux(clean.copy(audioConfig = AudioEditConfig(fadeInMs = 500L)), 5000L))
        assertFalse(ColorAndAudioMath.canUseLosslessRemux(clean.copy(exportSettings = clean.exportSettings.copy(aspectRatio = AspectRatioPreset.PORTRAIT_9_16)), 5000L))
        assertFalse(ColorAndAudioMath.canUseLosslessRemux(clean.copy(audioConfig = AudioEditConfig(preserveOriginalAudio = false)), 5000L))
        assertFalse(
            ColorAndAudioMath.canUseLosslessRemux(
                clean.copy(segments = listOf(TimelineSegmentEdit(startMs = 500L, endMs = 5000L, label = "Trimmed"))),
                5000L
            )
        )
    }
}
