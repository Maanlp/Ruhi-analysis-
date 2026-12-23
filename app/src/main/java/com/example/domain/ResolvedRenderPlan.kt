package com.example.domain

import com.example.media.ColorAndAudioMath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

enum class AudioPolicy(val label: String) {
    SILENT("Silent (0 audio tracks)"),
    ORIGINAL_ONLY("Original audio only"),
    MUSIC_ONLY("Background music only"),
    ORIGINAL_PLUS_MUSIC("Original + Background music mix")
}

data class ResolvedSegment(
    val index: Int,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val outStartMs: Long,
    val outEndMs: Long,
    val speedFactor: Float,
    val label: String,
    val reason: String = ""
) {
    val sourceDurationMs: Long get() = (sourceEndMs - sourceStartMs).coerceAtLeast(0L)
    val outDurationMs: Long get() = (outEndMs - outStartMs).coerceAtLeast(0L)
}

data class ResolvedTextLayer(
    val layer: TextOverlayLayer,
    val outStartMs: Long,
    val outEndMs: Long
)

data class ResolvedRenderPlan(
    val segments: List<ResolvedSegment>,
    val sourceDurationMs: Long,
    val outputDurationMs: Long,
    val usedLegacyTrimMigration: Boolean,
    val audioPolicy: AudioPolicy,
    val hasMusic: Boolean,
    val musicUriString: String?,
    val musicDisplayName: String,
    val musicSourceStartMs: Long,
    val musicSourceEndMs: Long,
    val musicOutDurationMs: Long,
    val originalVolume: Float,
    val musicVolume: Float,
    val mixHeadroomGain: Float,
    val fadeInMs: Long,
    val fadeOutMs: Long,
    val peakNormalize: Boolean,
    val preventClipping: Boolean,
    val highPassNoiseFilter: Boolean,
    val audioGainDb: Float,
    val colorGrade: ColorGradeParams,
    val hasColorGrade: Boolean,
    val textLayers: List<ResolvedTextLayer>,
    val aspectRatio: AspectRatioPreset,
    val resolution: ResolutionPreset,
    val requestedRotationDegrees: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val isUpscaled: Boolean,
    val scalingDisclosure: String?,
    val requestedFps: Int,
    val fpsWillDropFrames: Boolean,
    val fpsUpsampleIgnored: Boolean,
    val fpsDisclosure: String?,
    val requestedCodec: VideoCodecOption,
    val requestedBitrateMbps: Float,
    val loopPrepRequested: Boolean,
    val canUseLosslessRemux: Boolean,
    val losslessRejectionReason: String?,
    val validationErrors: List<String>,
    val warnings: List<String>
) {
    val isValid: Boolean get() = validationErrors.isEmpty()

    /**
     * Maps an output timeline timestamp (ms) back to its exact source media timestamp (ms)
     * across ordered, trimmed, and speed-adjusted segments. Returns null if out of range.
     */
    fun outputTimeToSourceMs(outMs: Long): Long? {
        if (segments.isEmpty() || outMs < 0L) return null
        val clamped = outMs.coerceAtMost(outputDurationMs)
        val seg = segments.firstOrNull { clamped in it.outStartMs..it.outEndMs } ?: segments.last()
        val relOut = (clamped - seg.outStartMs).coerceAtLeast(0L)
        val mapped = seg.sourceStartMs + (relOut * seg.speedFactor.toDouble()).roundToLong()
        return mapped.coerceIn(seg.sourceStartMs, seg.sourceEndMs)
    }

    /**
     * Maps a source media timestamp (ms) forward to its first matching output timeline timestamp (ms).
     * Returns null if that source moment was cut out or disabled.
     */
    fun sourceTimeToOutputMs(srcMs: Long): Long? {
        val seg = segments.firstOrNull { srcMs in it.sourceStartMs..it.sourceEndMs } ?: return null
        val relSrc = (srcMs - seg.sourceStartMs).coerceAtLeast(0L)
        val mapped = seg.outStartMs + (relSrc / seg.speedFactor.toDouble()).roundToLong()
        return mapped.coerceIn(seg.outStartMs, seg.outEndMs)
    }
}

object RenderPlanResolver {

    const val MIN_SPEED = 0.25f
    const val MAX_SPEED = 4.0f
    const val MEDIA3_MIN_SPEED = 0.5f
    const val MEDIA3_MAX_SPEED = 2.0f

    fun resolve(
        editPlan: EditPlan,
        sourceMeta: VideoTechnicalMetadata?,
        targetResolutionOverride: ResolutionPreset? = null
    ): ResolvedRenderPlan {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val srcDurationMs = (sourceMeta?.durationMs ?: 0L).coerceAtLeast(0L)
        val srcHasAudio = sourceMeta?.hasAudio ?: true

        // 1. Resolve ordered segments.
        // CRITICAL: Migrate legacy trimStartMs/trimEndMs/speedFactor ONLY when editPlan.segments is empty.
        // If editPlan.segments is non-empty and all segments are disabled, FAIL explicitly instead of
        // silently restoring the full source clip.
        val usedLegacyMigration: Boolean
        val rawEnabled: List<TimelineSegmentEdit>
        if (editPlan.segments.isEmpty()) {
            usedLegacyMigration = true
            val baseEnd = if (srcDurationMs > 0L) srcDurationMs else editPlan.trimEndMs.coerceAtLeast(0L)
            val s = editPlan.trimStartMs.coerceAtLeast(0L).let { if (baseEnd > 0L) it.coerceAtMost(baseEnd) else it }
            val e = (if (editPlan.trimEndMs > 0L) editPlan.trimEndMs else baseEnd)
                .let { if (baseEnd > 0L) it.coerceAtMost(baseEnd) else it }
            if (e <= s) {
                errors.add("Trim range has zero or negative duration (${s}ms to ${e}ms).")
                rawEnabled = emptyList()
            } else {
                rawEnabled = listOf(
                    TimelineSegmentEdit(
                        id = "legacy_main",
                        startMs = s,
                        endMs = e,
                        speedFactor = editPlan.speedFactor,
                        enabled = true,
                        label = "Main Clip"
                    )
                )
            }
        } else {
            usedLegacyMigration = false
            rawEnabled = editPlan.segments.filter { it.enabled }
            if (rawEnabled.isEmpty()) {
                errors.add("All timeline segments are disabled or cut out. Enable or restore at least one segment before exporting.")
            }
        }

        val resolvedSegments = mutableListOf<ResolvedSegment>()
        var outCursor = 0L
        rawEnabled.forEachIndexed { idx, seg ->
            val sp = seg.speedFactor
            if (!sp.isFinite() || sp < MIN_SPEED || sp > MAX_SPEED) {
                errors.add("Segment '${seg.label}' has invalid speed factor ($sp). Allowed range: ${MIN_SPEED}x–${MAX_SPEED}x.")
                return@forEachIndexed
            }
            val start = seg.startMs.coerceAtLeast(0L)
            val end = if (srcDurationMs > 0L) seg.endMs.coerceAtMost(srcDurationMs) else seg.endMs
            if (end <= start) {
                errors.add("Segment '${seg.label}' has zero or negative duration (${start}ms → ${end}ms).")
                return@forEachIndexed
            }
            val clampedSpeed = sp.coerceIn(MEDIA3_MIN_SPEED, MEDIA3_MAX_SPEED)
            if (abs(clampedSpeed - sp) > 0.01f) {
                warnings.add("Segment '${seg.label}' speed ${"%.2f".format(sp)}x clamped to ${"%.2f".format(clampedSpeed)}x for Media3 stability.")
            }
            val outDur = ((end - start).toDouble() / clampedSpeed.toDouble()).roundToLong().coerceAtLeast(1L)
            resolvedSegments.add(
                ResolvedSegment(
                    index = idx,
                    sourceStartMs = start,
                    sourceEndMs = end,
                    outStartMs = outCursor,
                    outEndMs = outCursor + outDur,
                    speedFactor = clampedSpeed,
                    label = seg.label.ifBlank { "Segment ${idx + 1}" },
                    reason = seg.reason
                )
            )
            outCursor += outDur
        }

        if (resolvedSegments.isEmpty() && errors.isEmpty()) {
            errors.add("No valid timeline segments remain to export.")
        }

        val outputDurationMs = outCursor
        if (outputDurationMs <= 0L && errors.isEmpty()) {
            errors.add("Resolved output timeline duration is 0 ms.")
        }

        // 2. Resolve audio policy strictly (never reinstate original audio when disabled!)
        val audioCfg = editPlan.audioConfig
        val silentRequested = audioCfg.silentExport || editPlan.muteAudio
        val hasMusicUri = !audioCfg.musicUriString.isNullOrBlank()
        val keepOriginal = !silentRequested && audioCfg.preserveOriginalAudio && srcHasAudio
        val keepMusic = !silentRequested && hasMusicUri

        val audioPolicy = when {
            silentRequested -> AudioPolicy.SILENT
            keepOriginal && keepMusic -> AudioPolicy.ORIGINAL_PLUS_MUSIC
            keepOriginal -> AudioPolicy.ORIGINAL_ONLY
            keepMusic -> AudioPolicy.MUSIC_ONLY
            else -> AudioPolicy.SILENT
        }
        if (!silentRequested && audioCfg.preserveOriginalAudio && !srcHasAudio) {
            warnings.add("Source video has no audio track; original audio stream omitted.")
        }
        if (!silentRequested && !audioCfg.preserveOriginalAudio && !hasMusicUri) {
            warnings.add("Preserve Original Audio is off with no background music — output will be silent (0 audio tracks).")
        }

        val musicStart = audioCfg.musicStartMs.coerceAtLeast(0L)
        val musicSpanTarget = outputDurationMs.coerceAtLeast(1L)
        val musicEnd = if (keepMusic) {
            if (audioCfg.musicEndMs > musicStart) {
                minOf(audioCfg.musicEndMs, musicStart + musicSpanTarget)
            } else {
                musicStart + musicSpanTarget
            }
        } else 0L
        val musicOutDur = if (keepMusic) (musicEnd - musicStart).coerceAtLeast(0L) else 0L
        if (keepMusic && musicOutDur <= 0L) {
            errors.add("Background music trim range is empty (${musicStart}ms → ${audioCfg.musicEndMs}ms).")
        }

        // Incorporate legacy audioGainDb cleanly if non-zero and not already mirrored
        val gainLinear = if (abs(editPlan.audioGainDb) > 0.05f) {
            Math.pow(10.0, (editPlan.audioGainDb.coerceIn(-18f, 12f) / 20.0)).toFloat()
        } else 1f
        val effectiveOrigVol = (audioCfg.originalVolume * gainLinear).coerceIn(0f, 2.5f)
        val effectiveMusicVol = audioCfg.musicVolume.coerceIn(0f, 2.5f)

        // Conservative headroom gain prevents clipping when Media3 sums two concurrent audio sequences
        val mixHeadroomGain = ColorAndAudioMath.computeMixHeadroomGain(
            audioPolicy = audioPolicy,
            originalVolume = effectiveOrigVol,
            musicVolume = effectiveMusicVol,
            preventClipping = audioCfg.preventClipping
        )
        if (audioPolicy == AudioPolicy.ORIGINAL_PLUS_MUSIC && audioCfg.preventClipping && mixHeadroomGain < 0.99f) {
            warnings.add(
                "Mix headroom (${"%.0f".format(mixHeadroomGain * 100)}%) applied to original and music stems to reduce risk of post-mix clipping."
            )
        }

        // 3. Resolve colour grade (honor legacy mirror fields if colorGrade is still identity)
        val resolvedGrade = if (!editPlan.colorGrade.isIdentity()) {
            editPlan.colorGrade
        } else if (
            abs(editPlan.exposureOffset) > 0.005f ||
            abs(editPlan.contrastFactor - 1f) > 0.005f ||
            abs(editPlan.saturationFactor - 1f) > 0.005f ||
            abs(editPlan.warmthOffset) > 0.005f ||
            editPlan.sharpenAmount > 0.005f
        ) {
            editPlan.colorGrade.copy(
                exposure = editPlan.exposureOffset,
                contrast = editPlan.contrastFactor,
                saturation = editPlan.saturationFactor,
                temperature = editPlan.warmthOffset,
                sharpness = editPlan.sharpenAmount
            )
        } else {
            editPlan.colorGrade
        }
        val hasColorGrade = !resolvedGrade.isIdentity()

        // 4. Resolve timed text layers strictly in output timeline space
        val resolvedTextLayers = editPlan.textLayers
            .filter { it.text.isNotBlank() }
            .mapNotNull { layer ->
                val start = layer.startMs.coerceAtLeast(0L)
                val end = if (layer.endMs > start) layer.endMs else outputDurationMs
                if (outputDurationMs > 0L && start >= outputDurationMs) return@mapNotNull null
                val clampedEnd = if (outputDurationMs > 0L) end.coerceAtMost(outputDurationMs) else end
                if (clampedEnd <= start) return@mapNotNull null
                ResolvedTextLayer(
                    layer = layer.copy(startMs = start, endMs = clampedEnd),
                    outStartMs = start,
                    outEndMs = clampedEnd
                )
            }

        // 5. Resolve geometry, rotation, scaling & FPS disclosures
        val requestedRotation = (((if (editPlan.exportSettings.rotationDegrees != 0) {
            editPlan.exportSettings.rotationDegrees
        } else {
            editPlan.rotationDegrees
        }) % 360) + 360) % 360
        val effectiveSettings = editPlan.exportSettings.copy(
            resolution = targetResolutionOverride ?: editPlan.exportSettings.resolution,
            rotationDegrees = requestedRotation
        )
        val srcW = sourceMeta?.effectiveWidth?.takeIf { it > 0 } ?: (sourceMeta?.width?.takeIf { it > 0 } ?: 1080)
        val srcH = sourceMeta?.effectiveHeight?.takeIf { it > 0 } ?: (sourceMeta?.height?.takeIf { it > 0 } ?: 1920)
        val (outW, outH) = ColorAndAudioMath.computeOutputDimensions(srcW, srcH, effectiveSettings)
        val isUpscaled = (outW > srcW && srcW > 0) || (outH > srcH && srcH > 0)
        val scalingDisclosure = when {
            isUpscaled -> "Upscaling ${srcW}×${srcH} → ${outW}×${outH} uses conventional GPU resizing unless validated ONNX Super-Resolution is enabled."
            outW != srcW || outH != srcH -> "Resizing ${srcW}×${srcH} → ${outW}×${outH} (${effectiveSettings.aspectRatio.label})."
            else -> null
        }

        val reqFps = effectiveSettings.fps.targetFps
        val srcFps = sourceMeta?.averageFps?.toFloat()
        val fpsWillDrop = reqFps > 0 && srcFps != null && reqFps < srcFps - 1f
        val fpsUpsampleIgnored = reqFps > 0 && srcFps != null && reqFps > srcFps + 1f
        val fpsDisclosure = when {
            fpsWillDrop -> "Dropping FPS from ~${"%.1f".format(srcFps)} to $reqFps via regular frame-drop cadence."
            fpsUpsampleIgnored -> "Target $reqFps FPS exceeds source ~${"%.1f".format(srcFps)} FPS; normal export preserves source frame rate (use Enhance → Motion Interpolation to synthesize frames)."
            else -> null
        }
        if (fpsUpsampleIgnored) {
            warnings.add(fpsDisclosure!!)
        }

        if (editPlan.loopPrep) {
            warnings.add("Seamless loop prep crossfade is not yet implemented in the Media3 compositor; exported without loop crossfade.")
        }

        // 6. Strict lossless remux eligibility check
        val hasAudioDsp = audioCfg.requiresAudioProcessing() ||
            abs(editPlan.audioGainDb) > 0.1f ||
            !audioCfg.preserveOriginalAudio ||
            silentRequested ||
            hasMusicUri
        val srcMime = sourceMeta?.videoCodec?.lowercase().orEmpty()
        val srcIsAvc = srcMime.isBlank() || srcMime.contains("avc") || srcMime.contains("h264")
        val singleFullSegment = resolvedSegments.size == 1 &&
            resolvedSegments[0].sourceStartMs == 0L &&
            (srcDurationMs <= 0L || resolvedSegments[0].sourceEndMs >= srcDurationMs) &&
            abs(resolvedSegments[0].speedFactor - 1f) <= 0.01f

        val losslessBlocker = when {
            errors.isNotEmpty() -> "Validation error"
            !singleFullSegment -> "Timeline is trimmed, split, reordered, or speed-adjusted"
            hasColorGrade -> "GPU colour grading active"
            resolvedTextLayers.isNotEmpty() || editPlan.textOverlay.isNotBlank() -> "Timed text overlay burn-in active"
            audioPolicy != AudioPolicy.ORIGINAL_ONLY -> "Audio policy is ${audioPolicy.label}"
            hasAudioDsp -> "Audio DSP or volume/fade adjustment active"
            requestedRotation != 0 -> "Rotation (${requestedRotation}°) requested"
            effectiveSettings.aspectRatio != AspectRatioPreset.ORIGINAL -> "Aspect ratio crop (${effectiveSettings.aspectRatio.label}) requested"
            effectiveSettings.resolution != ResolutionPreset.ORIGINAL -> "Resolution resize (${effectiveSettings.resolution.label}) requested"
            reqFps != 0 -> "FPS conversion ($reqFps FPS) requested"
            effectiveSettings.videoCodec != VideoCodecOption.H264_AVC -> "Codec transcode (${effectiveSettings.videoCodec.label}) requested"
            !srcIsAvc -> "Source codec ($srcMime) is not H.264"
            effectiveSettings.bitrateMbps > 0f -> "Bitrate override (${effectiveSettings.bitrateMbps} Mbps) requested"
            editPlan.loopPrep -> "Loop prep requested"
            srcDurationMs <= 0L -> "Source duration unknown"
            else -> null
        }

        val fadeInClamped = audioCfg.fadeInMs.coerceIn(0L, outputDurationMs)
        val fadeOutClamped = audioCfg.fadeOutMs.coerceIn(0L, max(0L, outputDurationMs - fadeInClamped / 2))

        return ResolvedRenderPlan(
            segments = resolvedSegments,
            sourceDurationMs = srcDurationMs,
            outputDurationMs = outputDurationMs,
            usedLegacyTrimMigration = usedLegacyMigration,
            audioPolicy = audioPolicy,
            hasMusic = keepMusic,
            musicUriString = if (keepMusic) audioCfg.musicUriString else null,
            musicDisplayName = if (keepMusic) audioCfg.musicDisplayName else "",
            musicSourceStartMs = musicStart,
            musicSourceEndMs = musicEnd,
            musicOutDurationMs = musicOutDur,
            originalVolume = effectiveOrigVol,
            musicVolume = effectiveMusicVol,
            mixHeadroomGain = mixHeadroomGain,
            fadeInMs = fadeInClamped,
            fadeOutMs = fadeOutClamped,
            peakNormalize = audioCfg.peakNormalize,
            preventClipping = audioCfg.preventClipping,
            highPassNoiseFilter = audioCfg.highPassNoiseFilter,
            audioGainDb = editPlan.audioGainDb,
            colorGrade = resolvedGrade,
            hasColorGrade = hasColorGrade,
            textLayers = resolvedTextLayers,
            aspectRatio = effectiveSettings.aspectRatio,
            resolution = effectiveSettings.resolution,
            requestedRotationDegrees = requestedRotation,
            outputWidth = outW,
            outputHeight = outH,
            isUpscaled = isUpscaled,
            scalingDisclosure = scalingDisclosure,
            requestedFps = reqFps,
            fpsWillDropFrames = fpsWillDrop,
            fpsUpsampleIgnored = fpsUpsampleIgnored,
            fpsDisclosure = fpsDisclosure,
            requestedCodec = effectiveSettings.videoCodec,
            requestedBitrateMbps = effectiveSettings.bitrateMbps,
            loopPrepRequested = editPlan.loopPrep,
            canUseLosslessRemux = losslessBlocker == null,
            losslessRejectionReason = losslessBlocker,
            validationErrors = errors,
            warnings = warnings
        )
    }
}
