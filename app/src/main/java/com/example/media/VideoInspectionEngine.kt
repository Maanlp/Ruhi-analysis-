package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.domain.AudioAnalysisResult
import com.example.domain.AudioSegment
import com.example.domain.ExtractedFrame
import com.example.domain.SamplingOption
import com.example.domain.VideoTechnicalMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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
    val updatedMetadata: VideoTechnicalMetadata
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

                // Measure CV stats on a small fast analysis copy (64x64 grid)
                val cvMetrics = analyzeBitmapMetrics(rawBmp, prevSampledGray)
                prevSampledGray = cvMetrics.grayGrid

                val isBlack = cvMetrics.luminanceMean < 14f && cvMetrics.contrastStdDev < 8f
                val isDup = idx > 0 && cvMetrics.motionDelta < 1.8f
                val isFrozen = idx > 0 && cvMetrics.motionDelta < 4.0f && !isBlack
                val isScene = idx > 0 && cvMetrics.motionDelta > 34f

                if (isBlack) blackCount++
                if (isDup) duplicateCount++
                if (isFrozen) frozenCount++
                if (isScene) sceneChangeCount++

                // Save crisp thumbnail (max 720px longest side) for inspector + Gemini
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
                        isBlackFrame = isBlack,
                        isFrozenFrame = isFrozen,
                        isDuplicateFrame = isDup,
                        isSceneChange = isScene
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
                    measurementNote = "No audio track detected in container."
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
                                val chunkRms = sqrt(chunkSumSq / chunkCount)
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

                AudioAnalysisResult(
                    hasAudio = true,
                    durationMs = effectiveDurationMs,
                    peakDbfs = peakDb,
                    rmsDbfs = rmsDb,
                    clippingPct = clipPct,
                    silenceSegments = silenceSegments.take(12),
                    waveformBars = bucketPeak.toList(),
                    measurementNote = if (effectiveDurationMs > 60_000L) {
                        "Measured first 60s PCM audio via Android MediaCodec."
                    } else {
                        "Measured full PCM audio track via Android MediaCodec."
                    }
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

    private data class CvMetrics(
        val luminanceMean: Float,
        val contrastStdDev: Float,
        val saturationMean: Float,
        val highlightClipPct: Float,
        val shadowCrushPct: Float,
        val sharpnessScore: Float,
        val motionDelta: Float,
        val grayGrid: IntArray
    )

    private fun analyzeBitmapMetrics(src: Bitmap, prevGray: IntArray?): CvMetrics {
        val gridW = 64
        val gridH = 64
        val small = Bitmap.createScaledBitmap(src, gridW, gridH, true)
        val pixels = IntArray(gridW * gridH)
        small.getPixels(pixels, 0, gridW, 0, 0, gridW, gridH)
        small.recycle()

        val gray = IntArray(pixels.size)
        var sumLuma = 0.0
        var sumSat = 0.0
        var highlightClip = 0
        var shadowCrush = 0
        var deltaSum = 0.0
        val hsv = FloatArray(3)

        for (i in pixels.indices) {
            val c = pixels[i]
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val luma = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)
            gray[i] = luma
            sumLuma += luma
            if (luma >= 248) highlightClip++
            if (luma <= 8) shadowCrush++
            Color.RGBToHSV(r, g, b, hsv)
            sumSat += hsv[1]
            if (prevGray != null && prevGray.size == gray.size) {
                deltaSum += abs(luma - prevGray[i])
            }
        }

        val count = pixels.size.toDouble()
        val meanLuma = sumLuma / count
        var varSum = 0.0
        for (v in gray) {
            val d = v - meanLuma
            varSum += d * d
        }
        val stdDev = sqrt(varSum / count)

        // Sobel/Laplacian energy proxy for sharpness
        var edgeSum = 0.0
        for (y in 1 until gridH - 1) {
            for (x in 1 until gridW - 1) {
                val c = gray[y * gridW + x]
                val lap = abs(4 * c - gray[(y - 1) * gridW + x] - gray[(y + 1) * gridW + x] - gray[y * gridW + x - 1] - gray[y * gridW + x + 1])
                edgeSum += lap
            }
        }
        val sharpness = edgeSum / ((gridW - 2) * (gridH - 2)).toDouble()
        val motionDelta = if (prevGray != null && prevGray.size == gray.size) (deltaSum / count).toFloat() else 0f

        return CvMetrics(
            luminanceMean = meanLuma.toFloat(),
            contrastStdDev = stdDev.toFloat(),
            saturationMean = (sumSat / count).toFloat(),
            highlightClipPct = ((highlightClip / count) * 100.0).toFloat(),
            shadowCrushPct = ((shadowCrush / count) * 100.0).toFloat(),
            sharpnessScore = sharpness.toFloat(),
            motionDelta = motionDelta,
            grayGrid = gray
        )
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
