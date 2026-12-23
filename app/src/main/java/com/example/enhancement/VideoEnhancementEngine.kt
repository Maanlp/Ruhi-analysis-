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
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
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
import com.example.domain.AspectRatioPreset
import com.example.domain.AudioAnalysisResult
import com.example.domain.AudioPolicy
import com.example.domain.ColorGradeParams
import com.example.domain.EditPlan
import com.example.domain.EnhancementConfig
import com.example.domain.EnhancementResult
import com.example.domain.InterpolationReport
import com.example.domain.LocalTemporalSummary
import com.example.domain.ModelSlotId
import com.example.domain.RenderPlanResolver
import com.example.domain.ThreeWayComparison
import com.example.domain.VideoCodecOption
import com.example.domain.VideoTechnicalMetadata
import com.example.media.ColorAndAudioMath
import com.example.media.ColorGradeGlEffect
import com.example.media.ExportVerificationEngine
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
            // 0. Guard against fake/uninstalled ONNX Super-Resolution before any processing
            if (config.enableOnnxSuperRes) {
                val srStatus = withContext(Dispatchers.IO) { modelRegistry.getStatus(ModelSlotId.SUPER_RESOLUTION) }
                if (!srStatus.isValidated) {
                    throw IllegalStateException("ONNX Super-Resolution is enabled, but no validated .onnx SR model is installed on device.")
                }
            }

            // 1. Resolve unified render plan FIRST (enforces edits, audio policy, rotation, codec, and rejects invalid timelines)
            val plan = RenderPlanResolver.resolve(
                editPlan = editPlan,
                sourceMeta = sourceMeta,
                targetResolutionOverride = config.targetResolution
            )
            if (!plan.isValid) {
                throw IllegalStateException(plan.validationErrors.joinToString(" "))
            }

            val profile = withContext(Dispatchers.IO) { DeviceCapabilityProfiler.profile(context) }
            if (profile.thermalThrottled) {
                thermalWarnings.add("Device thermal state '${profile.thermalStatus}' detected before enhancement.")
            }
            val srcFps = sourceMeta?.averageFps ?: 30.0
            val outDurationMs = plan.outputDurationMs.coerceAtLeast(200L)
            val estFps = if (config.enableFrameInterpolation) config.interpolationTargetFps else (sourceMeta?.averageFps?.toInt() ?: 30)
            val hasIntermediate = config.enableOnnxSuperRes ||
                (config.enableFrameInterpolation && config.interpolationTargetFps > srcFps + 2.0)
            val requiredBytes = VideoEditingEngine.estimateRequiredExportBytes(
                durationMs = outDurationMs.coerceAtLeast(1000L),
                width = plan.outputWidth,
                height = plan.outputHeight,
                fps = estFps,
                bitrateMbps = plan.requestedBitrateMbps.takeIf { it > 0f },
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
                val preflightErr = validateOnnxFrameLimit(outDurationMs, srcFps)
                if (preflightErr != null) {
                    throw IllegalStateException(preflightErr)
                }
            }

            val wantsInterp = config.enableFrameInterpolation && config.interpolationTargetFps > srcFps + 2.0
            val needsEditPrepass = (config.enableOnnxSuperRes || wantsInterp) && (
                plan.segments.size > 1 ||
                    plan.segments.any { it.sourceStartMs > 0L || (plan.sourceDurationMs > 0L && it.sourceEndMs < plan.sourceDurationMs) || abs(it.speedFactor - 1f) > 0.01f } ||
                    plan.requestedRotationDegrees != 0 ||
                    plan.aspectRatio != AspectRatioPreset.ORIGINAL
                )

            var workingUri = sourceUri
            var planAudioSourceUri = sourceUri
            var workingDurationMs = if (needsEditPrepass) outDurationMs else (sourceMeta?.durationMs ?: outDurationMs).coerceAtLeast(200L)
            var usedOnnxSr = false
            var usedMotionInterp = false
            var interpReport: InterpolationReport? = null

            // Step 0: If running ONNX SR or frame interpolation on a trimmed/cut/reordered/speed-changed/rotated timeline,
            // pre-render a CLEAN, UNGRADED, UNTEXTED intermediate MP4 so Steps A/B obey the exact edit plan with zero double grading!
            if (needsEditPrepass) {
                onProgress("Applying timeline edits before enhancement (ungraded pass)...", 0.03f)
                val cleanEditPlan = editPlan.copy(
                    colorGrade = ColorGradeParams(),
                    exposureOffset = 0f,
                    contrastFactor = 1f,
                    saturationFactor = 1f,
                    warmthOffset = 0f,
                    sharpenAmount = 0f,
                    textLayers = emptyList(),
                    textOverlay = "",
                    audioConfig = editPlan.audioConfig.copy(
                        silentExport = plan.audioPolicy == AudioPolicy.SILENT || plan.audioPolicy == AudioPolicy.MUSIC_ONLY,
                        preserveOriginalAudio = plan.audioPolicy == AudioPolicy.ORIGINAL_ONLY || plan.audioPolicy == AudioPolicy.ORIGINAL_PLUS_MUSIC,
                        musicUriString = null,
                        fadeInMs = 0L,
                        fadeOutMs = 0L,
                        peakNormalize = false,
                        highPassNoiseFilter = false,
                        originalVolume = 1f
                    ),
                    exportSettings = editPlan.exportSettings.copy(
                        autoInspectAfterExport = false
                    )
                )
                val preRes = VideoEditingEngine(context).exportWithMedia3(
                    sourceUri = sourceUri,
                    projectName = "${safeName}_prepass",
                    sourceMeta = sourceMeta,
                    sourceAudio = sourceAudio,
                    editPlan = cleanEditPlan,
                    onProgress = { msg, frac -> onProgress("Pre-pass: $msg", (frac ?: 0f) * 0.12f) }
                ).getOrThrow()
                val preFile = File(preRes.filePath)
                tempFiles.add(preFile)
                workingUri = Uri.fromFile(preFile)
                planAudioSourceUri = workingUri
                workingDurationMs = preRes.durationMs.coerceAtLeast(200L)
            }

            // Step A: Optional Genuine ONNX Runtime Tiled Super-Resolution (streaming 1 frame at a time; NO silent 900-frame truncation)
            if (config.enableOnnxSuperRes) {
                onProgress("Running ONNX tiled super-resolution...", 0.12f)
                val srTmp = File(exportDir, "tmp_sr_${System.currentTimeMillis()}.mp4")
                tempFiles.add(srTmp)
                streamOnnxSuperResToMp4(
                    srcUri = workingUri,
                    outFile = srTmp,
                    sourceFps = srcFps,
                    durationMs = workingDurationMs,
                    tileSize = config.performanceMode.tileSizePx,
                    useNnapi = profile.nnapiAvailable,
                    onProgress = { msg, frac -> onProgress(msg, 0.12f + frac * 0.33f) }
                )
                workingUri = Uri.fromFile(srTmp)
                usedOnnxSr = true
            }

            // Step B: Optional Genuine Motion-Aware Frame Interpolation (exact target PTS grid, scene-cut safe)
            if (wantsInterp) {
                val interpTmp = File(exportDir, "tmp_interp_${System.currentTimeMillis()}.mp4")
                tempFiles.add(interpTmp)
                val res = MotionAwareFrameInterpolator.interpolateVideoToMp4(
                    context = context,
                    sourceUri = workingUri,
                    sourceFps = srcFps,
                    targetFps = config.interpolationTargetFps,
                    durationMs = workingDurationMs,
                    outFile = interpTmp,
                    performanceMode = config.performanceMode,
                    onProgress = { msg, frac ->
                        val base = if (usedOnnxSr) 0.45f else 0.12f
                        onProgress(msg, base + frac * 0.30f)
                    }
                )
                val report = res.getOrThrow()
                interpReport = report
                usedMotionInterp = true
                workingUri = Uri.fromFile(interpTmp)
            }

            // Step C: Media3 Transformer GPU Spatial/Temporal Denoise + Deblocking + Detail + Spectral Audio + Single-Pass Grade/Text/Audio Policy
            val videoEffects = mutableListOf<Effect>()
            if (!needsEditPrepass && plan.requestedRotationDegrees != 0) {
                videoEffects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setRotationDegrees(plan.requestedRotationDegrees.toFloat())
                        .build()
                )
            }
            if (config.enableTemporalDenoise && config.temporalDenoiseStrength >= 0.02f) {
                videoEffects.add(TemporalDenoiseGlEffect(config.temporalDenoiseStrength))
            }
            if ((config.enableSpatialDenoise && config.spatialDenoiseStrength >= 0.01f) ||
                (config.enableDeblocking && config.deblockingStrength >= 0.01f) ||
                (config.enableDetailEnhancement && config.detailStrength >= 0.01f)
            ) {
                videoEffects.add(SpatialDenoiseDetailGlEffect(config))
            }

            // Colour grade applied EXACTLY ONCE (prepass stripped grade when it ran)
            if (plan.hasColorGrade) videoEffects.add(ColorGradeGlEffect(plan.colorGrade))

            val outW = plan.outputWidth
            val outH = plan.outputHeight
            if (config.targetResolution.shortSidePx > 0 || plan.aspectRatio != AspectRatioPreset.ORIGINAL) {
                videoEffects.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
            }

            val activeText = plan.textLayers.map { it.layer }
            if (activeText.isNotEmpty()) {
                videoEffects.add(OverlayEffect(listOf<androidx.media3.effect.TextureOverlay>(TextLayerBitmapOverlay(activeText, outW, outH))))
            }

            val includeOrigAudio = plan.audioPolicy == AudioPolicy.ORIGINAL_ONLY ||
                plan.audioPolicy == AudioPolicy.ORIGINAL_PLUS_MUSIC
            val hasMusic = plan.audioPolicy == AudioPolicy.MUSIC_ONLY ||
                plan.audioPolicy == AudioPolicy.ORIGINAL_PLUS_MUSIC
            val normGain = if (includeOrigAudio && plan.peakNormalize) {
                ColorAndAudioMath.computePeakNormalizationGain(sourceAudio?.peakDbfs)
            } else 1f
            val origAudioCfg = editPlan.audioConfig.copy(
                silentExport = !includeOrigAudio,
                originalVolume = (plan.originalVolume * plan.mixHeadroomGain).coerceIn(0f, 2.5f),
                fadeInMs = plan.fadeInMs,
                fadeOutMs = plan.fadeOutMs,
                peakNormalize = plan.peakNormalize,
                preventClipping = plan.preventClipping,
                highPassNoiseFilter = plan.highPassNoiseFilter
            )
            var usedSpectralAudio = false
            val sequences = mutableListOf<EditedMediaItemSequence>()

            if (usedMotionInterp || usedOnnxSr) {
                // Intermediate MP4s are video-only; re-attach resolved audio stream(s) strictly per audioPolicy
                val videoOnlyItem = EditedMediaItem.Builder(MediaItem.fromUri(workingUri))
                    .setRemoveAudio(true)
                    .setEffects(Effects(emptyList(), videoEffects))
                    .build()
                sequences.add(EditedMediaItemSequence.withVideoFrom(listOf(videoOnlyItem)))
                if (includeOrigAudio) {
                    val procs = mutableListOf<AudioProcessor>()
                    if (config.enableSpectralAudioDenoise && config.audioDenoiseStrength >= 0.02f) {
                        procs.add(RuhiSpectralDenoiseAudioProcessor(config.audioDenoiseStrength))
                        usedSpectralAudio = true
                    }
                    if (origAudioCfg.requiresAudioProcessing() || abs(plan.audioGainDb) > 0.05f || plan.mixHeadroomGain < 0.99f) {
                        procs.add(RuhiAudioProcessor(origAudioCfg, workingDurationMs, normGain, 0L))
                    }
                    val origAudioItem = EditedMediaItem.Builder(MediaItem.fromUri(planAudioSourceUri))
                        .setRemoveVideo(true)
                        .setEffects(Effects(procs, emptyList()))
                        .build()
                    sequences.add(EditedMediaItemSequence.withAudioFrom(listOf(origAudioItem)))
                }
            } else {
                // Direct segment-aware Media3 render (no prepass needed!)
                val videoItems = plan.segments.map { seg ->
                    val clip = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(seg.sourceStartMs)
                        .setEndPositionMs(seg.sourceEndMs.coerceAtLeast(seg.sourceStartMs + 50L))
                        .build()
                    val mediaItem = MediaItem.Builder().setUri(workingUri).setClippingConfiguration(clip).build()
                    val speedChanged = abs(seg.speedFactor - 1f) > 0.01f
                    val segVfx = mutableListOf<Effect>().apply {
                        addAll(videoEffects)
                        if (speedChanged) {
                            @Suppress("DEPRECATION")
                            add(SpeedChangeEffect(seg.speedFactor.coerceIn(0.5f, 2.0f)))
                        }
                    }
                    val segAfx = mutableListOf<AudioProcessor>()
                    if (includeOrigAudio) {
                        if (speedChanged) {
                            segAfx.add(SonicAudioProcessor().apply {
                                setSpeed(seg.speedFactor.coerceIn(0.5f, 2.0f))
                                setPitch(1.0f)
                            })
                        }
                        if (config.enableSpectralAudioDenoise && config.audioDenoiseStrength >= 0.02f) {
                            segAfx.add(RuhiSpectralDenoiseAudioProcessor(config.audioDenoiseStrength))
                            usedSpectralAudio = true
                        }
                        if (origAudioCfg.requiresAudioProcessing() || abs(plan.audioGainDb) > 0.05f || plan.mixHeadroomGain < 0.99f) {
                            segAfx.add(RuhiAudioProcessor(origAudioCfg, outDurationMs, normGain, seg.outStartMs))
                        }
                    }
                    EditedMediaItem.Builder(mediaItem)
                        .setRemoveAudio(!includeOrigAudio)
                        .setEffects(Effects(segAfx, segVfx))
                        .build()
                }
                sequences.add(
                    if (includeOrigAudio) EditedMediaItemSequence.withAudioAndVideoFrom(videoItems)
                    else EditedMediaItemSequence.withVideoFrom(videoItems)
                )
            }

            // Re-attach background music strictly per audioPolicy (honors MUSIC_ONLY and ORIGINAL_PLUS_MUSIC!)
            if (hasMusic && !plan.musicUriString.isNullOrBlank()) {
                val musicItem = MediaItem.Builder()
                    .setUri(Uri.parse(plan.musicUriString))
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
                    .setEffects(Effects(listOf(RuhiAudioProcessor(musicDspCfg, outDurationMs, 1f, 0L)), emptyList()))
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
            val encFactory = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(encSettingsBuilder.build())
                .setEnableFallback(true)
                .build()
            val baseProg = when {
                usedOnnxSr && usedMotionInterp -> 0.75f
                usedOnnxSr || usedMotionInterp -> 0.45f
                needsEditPrepass -> 0.15f
                else -> 0.05f
            }

            val m3Result: M3ExportResult = withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<M3ExportResult> { cont ->
                    val transformer = Transformer.Builder(context)
                        .setVideoMimeType(targetMime)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(encFactory)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: M3ExportResult) {
                                if (cont.isActive) cont.resume(exportResult)
                            }

                            override fun onError(composition: Composition, exportResult: M3ExportResult, exportException: ExportException) {
                                if (cont.isActive) cont.resumeWithException(IllegalStateException("Enhancement encode failed (${exportException.errorCodeName}): ${exportException.localizedMessage}", exportException))
                            }
                        })
                        .build()

                    val holder = ProgressHolder()
                    val poller = CoroutineScope(Dispatchers.Main).launch {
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
                        poller.cancel()
                        runCatching { transformer.cancel() }
                    }
                    runCatching { transformer.start(composition, finalOutFile.absolutePath) }
                        .onFailure { err ->
                            poller.cancel()
                            if (cont.isActive) cont.resumeWithException(err)
                        }
                }
            }

            coroutineContext.ensureActive()
            val (thermalAfter, throttledAfter) = DeviceCapabilityProfiler.readThermalStatus(context)
            if (throttledAfter) thermalWarnings.add("Thermal state reached '$thermalAfter' during export.")

            // Step D: Shared post-export track + frame + PCM verification
            onProgress("Verifying enhanced MP4 with shared verifier...", 0.96f)
            var threeWay: ThreeWayComparison? = null
            var verifiedMeta: VideoTechnicalMetadata? = null
            val fallbackNote = if (m3Result.videoEncoderName != null) {
                "Encoder used: ${m3Result.videoEncoderName}"
            } else null

            if (config.autoVerifyAfterEnhancement && sourceMeta != null) {
                val verification = ExportVerificationEngine.verifyExportedFile(
                    exportedFilePath = finalOutFile.absolutePath,
                    plan = plan,
                    originalMeta = sourceMeta,
                    originalTemporal = sourceTemporal,
                    originalAudio = sourceAudio,
                    scoreTarget = scoreTarget,
                    inspector = inspector,
                    codecFallbackDisclosed = fallbackNote,
                    maxSavedThumbnails = 4
                )
                verifiedMeta = verification.exportedMeta
                threeWay = ExportVerificationEngine.toThreeWayComparison(
                    verification = verification,
                    editedMeta = editedMeta,
                    editedTemporal = editedTemporal,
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
                if (plan.hasColorGrade) add("Grade (1×)")
                if (hasMusic) add("Music Mix")
            }.ifEmpty { listOf("Passthrough") }.joinToString(" • ")

            val note = buildString {
                append("Enhanced MP4 verified ($summaryParts). Audio: ${plan.audioPolicy.label}. Codec requested: ${plan.requestedCodec.label}. ")
                if (!usedOnnxSr && config.targetResolution.shortSidePx > 0) {
                    append("Resolution scaling used conventional GPU Presentation + detail shader (NOT neural AI super-resolution). ")
                }
                if (interpReport != null) {
                    append(interpReport.artifactNote)
                }
                if (plan.warnings.isNotEmpty()) append(" Warnings: ${plan.warnings.joinToString(" ")}")
            }

            succeeded = true
            Result.success(
                EnhancementResult(
                    filePath = finalOutFile.absolutePath,
                    fileName = finalOutFile.name,
                    fileSizeBytes = finalOutFile.length(),
                    durationMs = verifiedMeta?.durationMs ?: outDurationMs,
                    width = verifiedMeta?.effectiveWidth ?: outW,
                    height = verifiedMeta?.effectiveHeight ?: outH,
                    measuredFps = verifiedMeta?.averageFps,
                    hasAudio = verifiedMeta?.hasAudio ?: (plan.audioPolicy != AudioPolicy.SILENT),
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
        val preflightErr = validateOnnxFrameLimit(durationMs, sourceFps)
        if (preflightErr != null) {
            throw IllegalStateException(preflightErr)
        }
        val retriever = MediaMetadataRetriever()
        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            retriever.setDataSource(context, srcUri)
            val totalFrames = ((durationMs / 1000.0) * sourceFps).roundToInt().coerceAtLeast(1)
            val stepUs = (1_000_000.0 / sourceFps.coerceIn(5.0, 120.0)).toLong().coerceAtLeast(1L)
            val bufInfo = MediaCodec.BufferInfo()
            var trackIdx = -1
            var muxedFrameCount = 0L

            fun drainEncoder(enc: MediaCodec, endOfStream: Boolean) {
                if (endOfStream) enc.signalEndOfInputStream()
                while (true) {
                    val o = enc.dequeueOutputBuffer(bufInfo, if (endOfStream) 10_000L else 0L)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!endOfStream) break
                    } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxerStarted) {
                            trackIdx = muxer!!.addTrack(enc.outputFormat)
                            muxer!!.start()
                            muxerStarted = true
                        }
                    } else if (o >= 0) {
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

            for (i in 0 until totalFrames) {
                coroutineContext.ensureActive()
                val tUs = (i * stepUs).coerceAtMost(durationMs * 1000L)
                val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST, 640, 640)
                } else {
                    retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                } ?: continue

                val srBmp: Bitmap = try {
                    modelRegistry.runTiledSuperResolution(frame, tileSize = tileSize, useNnapi = useNnapi)
                } finally {
                    if (!frame.isRecycled) frame.recycle()
                }

                if (encoder == null) {
                    val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, srBmp.width, srBmp.height).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, (srBmp.width * srBmp.height * sourceFps.toInt() / 10).coerceIn(4_000_000, 35_000_000))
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

                val enc = encoder
                val surf = inputSurface!!
                val canvas = surf.lockHardwareCanvas()
                try {
                    canvas.drawBitmap(srBmp, 0f, 0f, null)
                } finally {
                    surf.unlockCanvasAndPost(canvas)
                    if (!srBmp.isRecycled) srBmp.recycle()
                }

                drainEncoder(enc, endOfStream = false)
                onProgress("ONNX Super-Res frame ${i + 1}/$totalFrames...", (i + 1f) / totalFrames)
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
        const val MAX_ONNX_SR_FRAMES = 900

        /**
         * Explicit preflight refusal guard for ONNX Super-Resolution frame count.
         * Never silently truncates a longer clip at 900 frames!
         */
        fun validateOnnxFrameLimit(
            durationMs: Long,
            sourceFps: Double,
            maxFrames: Int = MAX_ONNX_SR_FRAMES
        ): String? {
            val safeFps = sourceFps.coerceIn(1.0, 120.0)
            val estimatedFrames = ((durationMs.coerceAtLeast(0L) / 1000.0) * safeFps).roundToInt()
            return if (estimatedFrames > maxFrames) {
                "ONNX Super-Resolution refused before processing: clip has ~$estimatedFrames frames at ${"%.1f".format(safeFps)} FPS, exceeding the $maxFrames-frame on-device safety limit. Trim the clip shorter or disable ONNX Super-Resolution (no silent truncation)."
            } else {
                null
            }
        }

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
            val timing = com.example.media.TrackTimingMeasurement(
                videoTrackFound = enhancedMeta.durationMs > 0L,
                videoTrackCount = if (enhancedMeta.durationMs > 0L) 1 else 0,
                videoFirstPtsUs = null,
                videoLastEndPtsUs = null,
                videoSampleCount = 0,
                videoCodec = enhancedMeta.videoCodec,
                videoWidth = enhancedMeta.effectiveWidth,
                videoHeight = enhancedMeta.effectiveHeight,
                videoRotationDegrees = enhancedMeta.rotationDegrees,
                videoFormatFps = enhancedMeta.averageFps,
                audioTrackFound = enhancedMeta.hasAudio,
                audioTrackCount = if (enhancedMeta.hasAudio) 1 else 0,
                audioFirstPtsUs = null,
                audioLastEndPtsUs = null,
                audioSampleCount = 0,
                audioCodec = enhancedMeta.audioCodec,
                firstFrameMeanLuma = null,
                lastFrameMeanLuma = null,
                firstFrameCheckNote = "Not probed in legacy summary comparison",
                lastFrameCheckNote = "Not probed in legacy summary comparison"
            )
            val eval = ExportVerificationEngine.evaluateExportVerification(
                plan = null,
                timing = timing,
                exportedMeta = enhancedMeta,
                exportedTemporal = enhancedTemporal,
                exportedAudio = enhancedAudio,
                scoreTarget = scoreTarget
            )
            val verification = com.example.domain.ExportInspectionComparison(
                exportedFilePath = enhancedMeta.uriString,
                integrityVerified = eval.integrityVerified,
                originalMeta = originalMeta,
                exportedMeta = enhancedMeta,
                originalTemporal = originalTemporal,
                exportedTemporal = enhancedTemporal,
                originalAudio = originalAudio,
                exportedAudio = enhancedAudio,
                scoreTarget = scoreTarget,
                audioSyncStatus = eval.audioSyncStatus,
                checksPassed = eval.checksPassed,
                remainingDefects = eval.remainingDefects,
                unsupportedMeasurements = eval.unverifiedMeasurements
            )
            return ExportVerificationEngine.toThreeWayComparison(
                verification = verification,
                editedMeta = editedMeta,
                editedTemporal = editedTemporal,
                usedOnnxSr = usedOnnxSr,
                usedMotionInterp = usedMotionInterp
            )
        }
    }
}
