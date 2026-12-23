package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import com.example.domain.AudioAnalysisResult
import com.example.domain.AudioSegment
import com.example.domain.ExtractedFrame
import com.example.domain.FrameDefectMarker
import com.example.domain.LocalTemporalSummary
import com.example.domain.SamplingOption
import com.example.domain.TemporalFrameSample
import com.example.domain.VideoTechnicalMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class FrameExtractionResult(
    val frames: List<ExtractedFrame>,
    val updatedMetadata: VideoTechnicalMetadata,
    val temporalSummary: LocalTemporalSummary? = null,
    val defectMarkers: List<FrameDefectMarker> = emptyList(),
    val temporalSamples: List<TemporalFrameSample> = emptyList()
)

class VideoInspectionEngine(private val context: Context) {

    fun validateVideoUri(uri: Uri): Result<Pair<String, Long>> {
        return runCatching {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri) ?: ""
            if (mime.isNotBlank() && !mime.startsWith("video/") && mime != "application/octet-stream") {
                throw IllegalArgumentException("Unsupported MIME type: $mime. Please select MP4, MOV, or WebM video.")
            }
            var name = "selected_video.mp4"
            var size = 0L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                }
            }
            if (size <= 0L) {
                resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    size = pfd.statSize.coerceAtLeast(0L)
                }
            }
            if (size == 0L) {
                throw IllegalArgumentException("File appears empty or unreadable.")
            }
            val maxAllowedBytes = 1024L * 1024L * 1024L // 1 GB safety limit on device
            if (size > maxAllowedBytes) {
                throw IllegalArgumentException("File exceeds 1 GB on-device inspection limit.")
            }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                if (hasVideo == "no" || dur <= 0L) {
                    throw IllegalArgumentException("Video could not be decoded or has zero duration.")
                }
            } finally {
                runCatching { retriever.release() }
            }
            name to size
        }
    }

    suspend fun extractMetadata(uri: Uri, displayName: String, fileSizeBytes: Long): VideoTechnicalMetadata =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            var durationMs = 0L
            var width = 0
            var height = 0
            var rotation = 0
            var bitrate: Long? = null
            var mime = context.contentResolver.getType(uri) ?: "video/mp4"
            var frameCount: Int? = null
            var hasAudio = false
            var colorStandard: String? = null
            var colorTransfer: String? = null
            var colorRange: String? = null
            var isHdr = false

            try {
                retriever.setDataSource(context, uri)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { mime = it }
                hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    frameCount = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    colorStandard = when (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_STANDARD)?.toIntOrNull()) {
                        MediaFormat.COLOR_STANDARD_BT709 -> "BT.709 (Rec.709)"
                        MediaFormat.COLOR_STANDARD_BT2020 -> "BT.2020 (HDR Wide Gamut)"
                        MediaFormat.COLOR_STANDARD_BT601_PAL -> "BT.601 PAL"
                        MediaFormat.COLOR_STANDARD_BT601_NTSC -> "BT.601 NTSC"
                        else -> null
                    }
                    colorTransfer = when (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()) {
                        MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR (BT.1886)"
                        MediaFormat.COLOR_TRANSFER_ST2084 -> "HDR10 (PQ / ST.2084)"
                        MediaFormat.COLOR_TRANSFER_HLG -> "HLG (Hybrid Log-Gamma)"
                        MediaFormat.COLOR_TRANSFER_LINEAR -> "Linear"
                        else -> null
                    }
                    colorRange = when (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_RANGE)?.toIntOrNull()) {
                        MediaFormat.COLOR_RANGE_FULL -> "Full (0-255)"
                        MediaFormat.COLOR_RANGE_LIMITED -> "Limited (16-235)"
                        else -> null
                    }
                    isHdr = colorTransfer?.contains("HDR10") == true || colorTransfer?.contains("HLG") == true
                }
            } finally {
                runCatching { retriever.release() }
            }

            // Deep track inspection via MediaExtractor
            var videoCodec: String? = null
            var audioCodec: String? = null
            var videoBitrate: Long? = bitrate
            var audioBitrate: Long? = null
            var audioSampleRate: Int? = null
            var audioChannels: Int? = null
            var measuredFps: Double? = null
            var isVfr: Boolean? = null
            var keyframeCount: Int? = null
            var timingIrregularities = 0
            var corruptedSamples = 0

            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                var videoTrackIdx = -1
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val trackMime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (trackMime.startsWith("video/") && videoTrackIdx == -1) {
                        videoTrackIdx = i
                        videoCodec = trackMime.removePrefix("video/").uppercase()
                        if (width == 0 && fmt.containsKey(MediaFormat.KEY_WIDTH)) width = fmt.getInteger(MediaFormat.KEY_WIDTH)
                        if (height == 0 && fmt.containsKey(MediaFormat.KEY_HEIGHT)) height = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                        if (fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                            videoBitrate = fmt.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                        }
                        if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                            measuredFps = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull()
                                ?: runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull()
                        }
                        if (colorStandard == null && fmt.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
                            colorStandard = when (fmt.getInteger(MediaFormat.KEY_COLOR_STANDARD)) {
                                MediaFormat.COLOR_STANDARD_BT709 -> "BT.709"
                                MediaFormat.COLOR_STANDARD_BT2020 -> "BT.2020"
                                else -> "Standard ${fmt.getInteger(MediaFormat.KEY_COLOR_STANDARD)}"
                            }
                        }
                        if (colorTransfer == null && fmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                            val ct = fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
                            colorTransfer = when (ct) {
                                MediaFormat.COLOR_TRANSFER_ST2084 -> "HDR10 PQ"
                                MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
                                MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR"
                                else -> null
                            }
                            if (ct == MediaFormat.COLOR_TRANSFER_ST2084 || ct == MediaFormat.COLOR_TRANSFER_HLG) isHdr = true
                        }
                    } else if (trackMime.startsWith("audio/")) {
                        hasAudio = true
                        audioCodec = trackMime.removePrefix("audio/").uppercase()
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            audioSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            audioChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                            audioBitrate = fmt.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                        }
                    }
                }

                // Sample timestamps to measure keyframes, VFR vs CFR, actual FPS
                if (videoTrackIdx >= 0) {
                    extractor.selectTrack(videoTrackIdx)
                    val deltas = mutableListOf<Long>()
                    var prevTs = -1L
                    var samples = 0
                    var keyframes = 0
                    val maxScanSamples = 1800
                    while (samples < maxScanSamples) {
                        val ts = extractor.sampleTime
                        if (ts < 0L) break
                        if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            keyframes++
                        }
                        if (prevTs >= 0L) {
                            val d = ts - prevTs
                            if (d > 0L) {
                                deltas.add(d)
                            } else if (d < 0L) {
                                // B-frame reorder is normal; only count extreme gaps later
                            }
                        }
                        prevTs = ts
                        samples++
                        if (!extractor.advance()) break
                    }
                    if (samples > 0) {
                        keyframeCount = keyframes
                        if (frameCount == null && samples < maxScanSamples) {
                            frameCount = samples
                        }
                        if (deltas.size > 5) {
                            val sorted = deltas.sorted()
                            val median = sorted[sorted.size / 2].coerceAtLeast(1L)
                            val outliers = deltas.count { abs(it - median) > median * 0.28 }
                            timingIrregularities = outliers
                            isVfr = outliers > (deltas.size * 0.08)
                            if (measuredFps == null && durationMs > 0L && samples < maxScanSamples) {
                                measuredFps = ((samples * 1000.0) / durationMs * 100.0).roundToInt() / 100.0
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                corruptedSamples++
            } finally {
                runCatching { extractor.release() }
            }

            val effW = if (rotation == 90 || rotation == 270) height else width
            val effH = if (rotation == 90 || rotation == 270) width else height
            val aspectRatio = computeAspectRatio(effW, effH)
            val estFrames = frameCount ?: if (measuredFps != null && durationMs > 0L) {
                ((measuredFps * durationMs) / 1000.0).roundToInt()
            } else null

            VideoTechnicalMetadata(
                uriString = uri.toString(),
                displayName = displayName,
                mimeType = mime,
                fileSizeBytes = fileSizeBytes,
                durationMs = durationMs,
                width = width,
                height = height,
                rotationDegrees = rotation,
                displayAspectRatio = aspectRatio,
                averageFps = measuredFps,
                estimatedFrameCount = estFrames,
                isVfrDetected = isVfr,
                videoCodec = videoCodec,
                audioCodec = audioCodec,
                videoBitrateBps = videoBitrate,
                audioBitrateBps = audioBitrate,
                colorStandard = colorStandard,
                colorTransfer = colorTransfer,
                colorRange = colorRange,
                isHdr = isHdr,
                audioSampleRateHz = audioSampleRate,
                audioChannelCount = audioChannels,
                hasAudio = hasAudio,
                keyframeCountMeasured = keyframeCount,
                corruptedSampleCount = corruptedSamples,
                measuredBlackFrames = 0,
                measuredFrozenFrames = 0,
                measuredDuplicateFrames = 0,
                measuredSceneChanges = 0,
                timingIrregularityCount = timingIrregularities
            )
        }

    /**
     * Genuine sequential frame decoding using Android MediaExtractor + MediaCodec in byte-buffer/Image mode.
     * In [inspectAllFrames] = true (Full Frame Analysis), EVERY successfully decoded frame is measured locally
     * on a compact 64x64 YUV grid (constant memory, no full-res Bitmap retention), while only a bounded set
     * of representative and anomaly frames are saved as JPEG thumbnails for the Frame Inspector & Gemini.
     *
     * Falls back cleanly to [extractFramesAndInspectCV] if the device decoder cannot expose CPU-readable
     * YUV_420_888 images, recording the limitation explicitly.
     */
    suspend fun decodeAndInspectFramesSequentially(
        uri: Uri,
        metadata: VideoTechnicalMetadata,
        projectId: String,
        samplingOption: SamplingOption,
        inspectAllFrames: Boolean,
        maxSavedThumbnails: Int = 36,
        onProgress: (decoded: Int, estimatedTotal: Int, savedThumbnails: Int) -> Unit = { _, _, _ -> }
    ): FrameExtractionResult = withContext(Dispatchers.IO) {
        val startElapsed = SystemClock.elapsedRealtime()
        val outDir = File(context.cacheDir, "frames/$projectId").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val estimatedTotal = (metadata.estimatedFrameCount ?: 0).coerceAtLeast(1)
        val durationMs = metadata.durationMs.coerceAtLeast(100L)
        val minInspectGapMs = if (inspectAllFrames) 0L else (1000f / samplingOption.fps).toLong().coerceAtLeast(100L)
        val saveStepMs = (durationMs / maxSavedThumbnails.coerceAtLeast(4)).coerceAtLeast(250L)

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val samples = mutableListOf<TemporalFrameSample>()
        val savedFrames = mutableListOf<ExtractedFrame>()
        var decodedCount = 0
        var skippedCount = 0
        var decoderLabel = "MediaCodec (YUV)"
        var fellBackToRetriever = false
        var fallbackReason: String? = null
        var decodeTruncated = false
        var decodeTruncationReason: String? = null

        try {
            extractor.setDataSource(context, uri, null)
            var videoTrackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoTrackIdx = i
                    format = fmt
                    break
                }
            }
            if (videoTrackIdx < 0 || format == null) {
                throw IllegalStateException("No decodable video track found.")
            }

            extractor.selectTrack(videoTrackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            // Request CPU-readable flexible YUV420 output so getOutputImage() works without EGL surface
            format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )

            codec = MediaCodec.createDecoderByType(mime)
            decoderLabel = codec.name
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEOS = false
            var sawOutputEOS = false
            var prevGray: IntArray? = null
            var prevDeltaLuma: Float? = null
            var prevMeanLuma: Float? = null
            var lastInspectedPtsMs = -10_000L
            var lastSavedPtsMs = -10_000L
            var stallTicks = 0
            val maxStallTicks = 250
            // Hard safety ceiling for ultra-long clips to avoid runaway mobile runtime
            val maxDecodedSafetyCap = if (inspectAllFrames) 3600 else 1800

            while (!sawOutputEOS && decodedCount < maxDecodedSafetyCap && stallTicks < maxStallTicks) {
                coroutineContext.ensureActive()
                var madeProgress = false

                if (!sawInputEOS) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEOS = true
                            } else {
                                val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, extractor.sampleFlags)
                                extractor.advance()
                            }
                            madeProgress = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, 0)
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000L)
                if (outIdx >= 0) {
                    madeProgress = true
                    val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val ptsMs = (bufferInfo.presentationTimeUs / 1000L).coerceAtLeast(0L)

                    if (bufferInfo.size > 0) {
                        val currentDecodedIdx = decodedCount++
                        val shouldInspect = inspectAllFrames ||
                            currentDecodedIdx == 0 ||
                            (ptsMs - lastInspectedPtsMs) >= minInspectGapMs

                        if (shouldInspect) {
                            var image: android.media.Image? = null
                            try {
                                image = codec.getOutputImage(outIdx)
                                val rgbGrid = image?.let { FrameMetricsAnalyzer.extractRgbGridFromYuvImage(it) }
                                if (image != null && rgbGrid != null) {
                                    val metrics = FrameMetricsAnalyzer.analyzeRgbGrid(
                                        rgbPixels = rgbGrid,
                                        width = FrameMetricsAnalyzer.GRID_SIZE,
                                        height = FrameMetricsAnalyzer.GRID_SIZE,
                                        prevGray = prevGray,
                                        prevDeltaLuma = prevDeltaLuma,
                                        prevMeanLuma = prevMeanLuma,
                                        frameIndex = samples.size
                                    )
                                    val curDeltaLuma = prevMeanLuma?.let { metrics.luminanceMean - it }
                                    prevGray = metrics.grayGrid
                                    prevDeltaLuma = curDeltaLuma
                                    prevMeanLuma = metrics.luminanceMean
                                    lastInspectedPtsMs = ptsMs

                                    samples.add(
                                        TemporalFrameSample(
                                            decodedIndex = currentDecodedIdx,
                                            timestampMs = ptsMs,
                                            luminanceMean = metrics.luminanceMean,
                                            contrastStdDev = metrics.contrastStdDev,
                                            saturationMean = metrics.saturationMean,
                                            highlightClipPct = metrics.highlightClipPct,
                                            shadowCrushPct = metrics.shadowCrushPct,
                                            sharpnessScore = metrics.sharpnessScore,
                                            noiseEstimate = metrics.noiseEstimate,
                                            blockinessScore = metrics.blockinessScore,
                                            warmthIndex = metrics.warmthIndex,
                                            motionDeltaFromPrev = metrics.motionDelta,
                                            flickerDelta = metrics.flickerDelta,
                                            isBlackFrame = metrics.isBlackFrame,
                                            isDuplicateFrame = metrics.isDuplicateFrame,
                                            isFrozenFrame = metrics.isFrozenFrame,
                                            isSceneChange = metrics.isSceneChange,
                                            isBlurryFrame = metrics.isBlurryFrame,
                                            isExposureJump = metrics.isExposureJump
                                        )
                                    )

                                    val isAnomaly = metrics.isBlackFrame ||
                                        metrics.isFlickerSpike ||
                                        metrics.isExposureJump
                                    val allowCutReserve = metrics.isSceneChange && savedFrames.size < (maxSavedThumbnails + 16)
                                    val shouldSave = allowCutReserve || (savedFrames.size < maxSavedThumbnails && (
                                        savedFrames.isEmpty() ||
                                            (ptsMs - lastSavedPtsMs) >= saveStepMs ||
                                            (isAnomaly && (ptsMs - lastSavedPtsMs) >= 180L)
                                        ))
                                    if (shouldSave) {
                                        val saved = saveYuvImageThumbnail(
                                            image = image,
                                            outDir = outDir,
                                            saveIndex = savedFrames.size,
                                            timestampMs = ptsMs,
                                            rotationDegrees = metadata.rotationDegrees,
                                            maxLongSide = 720
                                        )
                                        if (saved != null) {
                                            lastSavedPtsMs = ptsMs
                                            savedFrames.add(
                                                ExtractedFrame(
                                                    index = savedFrames.size,
                                                    timestampMs = ptsMs,
                                                    filePath = saved.first.absolutePath,
                                                    width = saved.second,
                                                    height = saved.third,
                                                    luminanceMean = metrics.luminanceMean,
                                                    contrastStdDev = metrics.contrastStdDev,
                                                    saturationMean = metrics.saturationMean,
                                                    highlightClipPct = metrics.highlightClipPct,
                                                    shadowCrushPct = metrics.shadowCrushPct,
                                                    sharpnessScore = metrics.sharpnessScore,
                                                    motionDeltaFromPrev = metrics.motionDelta,
                                                    isBlackFrame = metrics.isBlackFrame,
                                                    isFrozenFrame = metrics.isFrozenFrame,
                                                    isDuplicateFrame = metrics.isDuplicateFrame,
                                                    isSceneChange = metrics.isSceneChange,
                                                    noiseEstimate = metrics.noiseEstimate,
                                                    blockinessScore = metrics.blockinessScore,
                                                    warmthIndex = metrics.warmthIndex,
                                                    flickerDelta = metrics.flickerDelta,
                                                    isBlurryFrame = metrics.isBlurryFrame,
                                                    isExposureJump = metrics.isExposureJump,
                                                    decodedFrameIndex = currentDecodedIdx,
                                                    isExactDecoded = true,
                                                    retrievalMethod = "mediacodec_sequential"
                                                )
                                            )
                                        }
                                    }
                                } else {
                                    skippedCount++
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                skippedCount++
                            } finally {
                                runCatching { image?.close() }
                            }
                        } else {
                            skippedCount++
                        }

                        if (currentDecodedIdx == 0 || currentDecodedIdx % 10 == 0 || isEos) {
                            onProgress(decodedCount, estimatedTotal, savedFrames.size)
                        }
                    }

                    codec.releaseOutputBuffer(outIdx, false)
                    if (isEos) sawOutputEOS = true
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEOS) {
                    stallTicks += 5
                }
                stallTicks = if (madeProgress) 0 else stallTicks + 1
            }

            if (!sawOutputEOS && samples.isNotEmpty()) {
                decodeTruncated = true
                decodeTruncationReason = when {
                    decodedCount >= maxDecodedSafetyCap ->
                        "Sequential decode stopped at $maxDecodedSafetyCap-frame mobile safety cap before end of stream."
                    stallTicks >= maxStallTicks ->
                        "Sequential decode stopped early due to decoder stall after $decodedCount frame(s)."
                    else ->
                        "Sequential decode stopped before end of stream after $decodedCount frame(s)."
                }
            }

            if (samples.isEmpty()) {
                fellBackToRetriever = true
                fallbackReason = "MediaCodec ($decoderLabel) did not yield CPU-readable YUV images; fell back to MediaMetadataRetriever."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fellBackToRetriever = true
            fallbackReason = "MediaCodec sequential decode unavailable (${e.localizedMessage ?: "codec error"}); fell back to MediaMetadataRetriever."
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }

        if (fellBackToRetriever) {
            val fallback = extractFramesAndInspectCV(
                uri = uri,
                metadata = metadata,
                projectId = projectId,
                samplingOption = if (inspectAllFrames) SamplingOption.FPS_5 else samplingOption,
                maxExtractedFrames = maxSavedThumbnails,
                onProgress = { done, total -> onProgress(done, total, done) }
            )
            val fbSamples = fallback.frames.map { f ->
                TemporalFrameSample(
                    decodedIndex = f.decodedFrameIndex,
                    timestampMs = f.timestampMs,
                    luminanceMean = f.luminanceMean,
                    contrastStdDev = f.contrastStdDev,
                    saturationMean = f.saturationMean,
                    highlightClipPct = f.highlightClipPct,
                    shadowCrushPct = f.shadowCrushPct,
                    sharpnessScore = f.sharpnessScore,
                    noiseEstimate = f.noiseEstimate,
                    blockinessScore = f.blockinessScore,
                    warmthIndex = f.warmthIndex,
                    motionDeltaFromPrev = f.motionDeltaFromPrev,
                    flickerDelta = f.flickerDelta,
                    isBlackFrame = f.isBlackFrame,
                    isDuplicateFrame = f.isDuplicateFrame,
                    isFrozenFrame = f.isFrozenFrame,
                    isSceneChange = f.isSceneChange,
                    isBlurryFrame = f.isBlurryFrame,
                    isExposureJump = f.isExposureJump
                )
            }
            val elapsedMs = (SystemClock.elapsedRealtime() - startElapsed).coerceAtLeast(1L)
            val (summary, markers) = FrameMetricsAnalyzer.buildTemporalSummary(
                samples = fbSamples,
                decodedFrameCount = fbSamples.size,
                skippedFrameCount = (estimatedTotal - fbSamples.size).coerceAtLeast(0),
                processingTimeMs = elapsedMs,
                decoderName = "MediaMetadataRetriever (fallback)",
                usedSequentialMediaCodec = false,
                decoderFallbackReason = fallbackReason,
                decodeTruncated = decodeTruncated,
                decodeTruncationReason = decodeTruncationReason
            )
            return@withContext fallback.copy(
                temporalSummary = summary,
                defectMarkers = markers,
                temporalSamples = fbSamples
            )
        }

        // Stage 1 cut-pair planning: ensure every planned cut boundary pair & endpoint has a saved thumbnail
        val plan = FrameSelectionPlanner.planSelection(samples = samples, cap = maxSavedThumbnails)
        val mergedFrames = ensurePlannedThumbnailsSaved(
            uri = uri,
            outDir = outDir,
            rotationDegrees = metadata.rotationDegrees,
            existingFrames = savedFrames,
            samples = samples,
            plannedSampleIndices = plan.selectedSampleIndices,
            maxSavedThumbnails = maxSavedThumbnails
        )

        val elapsedMs = (SystemClock.elapsedRealtime() - startElapsed).coerceAtLeast(1L)
        val approxCount = mergedFrames.count { !it.isExactDecoded }
        val extraLimits = buildList {
            if (!inspectAllFrames) {
                add("Local sequential decode sampled frames at ${samplingOption.label}; switch to Full Frame Analysis to inspect every decoded frame.")
            }
            if (approxCount > 0) {
                add("$approxCount cut-pair/boundary thumbnail(s) retrieved via targeted MediaMetadataRetriever seek (labeled approximate when sync fallback was used).")
            }
        }
        val (summary, markers) = FrameMetricsAnalyzer.buildTemporalSummary(
            samples = samples,
            decodedFrameCount = decodedCount,
            skippedFrameCount = skippedCount,
            processingTimeMs = elapsedMs,
            decoderName = decoderLabel,
            usedSequentialMediaCodec = true,
            extraLimitations = extraLimits,
            decoderFallbackReason = fallbackReason,
            decodeTruncated = decodeTruncated,
            decodeTruncationReason = decodeTruncationReason
        )
        val updatedMeta = metadata.copy(
            measuredBlackFrames = summary.blackFrameTimestampsMs.size,
            measuredFrozenFrames = summary.frozenSegmentsCount,
            measuredDuplicateFrames = summary.duplicateFramesCount,
            measuredSceneChanges = summary.totalSceneCutCount
        )
        onProgress(decodedCount, maxOf(decodedCount, estimatedTotal), mergedFrames.size)
        FrameExtractionResult(
            frames = mergedFrames,
            updatedMetadata = updatedMeta,
            temporalSummary = summary,
            defectMarkers = markers,
            temporalSamples = samples
        )
    }

    /**
     * Ensures thumbnails exist for every planned [TemporalFrameSample] index (especially cut before/after pairs
     * whose timestamp fell between normally spaced thumbnails), then enforces [maxSavedThumbnails] strictly
     * without dropping cut pairs or clip endpoints.
     */
    private suspend fun ensurePlannedThumbnailsSaved(
        uri: Uri,
        outDir: File,
        rotationDegrees: Int,
        existingFrames: List<ExtractedFrame>,
        samples: List<TemporalFrameSample>,
        plannedSampleIndices: List<Int>,
        maxSavedThumbnails: Int
    ): List<ExtractedFrame> {
        val byDecodedIdx = existingFrames.associateBy { it.decodedFrameIndex }.toMutableMap()
        val missingSamples = plannedSampleIndices
            .mapNotNull { samples.getOrNull(it) }
            .filter { s ->
                val exact = byDecodedIdx[s.decodedIndex]
                exact == null && existingFrames.none { abs(it.timestampMs - s.timestampMs) <= 20L }
            }

        if (missingSamples.isNotEmpty()) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                for (s in missingSamples) {
                    coroutineContext.ensureActive()
                    val tsUs = s.timestampMs.coerceAtLeast(0L) * 1000L
                    var method = "targeted_closest_seek"
                    var exact = false
                    var rawBmp = retriever.getFrameAtTime(tsUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (rawBmp == null) {
                        rawBmp = retriever.getFrameAtTime(tsUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        method = "approximate_seek_fallback"
                        exact = false
                    }
                    if (rawBmp != null) {
                        val saved = try {
                            saveBitmapThumbnail(rawBmp, outDir, s.decodedIndex, s.timestampMs, rotationDegrees = 0, maxLongSide = 720)
                        } finally {
                            rawBmp.recycle()
                        }
                        if (saved != null) {
                            byDecodedIdx[s.decodedIndex] = ExtractedFrame(
                                index = 0,
                                timestampMs = s.timestampMs,
                                filePath = saved.first.absolutePath,
                                width = saved.second,
                                height = saved.third,
                                luminanceMean = s.luminanceMean,
                                contrastStdDev = s.contrastStdDev,
                                saturationMean = s.saturationMean,
                                highlightClipPct = s.highlightClipPct,
                                shadowCrushPct = s.shadowCrushPct,
                                sharpnessScore = s.sharpnessScore,
                                motionDeltaFromPrev = s.motionDeltaFromPrev,
                                isBlackFrame = s.isBlackFrame,
                                isFrozenFrame = s.isFrozenFrame,
                                isDuplicateFrame = s.isDuplicateFrame,
                                isSceneChange = s.isSceneChange,
                                noiseEstimate = s.noiseEstimate,
                                blockinessScore = s.blockinessScore,
                                warmthIndex = s.warmthIndex,
                                flickerDelta = s.flickerDelta,
                                isBlurryFrame = s.isBlurryFrame,
                                isExposureJump = s.isExposureJump,
                                decodedFrameIndex = s.decodedIndex,
                                isExactDecoded = exact,
                                retrievalMethod = method
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep whatever frames were already decoded; missing pairs will be honestly reported as unavailable.
            } finally {
                runCatching { retriever.release() }
            }
        }

        val sortedAll = byDecodedIdx.values.sortedWith(compareBy<ExtractedFrame>({ it.timestampMs }, { it.decodedFrameIndex }))
        val plannedDecodedSet = plannedSampleIndices.mapNotNull { samples.getOrNull(it)?.decodedIndex }.toSet()

        val kept = if (sortedAll.size <= maxSavedThumbnails) {
            sortedAll
        } else {
            val priority = sortedAll.filter { it.decodedFrameIndex in plannedDecodedSet || it.isSceneChange || it.isBlackFrame }
            val result = linkedSetOf<ExtractedFrame>()
            priority.forEach { if (result.size < maxSavedThumbnails) result.add(it) }
            val remaining = sortedAll.filter { it !in result }
            if (result.size < maxSavedThumbnails && remaining.isNotEmpty()) {
                val needed = maxSavedThumbnails - result.size
                val step = remaining.size.toFloat() / needed.coerceAtLeast(1)
                var pos = 0f
                while (result.size < maxSavedThumbnails && pos < remaining.size) {
                    result.add(remaining[pos.toInt().coerceIn(0, remaining.lastIndex)])
                    pos += step
                }
            }
            // Delete orphaned JPEG thumbnails outside the capped set
            val keptPaths = result.map { it.filePath }.toSet()
            sortedAll.forEach { if (it.filePath !in keptPaths) runCatching { File(it.filePath).delete() } }
            result.sortedWith(compareBy<ExtractedFrame>({ it.timestampMs }, { it.decodedFrameIndex }))
        }
        return kept.mapIndexed { idx, f -> f.copy(index = idx) }
    }

    /**
     * Retrieves missing JPEG thumbnails for targeted timestamps (used by retry/analysis flows when a planned
     * cut boundary pair is absent from disk). Always marks sync-fallback seeks as non-exact.
     */
    suspend fun retrieveFramesForTimestamps(
        uri: Uri,
        projectId: String,
        existingFrames: List<ExtractedFrame>,
        targetSamples: List<TemporalFrameSample>,
        maxTotalFrames: Int
    ): List<ExtractedFrame> = withContext(Dispatchers.IO) {
        if (targetSamples.isEmpty()) return@withContext existingFrames
        val outDir = File(context.cacheDir, "frames/$projectId").apply { mkdirs() }
        ensurePlannedThumbnailsSaved(
            uri = uri,
            outDir = outDir,
            rotationDegrees = 0,
            existingFrames = existingFrames,
            samples = targetSamples,
            plannedSampleIndices = targetSamples.indices.toList(),
            maxSavedThumbnails = maxOf(maxTotalFrames, existingFrames.size)
        )
    }

    private fun saveBitmapThumbnail(
        rawBmp: Bitmap,
        outDir: File,
        decodedIndex: Int,
        timestampMs: Long,
        rotationDegrees: Int,
        maxLongSide: Int
    ): Triple<File, Int, Int>? {
        val rotated = if (rotationDegrees % 360 != 0) {
            val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, matrix, true)
        } else rawBmp
        val scaled = scaleBitmapMaxSide(rotated, maxLongSide)
        if (scaled !== rotated && rotated !== rawBmp) rotated.recycle()
        val file = File(outDir, "cut_%04d_%d.jpg".format(decodedIndex, timestampMs))
        return try {
            FileOutputStream(file).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 84, fos)
            }
            Triple(file, scaled.width, scaled.height)
        } finally {
            if (scaled !== rawBmp && scaled !== rotated) scaled.recycle()
            if (rotated !== rawBmp && !rotated.isRecycled) rotated.recycle()
        }
    }

    /**
     * Extracts a single full-resolution source frame at [timestampMs] for saving/sharing from Frame Inspector.
     */
    suspend fun extractSingleHighResFrame(
        uri: Uri,
        timestampMs: Long,
        projectId: String
    ): Result<File> = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        var outFile: File? = null
        try {
            val outDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val safeProj = projectId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(12).ifBlank { "frame" }
            val file = File(outDir, "ruhi_noir_${safeProj}_${timestampMs}ms.jpg")
            outFile = file

            retriever.setDataSource(context, uri)
            val bmp = retriever.getFrameAtTime(timestampMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(timestampMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: throw IllegalStateException("Could not decode frame at ${timestampMs}ms.")
            try {
                FileOutputStream(file).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, fos)
                }
            } finally {
                bmp.recycle()
            }
            if (!file.exists() || file.length() <= 0L) {
                throw IllegalStateException("Extracted frame file is empty.")
            }
            Result.success(file)
        } catch (e: CancellationException) {
            outFile?.delete()
            throw e
        } catch (e: Exception) {
            outFile?.delete()
            Result.failure(e)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun saveYuvImageThumbnail(
        image: android.media.Image,
        outDir: File,
        saveIndex: Int,
        timestampMs: Long,
        rotationDegrees: Int,
        maxLongSide: Int
    ): Triple<File, Int, Int>? {
        val nv21 = FrameMetricsAnalyzer.yuv420ImageToNv21(image) ?: return null
        val crop = image.cropRect
        val rawW = crop.width()
        val rawH = crop.height()
        if (rawW <= 0 || rawH <= 0) return null

        val jpegStream = ByteArrayOutputStream()
        val yuv = YuvImage(nv21, ImageFormat.NV21, rawW, rawH, null)
        if (!yuv.compressToJpeg(Rect(0, 0, rawW, rawH), 86, jpegStream)) return null
        val jpegBytes = jpegStream.toByteArray()

        val sampleSize = run {
            var s = 1
            val longest = maxOf(rawW, rawH)
            while ((longest / s) > maxLongSide * 2) s *= 2
            s
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts) ?: return null
        val rotated = if (rotationDegrees % 360 != 0) {
            val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            val rBmp = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rBmp !== decoded) decoded.recycle()
            rBmp
        } else decoded
        val scaled = scaleBitmapMaxSide(rotated, maxLongSide)
        if (scaled !== rotated) rotated.recycle()

        val file = File(outDir, "frame_%03d_%d.jpg".format(saveIndex, timestampMs))
        return try {
            FileOutputStream(file).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos)
            }
            Triple(file, scaled.width, scaled.height)
        } finally {
            scaled.recycle()
        }
    }

    suspend fun extractFramesAndInspectCV(
        uri: Uri,
        metadata: VideoTechnicalMetadata,
        projectId: String,
        samplingOption: SamplingOption,
        maxExtractedFrames: Int = 36,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): FrameExtractionResult = withContext(Dispatchers.IO) {
        val outDir = File(context.cacheDir, "frames/$projectId").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val durationMs = metadata.durationMs.coerceAtLeast(100L)
        val stepMs = (1000f / samplingOption.fps).toLong().coerceAtLeast(100L)
        val targetTimestamps = mutableListOf<Long>()

        // Always include first frame, first-3-second hook samples, and last frame
        targetTimestamps.add(0L)
        var t = stepMs
        while (t < durationMs - 80L && targetTimestamps.size < maxExtractedFrames - 1) {
            targetTimestamps.add(t)
            t += stepMs
        }
        if (durationMs > 200L) targetTimestamps.add((durationMs - 60L).coerceAtLeast(0L))
        val uniqueTimestamps = targetTimestamps.distinct().sorted().take(maxExtractedFrames)

        val retriever = MediaMetadataRetriever()
        val extracted = mutableListOf<ExtractedFrame>()
        var prevSampledGray: IntArray? = null
        var prevDeltaLuma: Float? = null
        var prevMeanLuma: Float? = null
        var blackCount = 0
        var frozenCount = 0
        var duplicateCount = 0
        var sceneChangeCount = 0

        try {
            retriever.setDataSource(context, uri)
            val option = if (samplingOption.fps >= 5f) {
                MediaMetadataRetriever.OPTION_CLOSEST
            } else {
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            }

            val targetLongSide = 720
            val estLongSide = maxOf(metadata.width, metadata.height)
            val (scaledW, scaledH) = if (estLongSide > targetLongSide && metadata.width > 0 && metadata.height > 0) {
                val r = targetLongSide.toFloat() / estLongSide.toFloat()
                (metadata.width * r).roundToInt().coerceAtLeast(1) to (metadata.height * r).roundToInt().coerceAtLeast(1)
            } else {
                0 to 0
            }

            uniqueTimestamps.forEachIndexed { idx, tsMs ->
                coroutineContext.ensureActive()
                val rawBmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && scaledW > 0 && scaledH > 0) {
                    retriever.getScaledFrameAtTime(tsMs * 1000L, option, scaledW, scaledH)
                        ?: retriever.getFrameAtTime(tsMs * 1000L, option)
                        ?: retriever.getFrameAtTime(tsMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                } else {
                    retriever.getFrameAtTime(tsMs * 1000L, option)
                        ?: retriever.getFrameAtTime(tsMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                } ?: return@forEachIndexed

                val grid = FrameMetricsAnalyzer.extractRgbGridFromBitmap(rawBmp)
                val cvMetrics = FrameMetricsAnalyzer.analyzeRgbGrid(
                    rgbPixels = grid,
                    width = FrameMetricsAnalyzer.GRID_SIZE,
                    height = FrameMetricsAnalyzer.GRID_SIZE,
                    prevGray = prevSampledGray,
                    prevDeltaLuma = prevDeltaLuma,
                    prevMeanLuma = prevMeanLuma,
                    frameIndex = idx
                )
                val curDeltaLuma = prevMeanLuma?.let { cvMetrics.luminanceMean - it }
                prevSampledGray = cvMetrics.grayGrid
                prevDeltaLuma = curDeltaLuma
                prevMeanLuma = cvMetrics.luminanceMean

                if (cvMetrics.isBlackFrame) blackCount++
                if (cvMetrics.isDuplicateFrame) duplicateCount++
                if (cvMetrics.isFrozenFrame) frozenCount++
                if (cvMetrics.isSceneChange) sceneChangeCount++

                val saveBmp = scaleBitmapMaxSide(rawBmp, 720)
                val file = File(outDir, "frame_%03d_%d.jpg".format(idx, tsMs))
                FileOutputStream(file).use { fos ->
                    saveBmp.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                }
                if (saveBmp !== rawBmp) saveBmp.recycle()
                val w = rawBmp.width
                val h = rawBmp.height
                rawBmp.recycle()

                extracted.add(
                    ExtractedFrame(
                        index = extracted.size,
                        timestampMs = tsMs,
                        filePath = file.absolutePath,
                        width = w,
                        height = h,
                        luminanceMean = cvMetrics.luminanceMean,
                        contrastStdDev = cvMetrics.contrastStdDev,
                        saturationMean = cvMetrics.saturationMean,
                        highlightClipPct = cvMetrics.highlightClipPct,
                        shadowCrushPct = cvMetrics.shadowCrushPct,
                        sharpnessScore = cvMetrics.sharpnessScore,
                        motionDeltaFromPrev = cvMetrics.motionDelta,
                        isBlackFrame = cvMetrics.isBlackFrame,
                        isFrozenFrame = cvMetrics.isFrozenFrame,
                        isDuplicateFrame = cvMetrics.isDuplicateFrame,
                        isSceneChange = cvMetrics.isSceneChange,
                        noiseEstimate = cvMetrics.noiseEstimate,
                        blockinessScore = cvMetrics.blockinessScore,
                        warmthIndex = cvMetrics.warmthIndex,
                        flickerDelta = cvMetrics.flickerDelta,
                        isBlurryFrame = cvMetrics.isBlurryFrame,
                        isExposureJump = cvMetrics.isExposureJump,
                        decodedFrameIndex = idx,
                        isExactDecoded = option == MediaMetadataRetriever.OPTION_CLOSEST,
                        retrievalMethod = if (option == MediaMetadataRetriever.OPTION_CLOSEST) "retriever_closest_fallback" else "retriever_sync_fallback"
                    )
                )
                onProgress(idx + 1, uniqueTimestamps.size)
            }
        } finally {
            runCatching { retriever.release() }
        }

        val updatedMeta = metadata.copy(
            measuredBlackFrames = blackCount,
            measuredFrozenFrames = frozenCount,
            measuredDuplicateFrames = duplicateCount,
            measuredSceneChanges = sceneChangeCount
        )
        FrameExtractionResult(extracted, updatedMeta)
    }

    suspend fun readMediaDurationMs(uri: Uri): Long = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun analyzeAudio(uri: Uri, durationMs: Long, hasAudioHint: Boolean): AudioAnalysisResult =
        withContext(Dispatchers.IO) {
            if (!hasAudioHint) {
                return@withContext AudioAnalysisResult(
                    hasAudio = false,
                    durationMs = durationMs,
                    peakDbfs = null,
                    rmsDbfs = null,
                    clippingPct = null,
                    silenceSegments = emptyList(),
                    waveformBars = emptyList(),
                    measurementNote = "No audio track detected in container — treated as intentionally silent (no score penalty).",
                    speechClarityNote = "Silent video (no audio track).",
                    lipSyncVerified = false,
                    lipSyncNote = "N/A — confirmed non-speech clip (no audio track present).",
                    isIntentionallySilent = true,
                    speechStatus = "non_speech"
                )
            }
            val effectiveDurationMs = if (durationMs > 0L) durationMs else readMediaDurationMs(uri)

            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(context, uri, null)
                var audioTrack = -1
                var format: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        audioTrack = i
                        format = fmt
                        break
                    }
                }
                if (audioTrack < 0 || format == null) {
                    return@withContext AudioAnalysisResult(
                        hasAudio = false,
                        durationMs = durationMs,
                        peakDbfs = null,
                        rmsDbfs = null,
                        clippingPct = null,
                        silenceSegments = emptyList(),
                        waveformBars = emptyList(),
                        measurementNote = "No decodable audio stream found."
                    )
                }

                extractor.selectTrack(audioTrack)
                val mime = format.getString(MediaFormat.KEY_MIME)!!
                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(format, null, null, 0)
                codec.start()

                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEOS = false
                var sawOutputEOS = false
                var totalSamples = 0L
                var clippedSamples = 0L
                var sumSquares = 0.0
                var maxAbs = 0
                val barBuckets = 48
                val bucketPeak = FloatArray(barBuckets)
                val silenceSegments = mutableListOf<AudioSegment>()
                val chunkDbs = mutableListOf<Double>()
                val abruptTransitions = mutableListOf<Long>()
                var prevChunkDb: Double? = null
                var silenceStartMs: Long? = null
                val maxDecodeMs = minOf(effectiveDurationMs.coerceAtLeast(1000L), 60_000L)
                var processedEndUs = 0L
                var stallTicks = 0
                val maxStallTicks = 250

                while (!sawOutputEOS && processedEndUs < maxDecodeMs * 1000L && stallTicks < maxStallTicks) {
                    coroutineContext.ensureActive()
                    var madeProgress = false
                    if (!sawInputEOS) {
                        val inIdx = codec.dequeueInputBuffer(5000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    sawInputEOS = true
                                } else {
                                    val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                    codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                    extractor.advance()
                                }
                                madeProgress = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, 0)
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 5000L)
                    if (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size >= 2) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            var chunkMax = 0
                            var chunkCount = 0
                            var chunkSumSq = 0.0
                            while (shortBuf.hasRemaining()) {
                                val s = shortBuf.get().toInt()
                                val a = abs(s)
                                if (a > maxAbs) maxAbs = a
                                if (a > chunkMax) chunkMax = a
                                if (a >= 32600) clippedSamples++
                                val norm = s / 32768.0
                                sumSquares += norm * norm
                                chunkSumSq += norm * norm
                                totalSamples++
                                chunkCount++
                            }
                            val tsMs = (bufferInfo.presentationTimeUs / 1000L).coerceAtLeast(0L)
                            processedEndUs = bufferInfo.presentationTimeUs
                            val bucket = ((tsMs.toFloat() / maxDecodeMs.coerceAtLeast(1L)) * (barBuckets - 1))
                                .roundToInt().coerceIn(0, barBuckets - 1)
                            val chunkPeakNorm = (chunkMax / 32768f).coerceIn(0f, 1f)
                            if (chunkPeakNorm > bucketPeak[bucket]) bucketPeak[bucket] = chunkPeakNorm

                            if (chunkCount > 0) {
                                val chunkRms = sqrt(chunkSumSq / chunkCount).coerceAtLeast(0.00001)
                                val chunkDb = 20.0 * log10(chunkRms)
                                if (chunkDbs.size < 2000) chunkDbs.add(chunkDb)
                                val prev = prevChunkDb
                                if (prev != null && abs(chunkDb - prev) > 18.0 && abruptTransitions.size < 16) {
                                    if (abruptTransitions.isEmpty() || (tsMs - abruptTransitions.last()) > 350L) {
                                        abruptTransitions.add(tsMs)
                                    }
                                }
                                prevChunkDb = chunkDb

                                if (chunkRms < 0.008) {
                                    if (silenceStartMs == null) silenceStartMs = tsMs
                                } else {
                                    val sStart = silenceStartMs
                                    if (sStart != null && tsMs - sStart >= 750L) {
                                        silenceSegments.add(AudioSegment(sStart, tsMs, "Silence / Pause"))
                                    }
                                    silenceStartMs = null
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        madeProgress = true
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEOS = true
                        }
                    } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEOS) {
                        stallTicks += 5
                        if (stallTicks >= maxStallTicks) break
                    }
                    stallTicks = if (madeProgress) 0 else stallTicks + 1
                }

                silenceStartMs?.let { sStart ->
                    val endMs = (processedEndUs / 1000L).coerceAtLeast(sStart)
                    if (endMs - sStart >= 750L) {
                        silenceSegments.add(AudioSegment(sStart, endMs, "Trailing Silence"))
                    }
                }

                if (totalSamples == 0L) {
                    return@withContext AudioAnalysisResult(
                        hasAudio = true,
                        durationMs = durationMs,
                        peakDbfs = null,
                        rmsDbfs = null,
                        clippingPct = null,
                        silenceSegments = emptyList(),
                        waveformBars = emptyList(),
                        measurementNote = "Audio track present, PCM sample decoding returned 0 samples."
                    )
                }

                val peakNorm = (maxAbs / 32768.0).coerceAtLeast(0.00001)
                val rmsNorm = sqrt(sumSquares / totalSamples).coerceAtLeast(0.00001)
                val peakDb = ((20.0 * log10(peakNorm)) * 10.0).roundToInt() / 10.0
                val rmsDb = ((20.0 * log10(rmsNorm)) * 10.0).roundToInt() / 10.0
                val clipPct = (((clippedSamples.toDouble() / totalSamples) * 100.0) * 100.0).roundToInt() / 100.0

                val noiseFloorDb = if (chunkDbs.size >= 5) {
                    val sorted = chunkDbs.sorted()
                    val idx10 = (sorted.size * 0.10).toInt().coerceIn(0, sorted.lastIndex)
                    (sorted[idx10] * 10.0).roundToInt() / 10.0
                } else null
                val snrEstDb = noiseFloorDb?.let { ((rmsDb - it).coerceAtLeast(0.0) * 10.0).roundToInt() / 10.0 }
                val isSilentTrack = maxAbs < 120

                val clarityNote = when {
                    isSilentTrack -> "Near-zero signal energy — treated as intentionally silent (no penalty)."
                    clipPct > 0.5 -> "Measured clipping (${clipPct}% samples near 0 dBFS); consider limiter or peak trim if audible."
                    snrEstDb != null && snrEstDb < 10.0 -> "Measured low noise-floor separation (${noiseFloorDb} dBFS floor, est. SNR ${snrEstDb} dB). Quiet ambience alone is not defective; listen to verify clarity."
                    else -> "Clean dynamic range measured; PCM stats cannot confirm dialogue presence or intelligibility (verify by listening)."
                }

                AudioAnalysisResult(
                    hasAudio = true,
                    durationMs = effectiveDurationMs,
                    peakDbfs = peakDb,
                    rmsDbfs = rmsDb,
                    clippingPct = clipPct,
                    silenceSegments = silenceSegments.take(12),
                    waveformBars = bucketPeak.toList(),
                    measurementNote = if (effectiveDurationMs > 60_000L) {
                        "Measured first 60s PCM audio via Android MediaCodec. RMS/SNR reflect signal level only — not dialogue or lip-sync quality."
                    } else {
                        "Measured full PCM audio track via Android MediaCodec. RMS/SNR reflect signal level only — not dialogue or lip-sync quality."
                    },
                    noiseFloorDbfs = noiseFloorDb,
                    snrEstimateDb = snrEstDb,
                    abruptTransitionCount = abruptTransitions.size,
                    abruptTransitionTimestampsMs = abruptTransitions,
                    speechClarityNote = clarityNote,
                    lipSyncVerified = false,
                    lipSyncNote = if (isSilentTrack) {
                        "N/A — confirmed non-speech clip (near-zero audio energy)."
                    } else {
                        "Unverified — PCM audio statistics cannot verify mouth alignment or dialogue."
                    },
                    isIntentionallySilent = isSilentTrack,
                    speechStatus = if (isSilentTrack) "non_speech" else "unknown"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AudioAnalysisResult(
                    hasAudio = true,
                    durationMs = durationMs,
                    peakDbfs = null,
                    rmsDbfs = null,
                    clippingPct = null,
                    silenceSegments = emptyList(),
                    waveformBars = emptyList(),
                    measurementNote = "Audio track detected; decode unavailable (${e.localizedMessage ?: "codec error"})."
                )
            } finally {
                runCatching { codec?.stop(); codec?.release() }
                runCatching { extractor.release() }
            }
        }

    fun loadBitmapForGemini(filePath: String, maxSide: Int = 512): Bitmap? {
        val file = File(filePath)
        if (!file.exists() || !file.canRead() || file.length() <= 0L) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        val maxDim = maxOf(rawW, rawH)
        while ((maxDim / sampleSize) > maxSide * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val orig = BitmapFactory.decodeFile(filePath, decodeOpts) ?: return null
        val scaled = scaleBitmapMaxSide(orig, maxSide)
        if (scaled !== orig) orig.recycle()
        return scaled
    }

    private fun scaleBitmapMaxSide(src: Bitmap, maxSide: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (longest <= maxSide || longest <= 0) return src
        val ratio = maxSide.toFloat() / longest.toFloat()
        val nw = (w * ratio).roundToInt().coerceAtLeast(1)
        val nh = (h * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private fun computeAspectRatio(w: Int, h: Int): String {
        if (w <= 0 || h <= 0) return "Unknown"
        val g = gcd(w, h)
        val rw = w / g
        val rh = h / g
        val ratio = w.toDouble() / h.toDouble()
        return when {
            abs(ratio - (9.0 / 16.0)) < 0.03 -> "9:16"
            abs(ratio - (16.0 / 9.0)) < 0.03 -> "16:9"
            abs(ratio - 1.0) < 0.03 -> "1:1"
            abs(ratio - (4.0 / 5.0)) < 0.03 -> "4:5"
            abs(ratio - (3.0 / 4.0)) < 0.03 -> "3:4"
            else -> "$rw:$rh"
        }
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = abs(a)
        var y = abs(b)
        while (y != 0) {
            val t = x % y
            x = y
            y = t
        }
        return x.coerceAtLeast(1)
    }
}
