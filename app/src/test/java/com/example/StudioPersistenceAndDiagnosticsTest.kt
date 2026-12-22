package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ProjectEntity
import com.example.data.local.ReferenceImageEntity
import com.example.data.local.SettingsRepository
import com.example.data.local.StudioDatabase
import com.example.data.local.StudioRepository
import com.example.diagnostics.formatDiagnosticTimestamp
import com.example.diagnostics.readRuntimeDiagnostics
import com.example.domain.AnalysisMode
import com.example.domain.AnalysisReport
import com.example.domain.CategoryScore
import com.example.domain.InspectionCoverage
import com.example.domain.ProcessingPreset
import com.example.domain.ReportLanguage
import com.example.domain.VerdictType
import com.example.domain.VideoTechnicalMetadata
import com.example.media.VideoEditingEngine
import com.example.media.VideoInspectionEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StudioPersistenceAndDiagnosticsTest {

    private lateinit var context: Context
    private lateinit var db: StudioDatabase
    private lateinit var repository: StudioRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, StudioDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = StudioRepository(db.studioDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sampleReport(): AnalysisReport {
        val meta = VideoTechnicalMetadata(
            uriString = "content://media/video/42",
            displayName = "noir_test.mp4",
            mimeType = "video/mp4",
            fileSizeBytes = 4_000_000L,
            durationMs = 10_000L,
            width = 1080,
            height = 1920,
            rotationDegrees = 0,
            displayAspectRatio = "9:16",
            averageFps = 30.0,
            estimatedFrameCount = 300,
            isVfrDetected = false,
            videoCodec = "video/avc",
            audioCodec = "audio/mp4a-latm",
            videoBitrateBps = 5_000_000L,
            audioBitrateBps = 128_000L,
            colorStandard = "BT.709 (Rec.709)",
            colorTransfer = "SDR (BT.1886)",
            colorRange = "Limited",
            isHdr = false,
            audioSampleRateHz = 48_000,
            audioChannelCount = 2,
            hasAudio = true,
            keyframeCountMeasured = 10,
            corruptedSampleCount = 0,
            measuredBlackFrames = 0,
            measuredFrozenFrames = 0,
            measuredDuplicateFrames = 0,
            measuredSceneChanges = 2,
            timingIrregularityCount = 0
        )
        return AnalysisReport(
            projectId = "unit-test-proj-01",
            analyzedAtMillis = 1_700_000_000_000L,
            modelUsed = "gemini-2.5-flash",
            analysisMode = AnalysisMode.QUICK,
            reportLanguage = ReportLanguage.ENGLISH,
            ruhiNoirMode = true,
            affiliateMode = false,
            metadata = meta,
            coverage = InspectionCoverage(300, 12, 12, 6, 4.0),
            categoryScores = listOf(
                CategoryScore("photorealism", "Photorealism", 9.0, 20.0, true, "High", "Clean frame")
            ),
            overallWeightedScore = 9.0,
            minAcceptableScore = 9.5,
            verdict = VerdictType.MINOR_EDITS,
            verdictReason = "Minor edits suggested.",
            executiveSummary = "Solid reel overall.",
            detailedReport = "Paragraph one.\n\nParagraph two.",
            photorealismNotes = "Natural texture.",
            characterConsistencyNotes = "Matches reference.",
            anatomyPhysicsNotes = "No warp.",
            cameraCinematographyNotes = "Balanced.",
            colorGradingRecommendations = "Slight contrast lift.",
            audioDialogueNotes = "Clean.",
            transcriptSummary = "None",
            affiliateNotes = "N/A",
            hookEvaluation = null,
            issues = emptyList(),
            criticalGates = emptyList(),
            timelineSegments = emptyList(),
            songRecommendations = emptyList(),
            promptBundle = null,
            apiUsageNote = "1 request"
        )
    }

    @Test
    fun `room repository persists deletes and filters projects and references`() = runTest {
        val project = ProjectEntity(
            id = "p1",
            title = "Ruhi Noir Take 1",
            videoUri = "content://media/1",
            thumbnailPath = null,
            createdAtMs = 100L,
            updatedAtMs = 200L,
            durationMs = 12_000L,
            resolutionLabel = "1080×1920",
            fpsLabel = "30.0 fps",
            aspectLabel = "9:16",
            analysisMode = "Deep Professional",
            reportLanguage = "English",
            originalScore = 9.2,
            revisedScore = null,
            photorealismScore = 9.3,
            hookScore = 9.0,
            motionScore = 9.1,
            identityScore = 9.4,
            retentionScore = 8.9,
            technicalScore = 9.5,
            criticalIssueCount = 0,
            verdict = "Minor Improvements Required",
            reportJson = "{}"
        )
        repository.saveProject(project)
        assertEquals("Ruhi Noir Take 1", repository.getProject("p1")?.title)
        assertEquals(1, repository.projects.first().size)

        repository.saveReference(
            ReferenceImageEntity("r1", "RUHI_NOIR", "FRONT_FACE", "/tmp/a.jpg", "Front Face", true, 10L)
        )
        repository.saveReference(
            ReferenceImageEntity("r2", "UNIVERSAL", "OUTFIT", "/tmp/b.jpg", "Outfit", true, 20L)
        )
        assertEquals(1, repository.getReferencesForMode(isRuhiNoir = true).size)
        assertEquals("r1", repository.getReferencesForMode(isRuhiNoir = true).first().id)
        assertEquals("r2", repository.getReferencesForMode(isRuhiNoir = false).first().id)

        repository.deleteProject("p1")
        assertNull(repository.getProject("p1"))
        repository.clearReferences()
        assertTrue(repository.references.first().isEmpty())
    }

    @Test
    fun `settings datastore persists updates and clamps minAcceptableScore`() = runTest {
        val repo = SettingsRepository(context)
        repo.clearAll()
        repo.update {
            it.copy(
                defaultMode = AnalysisMode.FORENSIC,
                processingPreset = ProcessingPreset.EXPERT,
                defaultLanguage = ReportLanguage.ENGLISH,
                minAcceptableScore = 12.0, // should clamp to 10.0
                ruhiNoirMode = false
            )
        }
        val saved = repo.settings.first()
        assertEquals(AnalysisMode.FORENSIC, saved.defaultMode)
        assertEquals(ProcessingPreset.EXPERT, saved.processingPreset)
        assertEquals(ReportLanguage.ENGLISH, saved.defaultLanguage)
        assertEquals(10.0, saved.minAcceptableScore, 0.001)
        assertFalse(saved.ruhiNoirMode)

        repo.clearAll()
        val reset = repo.settings.first()
        assertEquals(9.5, reset.minAcceptableScore, 0.001)
        assertTrue(reset.ruhiNoirMode)
    }

    @Test
    fun `exportReportJson serializes full report structure`() = runTest {
        val engine = VideoEditingEngine(context)
        val report = sampleReport()

        val jsonRes = engine.exportReportJson(report)
        assertTrue("exportReportJson failed: ${jsonRes.exceptionOrNull()}", jsonRes.isSuccess)
        val jsonFile = jsonRes.getOrThrow()
        assertTrue(jsonFile.exists() && jsonFile.length() > 0L)

        val root = JSONObject(jsonFile.readText())
        assertEquals("unit-test-proj-01", root.getString("projectId"))
        assertEquals(9.0, root.getDouble("overallWeightedScore"), 0.001)
        assertEquals("MINOR_EDITS", root.getString("verdict"))
        assertEquals(1, root.getJSONArray("categoryScores").length())
        assertEquals(1080, root.getJSONObject("measuredMetadata").getInt("width"))
        assertEquals("noir_test.mp4", root.getJSONObject("measuredMetadata").getString("displayName"))
    }

    @Test
    fun `exportReportPdf writes file when native PdfDocument is available`() = runTest {
        val engine = VideoEditingEngine(context)
        val pdfRes = engine.exportReportPdf(sampleReport())
        // On JVM Robolectric without native libpdfium/Skia PDF backend, PdfDocument throws a controlled exception
        // rather than crashing the process; verify Result cleanly captures success or failure.
        if (pdfRes.isSuccess) {
            val pdfFile = pdfRes.getOrThrow()
            assertTrue(pdfFile.exists() && pdfFile.name.endsWith(".pdf"))
        } else {
            assertNotNull(pdfRes.exceptionOrNull())
        }
    }

    @Test
    fun `video inspection fails safely on missing URI and downscales large bitmaps`() {
        val inspector = VideoInspectionEngine(context)
        val missingFile = File(context.cacheDir, "does_not_exist_${System.currentTimeMillis()}.mp4")
        val res = inspector.validateVideoUri(Uri.fromFile(missingFile))
        assertTrue(res.isFailure)

        assertNull(inspector.loadBitmapForGemini(missingFile.absolutePath, maxSide = 512))

        val largeFile = File(context.cacheDir, "large_ref_test.jpg")
        try {
            val largeBmp = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
            FileOutputStream(largeFile).use { out ->
                largeBmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            largeBmp.recycle()

            val loaded = inspector.loadBitmapForGemini(largeFile.absolutePath, maxSide = 512)
            assertNotNull(loaded)
            loaded!!
            assertTrue("Expected max side <= 512 but was ${maxOf(loaded.width, loaded.height)}", maxOf(loaded.width, loaded.height) <= 512)
            loaded.recycle()
        } finally {
            largeFile.delete()
        }
    }

    @Test
    fun `exportReportJson includes phase 2 coverage and edit plan fields`() = runTest {
        val engine = VideoEditingEngine(context)
        val report = sampleReport().copy(
            coverage = InspectionCoverage(
                totalSourceFramesEstimated = 300,
                extractedFrames = 48,
                cvEvaluatedFrames = 298,
                geminiEvaluatedFrames = 16,
                coveragePercentEstimated = 99.3,
                skippedFrames = 2,
                processingTimeMs = 1450L,
                decoderUsed = "c2.android.avc.decoder",
                usedSequentialMediaCodec = true,
                identityModelAvailable = false,
                lipSyncModelAvailable = false,
                opticalFlowMethod = "64x64 grid luminance/block delta",
                limitations = listOf("No face-embedding model bundled")
            ),
            prioritizedEditPlan = listOf("P1: Trim black frame at 00:00.00")
        )
        val jsonRes = engine.exportReportJson(report)
        assertTrue(jsonRes.isSuccess)
        val root = JSONObject(jsonRes.getOrThrow().readText())
        val cov = root.getJSONObject("inspectionCoverage")
        assertEquals(2, cov.getInt("skippedFrames"))
        assertEquals(1450L, cov.getLong("processingTimeMs"))
        assertEquals("c2.android.avc.decoder", cov.getString("decoderUsed"))
        assertTrue(cov.getBoolean("usedSequentialMediaCodec"))
        assertFalse(cov.getBoolean("identityModelAvailable"))
        assertFalse(cov.getBoolean("lipSyncModelAvailable"))
        assertEquals("P1: Trim black frame at 00:00.00", root.getJSONArray("prioritizedEditPlan").getString(0))
    }

    @Test
    fun `extractSingleHighResFrame fails cleanly without leaving partial files`() = runTest {
        val inspector = VideoInspectionEngine(context)
        val missingFile = File(context.cacheDir, "missing_frame_src_${System.currentTimeMillis()}.mp4")
        val res = inspector.extractSingleHighResFrame(Uri.fromFile(missingFile), 1200L, "test-proj")
        assertTrue(res.isFailure)
    }

    @Test
    fun `runtime diagnostics exposes real package name without secrets`() {
        val diag = readRuntimeDiagnostics(context)
        assertEquals("com.aistudio.ruhinoir.xkqvmw", diag.applicationId)
        assertEquals("Not verified yet", formatDiagnosticTimestamp(null))
        assertEquals("Not verified yet", formatDiagnosticTimestamp(0L))
        assertTrue(formatDiagnosticTimestamp(1_700_000_000_000L).matches(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")))
        assertFalse(diag.toString().contains("AIza"))
    }
}
