package com.example

import com.example.domain.AspectRatioPreset
import com.example.domain.AudioAnalysisResult
import com.example.domain.AudioEditConfig
import com.example.domain.AudioPolicy
import com.example.domain.CategoryScore
import com.example.domain.ColorGradeParams
import com.example.domain.EditPlan
import com.example.domain.ExportSettings
import com.example.domain.ProposedEditAction
import com.example.domain.QualityCategory
import com.example.domain.ReferenceCandidate
import com.example.domain.ReferenceSelectionPlanner
import com.example.domain.RenderPlanResolver
import com.example.domain.ResolutionPreset
import com.example.domain.TimelineSegmentEdit
import com.example.domain.VerdictType
import com.example.domain.VideoCodecOption
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.WeightedScoringEngine
import com.example.enhancement.MotionAwareFrameInterpolator
import com.example.enhancement.VideoEnhancementEngine
import com.example.media.ColorAndAudioMath
import com.example.media.ExportVerificationEngine
import com.example.media.TrackTimingMeasurement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RepairPassRegressionTest {

    private fun meta(
        durationMs: Long = 10_000L,
        width: Int = 1080,
        height: Int = 1920,
        fps: Double = 30.0,
        hasAudio: Boolean = true,
        codec: String = "video/avc"
    ) = VideoTechnicalMetadata(
        uriString = "content://synthetic/test.mp4",
        displayName = "synthetic.mp4",
        mimeType = "video/mp4",
        fileSizeBytes = 12_000_000L,
        durationMs = durationMs,
        width = width,
        height = height,
        rotationDegrees = 0,
        displayAspectRatio = "9:16",
        averageFps = fps,
        estimatedFrameCount = ((durationMs / 1000.0) * fps).toInt(),
        isVfrDetected = false,
        videoCodec = codec,
        audioCodec = if (hasAudio) "audio/mp4a-latm" else null,
        videoBitrateBps = 8_000_000L,
        audioBitrateBps = if (hasAudio) 128_000L else null,
        colorStandard = "BT.709",
        colorTransfer = "SDR",
        colorRange = "Limited",
        isHdr = false,
        audioSampleRateHz = if (hasAudio) 48_000 else null,
        audioChannelCount = if (hasAudio) 2 else null,
        hasAudio = hasAudio,
        keyframeCountMeasured = 10,
        corruptedSampleCount = 0,
        measuredBlackFrames = 0,
        measuredFrozenFrames = 0,
        measuredDuplicateFrames = 0,
        measuredSceneChanges = 0,
        timingIrregularityCount = 0,
        containerNote = "synthetic"
    )

    private fun allScored(score: Double = 9.6): List<CategoryScore> =
        QualityCategory.entries.map { cat ->
            CategoryScore(
                key = cat.key,
                label = cat.label,
                score = score,
                weightPercent = cat.defaultWeight,
                applicable = true,
                confidence = "High",
                summary = "Measured."
            )
        }

    // ---------- PRIORITY 1: Unified Render Plan & Audio/Timeline Policies ----------

    @Test
    fun `single 2s to 8s trim inside 10s clip is NOT lossless remux`() {
        val m = meta(durationMs = 10_000L)
        val plan = EditPlan(
            segments = listOf(TimelineSegmentEdit(startMs = 2_000L, endMs = 8_000L, label = "Trimmed")),
            exportSettings = ExportSettings(aspectRatio = AspectRatioPreset.ORIGINAL, resolution = ResolutionPreset.ORIGINAL)
        )
        val resolved = RenderPlanResolver.resolve(plan, m)
        assertTrue(resolved.isValid)
        assertEquals(6_000L, resolved.outputDurationMs)
        assertFalse("Sub-range trim must not take lossless remux bypass", resolved.canUseLosslessRemux)
        assertFalse("Helper must agree", ColorAndAudioMath.canUseLosslessRemux(plan, m.durationMs, m))
    }

    @Test
    fun `all-disabled segments fail validation explicitly instead of restoring full clip`() {
        val m = meta(durationMs = 10_000L)
        val plan = EditPlan(
            segments = listOf(TimelineSegmentEdit(startMs = 0L, endMs = 10_000L, enabled = false, label = "Disabled"))
        )
        val resolved = RenderPlanResolver.resolve(plan, m)
        assertFalse("All-disabled segments must fail validation", resolved.isValid)
        assertTrue(resolved.validationErrors.any { it.contains("disabled", ignoreCase = true) })
    }

    @Test
    fun `full-clip approved cut returns empty segment list instead of restoring full clip`() {
        val remaining = ColorAndAudioMath.applyApprovedCutsToSegments(
            baseStartMs = 0L,
            baseEndMs = 10_000L,
            cutRanges = listOf(0L to 10_000L)
        )
        assertTrue("Full-clip cut must return empty list", remaining.isEmpty())
    }

    @Test
    fun `legacy trim migration runs only when segments list is empty`() {
        val m = meta(durationMs = 10_000L)
        val legacyPlan = EditPlan(trimStartMs = 1_000L, trimEndMs = 5_000L, speedFactor = 2f, segments = emptyList())
        val resolvedLegacy = RenderPlanResolver.resolve(legacyPlan, m)
        assertTrue(resolvedLegacy.usedLegacyTrimMigration)
        assertEquals(2_000L, resolvedLegacy.outputDurationMs)

        val segmentedPlan = EditPlan(
            trimStartMs = 1_000L,
            trimEndMs = 5_000L,
            segments = listOf(TimelineSegmentEdit(startMs = 0L, endMs = 10_000L, speedFactor = 1f, label = "Full"))
        )
        val resolvedSeg = RenderPlanResolver.resolve(segmentedPlan, m)
        assertFalse(resolvedSeg.usedLegacyTrimMigration)
        assertEquals(10_000L, resolvedSeg.outputDurationMs)
    }

    @Test
    fun `audio policies enforce silent music-only original-only and headroom mix`() {
        val m = meta(durationMs = 10_000L, hasAudio = true)

        val silent = RenderPlanResolver.resolve(EditPlan(muteAudio = true), m)
        assertEquals(AudioPolicy.SILENT, silent.audioPolicy)

        val musicOnly = RenderPlanResolver.resolve(
            EditPlan(
                audioConfig = AudioEditConfig(
                    preserveOriginalAudio = false,
                    musicUriString = "content://synthetic/song.mp3",
                    musicStartMs = 0L,
                    musicEndMs = 15_000L,
                    originalVolume = 1f,
                    musicVolume = 1f
                )
            ),
            m
        )
        assertEquals(AudioPolicy.MUSIC_ONLY, musicOnly.audioPolicy)

        val mix = RenderPlanResolver.resolve(
            EditPlan(
                audioConfig = AudioEditConfig(
                    preserveOriginalAudio = true,
                    musicUriString = "content://synthetic/song.mp3",
                    musicStartMs = 0L,
                    musicEndMs = 10_000L,
                    originalVolume = 1.0f,
                    musicVolume = 1.0f,
                    preventClipping = true
                )
            ),
            m
        )
        assertEquals(AudioPolicy.ORIGINAL_PLUS_MUSIC, mix.audioPolicy)
        assertTrue("Mix headroom gain must attenuate combined >1.0 stems", mix.mixHeadroomGain <= 0.51f)

        val noPrevent = ColorAndAudioMath.computeMixHeadroomGain(AudioPolicy.ORIGINAL_PLUS_MUSIC, 1.0f, 1.0f, false)
        assertEquals(1.0f, noPrevent, 0.001f)
    }

    @Test
    fun `reorder and 2x speed map source and output times accurately`() {
        val m = meta(durationMs = 10_000L)
        val plan = EditPlan(
            segments = listOf(
                TimelineSegmentEdit(startMs = 6_000L, endMs = 10_000L, speedFactor = 2f, label = "Part B"),
                TimelineSegmentEdit(startMs = 0L, endMs = 4_000L, speedFactor = 1f, label = "Part A")
            )
        )
        val resolved = RenderPlanResolver.resolve(plan, m)
        assertTrue(resolved.isValid)
        // Part B: 4s at 2x -> 2s (0..2000ms), Part A: 4s at 1x -> 4s (2000..6000ms)
        assertEquals(6_000L, resolved.outputDurationMs)
        assertEquals(8_000L, resolved.outputTimeToSourceMs(1_000L))
        assertEquals(1_000L, resolved.outputTimeToSourceMs(3_000L))
        assertEquals(1_000L, resolved.sourceTimeToOutputMs(8_000L))
        assertEquals(3_000L, resolved.sourceTimeToOutputMs(1_000L))
        assertNull("Cut-out source range 4s..6s must return null", resolved.sourceTimeToOutputMs(5_000L))
    }

    @Test
    fun `onnx frame limit refuses clips over 900 frames instead of silently truncating`() {
        val err = VideoEnhancementEngine.validateOnnxFrameLimit(durationMs = 40_000L, sourceFps = 30.0)
        assertNotNull("40s@30fps (1200 frames) must be refused cleanly", err)
        assertTrue(err!!.contains("900") || err.contains("1200"))

        val ok = VideoEnhancementEngine.validateOnnxFrameLimit(durationMs = 10_000L, sourceFps = 30.0)
        assertNull("10s@30fps (300 frames) must be allowed", ok)
    }

    // ---------- PRIORITY 2: Exact PTS Grid, Scene-Cut No-Blend & Verification ----------

    @Test
    fun `buildTargetPtsGrid produces accurate frame counts across common FPS conversions and VFR`() {
        fun cfr(durationSec: Double, fps: Double): List<Long> {
            val n = (durationSec * fps).toInt()
            return List(n) { i -> ((i * 1_000_000.0) / fps).toLong() }
        }

        val g24to60 = MotionAwareFrameInterpolator.buildTargetPtsGrid(cfr(10.0, 24.0), 60.0, 10_000_000L)
        assertTrue("10s 24->60fps must be ~600 frames, got ${g24to60.size}", g24to60.size in 598..602)

        val g24to30 = MotionAwareFrameInterpolator.buildTargetPtsGrid(cfr(10.0, 24.0), 30.0, 10_000_000L)
        assertTrue("10s 24->30fps must be ~300 frames, got ${g24to30.size}", g24to30.size in 298..302)

        val g25to60 = MotionAwareFrameInterpolator.buildTargetPtsGrid(cfr(10.0, 25.0), 60.0, 10_000_000L)
        assertTrue("10s 25->60fps must be ~600 frames, got ${g25to60.size}", g25to60.size in 598..602)

        val g2997to60 = MotionAwareFrameInterpolator.buildTargetPtsGrid(cfr(10.0, 29.97), 60.0, 10_000_000L)
        assertTrue("10s 29.97->60fps must be ~600 frames, got ${g2997to60.size}", g2997to60.size in 598..602)

        val g30to60 = MotionAwareFrameInterpolator.buildTargetPtsGrid(cfr(10.0, 30.0), 60.0, 10_000_000L)
        assertTrue("10s 30->60fps must be ~600 frames, got ${g30to60.size}", g30to60.size in 598..602)

        // 40s @ 30fps -> 60fps = 2400 frames (must NOT silently truncate at 900!)
        val g40s = MotionAwareFrameInterpolator.buildTargetPtsGrid(cfr(40.0, 30.0), 60.0, 40_000_000L)
        assertEquals(2_400, g40s.size)

        // VFR timestamps monotonically sorted
        val vfr = listOf(0L, 20_000L, 120_000L, 150_000L, 500_000L, 1_000_000L)
        val gVfr = MotionAwareFrameInterpolator.buildTargetPtsGrid(vfr, 30.0, 1_000_000L)
        assertEquals(30, gVfr.size)
        assertTrue("Output PTS must be non-decreasing", gVfr.zipWithNext().all { (a, b) -> b.targetPtsUs >= a.targetPtsUs })
    }

    @Test
    fun `scene cut guard skips blending between black and white frames`() {
        val w = 32
        val h = 32
        val black = IntArray(w * h) { 0xFF000000.toInt() }
        val white = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val synth = MotionAwareFrameInterpolator.synthesizeIntermediateFrame(black, white, w, h, t = 0.5f)
        assertTrue("Abrupt scene cut must trigger no-blend guard", synth.isSceneCutCopy)
    }

    @Test
    fun `verification engine flags 500ms audio offset, silent track policy violation, and null PCM clipping as Unverified`() {
        val m = meta(durationMs = 10_000L, hasAudio = true)
        val plan = RenderPlanResolver.resolve(EditPlan(audioConfig = AudioEditConfig(preserveOriginalAudio = true)), m)
        val offsetTiming = TrackTimingMeasurement(
            videoTrackFound = true,
            videoTrackCount = 1,
            videoFirstPtsUs = 0L,
            videoLastEndPtsUs = 10_000_000L,
            videoSampleCount = 300,
            videoCodec = "video/avc",
            videoWidth = 1080,
            videoHeight = 1920,
            videoRotationDegrees = 0,
            videoFormatFps = 30.0,
            audioTrackFound = true,
            audioTrackCount = 1,
            audioFirstPtsUs = 500_000L, // 500ms drift!
            audioLastEndPtsUs = 10_500_000L,
            audioSampleCount = 468,
            audioCodec = "audio/mp4a-latm",
            firstFrameMeanLuma = 90f,
            lastFrameMeanLuma = 90f
        )
        val audioNullClip = AudioAnalysisResult(
            hasAudio = true,
            durationMs = 10_000L,
            peakDbfs = null,
            rmsDbfs = null,
            clippingPct = null, // absent PCM!
            silenceSegments = emptyList(),
            waveformBars = emptyList(),
            measurementNote = "PCM skipped"
        )
        val eval = ExportVerificationEngine.evaluateExportVerification(
            plan = plan,
            timing = offsetTiming,
            exportedMeta = m,
            exportedTemporal = null,
            exportedAudio = audioNullClip,
            scoreTarget = 9.5
        )
        assertTrue("500ms offset must be flagged in defects or sync status", eval.remainingDefects.any { it.contains("500") } || eval.audioSyncStatus.contains("drift", ignoreCase = true))
        assertTrue("Null PCM clipping must be reported Unverified, never 0% clean", eval.unverifiedMeasurements.any { it.contains("clip", ignoreCase = true) || it.contains("Unverified", ignoreCase = true) })
        assertFalse("Must never claim 0% clipping when PCM is null", eval.checksPassed.any { it.contains("0.0%") })

        val silentPlan = RenderPlanResolver.resolve(EditPlan(muteAudio = true), m)
        val silentEval = ExportVerificationEngine.evaluateExportVerification(
            plan = silentPlan,
            timing = offsetTiming,
            exportedMeta = m,
            exportedTemporal = null,
            exportedAudio = null,
            scoreTarget = 9.5
        )
        assertTrue("Extra audio track on SILENT export must fail policy check", silentEval.remainingDefects.any { it.contains("silent", ignoreCase = true) })
    }

    // ---------- PRIORITY 3: Completeness Gate & Reference Selection Planner ----------

    @Test
    fun `resolveVerdict refuses READY when only technical=10 is scored or weights are zero or numbers invalid`() {
        val onlyTech = listOf(
            CategoryScore("technical", "Technical", 10.0, 100.0, true, "High", "Sharp")
        )
        val (v1, r1) = WeightedScoringEngine.resolveVerdict(
            overallScore = 10.0,
            minAcceptableScore = 9.5,
            gates = emptyList(),
            categoryScores = onlyTech
        )
        assertTrue("Only technical=10 must NOT be READY, got $v1 ($r1)", v1 != VerdictType.READY)

        val withNaN = allScored(9.8).map {
            if (it.key == "motion") it.copy(score = Double.NaN) else it
        }
        val (v2, _) = WeightedScoringEngine.resolveVerdict(
            overallScore = WeightedScoringEngine.calculateWeightedScore(withNaN, emptyMap()),
            minAcceptableScore = 9.5,
            gates = emptyList(),
            categoryScores = withNaN
        )
        assertTrue("NaN category must prevent READY", v2 != VerdictType.READY)

        val full = allScored(9.8)
        val zeroWeights = QualityCategory.entries.associate { it.key to 0.0 }
        assertEquals(0.0, WeightedScoringEngine.calculateWeightedScore(full, zeroWeights), 0.001)
        val (v3, _) = WeightedScoringEngine.resolveVerdict(9.8, 9.5, emptyList(), full, emptyList(), zeroWeights)
        assertTrue("Zero weights must prevent READY", v3 != VerdictType.READY)

        // Intentional silence with all other categories scored IS allowed to reach READY
        val silentValid = allScored(9.7).map {
            if (it.key == "audio") it.copy(score = null, applicable = false, confidence = "N/A", summary = "Silent video — excluded from weighted denominator.")
            else it
        }
        val (v4, _) = WeightedScoringEngine.resolveVerdict(
            overallScore = WeightedScoringEngine.calculateWeightedScore(silentValid, emptyMap()),
            minAcceptableScore = 9.5,
            gates = emptyList(),
            categoryScores = silentValid
        )
        assertEquals(VerdictType.READY, v4)
    }

    @Test
    fun `ReferenceSelectionPlanner enforces opt-in, pins primary face and body, deduplicates categories, and caps at 4`() {
        val refs = listOf(
            ReferenceCandidate("f1", "RUHI_NOIR", "FRONT_FACE", "Front Old", "/tmp/f1.jpg", true, 100L),
            ReferenceCandidate("f2", "RUHI_NOIR", "FRONT_FACE", "Front New", "/tmp/f2.jpg", true, 200L),
            ReferenceCandidate("s1", "RUHI_NOIR", "SIDE_PROFILE", "Side", "/tmp/s1.jpg", true, 150L),
            ReferenceCandidate("b1", "RUHI_NOIR", "FULL_BODY", "Body Old", "/tmp/b1.jpg", true, 110L),
            ReferenceCandidate("b2", "RUHI_NOIR", "FULL_BODY", "Body New", "/tmp/b2.jpg", true, 210L),
            ReferenceCandidate("o1", "RUHI_NOIR", "OUTFIT", "Outfit", "/tmp/o1.jpg", true, 180L),
            ReferenceCandidate("e1", "RUHI_NOIR", "EXPRESSION_SET", "Expr", "/tmp/e1.jpg", true, 190L),
            ReferenceCandidate("u1", "RUHI_NOIR", "NEUTRAL_LIGHT", "Unauth", "/tmp/u1.jpg", false, 300L)
        )

        assertTrue(
            "Opt-in OFF must return zero references",
            ReferenceSelectionPlanner.selectReferences(refs, true, optInEnabled = false, "f1", "b1", 4).isEmpty()
        )

        val picked = ReferenceSelectionPlanner.selectReferences(
            candidates = refs,
            ruhiNoirMode = true,
            optInEnabled = true,
            pinnedPrimaryFaceRefId = "f1",
            pinnedPrimaryBodyRefId = "b1",
            maxCount = 4
        )
        assertEquals(4, picked.size)
        assertEquals("f1", picked[0].id)
        assertEquals("b1", picked[1].id)
        assertTrue("Unauthorized ref must never be selected", picked.none { it.id == "u1" })
        assertEquals("Remaining slots must deduplicate categories", 4, picked.map { it.category }.toSet().size)
    }

    // ---------- PRIORITY 4: Backup Rules Consistency & CI Workflow Guards ----------

    @Test
    fun `backup rules keep Room database paired consistently with refs and CI targets SDK 37 safely`() {
        val backupRules = File("src/main/res/xml/backup_rules.xml").takeIf(File::exists)
            ?: File("app/src/main/res/xml/backup_rules.xml")
        val extractionRules = File("src/main/res/xml/data_extraction_rules.xml").takeIf(File::exists)
            ?: File("app/src/main/res/xml/data_extraction_rules.xml")
        val workflow = File("../.github/workflows/build-apk.yml").takeIf(File::exists)
            ?: File(".github/workflows/build-apk.yml")

        val bText = backupRules.readText()
        assertTrue(bText.contains("path=\"refs\""))
        assertTrue(bText.contains("path=\"ruhi_noir_studio.db\""))

        val eText = extractionRules.readText()
        assertTrue(eText.contains("path=\"ruhi_noir_studio.db\""))

        val wText = workflow.readText()
        assertTrue("CI must install platforms;android-37", wText.contains("platforms;android-37"))
        assertFalse("CI must not remain on platforms;android-36", wText.contains("platforms;android-36"))
        assertTrue("CI must run unit tests", wText.contains(":app:testDebugUnitTest"))
        assertTrue("CI must run lint", wText.contains(":app:lintDebug"))
        assertTrue("CI must compile release Kotlin", wText.contains(":app:compileReleaseKotlin"))
        assertTrue("GitHub Release publishing must be gated on release variant", wText.contains("Publish Signed Release APK to GitHub Releases"))
    }
}
