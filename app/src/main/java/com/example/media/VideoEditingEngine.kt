package com.example.media

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import com.example.domain.AnalysisReport
import com.example.domain.EditPlan
import com.example.domain.ExportResult
import com.example.domain.WeightedScoringEngine
import com.example.domain.formatTimecode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

class VideoEditingEngine(private val context: Context) {

    /**
     * Lossless MP4 trim/remux export using Android MediaExtractor + MediaMuxer.
     * Preserves original resolution, frame rate, and codec without unnecessary re-encoding.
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

                // Preserve source rotation when user did not rotate manually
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
                    val isAudio = mime.startsWith("audio/") && !editPlan.muteAudio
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

                onProgress("Muxing trimmed MP4 (0%)...")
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
                    val sampleSize = extractor.sampleSize
                    if (sampleSize < 0) break
                    if (sampleSize > dstBuf.capacity()) {
                        dstBuf = ByteBuffer.allocate((sampleSize * 1.25).toInt().coerceAtLeast(bufferSize))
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

                    // Start at the first video sync keyframe (or any sample if no video track / trimStart=0)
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
                            onProgress("Muxing trimmed MP4 ($pct%)...")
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

            if (!outFile.exists() || outFile.length() == 0L) {
                throw IllegalStateException("Export failed: output MP4 file is empty.")
            }

            // Post-export verification via MediaMetadataRetriever
            onProgress("Verifying exported MP4...")
            val verifier = MediaMetadataRetriever()
            val vDur: Long
            val vW: Int
            val vH: Int
            val vHasAudio: Boolean
            try {
                verifier.setDataSource(outFile.absolutePath)
                vDur = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                vW = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                vH = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                vHasAudio = verifier.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            } finally {
                runCatching { verifier.release() }
            }

            if (vDur <= 0L || vW <= 0 || vH <= 0) {
                throw IllegalStateException("Exported MP4 failed decode verification.")
            }

            val hasVisualFilters = editPlan.exposureOffset != 0f || editPlan.contrastFactor != 1f ||
                editPlan.saturationFactor != 1f || editPlan.warmthOffset != 0f || editPlan.textOverlay.isNotBlank()
            val note = buildString {
                append("Verified playable MP4 (${vW}×${vH}, ${formatTimecode(vDur)}, lossless MediaMuxer copy).")
                if (editPlan.trimStartMs > 0L && kotlin.math.abs(actualStartMs - editPlan.trimStartMs) > 250L) {
                    append(" Keyframe-aligned start at ${formatTimecode(actualStartMs)}.")
                }
                if (hasVisualFilters) {
                    append(" Note: Color grading & text overlays are live-previewed non-destructively; pixel burn-in requires a GPU/FFmpeg transcode pipeline.")
                }
            }

            succeeded = true
            Result.success(
                ExportResult(
                    filePath = outFile.absolutePath,
                    fileName = outFile.name,
                    fileSizeBytes = outFile.length(),
                    durationMs = vDur,
                    width = vW,
                    height = vH,
                    hasAudio = vHasAudio,
                    exportMode = "Lossless MP4 Remux / Trim",
                    verificationNote = note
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
}
