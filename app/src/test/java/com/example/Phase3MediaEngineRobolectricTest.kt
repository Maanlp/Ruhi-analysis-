package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.example.domain.AudioEditConfig
import com.example.domain.EditPlan
import com.example.domain.TextAnimation
import com.example.domain.TextOverlayLayer
import com.example.media.RuhiAudioProcessor
import com.example.media.TextLayerBitmapOverlay
import com.example.media.VideoEditingEngine
import com.example.media.VideoInspectionEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase3MediaEngineRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `TextLayerBitmapOverlay renders pixels during active window and stays clear outside`() {
        val layer = TextOverlayLayer(
            text = "RUHI NOIR",
            startMs = 1000L,
            endMs = 4000L,
            posX = 0.5f,
            posY = 0.5f,
            backgroundEnabled = true,
            animation = TextAnimation.NONE
        )

        val bmpActive = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
        bmpActive.eraseColor(Color.TRANSPARENT)
        TextLayerBitmapOverlay.renderLayersToCanvas(Canvas(bmpActive), 360, 640, listOf(layer), timeMs = 2000L)

        var nonTransparentActive = 0
        for (y in 0 until 640 step 4) {
            for (x in 0 until 360 step 4) {
                if (Color.alpha(bmpActive.getPixel(x, y)) > 0) nonTransparentActive++
            }
        }
        bmpActive.recycle()
        assertTrue("Expected rendered text overlay pixels at active timestamp, got 0", nonTransparentActive > 20)

        val bmpOutside = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
        bmpOutside.eraseColor(Color.TRANSPARENT)
        TextLayerBitmapOverlay.renderLayersToCanvas(Canvas(bmpOutside), 360, 640, listOf(layer), timeMs = 500L)

        var nonTransparentOutside = 0
        for (y in 0 until 640 step 4) {
            for (x in 0 until 360 step 4) {
                if (Color.alpha(bmpOutside.getPixel(x, y)) > 0) nonTransparentOutside++
            }
        }
        bmpOutside.recycle()
        assertEquals("Expected zero rendered pixels outside timestamp window", 0, nonTransparentOutside)
    }

    @Test
    fun `RuhiAudioProcessor zeroes silent output and processes PCM ByteBuffer`() {
        val proc = RuhiAudioProcessor(
            config = AudioEditConfig(silentExport = true),
            totalDurationMs = 1000L
        )
        proc.configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        proc.flush()

        val inBuf = ByteBuffer.allocateDirect(200).order(ByteOrder.LITTLE_ENDIAN)
        repeat(100) { inBuf.putShort(15000) }
        inBuf.flip()

        proc.queueInput(inBuf)
        val out = proc.output
        assertEquals(200, out.remaining())
        out.order(ByteOrder.LITTLE_ENDIAN)
        repeat(100) {
            assertEquals(0.toShort(), out.short)
        }
    }

    @Test
    fun `VideoEditingEngine queries encoder capabilities and handles invalid exports cleanly`() = runTest {
        val engine = VideoEditingEngine(context)
        val caps = engine.getDeviceEncoderCapabilities()
        assertNotNull(caps.summary)
        assertTrue(caps.summary.contains("H.264"))

        val missing = File(context.cacheDir, "missing_p3_${System.currentTimeMillis()}.mp4")
        val res = engine.exportEditedVideo(
            sourceUri = Uri.fromFile(missing),
            projectName = "test_invalid",
            sourceMeta = null,
            sourceAudio = null,
            editPlan = EditPlan()
        )
        assertTrue(res.isFailure)

        val inspector = VideoInspectionEngine(context)
        val verifyRes = engine.verifyExportedMp4WithPhase2(
            exportedFilePath = missing.absolutePath,
            originalMeta = com.example.domain.VideoTechnicalMetadata(
                uriString = "", displayName = "a.mp4", mimeType = "video/mp4",
                fileSizeBytes = 0L, durationMs = 0L, width = 0, height = 0,
                rotationDegrees = 0, displayAspectRatio = "9:16", averageFps = null,
                estimatedFrameCount = null, isVfrDetected = null, videoCodec = null,
                audioCodec = null, videoBitrateBps = null, audioBitrateBps = null,
                colorStandard = null, colorTransfer = null, colorRange = null, isHdr = false,
                audioSampleRateHz = null, audioChannelCount = null, hasAudio = false,
                keyframeCountMeasured = null, corruptedSampleCount = 0, measuredBlackFrames = 0,
                measuredFrozenFrames = 0, measuredDuplicateFrames = 0, measuredSceneChanges = 0,
                timingIrregularityCount = 0
            ),
            originalTemporal = null,
            originalAudio = null,
            scoreTarget = 9.5,
            inspector = inspector
        )
        assertTrue(verifyRes.isFailure)
    }
}
