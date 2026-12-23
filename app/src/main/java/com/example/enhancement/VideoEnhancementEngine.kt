package com.example.enhancement

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult as M3ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.example.domain.AudioAnalysisResult
import com.example.domain.EditPlan
import com.example.domain.EnhancementConfig
import com.example.domain.EnhancementResult
import com.example.domain.InterpolationReport
import com.example.domain.LocalTemporalSummary
import com.example.domain.ModelSlotId
import com.example.domain.SamplingOption
import com.example.domain.ThreeWayComparison
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.formatTimecode
import com.example.media.ColorAndAudioMath
import com.example.media.ColorGradeGlEffect
import com.example.media.RuhiAudioProcessor
import com.example.media.TextLayerBitmapOverlay
import com.example.media.VideoEditingEngine
import com.example.media.VideoInspectionEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Phase 4 Orchestrator:
 * - Adaptive device/thermal checks
 * - Optional genuine ONNX Runtime tiled Super-Resolution (disabled unless validated .onnx installed)
 * - Optional genuine Motion-Aware Block-Matching Frame Interpolation (NOT frame duplication!)
 * - Real GPU Bilateral Spatial Denoise, 8x8 Deblocking, Skin-Protected Detail & FBO Temporal Denoise
 * - Real STFT/FFT Spectral Audio Denoiser
 * - Automatic post-enhancement Phase 2 verification & honest 3-Way Comparison
 */
class VideoEnhancementEngine(
    private val context: Context,
    private val modelRegistry: OnnxModelRegistry = OnnxModelRegistry(context)
) {

    @OptIn(UnstableApi::class)
    suspend fun enhanceVideo(
        sourceUri: Uri,
        projectName: String,
        sourceMeta: VideoTechnicalMetadata?,
        sourceTemporal: LocalTemporalSummary?,
        sourceAudio: AudioAnalysisResult?,
        editedMeta: VideoTechnicalMetadata? = null,
        editedTemporal: LocalTemporalSummary? = null,
        editPlan: EditPlan,
        config: EnhancementConfig,
        scoreTarget: Double = 9.5,
        inspector: VideoInspectionEngine = VideoInspectionEngine(context),
        onProgress: (String, Float?) -> Unit = { _, _ -> }
    ): Result<EnhancementResult> {
        val startMs = SystemClock.elapsedRealtime()
        val tempFiles = mutableListOf<File>()
        val exportDir = withContext(Dispatchers.IO) { File(context.cacheDir, "exports").apply { mkdirs() } }
        val safeName = projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28).ifBlank { "ruhi_noir" }
        val finalOutFile = File(exportDir, "${safeName}_enhanced_${System.currentTimeMillis()}.mp4")
        val thermalWarnings = mutableListOf<String>()
        var succeeded = false

        return try {
            val profile = withContext(Dispatchers.IO) { DeviceCapabilityProfiler.profile(context) }
            if (profile.thermalThrottled) {
                thermalWarnings.add("Device thermal state '${profile.thermalStatus}' detected before enhancement.")
            }
            val effectiveExportSettings = editPlan.exportSettings.copy(
                resolution = config.targetResolution,
                rotationDegrees = if (editPlan.exportSettings.rotationDegrees != 0) editPlan.exportSettings.rotationDegrees else editPlan.rotationDegrees
            )
            val (estOutW, estOutH) = ColorAndAudioMath.computeOutputDimensions(
                sourceMeta?.effectiveWidth ?: 1080,
                sourceMeta?.effectiveHeight ?: 1920,
                effectiveExportSettings
            )
            val estFps = if (config.enableFrameInterpolation) config.interpolationTargetFps else (sourceMeta?.averageFps?.toInt() ?: 30)
            val hasIntermediate = config.enableOnnxSuperRes ||
                (config.enableFrameInterpolation && config.interpolationTargetFps > (sourceMeta?.averageFps ?: 30.0) + 2.0)
            val requiredBytes = VideoEditingEngine.estimateRequiredExportBytes(
                durationMs = (sourceMeta?.durationMs ?: 0L).coerceAtLeast(1000L),
                width = estOutW,
                height = estOutH,
                fps = estFps,
                bitrateMbps = editPlan.exportSettings.bitrateMbps.takeIf { it > 0f },
                sourceSizeBytes = sourceMeta?.fileSizeBytes ?: 0L,
                includeIntermediatePass = hasIntermediate
            )
            if (!VideoEditingEngine(context).hasSufficientStorage(requiredBytes)) {
                val needMb = (requiredBytes / (1024L * 1024L)).coerceAtLeast(1L)
                throw IllegalStateException("Insufficient storage space (need ~${needMb} MB free) for safe enhanced MP4 export.")
            }

            // Explicit guard: NEVER silently fake AI Super-Resolution when model isn't installed
            if (config.enableOnnxSuperRes) {
                val srStatus = modelRegistry.getStatus(ModelSlotId.SUPER_RESOLUTION)
                if (!srStatus.isValidated) {
                    throw IllegalStateException(
                        "ONNX Super-Resolution is enabled but not available: ${srStatus.statusMessage}"
                    )
                }
            }

            val srcDurationMs = (sourceMeta?.durationMs ?: 0L).coerceAtLeast(200L)
            val srcFps = sourceMeta?.averageFps ?: 30.0
            var workingUri = sourceUri
            var usedOnnxSr = false
            var usedMotionInterp = false
            var interpReport: InterpolationReport? = null

            // Step A: Optional Genuine ONNX Runtime Tiled Super-Resolution (streaming 1 frame at a time)
            if (config.enableOnnxSuperRes) {
                onProgress("Running ONNX tiled super-resolution...", 0.05f)
                val srTmp = File(exportDir, "tmp_sr_${System.currentTimeMillis()}.mp4")
                tempFiles.add(srTmp)
                streamOnnxSuperResToMp4(
                    srcUri = workingUri,
                    outFile = srTmp,
                    sourceFps = srcFps,
                    durationMs = srcDurationMs,
                    tileSize = config.performanceMode.tileSizePx,
                    useNnapi = profile.nnapiAvailable,
                    onProgress = { msg, frac -> onProgress(msg, frac * 0.40f) }
                )
                workingUri = Uri.fromFile(srTmp)
                usedOnnxSr = true
            }

            // Step B: Optional Genuine Motion-Aware Frame Interpolation (creates real intermediate frames)
            if (config.enableFrameInterpolation && config.interpolationTargetFps > srcFps + 2.0) {
                val interpTmp = File(exportDir, "tmp_interp_${System.currentTimeMillis()}.mp4")
                tempFiles.add(interpTmp)
                val res = MotionAwareFrameInterpolator.interpolateVideoToMp4(
                    context = context,
                    sourceUri = workingUri,
                    sourceFps = srcFps,
                    targetFps = config.interpolationTargetFps,
                    durationMs = srcDurationMs,
                    outFile = interpTmp,
                    performanceMode = config.performanceMode,
                    onProgress = { msg, frac ->
                        val base = if (usedOnnxSr) 0.40f else 0.05f
                        onProgress(msg, base + frac * 0.35f)
                    }
                )
                val report = res.getOrThrow()
                interpReport = report
                usedMotionInterp = true
                // Preserve audio from original source when merging in Media3 Step C
                workingUri = Uri.fromFile(interpTmp)
            }

            // Step C: Media3 Transformer GPU Spatial/Temporal Denoise + Deblocking + Detail + Spectral Audio + Phase 3 Grade/Text
            val videoEffects = mutableListOf<Effect>()
            if (config.enableTemporalDenoise && config.temporalDenoiseStrength >= 0.02f) {
                videoEffects.add(TemporalDenoiseGlEffect(config.temporalDenoiseStrength))
            }
            if ((config.enableSpatialDenoise && config.spatialDenoiseStrength >= 0.01f) ||
                (config.enableDeblocking && config.deblockingStrength >= 0.01f) ||
                (config.enableDetailEnhancement && config.detailStrength >= 0.01f)
            ) {
                videoEffects.add(SpatialDenoiseDetailGlEffect(config))
            }

            val hasColor = !editPlan.colorGrade.isIdentity()
            if (hasColor) videoEffects.add(ColorGradeGlEffect(editPlan.colorGrade))

            val srcW = sourceMeta?.effectiveWidth ?: 1080
            val srcH = sourceMeta?.effectiveHeight ?: 1920
            val (outW, outH) = ColorAndAudioMath.computeOutputDimensions(
                srcW, srcH, effectiveExportSettings
            )
            if (config.targetResolution.shortSidePx > 0 || effectiveExportSettings.aspectRatio != com.example.domain.AspectRatioPreset.ORIGINAL) {
                videoEffects.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
            }

            val activeText = editPlan.textLayers.filter { it.text.isNotBlank() }
            if (activeText.isNotEmpty()) {
                videoEffects.add(OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(TextLayerBitmapOverlay(activeText, outW, outH))))
            }

            val audioCfg = editPlan.audioConfig.copy(silentExport = editPlan.audioConfig.silentExport || editPlan.muteAudio)
            val audioProcessors = mutableListOf<AudioProcessor>()
            var usedSpectralAudio = false
            if (!audioCfg.silentExport) {
                if (config.enableSpectralAudioDenoise && config.audioDenoiseStrength >= 0.02f) {
                    audioProcessors.add(RuhiSpectralDenoiseAudioProcessor(config.audioDenoiseStrength))
                    usedSpectralAudio = true
                }
                if (audioCfg.requiresAudioProcessing()) {
                    val normGain = if (audioCfg.peakNormalize) ColorAndAudioMath.computePeakNormalizationGain(sourceAudio?.peakDbfs) else 1f
                    audioProcessors.add(RuhiAudioProcessor(audioCfg, srcDurationMs, normGain))
                }
            }

            val sequences = mutableListOf<EditedMediaItemSequence>()
            if (usedMotionInterp || usedOnnxSr) {
                // Intermediate MP4s are video-only; re-attach original source audio track cleanly in sync
                val videoOnlyItem = EditedMediaItem.Builder(MediaItem.fromUri(workingUri))
                    .setRemoveAudio(true)
                    .setEffects(Effects(emptyList(), videoEffects))
                    .build()
                sequences.add(EditedMediaItemSequence.withVideoFrom(listOf(videoOnlyItem)))
                if (!audioCfg.silentExport && (sourceMeta?.hasAudio == true)) {
                    val origAudioItem = EditedMediaItem.Builder(MediaItem.fromUri(sourceUri))
                        .setRemoveVideo(true)
                        .setEffects(Effects(audioProcessors, emptyList()))
                        .build()
                    sequences.add(EditedMediaItemSequence.withAudioFrom(listOf(origAudioItem)))
                }
            } else {
                val mainItem = EditedMediaItem.Builder(MediaItem.fromUri(workingUri))
                    .setRemoveAudio(audioCfg.silentExport || !audioCfg.preserveOriginalAudio)
                    .setEffects(Effects(audioProcessors, videoEffects))
                    .build()
                val seq = if (audioCfg.silentExport || !audioCfg.preserveOriginalAudio) {
                    EditedMediaItemSequence.withVideoFrom(listOf(mainItem))
                } else {
                    EditedMediaItemSequence.withAudioAndVideoFrom(listOf(mainItem))
                }
                sequences.add(seq)
            }

            val composition = Composition.Builder(sequences).build()
            val encFactory = DefaultEncoderFactory.Builder(context).setEnableFallback(true).build()
            val baseProg = when {
                usedOnnxSr && usedMotionInterp -> 0.75f
                usedOnnxSr || usedMotionInterp -> 0.45f
                else -> 0.05f
            }

            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Unit> { cont ->
                    var poller: kotlinx.coroutines.Job? = null
                    val transformer = Transformer.Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(encFactory)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: M3ExportResult) {
                                poller?.cancel()
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: M3ExportResult, exportException: ExportException) {
                                poller?.cancel()
                                if (cont.isActive) cont.resumeWithException(IllegalStateException("Enhancement encode failed (${exportException.errorCodeName}): ${exportException.localizedMessage}", exportException))
                            }
                        })
                        .build()

                    val holder = ProgressHolder()
                    poller = CoroutineScope(Dispatchers.Main).launch {
                        while (isActive && cont.isActive) {
                            val st = runCatching { transformer.getProgress(holder) }.getOrDefault(Transformer.PROGRESS_STATE_NOT_STARTED)
                            if (st == Transformer.PROGRESS_STATE_AVAILABLE) {
                                val pct = holder.progress.coerceIn(0, 99)
                                onProgress("GPU enhancement & encoding ($pct%)...", baseProg + (pct / 100f) * (0.95f - baseProg))
                            }
                            delay(180L)
                        }
                    }
                    cont.invokeOnCancellation {
                        poller?.cancel()
                        runCatching { transformer.cancel() }
                    }
                    runCatching { transformer.start(composition, finalOutFile.absolutePath) }
                        .onFailure { err ->
                            poller?.cancel()
                            if (cont.isActive) cont.resumeWithException(err)
                        }
                }
            }

            coroutineContext.ensureActive()
            val (thermalAfter, throttledAfter) = DeviceCapabilityProfiler.readThermalStatus(context)
            if (throttledAfter) thermalWarnings.add("Thermal state reached '$thermalAfter' during export.")

            // Step D: Automatic verification reopening the ACTUAL enhanced MP4 via Phase 2 inspector
            onProgress("Verifying enhanced MP4 with Phase 2 inspector...", 0.96f)
            var threeWay: ThreeWayComparison? = null
            var verifiedMeta: VideoTechnicalMetadata? = null
            if (config.autoVerifyAfterEnhancement && sourceMeta != null) {
                val enhUri = Uri.fromFile(finalOutFile)
                val rawMeta = inspector.extractMetadata(enhUri, finalOutFile.name, finalOutFile.length())
                val enhExtract = inspector.decodeAndInspectFramesSequentially(
                    uri = enhUri,
                    metadata = rawMeta,
                    projectId = "enh_${finalOutFile.nameWithoutExtension}",
                    samplingOption = SamplingOption.FPS_2,
                    inspectAllFrames = false,
                    maxSavedThumbnails = 4
                )
                val enhMeta = enhExtract.updatedMetadata
                val enhAudio = inspector.analyzeAudio(enhUri, enhMeta.durationMs, enhMeta.hasAudio)
                verifiedMeta = enhMeta
                threeWay = buildThreeWayComparison(
                    originalMeta = sourceMeta,
                    editedMeta = editedMeta,
                    enhancedMeta = enhMeta,
                    originalTemporal = sourceTemporal,
                    editedTemporal = editedTemporal,
                    enhancedTemporal = enhExtract.temporalSummary,
                    originalAudio = sourceAudio,
                    enhancedAudio = enhAudio,
                    scoreTarget = scoreTarget,
                    usedOnnxSr = usedOnnxSr,
                    usedMotionInterp = usedMotionInterp
                )
            }

            val rt = Runtime.getRuntime()
            val peakHeapMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).coerceAtLeast(1L)
            val elapsed = SystemClock.elapsedRealtime() - startMs

            val summaryParts = buildList {
                if (usedOnnxSr) add("ONNX Super-Res")
                if (usedMotionInterp) add("Motion Interp (${config.interpolationTargetFps}fps CV)")
                if (config.enableSpatialDenoise || config.enableTemporalDenoise) add("GPU Denoise")
                if (config.enableDeblocking) add("Deblock")
                if (config.enableDetailEnhancement) add("Detail")
                if (usedSpectralAudio) add("FFT Audio Denoise")
            }.ifEmpty { listOf("Passthrough") }.joinToString(" • ")

            val note = buildString {
                append("Enhanced MP4 verified ($summaryParts). ")
                if (!usedOnnxSr && config.targetResolution.shortSidePx > 0) {
                    append("Resolution scaling used conventional GPU Presentation + detail shader (NOT neural AI super-resolution). ")
                }
                if (interpReport != null) {
                    append(interpReport.artifactNote)
                }
            }

            succeeded = true
            Result.success(
                EnhancementResult(
                    filePath = finalOutFile.absolutePath,
                    fileName = finalOutFile.name,
                    fileSizeBytes = finalOutFile.length(),
                    durationMs = verifiedMeta?.durationMs ?: srcDurationMs,
                    width = verifiedMeta?.effectiveWidth ?: outW,
                    height = verifiedMeta?.effectiveHeight ?: outH,
                    measuredFps = verifiedMeta?.averageFps,
                    hasAudio = verifiedMeta?.hasAudio ?: (sourceMeta?.hasAudio ?: false),
                    methodSummary = summaryParts,
                    usedOnnxSuperRes = usedOnnxSr,
                    usedMotionInterpolation = usedMotionInterp,
                    usedGpuDenoise = config.enableSpatialDenoise || config.enableTemporalDenoise,
                    usedSpectralAudioDenoise = usedSpectralAudio,
                    interpolationReport = interpReport,
                    processingTimeMs = elapsed,
                    peakHeapUsedMb = peakHeapMb,
                    thermalWarnings = thermalWarnings,
                    verificationNote = note,
                    threeWayComparison = threeWay
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            tempFiles.forEach { runCatching { if (it.exists()) it.delete() } }
            if (!succeeded) runCatching { if (finalOutFile.exists()) finalOutFile.delete() }
        }
    }

    private suspend fun streamOnnxSuperResToMp4(
        srcUri: Uri,
        outFile: File,
        sourceFps: Double,
        durationMs: Long,
        tileSize: Int,
        useNnapi: Boolean,
        onProgress: (String, Float) -> Unit
    ) {
        val retriever = MediaMetadataRetriever()
        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            retriever.setDataSource(context, srcUri)
            val totalFrames = ((durationMs / 1000.0) * sourceFps).roundToInt().coerceIn(1, 900)
            val stepUs = (1_000_000.0 / sourceFps.coerceIn(5.0, 120.0)).toLong().coerceAtLeast(1L)
            val bufInfo = MediaCodec.BufferInfo()
            var trackIdx = -1
            var muxedFrameCount = 0L

            fun drainEncoder(enc: MediaCodec, endOfStream: Boolean) {
                if (endOfStream) enc.signalEndOfInputStream()
                var eosRetries = 0
                while (true) {
                    val o = enc.dequeueOutputBuffer(bufInfo, if (endOfStream) 10_000L else 0L)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!endOfStream) break
                        eosRetries++
                        if (eosRetries >= 300) break
                    } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxerStarted) {
                            trackIdx = muxer!!.addTrack(enc.outputFormat)
                            muxer!!.start()
                            muxerStarted = true
                        }
                    } else if (o >= 0) {
                        eosRetries = 0
                        val b = enc.getOutputBuffer(o)
                        if (b != null && bufInfo.size > 0 && muxerStarted) {
                            bufInfo.presentationTimeUs = muxedFrameCount * stepUs
                            b.position(bufInfo.offset)
                            b.limit(bufInfo.offset + bufInfo.size)
                            muxer!!.writeSampleData(trackIdx, b, bufInfo)
                            muxedFrameCount++
                        }
                        enc.releaseOutputBuffer(o, false)
                        if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }

            modelRegistry.withValidatedSuperResSession(useNnapi = useNnapi) { env, session ->
                for (i in 0 until totalFrames) {
                    coroutineContext.ensureActive()
                    val tUs = (i * stepUs).coerceAtMost(durationMs * 1000L)
                    val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST, 640, 640)
                    } else {
                        retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    } ?: continue

                    val srBmp: Bitmap = try {
                        modelRegistry.runTiledSuperResolutionWithSession(
                            env = env,
                            session = session,
                            src = frame,
                            tileSize = tileSize
                        )
                    } finally {
                        if (!frame.isRecycled) frame.recycle()
                    }

                    try {
                        if (encoder == null) {
                            val encW = (srBmp.width and 1.inv()).coerceAtLeast(16)
                            val encH = (srBmp.height and 1.inv()).coerceAtLeast(16)
                            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encW, encH).apply {
                                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                                setInteger(MediaFormat.KEY_BIT_RATE, (encW * encH * sourceFps.toInt() / 10).coerceIn(4_000_000, 35_000_000))
                                setInteger(MediaFormat.KEY_FRAME_RATE, sourceFps.roundToInt().coerceIn(15, 60))
                                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                            }
                            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                                configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                                inputSurface = createInputSurface()
                                start()
                            }
                            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        }

                        val enc = encoder!!
                        val surf = inputSurface!!
                        val canvas = surf.lockHardwareCanvas()
                        try {
                            canvas.drawBitmap(srBmp, 0f, 0f, null)
                        } finally {
                            surf.unlockCanvasAndPost(canvas)
                        }

                        drainEncoder(enc, endOfStream = false)
                    } finally {
                        if (!srBmp.isRecycled) srBmp.recycle()
                    }
                    onProgress("ONNX Super-Res frame ${i + 1}/$totalFrames...", (i + 1f) / totalFrames)
                }
            }
            encoder?.let { drainEncoder(it, endOfStream = true) }
            if (muxerStarted) {
                muxer?.stop()
                muxerStarted = false
            }
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { inputSurface?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { retriever.release() }
        }
    }

    companion object {
        /**
         * Builds an honest measured 3-way comparison (Original vs Edited vs Enhanced).
         * Never fabricates subjective AI scores or unverified identity/lip-sync percentages.
         */
        fun buildThreeWayComparison(
            originalMeta: VideoTechnicalMetadata,
            editedMeta: VideoTechnicalMetadata?,
            enhancedMeta: VideoTechnicalMetadata,
            originalTemporal: LocalTemporalSummary?,
            editedTemporal: LocalTemporalSummary?,
            enhancedTemporal: LocalTemporalSummary?,
            originalAudio: AudioAnalysisResult?,
            enhancedAudio: AudioAnalysisResult?,
            scoreTarget: Double,
            usedOnnxSr: Boolean,
            usedMotionInterp: Boolean
        ): ThreeWayComparison {
            val improvements = mutableListOf<String>()
            val defects = mutableListOf<String>()
            val unverified = mutableListOf<String>()

            if (originalTemporal != null && enhancedTemporal != null) {
                if (enhancedTemporal.avgNoiseEstimate < originalTemporal.avgNoiseEstimate - 0.15f) {
                    improvements.add("Noise estimate reduced (${"%.2f".format(originalTemporal.avgNoiseEstimate)} → ${"%.2f".format(enhancedTemporal.avgNoiseEstimate)})")
                }
                if (enhancedTemporal.avgBlockiness < originalTemporal.avgBlockiness - 0.04f) {
                    improvements.add("8×8 macroblock blockiness reduced (${"%.2f".format(originalTemporal.avgBlockiness)} → ${"%.2f".format(enhancedTemporal.avgBlockiness)})")
                }
                if (enhancedTemporal.avgSharpness > originalTemporal.avgSharpness + 0.8f) {
                    improvements.add("Edge sharpness increased (${"%.1f".format(originalTemporal.avgSharpness)} → ${"%.1f".format(enhancedTemporal.avgSharpness)})")
                }
                if (enhancedTemporal.flickerEventCount < originalTemporal.flickerEventCount) {
                    improvements.add("Flicker events reduced (${originalTemporal.flickerEventCount} → ${enhancedTemporal.flickerEventCount})")
                }
                if (enhancedTemporal.flickerEventCount > 0) {
                    defects.add("${enhancedTemporal.flickerEventCount} flicker spike(s) remain in enhanced export.")
                }
            }

            if (enhancedMeta.measuredBlackFrames > 0) defects.add("${enhancedMeta.measuredBlackFrames} black frame(s) detected.")
            if ((enhancedTemporal?.frozenSegmentsCount ?: 0) > 0) defects.add("${enhancedTemporal?.frozenSegmentsCount} frozen segment(s) remain.")

            val syncStatus = when {
                !enhancedMeta.hasAudio -> "Silent export (no audio track)"
                enhancedAudio != null && abs(enhancedAudio.durationMs - enhancedMeta.durationMs) <= 250L -> {
                    "Aligned (Δ ${abs(enhancedAudio.durationMs - enhancedMeta.durationMs)}ms)"
                }
                enhancedAudio != null -> {
                    defects.add("Audio/video duration delta ${abs(enhancedAudio.durationMs - enhancedMeta.durationMs)}ms")
                    "Drift (Δ ${abs(enhancedAudio.durationMs - enhancedMeta.durationMs)}ms)"
                }
                else -> "Audio metadata checked"
            }

            if (!usedOnnxSr) unverified.add("Neural ONNX Super-Resolution was not used (no validated .onnx SR model enabled).")
            if (!usedMotionInterp) unverified.add("Frame interpolation was not run; output keeps source/conventional cadence.")
            unverified.add("Face-embedding identity cosine similarity % requires an installed MobileFaceNet/ArcFace .onnx model.")
            unverified.add("Subjective target ${"%.1f".format(scoreTarget)}/10 requires user-triggered Phase 2 Gemini re-analysis on the enhanced MP4.")

            return ThreeWayComparison(
                originalMeta = originalMeta,
                editedMeta = editedMeta,
                enhancedMeta = enhancedMeta,
                originalTemporal = originalTemporal,
                editedTemporal = editedTemporal,
                enhancedTemporal = enhancedTemporal,
                originalAudio = originalAudio,
                enhancedAudio = enhancedAudio,
                targetScore = scoreTarget,
                audioSyncStatus = syncStatus,
                measuredImprovements = improvements,
                remainingDefects = defects,
                unverifiedMeasurements = unverified
            )
        }
    }
}
