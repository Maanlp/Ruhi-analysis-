package com.example.media

import com.example.domain.AnalysisReport
import com.example.domain.AspectRatioPreset
import com.example.domain.AudioEditConfig
import com.example.domain.AudioPolicy
import com.example.domain.ColorGradeParams
import com.example.domain.EditPlan
import com.example.domain.ExportSettings
import com.example.domain.FrameDefectMarker
import com.example.domain.LocalTemporalSummary
import com.example.domain.ProposedEditAction
import com.example.domain.RenderPlanResolver
import com.example.domain.ResolutionPreset
import com.example.domain.TextAnimation
import com.example.domain.TextOverlayLayer
import com.example.domain.TimelineSegmentEdit
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.formatTimecode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Shared pure-Kotlin colour, geometry, timeline, text-animation, and PCM audio DSP math.
 * Used identically by unit tests, Compose preview approximations, GPU shader uniform prep,
 * Media3 BitmapOverlay rendering, and RuhiAudioProcessor.
 */
object ColorAndAudioMath {

    /**
     * Exact reference CPU implementation matching RuhiGpuEffects GLSL fragment shader
     * (excluding spatial 3x3 sharpness pass which requires neighbor texels).
     */
    fun gradeRgbPixel(rIn: Int, gIn: Int, bIn: Int, p: ColorGradeParams): Int {
        if (p.isIdentity()) {
            return (0xFF shl 24) or ((rIn and 0xFF) shl 16) or ((gIn and 0xFF) shl 8) or (bIn and 0xFF)
        }
        var r = (rIn.coerceIn(0, 255)) / 255f
        var g = (gIn.coerceIn(0, 255)) / 255f
        var b = (bIn.coerceIn(0, 255)) / 255f

        // 1. Exposure (EV scale) & brightness
        val evMult = 2f.pow(p.exposure * 0.85f)
        r = r * evMult + p.brightness * 0.35f
        g = g * evMult + p.brightness * 0.35f
        b = b * evMult + p.brightness * 0.35f

        // 2. White balance: temperature (warm/cool) & tint (green/magenta)
        val temp = p.temperature * 0.14f
        val tint = p.tint * 0.10f
        r *= (1f + temp + tint * 0.5f)
        g *= (1f - tint)
        b *= (1f - temp + tint * 0.5f)

        // Clamp before tonal masks
        r = r.coerceIn(0f, 1f)
        g = g.coerceIn(0f, 1f)
        b = b.coerceIn(0f, 1f)

        // 3. Highlights & shadows tonal recovery
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val shadowMask = (1f - luma).pow(2f)
        val highlightMask = luma.pow(2f)
        val toneShift = p.shadows * 0.24f * shadowMask + p.highlights * 0.24f * highlightMask
        r = (r + toneShift).coerceIn(0f, 1f)
        g = (g + toneShift).coerceIn(0f, 1f)
        b = (b + toneShift).coerceIn(0f, 1f)

        // 4. Contrast around middle grey
        r = ((r - 0.5f) * p.contrast + 0.5f).coerceIn(0f, 1f)
        g = ((g - 0.5f) * p.contrast + 0.5f).coerceIn(0f, 1f)
        b = ((b - 0.5f) * p.contrast + 0.5f).coerceIn(0f, 1f)

        // 5. Gamma curve
        val invGamma = 1f / p.gamma.coerceIn(0.4f, 2.5f)
        r = r.pow(invGamma)
        g = g.pow(invGamma)
        b = b.pow(invGamma)

        // 6. Saturation & vibrance with optional skin-tone protection
        val postLuma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val sat = if (maxC > 1e-4f) (maxC - minC) / maxC else 0f

        // Detect warm skin-tone region: R > G > B, balanced chroma, non-extreme luma
        val isWarmSkin = if (p.skinToneProtect && r > g && g > b && (r - b) > 0.05f && (r - b) < 0.55f && postLuma in 0.14f..0.90f) {
            val rgRatio = (r - g) / (r - b + 1e-4f)
            if (rgRatio in 0.18f..0.72f) 1f else 0f
        } else {
            0f
        }
        val skinDampen = if (isWarmSkin > 0f) 0.35f else 1f
        val vibranceBoost = p.vibrance * (1f - sat) * 0.65f * skinDampen
        val effSat = (1f + (p.saturation - 1f) * skinDampen + vibranceBoost).coerceIn(0f, 2.2f)

        r = (postLuma + (r - postLuma) * effSat).coerceIn(0f, 1f)
        g = (postLuma + (g - postLuma) * effSat).coerceIn(0f, 1f)
        b = (postLuma + (b - postLuma) * effSat).coerceIn(0f, 1f)

        val ri = (r * 255f).roundToInt().coerceIn(0, 255)
        val gi = (g * 255f).roundToInt().coerceIn(0, 255)
        val bi = (b * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }

    /**
     * 4x5 Android ColorMatrix approximation for low-latency Compose VideoView preview.
     * The exported MP4 runs the full per-pixel GLSL shader including tonal masks, gamma,
     * vibrance, skin-tone protection, and 3x3 unsharp sharpness.
     */
    fun buildPreviewColorMatrix(p: ColorGradeParams): FloatArray {
        val evMult = 2f.pow(p.exposure * 0.85f)
        val c = p.contrast
        val bOff = (p.brightness * 0.35f + p.shadows * 0.06f + p.highlights * 0.05f) * 255f
        val gammaLift = (1f - p.gamma) * 38f
        val t = (-0.5f * c + 0.5f) * 255f + bOff + gammaLift

        val temp = p.temperature * 0.14f
        val tint = p.tint * 0.10f
        val rW = (1f + temp + tint * 0.5f) * evMult * c
        val gW = (1f - tint) * evMult * c
        val bW = (1f - temp + tint * 0.5f) * evMult * c

        // Effective saturation blends saturation + gentle vibrance hint
        val sat = (p.saturation + p.vibrance * 0.25f).coerceIn(0f, 2f)
        val invSat = 1f - sat
        val lr = 0.2126f * invSat
        val lg = 0.7152f * invSat
        val lb = 0.0722f * invSat

        return floatArrayOf(
            (lr + sat) * rW, lg * rW, lb * rW, 0f, t,
            lr * gW, (lg + sat) * gW, lb * gW, 0f, t,
            lr * bW, lg * bW, (lb + sat) * bW, 0f, t,
            0f, 0f, 0f, 1f, 0f
        )
    }

    /**
     * Computes even-aligned target output dimensions preserving chosen aspect ratio
     * and resolution preset (never upscales unnecessarily unless user explicitly selects a higher tier).
     */
    fun computeOutputDimensions(
        srcWidth: Int,
        srcHeight: Int,
        settings: ExportSettings
    ): Pair<Int, Int> {
        val swapped = settings.rotationDegrees == 90 || settings.rotationDegrees == 270
        val effW = if (swapped) srcHeight else srcWidth
        val effH = if (swapped) srcWidth else srcHeight
        if (effW <= 0 || effH <= 0) return 1080 to 1920

        val aspect = settings.aspectRatio
        val targetShort = settings.resolution.shortSidePx

        val (scaledW, scaledH) = if (aspect != AspectRatioPreset.ORIGINAL && aspect.ratioW > 0 && aspect.ratioH > 0 && targetShort > 0) {
            if (aspect.ratioH >= aspect.ratioW) {
                val h = (targetShort.toDouble() * aspect.ratioH / aspect.ratioW).roundToInt()
                targetShort to h
            } else {
                val w = (targetShort.toDouble() * aspect.ratioW / aspect.ratioH).roundToInt()
                w to targetShort
            }
        } else {
            val (cropW, cropH) = if (aspect == AspectRatioPreset.ORIGINAL || aspect.ratioW <= 0 || aspect.ratioH <= 0) {
                effW to effH
            } else {
                val targetRatio = aspect.ratioW.toFloat() / aspect.ratioH.toFloat()
                val srcRatio = effW.toFloat() / effH.toFloat()
                if (srcRatio > targetRatio) {
                    val nw = (effH * targetRatio).roundToInt()
                    nw to effH
                } else {
                    val nh = (effW / targetRatio).roundToInt()
                    effW to nh
                }
            }
            if (targetShort <= 0) {
                cropW to cropH
            } else {
                val isPortrait = cropH >= cropW
                val scale = if (isPortrait) targetShort.toFloat() / cropW else targetShort.toFloat() / cropH
                (cropW * scale).roundToInt() to (cropH * scale).roundToInt()
            }
        }

        return ensureEven(scaledW) to ensureEven(scaledH)
    }

    private fun ensureEven(v: Int): Int {
        val safe = v.coerceAtLeast(16)
        return if (safe % 2 == 0) safe else safe + 1
    }

    /**
     * Computes total exported duration across enabled timeline segments accounting for speed factor.
     */
    fun computeTimelineOutputDurationMs(segments: List<TimelineSegmentEdit>, fallbackDurationMs: Long): Long {
        val enabled = segments.filter { it.enabled && it.endMs > it.startMs }
        if (enabled.isEmpty()) return fallbackDurationMs.coerceAtLeast(0L)
        return enabled.sumOf { seg ->
            val raw = (seg.endMs - seg.startMs).coerceAtLeast(1L)
            (raw / seg.speedFactor.coerceIn(0.25f, 4f)).toLong().coerceAtLeast(1L)
        }
    }

    /**
     * Computes text layer alpha (0..1) and vertical slide offset fraction at a given presentation timestamp.
     * Shared identically between Compose live preview and Media3 BitmapOverlay burn-in.
     */
    fun computeTextLayerAnimation(layer: TextOverlayLayer, timeMs: Long): Pair<Float, Float>? {
        if (layer.text.isBlank()) return null
        val start = layer.startMs
        val end = if (layer.endMs > start) layer.endMs else Long.MAX_VALUE
        if (timeMs < start || timeMs > end) return null

        val span = (if (end != Long.MAX_VALUE) end - start else 3000L).coerceAtLeast(200L)
        val fadeWindow = min(350L, span / 4L).coerceAtLeast(1L)
        val elapsed = timeMs - start
        val remaining = if (end != Long.MAX_VALUE) end - timeMs else Long.MAX_VALUE

        val baseAlpha = layer.opacity.coerceIn(0f, 1f)
        return when (layer.animation) {
            TextAnimation.NONE -> baseAlpha to 0f
            TextAnimation.FADE_IN_OUT -> {
                val enter = (elapsed.toFloat() / fadeWindow).coerceIn(0f, 1f)
                val exit = if (remaining < fadeWindow) (remaining.toFloat() / fadeWindow).coerceIn(0f, 1f) else 1f
                (baseAlpha * min(enter, exit)) to 0f
            }
            TextAnimation.SLIDE_UP -> {
                val enter = (elapsed.toFloat() / fadeWindow).coerceIn(0f, 1f)
                val eased = 1f - (1f - enter).pow(3f)
                val exit = if (remaining < fadeWindow) (remaining.toFloat() / fadeWindow).coerceIn(0f, 1f) else 1f
                (baseAlpha * min(enter, exit)) to ((1f - eased) * 0.04f)
            }
        }
    }

    /**
     * Real 16-bit PCM DSP processing used by RuhiAudioProcessor and unit tests.
     * Supports volume scaling, silent output, fade-in/out ramps, 1-pole 80Hz high-pass rumble filter,
     * optional peak normalization gain multiplier, and soft clipping prevention.
     */
    fun processPcmSamples(
        samples: ShortArray,
        sampleCount: Int,
        channels: Int,
        sampleRateHz: Int,
        startSampleIndex: Long,
        totalDurationSamples: Long,
        config: AudioEditConfig,
        normalizeGain: Float = 1f,
        hpState: FloatArray? = null,
        hpPrevIn: FloatArray? = null
    ) {
        val chCount = channels.coerceAtLeast(1)
        val sr = sampleRateHz.coerceAtLeast(8000)

        if (config.silentExport) {
            for (i in 0 until sampleCount) samples[i] = 0
            return
        }

        val vol = config.originalVolume.coerceIn(0f, 2.5f) * normalizeGain
        val fadeInSamples = (config.fadeInMs * sr) / 1000L
        val fadeOutSamples = (config.fadeOutMs * sr) / 1000L
        // 1-pole high-pass alpha for ~80Hz cutoff: alpha = RC / (RC + dt)
        val rc = 1.0 / (2.0 * PI * 80.0)
        val dt = 1.0 / sr.toDouble()
        val hpAlpha = (rc / (rc + dt)).toFloat()

        var frameIdx = 0
        var i = 0
        while (i < sampleCount) {
            val globalFrame = startSampleIndex + frameIdx
            var env = 1f
            if (fadeInSamples > 0L && globalFrame < fadeInSamples) {
                env *= (globalFrame.toFloat() / fadeInSamples.toFloat()).coerceIn(0f, 1f)
            }
            if (fadeOutSamples > 0L && totalDurationSamples > fadeOutSamples) {
                val rem = totalDurationSamples - globalFrame
                if (rem < fadeOutSamples) {
                    env *= (rem.toFloat() / fadeOutSamples.toFloat()).coerceIn(0f, 1f)
                }
            }

            for (c in 0 until chCount) {
                val idx = i + c
                if (idx >= sampleCount) break
                var x = samples[idx] / 32768f

                if (config.highPassNoiseFilter && hpState != null && hpPrevIn != null && c < hpState.size) {
                    val y = hpAlpha * (hpState[c] + x - hpPrevIn[c])
                    hpPrevIn[c] = x
                    hpState[c] = y
                    x = y
                }

                x *= vol * env
                if (config.preventClipping && abs(x) > 0.88f) {
                    // Smooth soft-knee saturation prevents harsh digital clipping above -1.1 dBFS
                    val sign = if (x >= 0f) 1f else -1f
                    val excess = abs(x) - 0.88f
                    x = sign * (0.88f + 0.11f * tanh(excess / 0.25f))
                }
                samples[idx] = (x.coerceIn(-1f, 0.9999f) * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            i += chCount
            frameIdx++
        }
    }

    /**
     * Generates a non-destructive list of proposed edits from Phase 2 measured evidence.
     * Deliberately skips short pauses (<600ms) and NEVER adds text, music, or watermarks automatically.
     */
    fun buildProposedActionsFromPhase2(
        meta: VideoTechnicalMetadata,
        temporalSummary: LocalTemporalSummary?,
        defectMarkers: List<FrameDefectMarker>,
        report: AnalysisReport?
    ): List<ProposedEditAction> {
        val actions = mutableListOf<ProposedEditAction>()
        val dur = meta.durationMs.coerceAtLeast(0L)

        // Confirmed black frames from local CV markers
        val blackMarkers = defectMarkers.filter { it.type.contains("Black", ignoreCase = true) }
        if (blackMarkers.isNotEmpty()) {
            blackMarkers.take(5).forEachIndexed { i, m ->
                actions.add(
                    ProposedEditAction(
                        id = "act_blk_$i",
                        title = "Cut Black Frame at ${formatTimecode(m.timestampMs)}",
                        detail = m.evidence,
                        category = "Black Frame",
                        startMs = (m.timestampMs - 80L).coerceAtLeast(0L),
                        endMs = (m.endMs + 120L).coerceAtMost(dur),
                        destructive = true,
                        approved = false
                    )
                )
            }
        }

        // Only propose cutting LONG frozen runs (>= 600ms) to preserve intentional dramatic pauses
        defectMarkers.filter { it.type.contains("Frozen", ignoreCase = true) && (it.endMs - it.timestampMs) >= 600L }
            .take(4)
            .forEachIndexed { i, m ->
                actions.add(
                    ProposedEditAction(
                        id = "act_frz_$i",
                        title = "Trim Extended Freeze (${formatTimecode(m.timestampMs)}–${formatTimecode(m.endMs)})",
                        detail = "${m.evidence}. Verify this is not an intentional pause before approving.",
                        category = "Frozen Segment",
                        startMs = m.timestampMs,
                        endMs = m.endMs,
                        destructive = true,
                        approved = false
                    )
                )
            }

        // Suggest natural smartphone colour lift if video is measurably dim or flat
        val avgLuma = temporalSummary?.avgLuminance
        val avgContrast = temporalSummary?.avgContrast
        if (avgLuma != null && avgLuma < 92f) {
            actions.add(
                ProposedEditAction(
                    id = "act_grade_luma",
                    title = "Lift Exposure & Shadows (Non-Destructive)",
                    detail = "Measured average luminance is ${"%.1f".format(avgLuma)}/255 — Vibrant Pro preset restores clarity while protecting skin tone.",
                    category = "Colour Grade",
                    startMs = 0L,
                    endMs = dur,
                    destructive = false,
                    approved = false
                )
            )
        } else if (avgContrast != null && avgContrast < 36f) {
            actions.add(
                ProposedEditAction(
                    id = "act_grade_contrast",
                    title = "Apply Natural Contrast Polish",
                    detail = "Measured average contrast std-dev is ${"%.1f".format(avgContrast)} — subtle S-curve improves depth without crushing shadows.",
                    category = "Colour Grade",
                    startMs = 0L,
                    endMs = dur,
                    destructive = false,
                    approved = false
                )
            )
        }

        // Suggest opening hook tighten only if report explicitly flags weak hook
        val hookScore = report?.categoryScores?.firstOrNull { it.key == "hook" }?.score
        if (hookScore != null && hookScore < 7.8 && dur > 5000L) {
            actions.add(
                ProposedEditAction(
                    id = "act_hook_trim",
                    title = "Tighten Opening 0.5s for Faster Hook",
                    detail = "Phase 2 hook score was ${"%.1f".format(hookScore)}/10. Review frame 00:00.50 before trimming to avoid cutting intentional expressions.",
                    category = "Hook Optimization",
                    startMs = 0L,
                    endMs = 500L,
                    destructive = true,
                    approved = false
                )
            )
        }

        return actions
    }

    /**
     * Converts approved destructive cut ranges into clean non-overlapping keep segments.
     */
    fun applyApprovedCutsToSegments(
        baseStartMs: Long,
        baseEndMs: Long,
        cutRanges: List<Pair<Long, Long>>
    ): List<TimelineSegmentEdit> {
        val safeEnd = baseEndMs.coerceAtLeast(baseStartMs + 100L)
        if (cutRanges.isEmpty()) {
            return listOf(TimelineSegmentEdit(startMs = baseStartMs, endMs = safeEnd, label = "Main Clip"))
        }
        val merged = cutRanges
            .map { (s, e) -> s.coerceIn(baseStartMs, safeEnd) to e.coerceIn(baseStartMs, safeEnd) }
            .filter { it.second > it.first }
            .sortedBy { it.first }
            .fold(mutableListOf<Pair<Long, Long>>()) { acc, cur ->
                val last = acc.lastOrNull()
                if (last != null && cur.first <= last.second + 40L) {
                    acc[acc.lastIndex] = last.first to max(last.second, cur.second)
                } else {
                    acc.add(cur)
                }
                acc
            }

        val kept = mutableListOf<TimelineSegmentEdit>()
        var cursor = baseStartMs
        for ((cs, ce) in merged) {
            if (cs - cursor >= 180L) {
                kept.add(TimelineSegmentEdit(startMs = cursor, endMs = cs, label = "Shot ${kept.size + 1}"))
            }
            cursor = max(cursor, ce)
        }
        if (safeEnd - cursor >= 180L) {
            kept.add(TimelineSegmentEdit(startMs = cursor, endMs = safeEnd, label = "Shot ${kept.size + 1}"))
        }
        return kept
    }

    /**
     * Determines whether an EditPlan can safely use instant lossless MediaMuxer copy
     * without losing any trim, cut, visual, text, timeline, speed, aspect-ratio, or audio DSP edits.
     * Delegates to RenderPlanResolver as the single source of truth.
     */
    fun canUseLosslessRemux(plan: EditPlan, durationMs: Long, sourceMeta: VideoTechnicalMetadata? = null): Boolean {
        val meta = sourceMeta ?: VideoTechnicalMetadata(
            uriString = "",
            displayName = "",
            mimeType = "video/mp4",
            fileSizeBytes = 0L,
            durationMs = durationMs.coerceAtLeast(0L),
            width = 1080,
            height = 1920,
            rotationDegrees = 0,
            displayAspectRatio = "9:16",
            averageFps = null,
            estimatedFrameCount = null,
            isVfrDetected = null,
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
            hasAudio = true,
            keyframeCountMeasured = null,
            corruptedSampleCount = 0,
            measuredBlackFrames = 0,
            measuredFrozenFrames = 0,
            measuredDuplicateFrames = 0,
            measuredSceneChanges = 0,
            timingIrregularityCount = 0
        )
        return RenderPlanResolver.resolve(plan, meta).canUseLosslessRemux
    }

    /**
     * Computes conservative per-stem headroom gain when mixing original audio + background music
     * inside Media3 Composition (which sums individual sequences without a post-mix mastering limiter).
     */
    fun computeMixHeadroomGain(
        audioPolicy: AudioPolicy,
        originalVolume: Float,
        musicVolume: Float,
        preventClipping: Boolean
    ): Float {
        if (audioPolicy != AudioPolicy.ORIGINAL_PLUS_MUSIC || !preventClipping) return 1f
        val combinedPeak = originalVolume.coerceAtLeast(0f) + musicVolume.coerceAtLeast(0f)
        return if (combinedPeak > 0.90f) {
            (0.90f / combinedPeak).coerceIn(0.25f, 1f)
        } else {
            1f
        }
    }

    /**
     * Normalizes linear peak amplitude measurement into a safe gain factor targeting -1.0 dBFS.
     */
    fun computePeakNormalizationGain(peakDbfs: Double?): Float {
        if (peakDbfs == null || peakDbfs < -55.0) return 1f
        val targetDbfs = -1.0
        val gainDb = (targetDbfs - peakDbfs).coerceIn(-6.0, 12.0)
        return 10.0.pow(gainDb / 20.0).toFloat()
    }
}
