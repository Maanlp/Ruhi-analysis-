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
import androidx.media3.common.audio.SonicAudioProcessor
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
import com.example.domain.AudioPolicy
import com.example.domain.DeviceEncoderCapabilities
import com.example.domain.EditPlan
import com.example.domain.ExportInspectionComparison
import com.example.domain.ExportResult
import com.example.domain.FpsPreset
import com.example.domain.LocalTemporalSummary
import com.example.domain.RenderPlanResolver
import com.example.domain.ResolvedRenderPlan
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
        val plan = RenderPlanResolver.resolve(editPlan, sourceMeta)
        if (!plan.isValid) {
            return Result.failure(IllegalStateException(plan.validationErrors.joinToString(" ")))
        }
        val estFps = plan.requestedFps.takeIf { it > 0 }
            ?: (sourceMeta?.averageFps?.toInt() ?: 30)
        val requiredBytes = estimateRequiredExportBytes(
            durationMs = plan.outputDurationMs.coerceAtLeast(1000L),
            width = plan.outputWidth,
            height = plan.outputHeight,
            fps = estFps,
            bitrateMbps = plan.requestedBitrateMbps.takeIf { it > 0f },
            sourceSizeBytes = sourceMeta?.fileSizeBytes ?: 0L,
            includeIntermediatePass = false
        )
        if (!hasSufficientStorage(requiredBytes)) {
            val needMb = (requiredBytes / (1024L * 1024L)).coerceAtLeast(1L)
            return Result.failure(IllegalStateException("Insufficient storage space to export MP4 safely (need ~${needMb} MB free)."))
        }

        return if (plan.canUseLosslessRemux) {
            exportTrimmedMp4(sourceUri, projectName, editPlan, plan) { msg -> onProgress(msg, null) }
        } else {
            exportWithMedia3(sourceUri, projectName, sourceMeta, sourceAudio, editPlan, plan, onProgress)
        }
    }

    /**
     * Genuine AndroidX Media3 Transformer GPU & Audio export pipeline driven strictly by [ResolvedRenderPlan].
     */
    @OptIn(UnstableApi::class)
    suspend fun exportWithMedia3(
        sourceUri: Uri,
        projectName: String,
        sourceMeta: VideoTechnicalMetadata?,
        sourceAudio: AudioAnalysisResult?,
        editPlan: EditPlan,
        resolvedPlan: ResolvedRenderPlan? = null,
        onProgress: (String, Float?) -> Unit = { _, _ -> }
    ): Result<ExportResult> {
        val plan = resolvedPlan ?: RenderPlanResolver.resolve(editPlan, sourceMeta)
        if (!plan.isValid) {
            return Result.failure(IllegalStateException(plan.validationErrors.joinToString(" ")))
        }
        val exportDir = withContext(Dispatchers.IO) { File(context.cacheDir, "exports").apply { mkdirs() } }
        val safeName = projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "ruhi_noir_reel" }
        val outFile = File(exportDir, "${safeName}_pro_${System.currentTimeMillis()}.mp4")
        var succeeded = false

        return try {
            onProgress("Preparing Media3 GPU & audio pipeline...", 0.02f)

            val targetW = plan.outputWidth
            val targetH = plan.outputHeight
            val videoEffects = mutableListOf<Effect>()

            if (plan.requestedRotationDegrees != 0) {
                videoEffects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setRotationDegrees(plan.requestedRotationDegrees.toFloat())
                        .build()
                )
            }

            // Aspect ratio crop + resolution scaling (conventional resizing — not AI super-resolution)
            val srcEffW = sourceMeta?.effectiveWidth ?: targetW
            val srcEffH = sourceMeta?.effectiveHeight ?: targetH
            val needsScale = targetW != srcEffW || targetH != srcEffH
            if (needsScale || plan.aspectRatio != com.example.domain.AspectRatioPreset.ORIGINAL) {
                videoEffects.add(
                    Presentation.createForWidthAndHeight(targetW, targetH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
                )
            }

            // Target FPS conversion via Media3 FrameDropEffect (conventional regular frame-drop cadence)
            if (plan.fpsWillDropFrames) {
                val srcFps = sourceMeta?.averageFps?.toFloat() ?: plan.requestedFps.toFloat()
                videoEffects.add(FrameDropEffect.createSimpleFrameDropEffect(srcFps, plan.requestedFps.toFloat()))
            }

            // Real OpenGL ES 2.0 colour grading, white balance, shadows/highlights, skin protection & sharpness
            if (plan.hasColorGrade) {
                videoEffects.add(ColorGradeGlEffect(plan.colorGrade))
            }

            // Real Canvas-rendered timed multi-layer text overlay burn-in (output timeline positions)
            val activeTextLayers = plan.textLayers.map { it.layer }
            if (activeTextLayers.isNotEmpty()) {
                videoEffects.add(
                    OverlayEffect(
                        listOf<androidx.media3.effect.TextureOverlay>(TextLayerBitmapOverlay(activeTextLayers, targetW, targetH))
                    )
                )
            }

            val expectedOutputMs = plan.outputDurationMs
            val includeOrigAudio = plan.audioPolicy == AudioPolicy.ORIGINAL_ONLY ||
                plan.audioPolicy == AudioPolicy.ORIGINAL_PLUS_MUSIC
            val hasMusic = plan.audioPolicy == AudioPolicy.MUSIC_ONLY ||
                plan.audioPolicy == AudioPolicy.ORIGINAL_PLUS_MUSIC

            val normGain = if (includeOrigAudio && plan.peakNormalize) {
                ColorAndAudioMath.computePeakNormalizationGain(sourceAudio?.peakDbfs)
            } else {
                1f
            }
            val origAudioCfg = editPlan.audioConfig.copy(
                silentExport = !includeOrigAudio,
                originalVolume = (plan.originalVolume * plan.mixHeadroomGain).coerceIn(0f, 2.5f),
                fadeInMs = plan.fadeInMs,
                fadeOutMs = plan.fadeOutMs,
                peakNormalize = plan.peakNormalize,
                preventClipping = plan.preventClipping,
                highPassNoiseFilter = plan.highPassNoiseFilter
            )
            val needsOrigAudioDsp = includeOrigAudio && (
                origAudioCfg.requiresAudioProcessing() ||
                    abs(plan.audioGainDb) > 0.05f ||
                    plan.mixHeadroomGain < 0.99f
                )

            val videoItems = plan.segments.map { seg ->
                val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(seg.sourceStartMs.coerceAtLeast(0L))
                    .setEndPositionMs(seg.sourceEndMs.coerceAtLeast(seg.sourceStartMs + 50L))
                val mediaItem = MediaItem.Builder()
                    .setUri(sourceUri)
                    .setClippingConfiguration(clipBuilder.build())
                    .build()

                val speedChanged = abs(seg.speedFactor - 1f) > 0.01f
                val segVideoEffects = mutableListOf<Effect>().apply {
                    addAll(videoEffects)
                    if (speedChanged) {
                        @Suppress("DEPRECATION")
                        add(SpeedChangeEffect(seg.speedFactor.coerceIn(0.5f, 2.0f)))
                    }
                }
                val segAudioProcessors = mutableListOf<AudioProcessor>()
                if (includeOrigAudio) {
                    if (speedChanged) {
                        // Pitch-preserving audio speed synced strictly with video segment speedFactor
                        segAudioProcessors.add(
                            SonicAudioProcessor().apply {
                                setSpeed(seg.speedFactor.coerceIn(0.5f, 2.0f))
                                setPitch(1.0f)
                            }
                        )
                    }
                    if (needsOrigAudioDsp) {
                        // Global output-timeline fade offset prevents fades from restarting per segment
                        segAudioProcessors.add(
                            RuhiAudioProcessor(
                                config = origAudioCfg,
                                totalDurationMs = expectedOutputMs,
                                normalizeGain = normGain,
                                globalStartOffsetMs = seg.outStartMs
                            )
                        )
                    }
                }

                EditedMediaItem.Builder(mediaItem)
                    .setRemoveAudio(!includeOrigAudio)
                    .setEffects(Effects(segAudioProcessors, segVideoEffects))
                    .build()
            }

            val videoSequence = if (includeOrigAudio) {
                EditedMediaItemSequence.withAudioAndVideoFrom(videoItems)
            } else {
                EditedMediaItemSequence.withVideoFrom(videoItems)
            }

            val sequences = mutableListOf(videoSequence)
            if (hasMusic && !plan.musicUriString.isNullOrBlank()) {
                val musicUri = Uri.parse(plan.musicUriString)
                val musicItem = MediaItem.Builder()
                    .setUri(musicUri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(plan.musicSourceStartMs)
                            .setEndPositionMs(plan.musicSourceEndMs.coerceAtLeast(plan.musicSourceStartMs + 200L))
                            .build()
                    )
                    .build()
                val musicDspCfg = editPlan.audioConfig.copy(
                    silentExport = false,
                    originalVolume = (plan.musicVolume * plan.mixHeadroomGain).coerceIn(0f, 2.5f),
                    fadeInMs = plan.fadeInMs,
                    fadeOutMs = plan.fadeOutMs,
                    peakNormalize = false,
                    preventClipping = plan.preventClipping,
                    highPassNoiseFilter = false
                )
                val musicEdited = EditedMediaItem.Builder(musicItem)
                    .setRemoveVideo(true)
                    .setEffects(
                        Effects(
                            listOf(
                                RuhiAudioProcessor(
                                    config = musicDspCfg,
                                    totalDurationMs = expectedOutputMs,
                                    normalizeGain = 1f,
                                    globalStartOffsetMs = 0L
                                )
                            ),
                            emptyList()
                        )
                    )
                    .build()
                sequences.add(EditedMediaItemSequence.withAudioFrom(listOf(musicEdited)))
            }

            val composition = Composition.Builder(sequences).build()

            val targetMime = if (plan.requestedCodec == VideoCodecOption.H265_HEVC) {
                MimeTypes.VIDEO_H265
            } else {
                MimeTypes.VIDEO_H264
            }

            val encSettingsBuilder = VideoEncoderSettings.Builder()
            if (plan.requestedBitrateMbps > 0f) {
                encSettingsBuilder.setBitrate((plan.requestedBitrateMbps * 1_000_000f).toInt().coerceAtLeast(1_000_000))
            }
            val encoderFactory = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(encSettingsBuilder.build())
                .setEnableFallback(true)
                .build()

            // Run Media3 Transformer strictly on Main Looper with REAL progress polling + cancellation
            val m3Result: M3ExportResult = withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<M3ExportResult> { cont ->
                    val transformer = Transformer.Builder(context)
                        .setVideoMimeType(targetMime)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(encoderFactory)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: M3ExportResult) {
                                if (cont.isActive) cont.resume(exportResult)
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: M3ExportResult,
                                exportException: ExportException
                            ) {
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
                    val poller = kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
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
                        poller.cancel()
                        runCatching { transformer.cancel() }
                    }

                    runCatching {
                        transformer.start(composition, outFile.absolutePath)
                    }.onFailure { err ->
                        poller.cancel()
                        if (cont.isActive) cont.resumeWithException(err)
                    }
                }
            }

            coroutineContext.ensureActive()
            onProgress("Verifying exported MP4 integrity...", 0.99f)
            val verified = verifyOutputFileMetadata(outFile)
            succeeded = true

            val codecFallbackNote = if (verified.videoCodec != null && !verified.videoCodec.equals(targetMime, ignoreCase = true)) {
                "Encoder fallback used: requested $targetMime, produced ${verified.videoCodec} (${m3Result.videoEncoderName ?: "device encoder"})."
            } else null

            val modeLabel = buildList {
                add("Media3 GPU")
                if (plan.hasColorGrade) add("Grade")
                if (activeTextLayers.isNotEmpty()) add("${activeTextLayers.size} Text")
                if (plan.segments.size > 1) add("${plan.segments.size} Cuts")
                when (plan.audioPolicy) {
                    AudioPolicy.SILENT -> add("Silent")
                    AudioPolicy.MUSIC_ONLY -> add("Music Only")
                    AudioPolicy.ORIGINAL_PLUS_MUSIC -> add("Music Mix")
                    AudioPolicy.ORIGINAL_ONLY -> Unit
                }
            }.joinToString(" • ")

            val note = buildString {
                append("Verified MP4 (${verified.width}×${verified.height}, ${formatTimecode(verified.durationMs)}) via AndroidX Media3 Transformer.")
                append(" Audio: ${plan.audioPolicy.label}.")
                if (plan.hasColorGrade) append(" GPU colour grade burned in (${plan.colorGrade.preset.title}).")
                if (activeTextLayers.isNotEmpty()) append(" ${activeTextLayers.size} timed text layer(s) burned in.")
                if (needsOrigAudioDsp) append(" Real PCM audio processing applied (global output-timeline fades).")
                if (plan.audioPolicy == AudioPolicy.ORIGINAL_PLUS_MUSIC && plan.preventClipping) {
                    append(" Mix headroom (${"%.0f".format(plan.mixHeadroomGain * 100)}%) + per-stem soft limiter applied (no post-mix mastering limiter inside Media3).")
                }
                plan.scalingDisclosure?.let { append(" $it") }
                plan.fpsDisclosure?.let { append(" $it") }
                codecFallbackNote?.let { append(" $it") }
                if (plan.warnings.isNotEmpty()) append(" Warnings: ${plan.warnings.joinToString(" ")}")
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
                    burnedInColorGrade = plan.hasColorGrade,
                    burnedInTextCount = activeTextLayers.size,
                    audioProcessed = needsOrigAudioDsp || !includeOrigAudio,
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
        resolvedPlan: ResolvedRenderPlan? = null,
        onProgress: (String) -> Unit = {}
    ): Result<ExportInspectionComparison> = runCatching {
        ExportVerificationEngine.verifyExportedFile(
            exportedFilePath = exportedFilePath,
            plan = resolvedPlan,
            originalMeta = originalMeta,
            originalTemporal = originalTemporal,
            originalAudio = originalAudio,
            scoreTarget = scoreTarget,
            inspector = inspector,
            onProgress = onProgress
        )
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
        resolvedPlan: ResolvedRenderPlan? = null,
        onProgress: (String) -> Unit = {}
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeName = projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "ruhi_noir_reel" }
        val outFile = File(exportDir, "${safeName}_edited_${System.currentTimeMillis()}.mp4")
        var succeeded = false
        val firstSeg = resolvedPlan?.segments?.firstOrNull()
        val reqStartMs = firstSeg?.sourceStartMs ?: editPlan.trimStartMs.coerceAtLeast(0L)
        val reqEndMs = firstSeg?.sourceEndMs ?: editPlan.trimEndMs
        val keepAudio = if (resolvedPlan != null) {
            resolvedPlan.audioPolicy == AudioPolicy.ORIGINAL_ONLY || resolvedPlan.audioPolicy == AudioPolicy.ORIGINAL_PLUS_MUSIC
        } else {
            !editPlan.muteAudio && !editPlan.audioConfig.silentExport && editPlan.audioConfig.preserveOriginalAudio
        }
        var actualStartMs = reqStartMs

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
                val rotationHint = resolvedPlan?.requestedRotationDegrees ?: editPlan.rotationDegrees

                muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

                val metaRet = MediaMetadataRetriever()
                val sourceRotation = try {
                    metaRet.setDataSource(context, sourceUri)
                    metaRet.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } finally {
                    runCatching { metaRet.release() }
                }
                muxer.setOrientationHint((sourceRotation + rotationHint) % 360)

                for (i in 0 until trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    val isVideo = mime.startsWith("video/") && videoSrcTrack == -1
                    val isAudio = mime.startsWith("audio/") && keepAudio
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

                val startUs = reqStartMs * 1000L
                val endUs = if (reqEndMs > reqStartMs) reqEndMs * 1000L else Long.MAX_VALUE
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
            val sections = buildPdfReportLines(report)
            val doc = PdfDocument()
            try {
                var pageNumber = 1
                var page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
                var canvas = page.canvas

                val titlePaint = Paint().apply { textSize = 18f; isFakeBoldText = true; color = android.graphics.Color.BLACK }
                val headPaint = Paint().apply { textSize = 12f; isFakeBoldText = true; color = android.graphics.Color.DKGRAY }
                val bodyPaint = Paint().apply { textSize = 10f; color = android.graphics.Color.BLACK }
                var y = 44f

                fun newPageIfNeeded(needed: Float = 24f) {
                    if (y + needed > 800f) {
                        doc.finishPage(page)
                        pageNumber++
                        page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
                        canvas = page.canvas
                        y = 44f
                    }
                }

                fun wrapLongToken(token: String, paint: Paint, maxWidth: Float): List<String> {
                    if (paint.measureText(token) <= maxWidth) return listOf(token)
                    val chunks = mutableListOf<String>()
                    var start = 0
                    while (start < token.length) {
                        var end = token.length
                        while (end > start + 1 && paint.measureText(token.substring(start, end)) > maxWidth) {
                            end--
                        }
                        chunks.add(token.substring(start, end))
                        start = end
                    }
                    return chunks
                }

                fun drawWrapped(rawText: String, paint: Paint, maxWidth: Float = 510f, lineHeight: Float = 14f) {
                    rawText.split('\n').forEach { paragraph ->
                        if (paragraph.isBlank()) {
                            y += lineHeight * 0.5f
                            return@forEach
                        }
                        val tokens = paragraph.trim().split(Regex("\\s+")).flatMap { wrapLongToken(it, paint, maxWidth) }
                        var line = ""
                        for (w in tokens) {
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

                sections.forEach { (kind, text) ->
                    when (kind) {
                        "title" -> {
                            canvas.drawText(text, 40f, y, titlePaint)
                            y += 22f
                        }
                        "head" -> {
                            y += 6f
                            newPageIfNeeded(24f)
                            drawWrapped(text, headPaint)
                        }
                        else -> drawWrapped(text, bodyPaint)
                    }
                }

                doc.finishPage(page)
                FileOutputStream(file).use { doc.writeTo(it) }
                file
            } finally {
                runCatching { doc.close() }
            }
        }
    }

    internal fun buildPdfReportLines(report: AnalysisReport): List<Pair<String, String>> {
        fun clean(s: String) = WeightedScoringEngine.sanitizeReportText(s)
        val out = mutableListOf<Pair<String, String>>()
        out.add("title" to "RUHI NOIR — REEL INTELLIGENCE PRO")
        val presetPart = if (report.processingPresetLabel.isNotBlank()) "  |  Preset: ${report.processingPresetLabel}" else ""
        out.add("body" to "File: ${clean(report.metadata.displayName)}  |  Mode: ${report.analysisMode.title}$presetPart  |  Language: ${report.reportLanguage.label}  |  Model: ${report.modelUsed}")
        out.add("head" to "Score: ${"%.2f".format(report.overallWeightedScore)} / 10 (Target ${"%.1f".format(report.minAcceptableScore)})  |  Verdict: ${report.verdict.label}")
        out.add("body" to "Verdict Reason: ${clean(report.verdictReason)}")
        if (report.scoreBasedRecommendation || report.scoreShortfallSummary.isNotBlank()) {
            val prefix = if (report.scoreBasedRecommendation) "Score-based recommendation — " else "Weighted shortfalls — "
            out.add("body" to clean("$prefix${report.scoreShortfallSummary}"))
        }
        out.add("body" to "Resolution: ${report.metadata.effectiveWidth}×${report.metadata.effectiveHeight} (${report.metadata.displayAspectRatio})  |  Duration: ${formatTimecode(report.metadata.durationMs)}  |  FPS: ${report.metadata.averageFps?.let { "%.2f".format(it) } ?: "N/A"}")

        out.add("head" to "Inspection Coverage & Transparency")
        out.add("body" to "Estimated Source Frames: ${report.coverage.totalSourceFramesEstimated ?: "Unknown"}  |  Local CV Inspected: ${report.coverage.cvEvaluatedFrames}  |  Saved Thumbnails: ${report.coverage.extractedFrames}  |  Skipped: ${report.coverage.skippedFrames}  |  Gemini Submitted: ${report.coverage.geminiEvaluatedFrames}")
        out.add("body" to "Decoder: ${report.coverage.decoderUsed}  |  Fallback Used: ${report.coverage.decoderFallbackUsed}  |  Truncated: ${report.coverage.decodeTruncated}  |  Approx Seek Frames: ${report.coverage.approximateFrameCount}")
        report.coverage.decoderFallbackReason?.let { out.add("body" to "Decoder Fallback Reason: ${clean(it)}") }
        if (report.coverage.geminiSubmittedTimestampsMs.isNotEmpty()) {
            out.add("body" to "Gemini Submitted Timestamps: " + report.coverage.geminiSubmittedTimestampsMs.joinToString(", ") { formatTimecode(it) })
        }
        out.add("body" to "Identity Verification: ${clean(report.identityVerificationStatus)}")
        out.add("body" to "Lip-Sync Status: ${clean(report.lipSyncVerificationStatus)}")
        if (report.audioQualityLimitations.isNotBlank()) {
            out.add("body" to "Audio Limitations: ${clean(report.audioQualityLimitations)}")
        }

        out.add("head" to "Executive Summary")
        out.add("body" to clean(report.executiveSummary))

        out.add("head" to "Category Scores & Rationales")
        report.categoryScores.forEach { cat ->
            val sTxt = if (cat.applicable && cat.score != null) "%.1f / 10".format(cat.score) else "N/A"
            out.add("body" to "${cat.label} (${"%.0f".format(cat.weightPercent)}%): $sTxt — Conf: ${cat.confidence}")
            if (cat.summary.isNotBlank()) out.add("body" to "  ${clean(cat.summary)}")
        }

        if (report.cutReviews.isNotEmpty()) {
            val totalCuts = report.temporalSummary?.totalSceneCutCount ?: report.cutReviews.size
            val truncNote = if (report.temporalSummary?.sceneCutListTruncated == true) " (list truncated)" else ""
            out.add("head" to "Measured Cuts & Continuity Reviews (${report.cutReviews.size} reviewed / $totalCuts total$truncNote)")
            report.cutReviews.forEach { cut ->
                val pairStr = "before=${cut.beforeTimestampMs?.let { formatTimecode(it) } ?: "unavailable"}, after=${formatTimecode(cut.afterTimestampMs)}, pairAvailable=${cut.pairAvailable}"
                out.add("body" to clean("Cut #${cut.cutIndex + 1} @${formatTimecode(cut.cutTimestampMs)} [$pairStr] — ${cut.classification} (Conf: ${cut.confidence}, ${if (cut.submittedToGemini) "Gemini" else "Local"}, ${cut.retrievalAccuracy}): ${cut.observation} | Fix: ${cut.recommendedFix}"))
            }
        }

        if (report.issues.isNotEmpty()) {
            out.add("head" to "Timestamped Issues (${report.issues.size})")
            report.issues.forEach { iss ->
                out.add("body" to clean("[${iss.severity.label}] ${formatTimecode(iss.startMs)}–${formatTimecode(iss.endMs)} • ${iss.category}: ${iss.description} | Fix: ${iss.recommendedSolution}"))
            }
        }

        if (report.prioritizedEditPlan.isNotEmpty()) {
            out.add("head" to "Prioritized Editing Plan")
            report.prioritizedEditPlan.forEachIndexed { idx, step ->
                out.add("body" to clean("${idx + 1}. $step"))
            }
        }

        out.add("head" to "Detailed Multi-Discipline Audit")
        out.add("body" to clean(report.detailedReport))
        if (report.photorealismNotes.isNotBlank()) out.add("body" to "Photorealism: ${clean(report.photorealismNotes)}")
        if (report.characterConsistencyNotes.isNotBlank()) out.add("body" to "Character Continuity: ${clean(report.characterConsistencyNotes)}")
        if (report.anatomyPhysicsNotes.isNotBlank()) out.add("body" to "Anatomy & Physics: ${clean(report.anatomyPhysicsNotes)}")
        if (report.cameraCinematographyNotes.isNotBlank()) out.add("body" to "Camera & Cinematography: ${clean(report.cameraCinematographyNotes)}")
        if (report.colorGradingRecommendations.isNotBlank()) out.add("body" to "Colour Grading: ${clean(report.colorGradingRecommendations)}")
        if (report.audioDialogueNotes.isNotBlank()) out.add("body" to "Audio & Dialogue: ${clean(report.audioDialogueNotes)}")
        if (report.apiUsageNote.isNotBlank()) out.add("body" to clean(report.apiUsageNote))
        return out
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
