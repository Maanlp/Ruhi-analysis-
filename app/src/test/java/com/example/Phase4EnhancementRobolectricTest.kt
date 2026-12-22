package com.example

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.example.domain.EditPlan
import com.example.domain.EnhancementConfig
import com.example.domain.ModelSlotId
import com.example.enhancement.DeviceCapabilityProfiler
import com.example.enhancement.OnnxModelRegistry
import com.example.enhancement.RuhiSpectralDenoiseAudioProcessor
import com.example.enhancement.VideoEnhancementEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4EnhancementRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `DeviceCapabilityProfiler returns valid hardware metrics without crashing`() {
        val profile = DeviceCapabilityProfiler.profile(context)
        assertTrue(profile.cpuCores >= 1)
        assertTrue(profile.freeStorageMb >= 0L)
        assertTrue(profile.glEsVersion.isNotBlank())
        assertTrue(profile.thermalStatus.isNotBlank())
        assertTrue(profile.encoderSummary.isNotBlank())
    }

    @Test
    fun `OnnxModelRegistry reports all 4 slots unvalidated when empty and rejects corrupt onnx files`() {
        val registry = OnnxModelRegistry(context)
        val statuses = registry.listStatuses()
        assertEquals(4, statuses.size)
        assertTrue(statuses.all { !it.isInstalled && !it.isValidated })
        assertTrue(statuses.all { it.slot.licenseName.isNotBlank() })

        val badFile = File(context.cacheDir, "corrupt_sr.onnx")
        badFile.writeText("this is definitely not a real ONNX protobuf model")
        val check = registry.validateOnnxFile(ModelSlotId.SUPER_RESOLUTION, badFile)
        assertFalse("Corrupt .onnx file must NEVER validate as installed", check.isValidated)
        badFile.delete()
    }

    @Test
    fun `RuhiSpectralDenoiseAudioProcessor processes little-endian PCM buffers cleanly`() {
        val proc = RuhiSpectralDenoiseAudioProcessor(strength = 0.6f)
        proc.configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        proc.flush()

        val inBuf = ByteBuffer.allocateDirect(512).order(ByteOrder.LITTLE_ENDIAN)
        repeat(256) { i ->
            inBuf.putShort(if (i % 2 == 0) 2000 else -2000)
        }
        inBuf.flip()

        proc.queueInput(inBuf)
        val out = proc.output
        assertEquals(512, out.remaining())
    }

    @Test
    fun `VideoEnhancementEngine refuses fake ONNX Super-Res when model missing and cleans up on error`() = runTest {
        val engine = VideoEnhancementEngine(context)
        val missing = File(context.cacheDir, "missing_p4_${System.currentTimeMillis()}.mp4")
        val res = engine.enhanceVideo(
            sourceUri = Uri.fromFile(missing),
            projectName = "test_p4",
            sourceMeta = null,
            sourceTemporal = null,
            sourceAudio = null,
            editPlan = EditPlan(),
            config = EnhancementConfig(enableOnnxSuperRes = true)
        )
        assertTrue(res.isFailure)
        val msg = res.exceptionOrNull()?.localizedMessage.orEmpty()
        assertTrue(
            "Expected explicit ONNX Super-Res missing-model error, got: $msg",
            msg.contains("ONNX", ignoreCase = true) || msg.contains("storage", ignoreCase = true)
        )

        val exportsDir = File(context.cacheDir, "exports")
        val leftover = exportsDir.listFiles()?.filter { it.name.contains("test_p4") }.orEmpty()
        assertTrue("Expected zero leftover partial enhanced MP4s", leftover.isEmpty())
    }
}
