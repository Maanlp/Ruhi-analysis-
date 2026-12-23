package com.example.media

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.example.domain.AudioAnalysisResult
import com.example.domain.AudioPolicy
import com.example.domain.ExportInspectionComparison
import com.example.domain.LocalTemporalSummary
import com.example.domain.ResolvedRenderPlan
import com.example.domain.SamplingOption
import com.example.domain.ThreeWayComparison
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.formatTimecode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * Independent container-track timing & codec measurements extracted directly from encoded samples
 * (never comparing the same container duration twice).
 */
data class TrackTimingMeasurement(
    val videoTrackFound: Boolean,
    val videoTrackCount: Int,
    val videoFirstPtsUs: Long?,
    val videoLastEndPtsUs: Long?,
    val videoSampleCount: Int,
    val videoCodec: String?,
    val videoWidth: Int,
    val videoHeight: Int,
    val videoRotationDegrees: Int,
    val videoFormatFps: Double?,
    val audioTrackFound: Boolean,
    val audioTrackCount: Int,
    val audioFirstPtsUs: Long?,
    val audioLastEndPtsUs: Long?,
    val audioSampleCount: Int,
    val audioCodec: String?,
    val firstFrameMeanLuma: Float?,
    val lastFrameMeanLuma: Float?,
    val firstFrameCheckNote: String? = null,
    val lastFrameCheckNote: String? = null,
    val measurementError: String? = null
) {
    val videoDurationMs: Long?
        get() = if (videoFirstPtsUs != null && videoLastEndPtsUs != null && videoLastEndPtsUs >= videoFirstPtsUs) {
            (videoLastEndPtsUs - videoFirstPtsUs) / 1000L
        } else null

    val audioDurationMs: Long?
        get() = if (audioFirstPtsUs != null && audioLastEndPtsUs != null && audioLastEndPtsUs >= audioFirstPtsUs) {
            (audioLastEndPtsUs - audioFirstPtsUs) / 1000L
        } else null

    val measuredVideoAvgFps: Double?
        get() {
            val durMs = videoDurationMs ?: return videoFormatFps
            return if (durMs > 0L && videoSampleCount > 1) {
                (videoSampleCount * 1000.0) / durMs.toDouble()
            } else videoFormatFps
        }
}

data class ExportVerificationEvaluation(
    val integrityVerified: Boolean,
    val audioSyncStatus: String,
    val checksPassed: List<String>,
    val remainingDefects: List<String>,
    val unverifiedMeasurements: List<String>
)

object ExportVerificationEngine {

    const val DRIFT_TOLERANCE_MS = 250L
    const val DURATION_TOLERANCE_MS = 500L
    const val BLACK_LUMA_THRESHOLD = 8f

    /**
     * Pure-Kotlin verification evaluator shared by normal exports, enhanced exports, and JVM tests.
     * Enforces:
     * - Independent video vs audio start/end timestamps (flags 500 ms offset cleanly).
     * - Track drift strictly separated from audiovisual lip sync.
     * - Absent/null PCM clipping ALWAYS reported as Unverified (never treated as 0.0% clean).
     * - Audio track count checked strictly against ResolvedRenderPlan.audioPolicy.
     * - Failed/skipped checks marked Unverified.
     */
    fun evaluateExportVerification(
        plan: ResolvedRenderPlan?,
        timing: TrackTimingMeasurement,
        exportedMeta: VideoTechnicalMetadata,
        exportedTemporal: LocalTemporalSummary?,
        exportedAudio: AudioAnalysisResult?,
        scoreTarget: Double,
        codecFallbackDisclosed: String? = null
    ): ExportVerificationEvaluation {
        val passed = mutableListOf<String>()
        val defects = mutableListOf<String>()
        val unverified = mutableListOf<String>()

        if (timing.measurementError != null) {
            unverified.add("Unverified track-level probe: ${timing.measurementError}")
        }

        // 1. Basic video decode & dimensions
        val effW = if (timing.videoRotationDegrees == 90 || timing.videoRotationDegrees == 270) timing.videoHeight else timing.videoWidth
        val effH = if (timing.videoRotationDegrees == 90 || timing.videoRotationDegrees == 270) timing.videoWidth else timing.videoHeight
        val resolvedW = if (effW > 0) effW else exportedMeta.effectiveWidth
        val resolvedH = if (effH > 0) effH else exportedMeta.effectiveHeight
        val vDurMs = timing.videoDurationMs ?: exportedMeta.durationMs
        val integrityOk = timing.videoTrackFound && vDurMs > 0L && resolvedW > 0 && resolvedH > 0
        if (integrityOk) {
            passed.add("Valid video track (${resolvedW}×${resolvedH}, ${formatTimecode(vDurMs)}, ${timing.videoSampleCount} sample(s))")
        } else {
            defects.add("Exported MP4 failed video track integrity check (trackFound=${timing.videoTrackFound}, ${resolvedW}×${resolvedH}, ${vDurMs}ms).")
        }

        // 2. Intended vs actual duration, dims, FPS & codec
        if (plan != null) {
            val expectedDur = plan.outputDurationMs
            val durDiff = abs(vDurMs - expectedDur)
            if (timing.videoDurationMs == null) {
                unverified.add("Unverified video track sample duration (using container metadata ${exportedMeta.durationMs}ms).")
            } else if (expectedDur > 0L && durDiff <= maxOf(DURATION_TOLERANCE_MS, (expectedDur * 0.08).toLong())) {
                passed.add("Duration aligned with edit plan (intended ${formatTimecode(expectedDur)}, actual ${formatTimecode(vDurMs)})")
            } else if (expectedDur > 0L) {
                defects.add("Output duration mismatch: intended ${formatTimecode(expectedDur)} vs actual ${formatTimecode(vDurMs)} (Δ ${durDiff}ms).")
            }

            if (abs(resolvedW - plan.outputWidth) <= 4 && abs(resolvedH - plan.outputHeight) <= 4) {
                passed.add("Dimensions match edit plan (${resolvedW}×${resolvedH})")
            } else {
                defects.add("Output dimensions ${resolvedW}×${resolvedH} differ from planned ${plan.outputWidth}×${plan.outputHeight}.")
            }

            val actualCodec = (timing.videoCodec ?: exportedMeta.videoCodec).orEmpty().lowercase()
            val expectedMime = plan.requestedCodec.mimeType.lowercase()
            if (actualCodec.isBlank()) {
                unverified.add("Unverified video codec (track MIME absent).")
            } else if (actualCodec == expectedMime || (expectedMime.contains("avc") && actualCodec.contains("avc")) || (expectedMime.contains("hevc") && actualCodec.contains("hevc"))) {
                passed.add("Video codec matches request ($actualCodec)")
            } else {
                defects.add("Requested codec $expectedMime but exported $actualCodec" + (codecFallbackDisclosed?.let { " ($it)" } ?: "."))
            }

            val targetFps = plan.requestedFps
            val measuredFps = timing.measuredVideoAvgFps ?: exportedMeta.averageFps
            if (targetFps > 0 && !plan.fpsUpsampleIgnored) {
                if (measuredFps == null) {
                    unverified.add("Unverified FPS (target $targetFps FPS).")
                } else if (abs(measuredFps - targetFps) <= 2.5) {
                    passed.add("Output FPS aligned (${"%.1f".format(measuredFps)} vs target $targetFps FPS)")
                } else {
                    defects.add("Output FPS ${"%.1f".format(measuredFps)} differs from target $targetFps FPS.")
                }
            }
        } else if (timing.videoDurationMs == null) {
            unverified.add("Unverified video track sample duration.")
        }

        // 3. First & last decoded frame content check
        when (val fLuma = timing.firstFrameMeanLuma) {
            null -> unverified.add("Unverified first-frame content (${timing.firstFrameCheckNote ?: "decode skipped/failed"}). ")
            else -> if (fLuma < BLACK_LUMA_THRESHOLD) {
                defects.add("First exported frame appears black (mean luma ${"%.1f".format(fLuma)}/255).")
            } else {
                passed.add("First frame has visible content (mean luma ${"%.1f".format(fLuma)}/255)")
            }
        }
        when (val lLuma = timing.lastFrameMeanLuma) {
            null -> unverified.add("Unverified last-frame content (${timing.lastFrameCheckNote ?: "decode skipped/failed"}). ")
            else -> if (lLuma < BLACK_LUMA_THRESHOLD) {
                defects.add("Last exported frame appears black (mean luma ${"%.1f".format(lLuma)}/255).")
            } else {
                passed.add("Last frame has visible content (mean luma ${"%.1f".format(lLuma)}/255)")
            }
        }

        // 4. Rotation disclosure
        if (timing.videoRotationDegrees != 0) {
            passed.add("Container rotation metadata: ${timing.videoRotationDegrees}° (effective ${resolvedW}×${resolvedH})")
        }

        // 5. Sampled black/frozen/flicker checks
        if (exportedTemporal == null) {
            unverified.add("Unverified black/frozen/flicker frame scan (temporal scan skipped or unavailable).")
        } else {
            if (exportedMeta.measuredBlackFrames == 0) passed.add("No black frames detected in sampled export")
            else defects.add("${exportedMeta.measuredBlackFrames} black frame(s) detected in exported MP4.")

            if (exportedTemporal.frozenSegmentsCount == 0) passed.add("No extended frozen segments detected")
            else defects.add("${exportedTemporal.frozenSegmentsCount} frozen segment(s) remain in exported MP4.")

            if (exportedTemporal.flickerEventCount == 0) passed.add("No temporal luminance flicker spikes detected")
            else defects.add("${exportedTemporal.flickerEventCount} flicker spike(s) detected in exported MP4.")
        }

        // 6. Audio track policy check (strictly against ResolvedRenderPlan.audioPolicy)
        val policy = plan?.audioPolicy
        when (policy) {
            AudioPolicy.SILENT -> {
                if (timing.audioTrackCount == 0 && !timing.audioTrackFound) {
                    passed.add("Silent export policy verified (0 audio tracks)")
                } else {
                    defects.add("Silent export policy violated: found ${timing.audioTrackCount} audio track(s) in exported MP4.")
                }
            }
            AudioPolicy.ORIGINAL_ONLY, AudioPolicy.MUSIC_ONLY, AudioPolicy.ORIGINAL_PLUS_MUSIC -> {
                if (timing.audioTrackFound && timing.audioTrackCount > 0) {
                    passed.add("Audio policy '${policy.label}' track present (${timing.audioCodec ?: "audio"})")
                } else {
                    defects.add("Audio policy '${policy.label}' violated: exported MP4 has 0 audio tracks.")
                }
            }
            null -> Unit
        }

        // 7. Independent Audio/Video track timing alignment (separate from lip sync!)
        val audioSyncStatus = when {
            !timing.audioTrackFound -> {
                if (policy == AudioPolicy.SILENT || policy == null) "Silent export (0 audio tracks)"
                else "Missing expected audio track"
            }
            timing.videoFirstPtsUs == null || timing.videoLastEndPtsUs == null ||
                timing.audioFirstPtsUs == null || timing.audioLastEndPtsUs == null -> {
                unverified.add("Unverified independent A/V track drift (missing video or audio PTS timestamps).")
                "Unverified (missing track PTS)"
            }
            else -> {
                val startOffsetMs = abs(timing.audioFirstPtsUs - timing.videoFirstPtsUs) / 1000L
                val endOffsetMs = abs(timing.audioLastEndPtsUs - timing.videoLastEndPtsUs) / 1000L
                val worstOffsetMs = maxOf(startOffsetMs, endOffsetMs)
                if (worstOffsetMs <= DRIFT_TOLERANCE_MS) {
                    passed.add("Independent A/V track timestamps aligned (start Δ ${startOffsetMs}ms, end Δ ${endOffsetMs}ms; lip sync not checked)")
                    "Track aligned (start Δ ${startOffsetMs}ms, end Δ ${endOffsetMs}ms)"
                } else {
                    defects.add("A/V track timing drift exceeds ${DRIFT_TOLERANCE_MS}ms (start offset ${startOffsetMs}ms, end offset ${endOffsetMs}ms). Track drift only — not lip-sync verification.")
                    "Track drift (start Δ ${startOffsetMs}ms, end Δ ${endOffsetMs}ms)"
                }
            }
        }

        // 8. PCM clipping check — NEVER treat null/absent PCM as 0.0% clean!
        if (timing.audioTrackFound) {
            val clipPct = exportedAudio?.clippingPct
            when {
                exportedAudio == null || !exportedAudio.hasAudio || clipPct == null || !clipPct.isFinite() -> {
                    unverified.add("Unverified audio clipping (PCM decode measurement absent or failed).")
                }
                clipPct <= 0.1 -> {
                    passed.add("Decoded PCM peaks clean (clipping ${"%.2f".format(clipPct)}%)")
                }
                else -> {
                    defects.add("Exported audio shows ${"%.2f".format(clipPct)}% clipped PCM samples.")
                }
            }
        }

        // Honest scope disclosures
        unverified.add("Audiovisual lip-sync alignment is separate from track drift and is not verified locally.")
        unverified.add("Face-embedding identity cosine similarity % requires a validated on-device face-embedding model.")
        unverified.add("Subjective target ${"%.1f".format(scoreTarget)}/10 requires user-triggered Phase 2 Gemini re-analysis on the exported MP4.")

        return ExportVerificationEvaluation(
            integrityVerified = integrityOk && defects.none { it.contains("failed video track integrity", ignoreCase = true) },
            audioSyncStatus = audioSyncStatus,
            checksPassed = passed,
            remainingDefects = defects,
            unverifiedMeasurements = unverified
        )
    }

    /**
     * Reads independent video & audio track sample timestamps, codec info, rotation, and
     * first/last frame luminance directly from the saved MP4 file.
     */
    suspend fun measureTrackTiming(file: File): TrackTimingMeasurement = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) {
            return@withContext TrackTimingMeasurement(
                videoTrackFound = false, videoTrackCount = 0, videoFirstPtsUs = null, videoLastEndPtsUs = null,
                videoSampleCount = 0, videoCodec = null, videoWidth = 0, videoHeight = 0,
                videoRotationDegrees = 0, videoFormatFps = null,
                audioTrackFound = false, audioTrackCount = 0, audioFirstPtsUs = null, audioLastEndPtsUs = null,
                audioSampleCount = 0, audioCodec = null,
                firstFrameMeanLuma = null, lastFrameMeanLuma = null,
                firstFrameCheckNote = "File missing", lastFrameCheckNote = "File missing",
                measurementError = "Exported MP4 file is missing or empty."
            )
        }

        var rotation = 0
        var metaDurMs = 0L
        var firstLuma: Float? = null
        var lastLuma: Float? = null
        var firstNote: String? = null
        var lastNote: String? = null

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            metaDurMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            firstLuma = runCatching {
                val bmp = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (bmp == null) {
                    firstNote = "No frame decoded at 0ms"
                    null
                } else {
                    meanLuma(bmp).also { bmp.recycle() }
                }
            }.onFailure { firstNote = it.localizedMessage ?: "Frame decode error" }.getOrNull()

            if (metaDurMs > 100L) {
                lastLuma = runCatching {
                    val lastUs = (metaDurMs - 60L).coerceAtLeast(0L) * 1000L
                    val bmp = retriever.getFrameAtTime(lastUs, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: retriever.getFrameAtTime(lastUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (bmp == null) {
                        lastNote = "No frame decoded near end"
                        null
                    } else {
                        meanLuma(bmp).also { bmp.recycle() }
                    }
                }.onFailure { lastNote = it.localizedMessage ?: "Frame decode error" }.getOrNull()
            } else {
                lastNote = "Duration too short for end-frame check"
            }
        } catch (e: Exception) {
            firstNote = e.localizedMessage ?: "Retriever unavailable"
            lastNote = firstNote
        } finally {
            runCatching { retriever.release() }
        }

        var vTrackCount = 0
        var aTrackCount = 0
        var vIdx = -1
        var aIdx = -1
        var vCodec: String? = null
        var aCodec: String? = null
        var vW = 0
        var vH = 0
        var vFmtFps: Double? = null

        var vFirstPts: Long? = null
        var vLastPts: Long? = null
        var vPrevPts: Long? = null
        var vLastDurUs = 33_333L
        var vSamples = 0

        var aFirstPts: Long? = null
        var aLastPts: Long? = null
        var aPrevPts: Long? = null
        var aLastDurUs = 21_333L
        var aSamples = 0

        val extractor = MediaExtractor()
        var errMsg: String? = null
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    vTrackCount++
                    if (vIdx == -1) {
                        vIdx = i
                        vCodec = mime
                        vW = if (fmt.containsKey(MediaFormat.KEY_WIDTH)) fmt.getInteger(MediaFormat.KEY_WIDTH) else 0
                        vH = if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) fmt.getInteger(MediaFormat.KEY_HEIGHT) else 0
                        if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                            vFmtFps = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull()
                                ?: runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull()
                            if (vFmtFps != null && vFmtFps > 0.0) {
                                vLastDurUs = (1_000_000.0 / vFmtFps).toLong().coerceAtLeast(1L)
                            }
                        }
                        if (fmt.containsKey(MediaFormat.KEY_ROTATION)) {
                            val fmtRot = runCatching { fmt.getInteger(MediaFormat.KEY_ROTATION) }.getOrNull()
                            if (fmtRot != null && rotation == 0) rotation = fmtRot
                        }
                    }
                } else if (mime.startsWith("audio/")) {
                    aTrackCount++
                    if (aIdx == -1) {
                        aIdx = i
                        aCodec = mime
                        val sr = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 48_000
                        aLastDurUs = (1024.0 * 1_000_000.0 / sr.coerceAtLeast(8000)).toLong().coerceAtLeast(1L)
                    }
                }
            }

            if (vIdx >= 0) extractor.selectTrack(vIdx)
            if (aIdx >= 0) extractor.selectTrack(aIdx)

            while (true) {
                coroutineContext.ensureActive()
                val tIdx = extractor.sampleTrackIndex
                if (tIdx < 0) break
                val pts = extractor.sampleTime
                if (pts >= 0L) {
                    if (tIdx == vIdx) {
                        if (vFirstPts == null || pts < vFirstPts) vFirstPts = pts
                        if (vPrevPts != null && pts > vPrevPts) {
                            val step = pts - vPrevPts
                            if (step in 1000L..250_000L) vLastDurUs = step
                        }
                        if (vLastPts == null || pts > vLastPts) vLastPts = pts
                        vPrevPts = pts
                        vSamples++
                    } else if (tIdx == aIdx) {
                        if (aFirstPts == null || pts < aFirstPts) aFirstPts = pts
                        if (aPrevPts != null && pts > aPrevPts) {
                            val step = pts - aPrevPts
                            if (step in 500L..100_000L) aLastDurUs = step
                        }
                        if (aLastPts == null || pts > aLastPts) aLastPts = pts
                        aPrevPts = pts
                        aSamples++
                    }
                }
                if (!extractor.advance()) break
            }
        } catch (e: Exception) {
            errMsg = e.localizedMessage ?: e.javaClass.simpleName
        } finally {
            runCatching { extractor.release() }
        }

        TrackTimingMeasurement(
            videoTrackFound = vIdx >= 0 && vSamples > 0,
            videoTrackCount = vTrackCount,
            videoFirstPtsUs = vFirstPts,
            videoLastEndPtsUs = vLastPts?.plus(vLastDurUs),
            videoSampleCount = vSamples,
            videoCodec = vCodec,
            videoWidth = vW,
            videoHeight = vH,
            videoRotationDegrees = rotation,
            videoFormatFps = vFmtFps,
            audioTrackFound = aIdx >= 0 && aSamples > 0,
            audioTrackCount = aTrackCount,
            audioFirstPtsUs = aFirstPts,
            audioLastEndPtsUs = aLastPts?.plus(aLastDurUs),
            audioSampleCount = aSamples,
            audioCodec = aCodec,
            firstFrameMeanLuma = firstLuma,
            lastFrameMeanLuma = lastLuma,
            firstFrameCheckNote = firstNote,
            lastFrameCheckNote = lastNote,
            measurementError = errMsg
        )
    }

    /**
     * Full shared verification runner used identically by both normal Media3 exports
     * and Phase 4 enhanced exports.
     */
    suspend fun verifyExportedFile(
        exportedFilePath: String,
        plan: ResolvedRenderPlan?,
        originalMeta: VideoTechnicalMetadata,
        originalTemporal: LocalTemporalSummary?,
        originalAudio: AudioAnalysisResult?,
        scoreTarget: Double,
        inspector: VideoInspectionEngine,
        codecFallbackDisclosed: String? = null,
        maxSavedThumbnails: Int = 6,
        onProgress: (String) -> Unit = {}
    ): ExportInspectionComparison = withContext(Dispatchers.IO) {
        val file = File(exportedFilePath)
        if (!file.exists() || file.length() == 0L) {
            throw IllegalStateException("Exported MP4 file is missing or empty.")
        }
        val uri = Uri.fromFile(file)
        onProgress("Probing independent audio/video track timestamps...")
        val timing = measureTrackTiming(file)

        onProgress("Inspecting exported MP4 metadata...")
        val expMeta = inspector.extractMetadata(uri, file.name, file.length())

        onProgress("Running Phase 2 frame check on exported MP4...")
        val extraction = runCatching {
            inspector.decodeAndInspectFramesSequentially(
                uri = uri,
                metadata = expMeta,
                projectId = "verify_${file.nameWithoutExtension}",
                samplingOption = SamplingOption.FPS_2,
                inspectAllFrames = false,
                maxSavedThumbnails = maxSavedThumbnails
            )
        }.getOrNull()
        val expTemporal = extraction?.temporalSummary
        val expMetaChecked = extraction?.updatedMetadata ?: expMeta

        onProgress("Checking decoded PCM audio clipping...")
        val expAudio = if (timing.audioTrackFound || expMetaChecked.hasAudio) {
            runCatching {
                inspector.analyzeAudio(uri, timing.audioDurationMs ?: expMetaChecked.durationMs, true)
            }.getOrNull()
        } else {
            inspector.analyzeAudio(uri, 0L, false)
        }

        val eval = evaluateExportVerification(
            plan = plan,
            timing = timing,
            exportedMeta = expMetaChecked,
            exportedTemporal = expTemporal,
            exportedAudio = expAudio,
            scoreTarget = scoreTarget,
            codecFallbackDisclosed = codecFallbackDisclosed
        )

        ExportInspectionComparison(
            exportedFilePath = exportedFilePath,
            integrityVerified = eval.integrityVerified,
            originalMeta = originalMeta,
            exportedMeta = expMetaChecked,
            originalTemporal = originalTemporal,
            exportedTemporal = expTemporal,
            originalAudio = originalAudio,
            exportedAudio = expAudio,
            scoreTarget = scoreTarget,
            audioSyncStatus = eval.audioSyncStatus,
            checksPassed = eval.checksPassed,
            remainingDefects = eval.remainingDefects,
            unsupportedMeasurements = eval.unverifiedMeasurements
        )
    }

    private fun meanLuma(bmp: Bitmap): Float {
        val w = bmp.width.coerceAtLeast(1)
        val h = bmp.height.coerceAtLeast(1)
        val stepX = (w / 24).coerceAtLeast(1)
        val stepY = (h / 24).coerceAtLeast(1)
        var sum = 0.0
        var count = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val c = bmp.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
                count++
                x += stepX
            }
            y += stepY
        }
        return if (count > 0) (sum / count).toFloat() else 0f
    }

    fun toThreeWayComparison(
        verification: ExportInspectionComparison,
        editedMeta: VideoTechnicalMetadata?,
        editedTemporal: LocalTemporalSummary?,
        usedOnnxSr: Boolean,
        usedMotionInterp: Boolean
    ): ThreeWayComparison {
        val improvements = mutableListOf<String>()
        val origT = verification.originalTemporal
        val enhT = verification.exportedTemporal
        if (origT != null && enhT != null) {
            if (enhT.avgNoiseEstimate < origT.avgNoiseEstimate - 0.15f) {
                improvements.add("Noise estimate reduced (${"%.2f".format(origT.avgNoiseEstimate)} → ${"%.2f".format(enhT.avgNoiseEstimate)})")
            }
            if (enhT.avgBlockiness < origT.avgBlockiness - 0.04f) {
                improvements.add("8×8 macroblock blockiness reduced (${"%.2f".format(origT.avgBlockiness)} → ${"%.2f".format(enhT.avgBlockiness)})")
            }
            if (enhT.avgSharpness > origT.avgSharpness + 0.8f) {
                improvements.add("Edge sharpness increased (${"%.1f".format(origT.avgSharpness)} → ${"%.1f".format(enhT.avgSharpness)})")
            }
            if (enhT.flickerEventCount < origT.flickerEventCount) {
                improvements.add("Flicker events reduced (${origT.flickerEventCount} → ${enhT.flickerEventCount})")
            }
        }
        improvements.addAll(verification.checksPassed)
        val unverified = buildList {
            if (!usedOnnxSr) add("Neural ONNX Super-Resolution was not used (no validated .onnx SR model enabled).")
            if (!usedMotionInterp) add("Frame interpolation was not run; output keeps source/conventional cadence.")
            add("No biometric face-embedding model (MobileFaceNet/ArcFace) is bundled; identity drift cannot be scored numerically offline.")
            add("Target upload score (${"%.1f".format(verification.scoreTarget)} / 10) cannot be certified by local CV checks alone — re-run multimodal analysis to score.")
            addAll(verification.unsupportedMeasurements)
        }.distinct()

        return ThreeWayComparison(
            originalMeta = verification.originalMeta,
            editedMeta = editedMeta,
            enhancedMeta = verification.exportedMeta,
            originalTemporal = verification.originalTemporal,
            editedTemporal = editedTemporal,
            enhancedTemporal = verification.exportedTemporal,
            originalAudio = verification.originalAudio,
            enhancedAudio = verification.exportedAudio,
            targetScore = verification.scoreTarget,
            audioSyncStatus = verification.audioSyncStatus,
            measuredImprovements = improvements,
            remainingDefects = verification.remainingDefects,
            unverifiedMeasurements = unverified
        )
    }
}
