package com.example.media

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.StatFs
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult as M3ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.example.domain.AnalysisReport
import com.example.domain.AudioAnalysisResult
import com.example.domain.DeviceEncoderCapabilities
import com.example.domain.EditPlan
import com.example.domain.ExportInspectionComparison
import com.example.domain.ExportResult
import com.example.domain.FpsPreset
import com.example.domain.LocalTemporalSummary
import com.example.domain.SamplingOption
import com.example.domain.VideoCodecOption
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.WeightedScoringEngine
import com.example.domain.formatTimecode
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

class VideoEditingEngine(private val context: Context) {

    /**
     * Queries real hardware & software video encoders on this Android device via MediaCodecList.
     */
    fun getDeviceEncoderCapabilities(): DeviceEncoderCapabilities {
        var h264 = false
        var h264W = 0
        var h264H = 0
        var h264_60 = false
        var hevc = false
        var hevcW = 0
        var hevcH = 0
        var hevc_60 = false

        runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (info in list.codecInfos) {
                if (!info.isEncoder) continue
                for (type in info.supportedTypes) {
                    val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull() ?: continue
                    val vCaps = caps.videoCapabilities ?: continue
                    val maxW = vCaps.supportedWidths.upper
                    val maxH = vCaps.supportedHeights.upper
                    val supports60 = runCatching { vCaps.areSizeAndRateSupported(1080, 1920, 60.0) || vCaps.areSizeAndRateSupported(1920, 1080, 60.0) }.getOrDefault(false)
                    if (type.equals(MimeTypes.VIDEO_H264, ignoreCase = true)) {
                        h264 = true
                        if (maxW * maxH > h264W * h264H) {
                            h264W = maxW
                            h264H = maxH
                        }
                        if (supports60) h264_60 = true
                    } else if (type.equals(MimeTypes.VIDEO_H265, ignoreCase = true)) {
                        hevc = true
                        if (maxW * maxH > hevcW * hevcH) {
                            hevcW = maxW
                            hevcH = maxH
                        }
                        if (supports60) hevc_60 = true
                    }
                }
            }
        }

        val summary = buildString {
            append(if (h264) "H.264 up to ${h264W}×${h264H}" + if (h264_60) " (60fps)" else " (30fps)" else "H.264 unavailable")
            append(" • ")
            append(if (hevc) "H.265 up to ${hevcW}×${hevcH}" + if (hevc_60) " (60fps)" else " (30fps)" else "H.265 unavailable")
        }
        return DeviceEncoderCapabilities(
            h264Supported = h264,
            h264MaxWidth = h264W,
            h264MaxHeight = h264H,
            h264Supports60Fps = h264_60,
            hevcSupported = hevc,
            hevcMaxWidth = hevcW,
            hevcMaxHeight = hevcH,
            hevcSupports60Fps = hevc_60,
            summary = summary
        )
    }

    /**
     * Checks whether enough free disk space is available for safe MP4 encoding.
     */
    fun hasSufficientStorage(estimatedMinBytes: Long = 32L * 1024L * 1024L): Boolean {
        return runCatching {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes >= estimatedMinBytes
        }.getOrDefault(true)
    }

    /**
     * Smart entry point: uses real AndroidX Media3 Transformer GPU/Audio pipeline whenever any
     * colour grade, text burn-in, multi-segment edit, speed, aspect ratio, scaling, FPS, codec,
     * bitrate, rotation, or audio DSP / music mix is configured; uses instant lossless MediaMuxer
     * copy ONLY when zero pixel/audio DSP transforms are requested.
     */
    @OptIn(UnstableApi::class)
    suspend fun exportEditedVideo(
        sourceUri: Uri,
        projectName: String,
        sourceMeta: VideoTechnicalMetadata?,
        sourceAudio: AudioAnalysisResult?,
        editPlan: EditPlan,
        onProgress: (String, Float?) -> Unit = { _, _ -> }
    ): Result<ExportResult> {
        val srcDurationMs = sourceMeta?.durationMs ?: 0L
        val (estW, estH) = ColorAndAudioMath.computeOutputDimensions(
            sourceMeta?.effectiveWidth ?: 1080,
            sourceMeta?.effectiveHeight ?: 1920,
            editPlan.exportSettings
        )
        val estFps = editPlan.exportSettings.fps.targetFps.takeIf { it > 0 }
            ?: (sourceMeta?.averageFps?.toInt() ?: 30)
        val requiredBytes = estimateRequiredExportBytes(
            durationMs = srcDurationMs.coerceAtLeast(1000L),
            width = estW,
            height = estH,
            fps = estFps,
            bitrateMbps = editPlan.exportSettings.bitrateMbps.takeIf { it > 0f },
            sourceSizeBytes = sourceMeta?.fileSizeBytes ?: 0L,
            includeIntermediatePass = false
        )
        if (!hasSufficientStorage(requiredBytes)) {
            val needMb = (requiredBytes / (1024L * 1024L)).coerceAtLeast(1L)
            return Result.failure(IllegalStateException("Insufficient storage space to export MP4 safely (need ~${needMb} MB free)."))
        }
        val useLossless = ColorAndAudioMath.canUseLosslessRemux(editPlan, srcDurationMs) &&
            !editPlan.audioConfig.silentExport &&
            editPlan.audioConfig.musicUriString == null

        return if (useLossless) {
            exportTrimmedMp4(sourceUri, projectName, editPlan) { msg -> onProgress(msg, null) }
        } else {
            exportWithMedia3(sourceUri, projectName, sourceMeta, sourceAudio, editPlan, onProgress)
        }
    }

    /**
     * Genuine AndroidX Media3 Transformer GPU & Audio export pipeline.
     * Burns OpenGL ES colour grading, sharpness, skin-tone protection, multi-layer timed text overlays,
     * multi-segment cuts/reordering/speed changes, aspect-ratio/resolution/FPS transforms,
     * real PCM audio DSP (volume, fades, 80Hz high-pass rumble filter, peak normalization, soft limiter),
     * silent export, and optional imported background music mixing directly into the exported MP4.
     */
    @OptIn(UnstableApi::class)
    suspend fun exportWithMedia3(
        sourceUri: Uri,
        projectName: String,
        sourceMeta: VideoTechnicalMetadata?,
        sourceAudio: AudioAnalysisResult?,
        editPlan: EditPlan,
        onProgress: (String, Float?) -> Unit = { _, _ -> }
    ): Result<ExportResult> {
        val exportDir = withContext(Dispatchers.IO) { File(context.cacheDir, "exports").apply { mkdirs() } }
        val safeName = projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "ruhi_noir_reel" }
        val outFile = File(exportDir, "${safeName}_pro_${System.currentTimeMillis()}.mp4")
        var succeeded = false

        return try {
            onProgress("Preparing Media3 GPU & audio pipeline...", 0.02f)

            val srcW = sourceMeta?.effectiveWidth ?: 1080
            val srcH = sourceMeta?.effectiveHeight ?: 1920
            val srcDurationMs = (sourceMeta?.durationMs ?: 0L).coerceAtLeast(100L)
            val effectiveSettings = editPlan.exportSettings.copy(
                rotationDegrees = if (editPlan.exportSettings.rotationDegrees != 0) editPlan.exportSettings.rotationDegrees else editPlan.rotationDegrees
            )

            val (targetW, targetH) = ColorAndAudioMath.computeOutputDimensions(srcW, srcH, effectiveSettings)
            val videoEffects = mutableListOf<Effect>()

            if (effectiveSettings.rotationDegrees != 0) {
                videoEffects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setRotationDegrees(effectiveSettings.rotationDegrees.toFloat())
                        .build()
                )
            }

            // Aspect ratio crop + resolution scaling (conventional resizing — not AI super-resolution)
            val needsScale = targetW != (sourceMeta?.effectiveWidth ?: targetW) ||
                targetH != (sourceMeta?.effectiveHeight ?: targetH)
            if (needsScale || effectiveSettings.aspectRatio != com.example.domain.AspectRatioPreset.ORIGINAL) {
                videoEffects.add(
                    Presentation.createForWidthAndHeight(targetW, targetH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
                )
            }

            // Target FPS conversion via Media3 FrameDropEffect (conventional frame conversion, not AI interpolation)
            val reqFps = effectiveSettings.fps.targetFps
            if (reqFps > 0) {
                val srcFps = sourceMeta?.averageFps?.toFloat() ?: reqFps.toFloat()
                if (reqFps < srcFps - 1f) {
                    videoEffects.add(FrameDropEffect.createSimpleFrameDropEffect(srcFps, reqFps.toFloat()))
                }
            }

            // Real OpenGL ES 2.0 colour grading, white balance, shadows/highlights, skin protection & sharpness
            val activeGrade = editPlan.colorGrade
            val hasColorGrade = !activeGrade.isIdentity()
            if (hasColorGrade) {
                videoEffects.add(ColorGradeGlEffect(activeGrade))
            }

            // Real Canvas-rendered timed multi-layer text overlay burn-in (instantiated per segment to prevent shared bitmap release)
            val activeTextLayers = editPlan.textLayers.filter { it.text.isNotBlank() }

            // Determine active timeline segments (supports multi-segment cut, join, reorder, speed)
            val rawSegments = editPlan.segments.filter { it.enabled && it.endMs > it.startMs }
            val segments = if (rawSegments.isNotEmpty()) {
                rawSegments
            } else {
                val s = editPlan.trimStartMs.coerceIn(0L, srcDurationMs)
                val e = (if (editPlan.trimEndMs > s) editPlan.trimEndMs else srcDurationMs).coerceIn(s + 100L, srcDurationMs)
                listOf(
                    com.example.domain.TimelineSegmentEdit(
                        startMs = s,
                        endMs = e,
                        speedFactor = editPlan.speedFactor.coerceIn(0.5f, 2f),
                        label = "Main"
                    )
                )
            }
            val expectedOutputMs = ColorAndAudioMath.computeTimelineOutputDurationMs(segments, srcDurationMs)

            // Build real audio processor chain for original audio track
            val audioCfg = editPlan.audioConfig.copy(
                silentExport = editPlan.audioConfig.silentExport || editPlan.muteAudio
            )
            val normGain = if (audioCfg.peakNormalize) {
                ColorAndAudioMath.computePeakNormalizationGain(sourceAudio?.peakDbfs)
            } else {
                1f
            }
            val needsOrigAudioDsp = audioCfg.requiresAudioProcessing() && !audioCfg.silentExport

            var timelineCursorMs = 0L
            val videoItems = segments.map { seg ->
                val safeSpeed = seg.speedFactor.coerceIn(0.5f, 2.0f)
                val segOutMs = ((seg.endMs - seg.startMs).coerceAtLeast(50L) / safeSpeed).toLong()
                val segOffsetMs = timelineCursorMs
                timelineCursorMs += segOutMs

                val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(seg.startMs.coerceAtLeast(0L))
                    .setEndPositionMs(seg.endMs.coerceAtLeast(seg.startMs + 50L))
                val mediaItem = MediaItem.Builder()
                    .setUri(sourceUri)
                    .setClippingConfiguration(clipBuilder.build())
                    .build()

                val segVideoEffects = mutableListOf<Effect>().apply {
                    addAll(videoEffects)
                    if (activeTextLayers.isNotEmpty()) {
                        val segLayers = activeTextLayers.mapNotNull { layer ->
                            val relStart = (layer.startMs - segOffsetMs).coerceAtLeast(0L)
                            val relEnd = if (layer.endMs > 0L) (layer.endMs - segOffsetMs) else segOutMs
                            if (relEnd <= 0L || relStart >= segOutMs) {
                                null
                            } else {
                                layer.copy(
                                    startMs = relStart,
                                    endMs = relEnd.coerceAtMost(segOutMs)
                                )
                            }
                        }
                        if (segLayers.isNotEmpty()) {
                            add(
                                OverlayEffect(
                                    listOf<androidx.media3.effect.TextureOverlay>(
                                        TextLayerBitmapOverlay(segLayers, targetW, targetH)
                                    )
                                )
                            )
                        }
                    }
                    if (abs(seg.speedFactor - 1f) > 0.01f) {
                        add(SpeedChangeEffect(safeSpeed))
                    }
                }
                val segAudioProcessors = if (needsOrigAudioDsp) {
                    listOf(RuhiAudioProcessor(audioCfg, segOutMs, normGain))
                } else {
                    emptyList()
                }

                EditedMediaItem.Builder(mediaItem)
                    .setRemoveAudio(audioCfg.silentExport || !audioCfg.preserveOriginalAudio)
                    .setEffects(Effects(segAudioProcessors, segVideoEffects))
                    .build()
            }

            val videoSequence = if (audioCfg.silentExport || !audioCfg.preserveOriginalAudio) {
                EditedMediaItemSequence.withVideoFrom(videoItems)
            } else {
                EditedMediaItemSequence.withAudioAndVideoFrom(videoItems)
            }

            val sequences = mutableListOf(videoSequence)
            val hasMusic = !audioCfg.silentExport && !audioCfg.musicUriString.isNullOrBlank()
            if (hasMusic) {
                val musicUri = Uri.parse(audioCfg.musicUriString)
                val musicStart = audioCfg.musicStartMs.coerceAtLeast(0L)
                val musicEnd = if (audioCfg.musicEndMs > musicStart) {
                    minOf(audioCfg.musicEndMs, musicStart + expectedOutputMs)
                } else {
                    musicStart + expectedOutputMs
                }
                val musicItem = MediaItem.Builder()
                    .setUri(musicUri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(musicStart)
                            .setEndPositionMs(musicEnd.coerceAtLeast(musicStart + 200L))
                            .build()
                    )
                    .build()
                val musicDspCfg = audioCfg.copy(
                    originalVolume = audioCfg.musicVolume,
                    peakNormalize = false,
                    highPassNoiseFilter = false
                )
                val musicEdited = EditedMediaItem.Builder(musicItem)
                    .setRemoveVideo(true)
                    .setEffects(Effects(listOf(RuhiAudioProcessor(musicDspCfg, expectedOutputMs)), emptyList()))
                    .build()
                sequences.add(EditedMediaItemSequence.withAudioFrom(listOf(musicEdited)))
            }

            val composition = Composition.Builder(sequences).build()

            val targetMime = if (effectiveSettings.videoCodec == VideoCodecOption.H265_HEVC) {
                MimeTypes.VIDEO_H265
            } else {
                MimeTypes.VIDEO_H264
            }

            val encSettingsBuilder = VideoEncoderSettings.Builder()
            if (effectiveSettings.bitrateMbps > 0f) {
                encSettingsBuilder.setBitrate((effectiveSettings.bitrateMbps * 1_000_000f).toInt().coerceAtLeast(1_000_000))
            }
            val encoderFactory = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(encSettingsBuilder.build())
                .setEnableFallback(true)
                .build()

            // Run Media3 Transformer strictly on Main Looper with REAL progress polling + cancellation
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Unit> { cont ->
                    var poller: kotlinx.coroutines.Job? = null
                    val transformer = Transformer.Builder(context)
                        .setVideoMimeType(targetMime)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(encoderFactory)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: M3ExportResult) {
                                poller?.cancel()
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: M3ExportResult,
                                exportException: ExportException
                            ) {
                                poller?.cancel()
                                if (cont.isActive) {
                                    cont.resumeWithException(
                                        IllegalStateException(
                                            "Media3 export error (${exportException.errorCodeName}): ${exportException.localizedMessage ?: "Unsupported encoder/effect configuration"}",
                                            exportException
                                        )
                                    )
                                }
                            }
                        })
                        .build()

                    val progressHolder = ProgressHolder()
                    poller = kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
                        while (isActive && cont.isActive) {
                            val state = runCatching { transformer.getProgress(progressHolder) }.getOrDefault(Transformer.PROGRESS_STATE_NOT_STARTED)
                            if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                                val pct = progressHolder.progress.coerceIn(0, 99)
                                onProgress("GPU rendering & encoding MP4 ($pct%)...", pct / 100f)
                            } else {
                                onProgress("Processing video/audio tracks via Media3...", null)
                            }
                            delay(180L)
                        }
                    }

                    cont.invokeOnCancellation {
                        poller?.cancel()
                        runCatching { transformer.cancel() }
                    }

                    runCatching {
                        transformer.start(composition, outFile.absolutePath)
                    }.onFailure { err ->
                        poller?.cancel()
                        if (cont.isActive) cont.resumeWithException(err)
                    }
                }
            }

            coroutineContext.ensureActive()
            onProgress("Verifying exported MP4 integrity...", 0.99f)
            val verified = verifyOutputFileMetadata(outFile)
            succeeded = true

            val modeLabel = buildList {
                add("Media3 GPU")
                if (hasColorGrade) add("Grade")
                if (activeTextLayers.isNotEmpty()) add("${activeTextLayers.size} Text")
                if (segments.size > 1) add("${segments.size} Cuts")
                if (hasMusic) add("Music Mix")
                if (audioCfg.silentExport) add("Silent")
            }.joinToString(" • ")

            val note = buildString {
                append("Verified MP4 (${verified.width}×${verified.height}, ${formatTimecode(verified.durationMs)}) via AndroidX Media3 Transformer.")
                if (hasColorGrade) append(" GPU colour grade burned in (${activeGrade.preset.title}).")
                if (activeTextLayers.isNotEmpty()) append(" ${activeTextLayers.size} timed text layer(s) burned in.")
                if (needsOrigAudioDsp) append(" Real PCM audio processing applied.")
                if (hasMusic) append(" Imported music track mixed.")
                if (audioCfg.silentExport) append(" Exported silently (no audio track).")
                if (needsScale || reqFps > 0) append(" Conventional scaling/FPS conversion (AI super-res/interpolation reserved for Phase 4).")
            }

            Result.success(
                ExportResult(
                    filePath = outFile.absolutePath,
                    fileName = outFile.name,
                    fileSizeBytes = outFile.length(),
                    durationMs = verified.durationMs,
                    width = verified.width,
                    height = verified.height,
                    hasAudio = verified.hasAudio,
                    exportMode = modeLabel,
                    verificationNote = note,
                    fps = verified.fps,
                    bitrateBps = verified.bitrateBps,
                    videoCodec = verified.videoCodec,
                    burnedInColorGrade = hasColorGrade,
                    burnedInTextCount = activeTextLayers.size,
                    audioProcessed = needsOrigAudioDsp || audioCfg.silentExport,
                    hasMixedMusic = hasMusic
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (!succeeded) {
                runCatching { if (outFile.exists()) outFile.delete() }
            }
        }
    }

    /**
     * Reopens the ACTUAL exported MP4 using the Phase 2 inspection engine to verify
     * integrity, duration, orientation, frame rate, resolution, audio levels, black/frozen frames,
     * and visual quality delta against the original source video. Never fabricates AI scores.
     */
    suspend fun verifyExportedMp4WithPhase2(
        exportedFilePath: String,
        originalMeta: VideoTechnicalMetadata,
        originalTemporal: LocalTemporalSummary?,
        originalAudio: AudioAnalysisResult?,
        scoreTarget: Double,
        inspector: VideoInspectionEngine,
        onProgress: (String) -> Unit = {}
    ): Result<ExportInspectionComparison> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(exportedFilePath)
            if (!file.exists() || file.length() == 0L) {
                throw IllegalStateException("Exported MP4 file is missing or empty.")
            }
            val uri = Uri.fromFile(file)
            onProgress("Inspecting exported MP4 metadata...")
            val expMeta = inspector.extractMetadata(uri, file.name, file.length())

            onProgress("Running Phase 2 frame check on exported MP4...")
            val extraction = inspector.decodeAndInspectFramesSequentially(
                uri = uri,
                metadata = expMeta,
                projectId = "verify_${file.nameWithoutExtension}",
                samplingOption = SamplingOption.FPS_2,
                inspectAllFrames = false,
                maxSavedThumbnails = 6
            )
            val expTemporal = extraction.temporalSummary
            val expMetaChecked = extraction.updatedMetadata

            onProgress("Checking exported audio integrity...")
            val expAudio = inspector.analyzeAudio(uri, expMetaChecked.durationMs, expMetaChecked.hasAudio)

            val checksPassed = mutableListOf<String>()
            val defects = mutableListOf<String>()

            val integrityOk = expMetaChecked.durationMs > 0L && expMetaChecked.effectiveWidth > 0 && expMetaChecked.effectiveHeight > 0
            if (integrityOk) checksPassed.add("Valid playable MP4 (${expMetaChecked.effectiveWidth}×${expMetaChecked.effectiveHeight}, ${formatTimecode(expMetaChecked.durationMs)})")
            else defects.add("Exported MP4 failed basic decode integrity check.")

            if (expMetaChecked.measuredBlackFrames == 0) checksPassed.add("No black frames detected in sampled export")
            else defects.add("${expMetaChecked.measuredBlackFrames} black frame(s) detected in exported MP4")

            if ((expTemporal?.frozenSegmentsCount ?: 0) == 0) checksPassed.add("No extended frozen segments detected")
            else defects.add("${expTemporal?.frozenSegmentsCount} frozen segment(s) remain in exported MP4")

            if ((expTemporal?.flickerEventCount ?: 0) == 0) checksPassed.add("No temporal luminance flicker spikes detected")
            else defects.add("${expTemporal?.flickerEventCount} flicker spike(s) detected")

            val audioSyncStatus = when {
                !expMetaChecked.hasAudio -> "Silent export (no audio track)"
                expAudio.durationMs > 0L && abs(expAudio.durationMs - expMetaChecked.durationMs) <= 250L -> {
                    checksPassed.add("Audio/video track duration aligned within 250ms")
                    "Aligned (Δ ${abs(expAudio.durationMs - expMetaChecked.durationMs)}ms)"
                }
                else -> {
                    defects.add("Audio/video duration delta exceeds 250ms (${abs(expAudio.durationMs - expMetaChecked.durationMs)}ms)")
                    "Duration drift (Δ ${abs(expAudio.durationMs - expMetaChecked.durationMs)}ms)"
                }
            }

            if (expAudio.hasAudio && (expAudio.clippingPct ?: 0.0) <= 0.1) {
                checksPassed.add("Audio peaks clean (clipping ${"%.2f".format(expAudio.clippingPct ?: 0.0)}%)")
            } else if (expAudio.hasAudio) {
                defects.add("Exported audio shows ${"%.2f".format(expAudio.clippingPct ?: 0.0)}% clipped samples")
            }

            val unsupported = listOf(
                "Local post-export check does not re-run Gemini cloud scoring automatically (avoids extra API cost).",
                "Target ${"%.1f".format(scoreTarget)}/10 requires user-triggered Phase 2 AI re-analysis on the exported MP4.",
                "Lip-sync alignment and face-embedding identity % are not verified locally."
            )

            ExportInspectionComparison(
                exportedFilePath = exportedFilePath,
                integrityVerified = integrityOk,
                originalMeta = originalMeta,
                exportedMeta = expMetaChecked,
                originalTemporal = originalTemporal,
                exportedTemporal = expTemporal,
                originalAudio = originalAudio,
                exportedAudio = expAudio,
                scoreTarget = scoreTarget,
                audioSyncStatus = audioSyncStatus,
                checksPassed = checksPassed,
                remainingDefects = defects,
                unsupportedMeasurements = unsupported
            )
        }
    }

    private data class VerifiedBasicMeta(
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val hasAudio: Boolean,
        val fps: Double?,
        val bitrateBps: Long?,
        val videoCodec: String?
    )

    private fun verifyOutputFileMetadata(outFile: File): VerifiedBasicMeta {
        if (!outFile.exists() || outFile.length() == 0L) {
            throw IllegalStateException("Export failed: output MP4 file is empty.")
        }
        val verifier = MediaMetadataRetriever()
        val dur: Long
        val w: Int
        val h: Int
        val hasAudio: Boolean
        val bitrate: Long?
        try {
            verifier.setDataSource(outFile.absolutePath)
            dur = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val rawW = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                w = rawH
                h = rawW
            } else {
                w = rawW
                h = rawH
            }
            hasAudio = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            bitrate = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
        } finally {
            runCatching { verifier.release() }
        }
        if (dur <= 0L || w <= 0 || h <= 0) {
            throw IllegalStateException("Exported MP4 failed decode verification.")
        }

        var fps: Double? = null
        var codec: String? = null
        val ext = MediaExtractor()
        try {
            ext.setDataSource(outFile.absolutePath)
            for (i in 0 until ext.trackCount) {
                val fmt = ext.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    codec = mime
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        fps = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull()
                            ?: runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull()
                    }
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { ext.release() }
        }

        return VerifiedBasicMeta(dur, w, h, hasAudio, fps, bitrate, codec)
    }

    /**
     * Lossless MP4 trim/remux export using Android MediaExtractor + MediaMuxer.
     * Used ONLY when zero colour/text/audio-DSP/scaling/speed/multi-segment edits are requested.
     */
    suspend fun exportTrimmedMp4(
        sourceUri: Uri,
        projectName: String,
        editPlan: EditPlan,
        onProgress: (String) -> Unit = {}
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeName = projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "ruhi_noir_reel" }
        val outFile = File(exportDir, "${safeName}_edited_${System.currentTimeMillis()}.mp4")
        var succeeded = false
        var actualStartMs = editPlan.trimStartMs.coerceAtLeast(0L)

        try {
            onProgress("Opening source stream...")
            val extractor = MediaExtractor()
            var muxer: MediaMuxer? = null
            var muxerStarted = false
            try {
                extractor.setDataSource(context, sourceUri, null)
                val trackCount = extractor.trackCount
                val indexMap = mutableMapOf<Int, Int>()
                var videoSrcTrack = -1
                var bufferSize = 256 * 1024
                val rotationHint = editPlan.rotationDegrees

                muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

                val metaRet = MediaMetadataRetriever()
                val sourceRotation = try {
                    metaRet.setDataSource(context, sourceUri)
                    metaRet.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } finally {
                    runCatching { metaRet.release() }
                }
                muxer.setOrientationHint(((sourceRotation + rotationHint) % 360 + 360) % 360)

                for (i in 0 until trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    val isVideo = mime.startsWith("video/") && videoSrcTrack == -1
                    val isAudio = mime.startsWith("audio/") &&
                        !editPlan.muteAudio &&
                        !editPlan.audioConfig.silentExport &&
                        editPlan.audioConfig.preserveOriginalAudio
                    if (isVideo || isAudio) {
                        if (isVideo) videoSrcTrack = i
                        extractor.selectTrack(i)
                        val dstTrack = muxer.addTrack(format)
                        indexMap[i] = dstTrack
                        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                            val maxIn = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                            if (maxIn > bufferSize) bufferSize = maxIn
                        }
                    }
                }

                if (indexMap.isEmpty()) {
                    throw IllegalStateException("No compatible video/audio tracks found for MP4 muxing.")
                }

                val startUs = (editPlan.trimStartMs.coerceAtLeast(0L)) * 1000L
                val endUs = if (editPlan.trimEndMs > editPlan.trimStartMs) editPlan.trimEndMs * 1000L else Long.MAX_VALUE
                val expectedSpanUs = (if (endUs != Long.MAX_VALUE) endUs - startUs else 0L).coerceAtLeast(1L)

                onProgress("Muxing lossless MP4 (0%)...")
                muxer.start()
                muxerStarted = true
                if (startUs > 0L) {
                    extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }

                var dstBuf = ByteBuffer.allocate(bufferSize.coerceAtLeast(256 * 1024))
                val info = MediaCodec.BufferInfo()
                var basePtsUs = -1L
                var lastPctReported = -1

                while (true) {
                    coroutineContext.ensureActive()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val sampleSize = extractor.sampleSize
                        if (sampleSize < 0) break
                        if (sampleSize > dstBuf.capacity()) {
                            dstBuf = ByteBuffer.allocate((sampleSize * 1.25).toInt().coerceAtLeast(bufferSize))
                        }
                    }

                    dstBuf.clear()
                    info.offset = 0
                    info.size = extractor.readSampleData(dstBuf, 0)
                    if (info.size < 0) break

                    val sampleTime = extractor.sampleTime
                    if (endUs != Long.MAX_VALUE && sampleTime > endUs) {
                        break
                    }

                    val srcTrack = extractor.sampleTrackIndex
                    val dstTrack = indexMap[srcTrack]
                    val sampleFlags = extractor.sampleFlags
                    val isSync = (sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0

                    if (basePtsUs == -1L) {
                        val readyToStart = startUs == 0L ||
                            videoSrcTrack == -1 ||
                            (srcTrack == videoSrcTrack && isSync)
                        if (!readyToStart) {
                            extractor.advance()
                            continue
                        }
                        basePtsUs = sampleTime
                        actualStartMs = (sampleTime / 1000L).coerceAtLeast(0L)
                    }

                    if (dstTrack != null) {
                        info.presentationTimeUs = (sampleTime - basePtsUs).coerceAtLeast(0L)
                        info.flags = if (isSync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        muxer.writeSampleData(dstTrack, dstBuf, info)
                    }

                    if (endUs != Long.MAX_VALUE) {
                        val pct = (((sampleTime - basePtsUs).coerceAtLeast(0L) * 100L) / expectedSpanUs).toInt().coerceIn(0, 99)
                        if (pct >= lastPctReported + 5) {
                            lastPctReported = pct
                            onProgress("Muxing lossless MP4 ($pct%)...")
                        }
                    }

                    extractor.advance()
                }
                if (muxerStarted) {
                    muxer.stop()
                    muxerStarted = false
                }
                muxer.release()
                muxer = null
            } finally {
                if (muxerStarted) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
                runCatching { extractor.release() }
            }

            onProgress("Verifying exported MP4...")
            val verified = verifyOutputFileMetadata(outFile)
            val note = buildString {
                append("Verified playable MP4 (${verified.width}×${verified.height}, ${formatTimecode(verified.durationMs)}, lossless MediaMuxer copy).")
                if (editPlan.trimStartMs > 0L && abs(actualStartMs - editPlan.trimStartMs) > 250L) {
                    append(" Keyframe-aligned start at ${formatTimecode(actualStartMs)}.")
                }
            }

            succeeded = true
            Result.success(
                ExportResult(
                    filePath = outFile.absolutePath,
                    fileName = outFile.name,
                    fileSizeBytes = outFile.length(),
                    durationMs = verified.durationMs,
                    width = verified.width,
                    height = verified.height,
                    hasAudio = verified.hasAudio,
                    exportMode = "Lossless MP4 Remux / Trim",
                    verificationNote = note,
                    fps = verified.fps,
                    bitrateBps = verified.bitrateBps,
                    videoCodec = verified.videoCodec
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (!succeeded) {
                runCatching { if (outFile.exists()) outFile.delete() }
            }
        }
    }

    suspend fun exportReportJson(report: AnalysisReport): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val file = File(exportDir, "ruhi_noir_report_${report.projectId.take(8)}.json")
            file.writeText(WeightedScoringEngine.reportToJson(report))
            file
        }
    }

    suspend fun exportReportPdf(report: AnalysisReport): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val file = File(exportDir, "ruhi_noir_report_${report.projectId.take(8)}.pdf")
            val doc = PdfDocument()
            try {
                val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
                var page = doc.startPage(pageInfo)
                var canvas = page.canvas

                val titlePaint = Paint().apply { textSize = 18f; isFakeBoldText = true; color = android.graphics.Color.BLACK }
                val headPaint = Paint().apply { textSize = 12f; isFakeBoldText = true; color = android.graphics.Color.DKGRAY }
                val bodyPaint = Paint().apply { textSize = 10f; color = android.graphics.Color.BLACK }
                var y = 44f

                fun newPageIfNeeded(needed: Float = 24f) {
                    if (y + needed > 800f) {
                        doc.finishPage(page)
                        val info = PdfDocument.PageInfo.Builder(595, 842, doc.pages.size + 1).create()
                        page = doc.startPage(info)
                        canvas = page.canvas
                        y = 44f
                    }
                }

                fun drawWrapped(text: String, paint: Paint, maxWidth: Float = 510f, lineHeight: Float = 14f) {
                    text.split('\n').forEach { paragraph ->
                        if (paragraph.isBlank()) {
                            y += lineHeight * 0.5f
                            return@forEach
                        }
                        val words = paragraph.trim().split(Regex("\\s+"))
                        var line = ""
                        for (w in words) {
                            val candidate = if (line.isEmpty()) w else "$line $w"
                            if (paint.measureText(candidate) > maxWidth && line.isNotEmpty()) {
                                newPageIfNeeded(lineHeight)
                                canvas.drawText(line, 40f, y, paint)
                                y += lineHeight
                                line = w
                            } else {
                                line = candidate
                            }
                        }
                        if (line.isNotEmpty()) {
                            newPageIfNeeded(lineHeight)
                            canvas.drawText(line, 40f, y, paint)
                            y += lineHeight
                        }
                    }
                }

                canvas.drawText("RUHI NOIR — REEL INTELLIGENCE PRO", 40f, y, titlePaint)
                y += 22f
                drawWrapped("File: ${report.metadata.displayName}  |  Mode: ${report.analysisMode.title}  |  Model: ${report.modelUsed}", bodyPaint)
                drawWrapped("Score: ${"%.2f".format(report.overallWeightedScore)} / 10  |  Verdict: ${report.verdict.label}", headPaint)
                drawWrapped("Resolution: ${report.metadata.effectiveWidth}×${report.metadata.effectiveHeight} (${report.metadata.displayAspectRatio})  |  Duration: ${formatTimecode(report.metadata.durationMs)}  |  FPS: ${report.metadata.averageFps?.let { "%.2f".format(it) } ?: "N/A"}", bodyPaint)
                y += 10f

                drawWrapped("Executive Summary", headPaint)
                drawWrapped(report.executiveSummary, bodyPaint)
                y += 8f

                drawWrapped("Category Scores", headPaint)
                report.categoryScores.forEach { cat ->
                    val sTxt = cat.score?.let { "%.1f / 10".format(it) } ?: "N/A"
                    drawWrapped("${cat.label} (${"%.0f".format(cat.weightPercent)}%): $sTxt — ${cat.confidence}", bodyPaint)
                }
                y += 8f

                if (report.issues.isNotEmpty()) {
                    drawWrapped("Timestamped Issues (${report.issues.size})", headPaint)
                    report.issues.forEach { iss ->
                        drawWrapped("[${iss.severity.label}] ${formatTimecode(iss.startMs)}–${formatTimecode(iss.endMs)} • ${iss.category}: ${iss.description} | Fix: ${iss.recommendedSolution}", bodyPaint)
                    }
                    y += 8f
                }

                drawWrapped("Detailed Report", headPaint)
                drawWrapped(report.detailedReport, bodyPaint)

                doc.finishPage(page)
                FileOutputStream(file).use { doc.writeTo(it) }
                file
            } finally {
                runCatching { doc.close() }
            }
        }
    }

    companion object {
        /**
         * Estimates safe free storage required for MP4 encoding (including container/audio overhead,
         * resolution/FPS bitrate scaling, and optional intermediate video pass headroom).
         */
        fun estimateRequiredExportBytes(
            durationMs: Long,
            width: Int,
            height: Int,
            fps: Int,
            bitrateMbps: Float? = null,
            sourceSizeBytes: Long = 0L,
            includeIntermediatePass: Boolean = false
        ): Long {
            val safeSec = (durationMs.coerceAtLeast(1000L) / 1000.0)
            val pixels = width.coerceAtLeast(320).toLong() * height.coerceAtLeast(240).toLong()
            val safeFps = fps.coerceIn(15, 120)
            val effectiveMbps = if (bitrateMbps != null && bitrateMbps > 0f) {
                bitrateMbps.toDouble()
            } else {
                val baseMbps = when {
                    pixels >= 3840L * 2160L * 0.75 -> 38.0
                    pixels >= 2560L * 1440L * 0.75 -> 22.0
                    pixels >= 1920L * 1080L * 0.75 -> 12.0
                    else -> 6.0
                }
                if (safeFps >= 50) baseMbps * 1.35 else baseMbps
            }
            val rawVideoBytes = (effectiveMbps * 1_000_000.0 / 8.0) * safeSec
            val audioBytes = (192_000.0 / 8.0) * safeSec
            val baseEstimate = ((rawVideoBytes + audioBytes) * 1.35).toLong()
            val multiplier = if (includeIntermediatePass) 2L else 1L
            val withPass = (baseEstimate * multiplier).coerceAtLeast(sourceSizeBytes.coerceAtLeast(0L))
            return withPass.coerceAtLeast(32L * 1024L * 1024L)
        }
    }
}
