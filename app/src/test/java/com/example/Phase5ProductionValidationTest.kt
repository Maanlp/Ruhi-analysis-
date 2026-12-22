package com.example

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.example.domain.AspectRatioPreset
import com.example.domain.CategoryScore
import com.example.domain.ColorGradeParams
import com.example.domain.EditPlan
import com.example.domain.EnhancementConfig
import com.example.domain.ExportSettings
import com.example.domain.ModelSlotId
import com.example.domain.VerdictType
import com.example.domain.WeightedScoringEngine
import com.example.enhancement.OnnxModelRegistry
import com.example.enhancement.SpatialDenoiseDetailGlEffect
import com.example.enhancement.TemporalDenoiseGlEffect
import com.example.media.ColorAndAudioMath
import com.example.media.VideoEditingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase5ProductionValidationTest {

    @Test
    fun `estimateRequiredExportBytes scales with resolution fps bitrate and multi-pass`() {
        val p1080_30 = VideoEditingEngine.estimateRequiredExportBytes(
            durationMs = 30_000L, width = 1080, height = 1920, fps = 30
        )
        val p1440_30 = VideoEditingEngine.estimateRequiredExportBytes(
            durationMs = 30_000L, width = 1440, height = 2560, fps = 30
        )
        val p2160_60 = VideoEditingEngine.estimateRequiredExportBytes(
            durationMs = 30_000L, width = 2160, height = 3840, fps = 60
        )
        val p2160_60_twoPass = VideoEditingEngine.estimateRequiredExportBytes(
            durationMs = 30_000L, width = 2160, height = 3840, fps = 60, includeIntermediatePass = true
        )
        val minFloor = VideoEditingEngine.estimateRequiredExportBytes(
            durationMs = 1_000L, width = 320, height = 240, fps = 15
        )

        assertTrue("1440p should require more storage than 1080p", p1440_30 > p1080_30)
        assertTrue("2160p 60fps should require more storage than 1440p 30fps", p2160_60 > p1440_30)
        assertTrue("Two-pass enhancement should double estimate", p2160_60_twoPass >= p2160_60 * 2L - 1024L)
        assertTrue("Minimum floor must be >= 32 MB", minFloor >= 32L * 1024L * 1024L)
    }

    @Test
    fun `OnnxModelRegistry computeSha256 matches NIST vector and guards tiny or oversized inputs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val temp = File(context.cacheDir, "nist_abc.bin")
        temp.writeText("abc")
        val sha = OnnxModelRegistry.computeSha256(temp)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha)
        temp.delete()

        val tiny = File(context.cacheDir, "tiny.onnx")
        tiny.writeBytes(ByteArray(12) { 1 })
        val tinyStatus = OnnxModelRegistry(context).validateOnnxFile(ModelSlotId.SUPER_RESOLUTION, tiny)
        assertFalse(tinyStatus.isValidated)
        assertTrue(tinyStatus.statusMessage.contains("smaller", ignoreCase = true))
        tiny.delete()
    }

    @Test
    fun `hasEnoughHeapForTiledSr enforces available heap budget and 16 MP cap`() {
        // 1080x1920 = 2,073,600 px * 24 bytes ≈ 49.7 MB; fits easily in 256 MB heap, not in 40 MB
        assertTrue(OnnxModelRegistry.hasEnoughHeapForTiledSr(1080, 1920, 256L * 1024L * 1024L))
        assertFalse(OnnxModelRegistry.hasEnoughHeapForTiledSr(1080, 1920, 40L * 1024L * 1024L))
        // Exceeds 16 MP hard cap (e.g. 5000x4000 = 20 MP) even with huge heap
        assertFalse(OnnxModelRegistry.hasEnoughHeapForTiledSr(5000, 4000, 4L * 1024L * 1024L * 1024L))
        assertFalse(OnnxModelRegistry.hasEnoughHeapForTiledSr(0, 1080, 512L * 1024L * 1024L))
    }

    @Test
    fun `EnhancementGpuEffects isNoOp accurately gates active vs disabled shader configs`() {
        val disabledCfg = EnhancementConfig(
            enableSpatialDenoise = false,
            enableTemporalDenoise = false,
            enableDeblocking = false,
            enableDetailEnhancement = false
        )
        assertTrue(SpatialDenoiseDetailGlEffect(disabledCfg).isNoOp(1080, 1920))
        assertTrue(TemporalDenoiseGlEffect(0f).isNoOp(1080, 1920))

        val activeCfg = disabledCfg.copy(enableDetailEnhancement = true, detailStrength = 0.25f)
        assertFalse(SpatialDenoiseDetailGlEffect(activeCfg).isNoOp(1080, 1920))
        assertFalse(TemporalDenoiseGlEffect(0.35f).isNoOp(1080, 1920))
    }

    @Test
    fun `manifest requests least-privilege permissions with zero broad storage access`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse("READ_EXTERNAL_STORAGE must not be requested", "android.permission.READ_EXTERNAL_STORAGE" in perms)
        assertFalse("WRITE_EXTERNAL_STORAGE must not be requested", "android.permission.WRITE_EXTERNAL_STORAGE" in perms)
        assertFalse("READ_MEDIA_VIDEO must not be requested", "android.permission.READ_MEDIA_VIDEO" in perms)
        assertFalse("READ_MEDIA_IMAGES must not be requested", "android.permission.READ_MEDIA_IMAGES" in perms)
        assertTrue("INTERNET permission required for Firebase AI Logic", "android.permission.INTERNET" in perms)
        assertTrue("ACCESS_NETWORK_STATE required for connectivity checks", "android.permission.ACCESS_NETWORK_STATE" in perms)
    }

    @Test
    fun `end-to-end local QC scoring and edit routing preserve 9_5 threshold honesty`() {
        val scores = listOf(
            CategoryScore("photorealism", "Photorealism", 9.2, 30.0, true, "High", "Natural skin"),
            CategoryScore("motion", "Motion", 9.0, 25.0, true, "High", "Smooth"),
            CategoryScore("audio", "Audio", null, 20.0, false, "N/A", "Silent clip excluded")
        )
        val overall = WeightedScoringEngine.calculateWeightedScore(scores, emptyMap())
        assertTrue("Score should not inflate above 9.2", overall <= 9.201 && overall >= 9.0)
        val (verdict, _) = WeightedScoringEngine.resolveVerdict(overall, 9.5, emptyList())
        assertEquals("9.1 must NOT be marked READY under 9.5 target", VerdictType.MINOR_EDITS, verdict)

        val uneditedPlan = EditPlan(
            trimStartMs = 0L,
            trimEndMs = 15_000L,
            exportSettings = ExportSettings(aspectRatio = AspectRatioPreset.ORIGINAL)
        )
        assertTrue(ColorAndAudioMath.canUseLosslessRemux(uneditedPlan, 15_000L))

        val defaultReelPlan = EditPlan(trimStartMs = 0L, trimEndMs = 15_000L)
        assertFalse("Default 9:16 Reel plan should route through Media3", ColorAndAudioMath.canUseLosslessRemux(defaultReelPlan, 15_000L))

        val gradedPlan = uneditedPlan.copy(colorGrade = ColorGradeParams(contrast = 0.15f))
        assertFalse("Graded edit must route through Media3 Transformer", ColorAndAudioMath.canUseLosslessRemux(gradedPlan, 15_000L))
    }
}
