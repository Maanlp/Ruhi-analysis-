package com.example.media

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.media.Image
import com.example.domain.FrameDefectMarker
import com.example.domain.IssueSeverity
import com.example.domain.LocalTemporalSummary
import com.example.domain.TemporalFrameSample
import com.example.domain.formatTimecode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure compact grid metrics computed from a decoded frame without holding full-resolution Bitmaps in RAM.
 * Safe for pure JVM unit testing via [analyzeRgbGrid].
 */
data class GridFrameMetrics(
    val luminanceMean: Float,
    val contrastStdDev: Float,
    val saturationMean: Float,
    val highlightClipPct: Float,
    val shadowCrushPct: Float,
    val sharpnessScore: Float,
    val noiseEstimate: Float,
    val blockinessScore: Float,
    val warmthIndex: Float,
    val motionDelta: Float,
    val flickerDelta: Float,
    val isBlackFrame: Boolean,
    val isDuplicateFrame: Boolean,
    val isFrozenFrame: Boolean,
    val isSceneChange: Boolean,
    val isBlurryFrame: Boolean,
    val isFlickerSpike: Boolean,
    val isExposureJump: Boolean,
    val grayGrid: IntArray
)

object FrameMetricsAnalyzer {
    const val GRID_SIZE = 64

    /**
     * Converts a 64x64 RGB byte/int grid into measurable cinematography & temporal metrics.
     * Each entry in [rgbPixels] is a packed 0xRRGGBB int.
     */
    fun analyzeRgbGrid(
        rgbPixels: IntArray,
        width: Int = GRID_SIZE,
        height: Int = GRID_SIZE,
        prevGray: IntArray? = null,
        prevDeltaLuma: Float? = null,
        prevMeanLuma: Float? = null,
        frameIndex: Int = 0
    ): GridFrameMetrics {
        val count = (width * height).coerceAtLeast(1)
        require(rgbPixels.size >= count) { "rgbPixels size (${rgbPixels.size}) < width*height ($count)" }

        val gray = IntArray(count)
        var sumLuma = 0.0
        var sumSat = 0.0
        var sumWarmth = 0.0
        var highlightClip = 0
        var shadowCrush = 0
        var deltaSum = 0.0

        for (i in 0 until count) {
            val c = rgbPixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF

            val luma = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)
            gray[i] = luma
            sumLuma += luma
            if (luma >= 248) highlightClip++
            if (luma <= 8) shadowCrush++

            val maxCh = max(r, max(g, b))
            val minCh = min(r, min(g, b))
            val sat = if (maxCh == 0) 0.0 else (maxCh - minCh).toDouble() / maxCh.toDouble()
            sumSat += sat
            sumWarmth += (r - b) / 255.0

            if (prevGray != null && prevGray.size == count) {
                deltaSum += abs(luma - prevGray[i])
            }
        }

        val meanLuma = sumLuma / count
        var varSum = 0.0
        for (v in gray) {
            val d = v - meanLuma
            varSum += d * d
        }
        val stdDev = sqrt(varSum / count)

        // Laplacian edge energy proxy for sharpness + high-frequency residual for flat-area noise
        var edgeSum = 0.0
        var edgeCount = 0
        var noiseSum = 0.0
        var noiseSamples = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val c = gray[y * width + x]
                val up = gray[(y - 1) * width + x]
                val dn = gray[(y + 1) * width + x]
                val lf = gray[y * width + x - 1]
                val rt = gray[y * width + x + 1]
                val lap = abs(4 * c - up - dn - lf - rt)
                edgeSum += lap
                edgeCount++

                val localMaxDiff = max(max(abs(c - up), abs(c - dn)), max(abs(c - lf), abs(c - rt)))
                if (localMaxDiff <= 18) {
                    val avgNeighbors = (up + dn + lf + rt) / 4.0
                    noiseSum += abs(c - avgNeighbors)
                    noiseSamples++
                }
            }
        }
        val sharpness = if (edgeCount > 0) edgeSum / edgeCount else 0.0
        val noiseEst = if (noiseSamples > 0) noiseSum / noiseSamples else 0.0

        // 8x8 macroblock boundary discontinuity proxy for compression blockiness
        var boundaryGrad = 0.0
        var boundaryCount = 0
        var interiorGrad = 0.0
        var interiorCount = 0
        for (y in 0 until height) {
            for (x in 1 until width) {
                val g = abs(gray[y * width + x] - gray[y * width + x - 1]).toDouble()
                if (x % 8 == 0) {
                    boundaryGrad += g
                    boundaryCount++
                } else {
                    interiorGrad += g
                    interiorCount++
                }
            }
        }
        val bMean = if (boundaryCount > 0) boundaryGrad / boundaryCount else 0.0
        val iMean = if (interiorCount > 0) interiorGrad / interiorCount else 0.0
        val blockiness = when {
            iMean > 0.5 -> ((bMean / iMean) - 1.0).coerceAtLeast(0.0)
            bMean > 6.0 -> (bMean / 10.0).coerceAtMost(5.0)
            else -> 0.0
        }

        val motionDelta = if (prevGray != null && prevGray.size == count) (deltaSum / count).toFloat() else 0f
        val meanLumaFloat = meanLuma.toFloat()
        val deltaLuma = if (prevMeanLuma != null) meanLumaFloat - prevMeanLuma else 0f
        val isScene = frameIndex > 0 && motionDelta > 34f
        val flickerDelta = if (prevDeltaLuma != null && !isScene) {
            // Detect sign-reversing rapid luminance oscillation (classic temporal flicker)
            if ((deltaLuma * prevDeltaLuma) < 0f) abs(deltaLuma - prevDeltaLuma) else 0f
        } else {
            0f
        }

        val isBlack = meanLuma < 14.0 && stdDev < 8.0
        val isDup = frameIndex > 0 && motionDelta < 1.5f
        val isFrozen = frameIndex > 0 && motionDelta < 3.6f && !isBlack
        val isBlurry = !isBlack && stdDev > 10.0 && sharpness < 7.5
        val isFlicker = frameIndex > 1 && !isScene && flickerDelta > 14f
        val isExposureJump = frameIndex > 0 && !isScene && abs(deltaLuma) > 22f

        return GridFrameMetrics(
            luminanceMean = meanLumaFloat,
            contrastStdDev = stdDev.toFloat(),
            saturationMean = (sumSat / count).toFloat(),
            highlightClipPct = ((highlightClip.toDouble() / count) * 100.0).toFloat(),
            shadowCrushPct = ((shadowCrush.toDouble() / count) * 100.0).toFloat(),
            sharpnessScore = sharpness.toFloat(),
            noiseEstimate = noiseEst.toFloat(),
            blockinessScore = blockiness.toFloat(),
            warmthIndex = (sumWarmth / count).toFloat(),
            motionDelta = motionDelta,
            flickerDelta = flickerDelta,
            isBlackFrame = isBlack,
            isDuplicateFrame = isDup,
            isFrozenFrame = isFrozen,
            isSceneChange = isScene,
            isBlurryFrame = isBlurry,
            isFlickerSpike = isFlicker,
            isExposureJump = isExposureJump,
            grayGrid = gray
        )
    }

    /**
     * Extracts a compact 64x64 packed RGB grid from a Bitmap.
     */
    fun extractRgbGridFromBitmap(src: Bitmap, gridSize: Int = GRID_SIZE): IntArray {
        val small = if (src.width == gridSize && src.height == gridSize) src else {
            Bitmap.createScaledBitmap(src, gridSize, gridSize, true)
        }
        val pixels = IntArray(gridSize * gridSize)
        small.getPixels(pixels, 0, gridSize, 0, 0, gridSize, gridSize)
        if (small !== src) small.recycle()
        return pixels
    }

    /**
     * Directly downsamples a MediaCodec YUV_420_888 [Image] into a 64x64 packed RGB grid
     * with zero intermediate full-resolution Bitmap allocation.
     */
    fun extractRgbGridFromYuvImage(image: Image, gridSize: Int = GRID_SIZE): IntArray? {
        if (image.format != ImageFormat.YUV_420_888 || image.planes.size < 3) return null
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return null

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        val out = IntArray(gridSize * gridSize)
        for (gy in 0 until gridSize) {
            val sy = ((gy + 0.5f) * h / gridSize).toInt().coerceIn(0, h - 1)
            val cy = (sy / 2).coerceIn(0, (h / 2) - 1)
            for (gx in 0 until gridSize) {
                val sx = ((gx + 0.5f) * w / gridSize).toInt().coerceIn(0, w - 1)
                val cx = (sx / 2).coerceIn(0, (w / 2) - 1)

                val yIdx = sy * yRowStride + sx * yPixStride
                val uIdx = cy * uRowStride + cx * uPixStride
                val vIdx = cy * vRowStride + cx * vPixStride
                if (yIdx >= yBuf.limit() || uIdx >= uBuf.limit() || vIdx >= vBuf.limit()) {
                    out[gy * gridSize + gx] = Color.BLACK
                    continue
                }

                val y = (yBuf.get(yIdx).toInt() and 0xFF)
                val u = (uBuf.get(uIdx).toInt() and 0xFF) - 128
                val v = (vBuf.get(vIdx).toInt() and 0xFF) - 128

                val r = (y + 1.402f * v).roundToInt().coerceIn(0, 255)
                val g = (y - 0.344136f * u - 0.714136f * v).roundToInt().coerceIn(0, 255)
                val b = (y + 1.772f * u).roundToInt().coerceIn(0, 255)
                out[gy * gridSize + gx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    /**
     * Converts a MediaCodec YUV_420_888 [Image] to NV21 byte array for compact JPEG thumbnail compression.
     */
    fun yuv420ImageToNv21(image: Image): ByteArray? {
        if (image.format != ImageFormat.YUV_420_888 || image.planes.size < 3) return null
        val crop = image.cropRect
        val w = crop.width()
        val h = crop.height()
        if (w <= 0 || h <= 0) return null

        val ySize = w * h
        val uvSize = (w / 2) * (h / 2) * 2
        val nv21 = ByteArray(ySize + uvSize)

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        var outPos = 0
        for (row in 0 until h) {
            val srcRow = (crop.top + row) * yRowStride
            if (yPixStride == 1 && srcRow + crop.left + w <= yBuf.limit()) {
                yBuf.position(srcRow + crop.left)
                yBuf.get(nv21, outPos, w)
                outPos += w
            } else {
                for (col in 0 until w) {
                    val idx = srcRow + (crop.left + col) * yPixStride
                    nv21[outPos++] = if (idx < yBuf.limit()) yBuf.get(idx) else 0
                }
            }
        }

        val cw = w / 2
        val ch = h / 2
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        for (row in 0 until ch) {
            val baseU = (crop.top / 2 + row) * uRowStride
            val baseV = (crop.top / 2 + row) * vRowStride
            for (col in 0 until cw) {
                val uIdx = baseU + (crop.left / 2 + col) * uPixStride
                val vIdx = baseV + (crop.left / 2 + col) * vPixStride
                nv21[outPos++] = if (vIdx < vBuf.limit()) vBuf.get(vIdx) else 128.toByte()
                nv21[outPos++] = if (uIdx < uBuf.limit()) uBuf.get(uIdx) else 128.toByte()
            }
        }
        return nv21
    }

    /**
     * Computes summary statistics and timestamped local defect markers from sequential frame samples.
     */
    fun buildTemporalSummary(
        samples: List<TemporalFrameSample>,
        decodedFrameCount: Int,
        skippedFrameCount: Int,
        processingTimeMs: Long,
        decoderName: String,
        usedSequentialMediaCodec: Boolean,
        extraLimitations: List<String> = emptyList(),
        decoderFallbackReason: String? = null,
        decodeTruncated: Boolean = false,
        decodeTruncationReason: String? = null
    ): Pair<LocalTemporalSummary, List<FrameDefectMarker>> {
        if (samples.isEmpty()) {
            val summary = LocalTemporalSummary(
                decodedFrameCount = decodedFrameCount,
                inspectedFrameCount = 0,
                skippedFrameCount = skippedFrameCount,
                processingTimeMs = processingTimeMs,
                decoderName = decoderName,
                usedSequentialMediaCodec = usedSequentialMediaCodec,
                blackFrameTimestampsMs = emptyList(),
                frozenSegmentsCount = 0,
                duplicateFramesCount = 0,
                flickerEventCount = 0,
                blurryFrameCount = 0,
                blockyFrameCount = 0,
                exposureShiftCount = 0,
                sceneCutTimestampsMs = emptyList(),
                avgLuminance = 0f,
                avgContrast = 0f,
                avgSaturation = 0f,
                avgSharpness = 0f,
                avgNoiseEstimate = 0f,
                avgBlockiness = 0f,
                avgWarmthIndex = 0f,
                dynamicRangeProxy = 0f,
                limitations = (extraLimitations + listOfNotNull(decoderFallbackReason, decodeTruncationReason) + "No frames could be decoded for local inspection.").distinct(),
                totalSceneCutCount = 0,
                sceneCutListTruncated = false,
                decoderFallbackUsed = !usedSequentialMediaCodec,
                decoderFallbackReason = decoderFallbackReason,
                decodeTruncated = decodeTruncated,
                decodeTruncationReason = decodeTruncationReason
            )
            return summary to emptyList()
        }

        val blackTs = mutableListOf<Long>()
        val sceneTs = mutableListOf<Long>()
        var frozenRuns = 0
        var inFrozenRun = false
        var frozenStartMs = 0L
        var dupCount = 0
        var flickerCount = 0
        var blurryCount = 0
        var blockyCount = 0
        var expShiftCount = 0

        var sumLuma = 0.0
        var sumContrast = 0.0
        var sumSat = 0.0
        var sumSharp = 0.0
        var sumNoise = 0.0
        var sumBlock = 0.0
        var sumWarmth = 0.0
        var minLuma = Float.MAX_VALUE
        var maxLuma = Float.MIN_VALUE

        val markers = mutableListOf<FrameDefectMarker>()

        samples.forEachIndexed { i, s ->
            sumLuma += s.luminanceMean
            sumContrast += s.contrastStdDev
            sumSat += s.saturationMean
            sumSharp += s.sharpnessScore
            sumNoise += s.noiseEstimate
            sumBlock += s.blockinessScore
            sumWarmth += s.warmthIndex
            if (s.luminanceMean < minLuma) minLuma = s.luminanceMean
            if (s.luminanceMean > maxLuma) maxLuma = s.luminanceMean

            if (s.isBlackFrame) {
                blackTs.add(s.timestampMs)
                if (markers.size < 60) {
                    markers.add(
                        FrameDefectMarker(
                            id = "CV-BLK-${s.decodedIndex}",
                            timestampMs = s.timestampMs,
                            endMs = s.timestampMs,
                            category = "Technical",
                            type = "Black Frame",
                            severity = IssueSeverity.MAJOR,
                            evidence = "Luminance ${"%.1f".format(s.luminanceMean)}/255, contrast ${"%.1f".format(s.contrastStdDev)}",
                            decodedFrameIndex = s.decodedIndex
                        )
                    )
                }
            }
            if (s.isDuplicateFrame) dupCount++
            if (s.isFrozenFrame) {
                if (!inFrozenRun) {
                    inFrozenRun = true
                    frozenStartMs = s.timestampMs
                }
            } else if (inFrozenRun) {
                val span = s.timestampMs - frozenStartMs
                if (span >= 400L) {
                    frozenRuns++
                    if (markers.size < 60) {
                        markers.add(
                            FrameDefectMarker(
                                id = "CV-FRZ-${s.decodedIndex}",
                                timestampMs = frozenStartMs,
                                endMs = s.timestampMs,
                                category = "Motion",
                                type = "Frozen Segment",
                                severity = IssueSeverity.MODERATE,
                                evidence = "Minimal pixel motion delta over ${span}ms (${formatTimecode(frozenStartMs)}–${formatTimecode(s.timestampMs)})",
                                decodedFrameIndex = s.decodedIndex
                            )
                        )
                    }
                }
                inFrozenRun = false
            }

            if (s.isSceneChange) sceneTs.add(s.timestampMs)

            if (s.flickerDelta > 14f && !s.isSceneChange) {
                flickerCount++
                if (markers.size < 60) {
                    markers.add(
                        FrameDefectMarker(
                            id = "CV-FLK-${s.decodedIndex}",
                            timestampMs = s.timestampMs,
                            endMs = s.timestampMs,
                            category = "Temporal",
                            type = "Luminance Flicker",
                            severity = IssueSeverity.MODERATE,
                            evidence = "Rapid alternating brightness swing (flicker delta ${"%.1f".format(s.flickerDelta)})",
                            decodedFrameIndex = s.decodedIndex
                        )
                    )
                }
            }

            if (s.isBlurryFrame) {
                blurryCount++
                if (blurryCount <= 8 && markers.size < 60) {
                    markers.add(
                        FrameDefectMarker(
                            id = "CV-BLR-${s.decodedIndex}",
                            timestampMs = s.timestampMs,
                            endMs = s.timestampMs,
                            category = "Cinematography",
                            type = "Soft Focus / Blur",
                            severity = IssueSeverity.MINOR,
                            evidence = "Low Laplacian edge energy (${"%.1f".format(s.sharpnessScore)}) despite scene contrast (${"%.1f".format(s.contrastStdDev)})",
                            decodedFrameIndex = s.decodedIndex
                        )
                    )
                }
            }

            if (s.blockinessScore > 0.35f) {
                blockyCount++
            }

            if (s.isExposureJump) {
                expShiftCount++
                if (expShiftCount <= 6 && markers.size < 60) {
                    markers.add(
                        FrameDefectMarker(
                            id = "CV-EXP-${s.decodedIndex}",
                            timestampMs = s.timestampMs,
                            endMs = s.timestampMs,
                            category = "Cinematography",
                            type = "Exposure Jump",
                            severity = IssueSeverity.MINOR,
                            evidence = "Abrupt luminance change without scene cut at ${formatTimecode(s.timestampMs)}",
                            decodedFrameIndex = s.decodedIndex
                        )
                    )
                }
            }

            if (s.highlightClipPct > 12f && i % 3 == 0 && markers.size < 60) {
                markers.add(
                    FrameDefectMarker(
                        id = "CV-CLP-${s.decodedIndex}",
                        timestampMs = s.timestampMs,
                        endMs = s.timestampMs,
                        category = "Cinematography",
                        type = "Highlight Clipping",
                        severity = IssueSeverity.MINOR,
                        evidence = "${"%.1f".format(s.highlightClipPct)}% pixels clipped near pure white (≥248/255)",
                        decodedFrameIndex = s.decodedIndex
                    )
                )
            }
        }

        if (inFrozenRun) {
            val endMs = samples.last().timestampMs
            if (endMs - frozenStartMs >= 400L) {
                frozenRuns++
                markers.add(
                    FrameDefectMarker(
                        id = "CV-FRZ-END",
                        timestampMs = frozenStartMs,
                        endMs = endMs,
                        category = "Motion",
                        type = "Trailing Frozen Segment",
                        severity = IssueSeverity.MODERATE,
                        evidence = "Minimal motion through end of clip (${endMs - frozenStartMs}ms)",
                        decodedFrameIndex = samples.last().decodedIndex
                    )
                )
            }
        }

        val n = samples.size.toDouble()
        val cutListMax = 64
        val cutListTruncated = sceneTs.size > cutListMax
        val limitations = buildList {
            add("On-device face-embedding model is not bundled; character identity is evaluated visually by Gemini against uploaded references (no fabricated similarity %).")
            add("Lip-sync verification is marked unverified unless clip is confirmed non-speech; PCM statistics alone cannot verify mouth alignment or dialogue.")
            add("Local temporal checks use luminance/block deltas on a 64×64 grid rather than dense GPU optical flow.")
            if (skippedFrameCount > 0) {
                add("$skippedFrameCount frame(s) were skipped or could not be converted during decoding.")
            }
            if (cutListTruncated) {
                add("Detected ${sceneTs.size} scene cuts; displayed list capped at $cutListMax timestamps (exact total preserved).")
            }
            if (decodeTruncated && !decodeTruncationReason.isNullOrBlank()) {
                add(decodeTruncationReason)
            }
            if (!usedSequentialMediaCodec && !decoderFallbackReason.isNullOrBlank()) {
                add(decoderFallbackReason)
            }
            addAll(extraLimitations)
        }.distinct()

        val summary = LocalTemporalSummary(
            decodedFrameCount = decodedFrameCount,
            inspectedFrameCount = samples.size,
            skippedFrameCount = skippedFrameCount,
            processingTimeMs = processingTimeMs,
            decoderName = decoderName,
            usedSequentialMediaCodec = usedSequentialMediaCodec,
            blackFrameTimestampsMs = blackTs.take(20),
            frozenSegmentsCount = frozenRuns,
            duplicateFramesCount = dupCount,
            flickerEventCount = flickerCount,
            blurryFrameCount = blurryCount,
            blockyFrameCount = blockyCount,
            exposureShiftCount = expShiftCount,
            sceneCutTimestampsMs = sceneTs.take(cutListMax),
            avgLuminance = (sumLuma / n).toFloat(),
            avgContrast = (sumContrast / n).toFloat(),
            avgSaturation = (sumSat / n).toFloat(),
            avgSharpness = (sumSharp / n).toFloat(),
            avgNoiseEstimate = (sumNoise / n).toFloat(),
            avgBlockiness = (sumBlock / n).toFloat(),
            avgWarmthIndex = (sumWarmth / n).toFloat(),
            dynamicRangeProxy = (maxLuma - minLuma).coerceAtLeast(0f),
            limitations = limitations,
            totalSceneCutCount = sceneTs.size,
            sceneCutListTruncated = cutListTruncated,
            decoderFallbackUsed = !usedSequentialMediaCodec,
            decoderFallbackReason = decoderFallbackReason,
            decodeTruncated = decodeTruncated,
            decodeTruncationReason = decodeTruncationReason
        )
        return summary to markers.sortedBy { it.timestampMs }
    }
}
