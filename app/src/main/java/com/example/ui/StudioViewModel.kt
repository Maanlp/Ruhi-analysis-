package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AppCheckDiagnostics
import com.example.ai.AiErrorClassifier
import com.example.ai.GeminiAnalysisService
import com.example.data.local.ProjectEntity
import com.example.data.local.ReferenceImageEntity
import com.example.data.local.SettingsRepository
import com.example.data.local.StudioDatabase
import com.example.data.local.StudioRepository
import com.example.data.local.StudioSettings
import com.example.domain.AnalysisMode
import com.example.domain.AnalysisReport
import com.example.domain.AnalysisStage
import com.example.domain.AudioAnalysisResult
import com.example.domain.ColorGradeParams
import com.example.domain.ColorGradePreset
import com.example.domain.DeviceEncoderCapabilities
import com.example.domain.EditPlan
import com.example.domain.EnhancementConfig
import com.example.domain.EnhancementDeviceProfile
import com.example.domain.EnhancementResult
import com.example.domain.ExportInspectionComparison
import com.example.domain.ExportResult
import com.example.domain.ExtractedFrame
import com.example.domain.FrameDefectMarker
import com.example.domain.InstagramInsightInput
import com.example.domain.InstalledModelStatus
import com.example.domain.LocalTemporalSummary
import com.example.domain.ModelSlotId
import com.example.domain.ProcessingPreset
import com.example.domain.ReferenceCandidate
import com.example.domain.ReferenceCategory
import com.example.domain.ReferenceSelectionPlanner
import com.example.domain.ReportLanguage
import com.example.domain.SamplingOption
import com.example.domain.StudioDestination
import com.example.domain.TemporalFrameSample
import com.example.domain.TimelineSegmentEdit
import com.example.domain.VideoTechnicalMetadata
import com.example.domain.WeightedScoringEngine
import com.example.enhancement.DeviceCapabilityProfiler
import com.example.enhancement.OnnxModelRegistry
import com.example.enhancement.VideoEnhancementEngine
import com.example.media.ColorAndAudioMath
import com.example.media.CutBoundaryPair
import com.example.media.FrameSelectionPlanner
import com.example.media.VideoEditingEngine
import com.example.media.VideoInspectionEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private const val TAG = "StudioViewModel"

data class PipelineProgress(
    val isRunning: Boolean = false,
    val currentStage: AnalysisStage = AnalysisStage.VALIDATING,
    val completedStages: Set<AnalysisStage> = emptySet(),
    val failedStage: AnalysisStage? = null,
    val localResultsPreserved: Boolean = false,
    val statusDetail: String = "",
    val framesProcessed: Int = 0,
    val framesTotal: Int = 0
)

data class StudioUiState(
    val currentDestination: StudioDestination = StudioDestination.DASHBOARD,
    val activeProjectId: String? = null,
    val selectedVideoUri: String? = null,
    val selectedVideoName: String = "",
    val selectedVideoSize: Long = 0L,
    val analysisMode: AnalysisMode = AnalysisMode.DEEP_PRO,
    val samplingOption: SamplingOption = SamplingOption.FPS_2,
    val processingPreset: ProcessingPreset = ProcessingPreset.BALANCED,
    val reportLanguage: ReportLanguage = ReportLanguage.ROMAN_HINGLISH,
    val ruhiNoirMode: Boolean = true,
    val affiliateMode: Boolean = false,
    val validationError: String? = null,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val pipeline: PipelineProgress = PipelineProgress(),
    val currentMetadata: VideoTechnicalMetadata? = null,
    val extractedFrames: List<ExtractedFrame> = emptyList(),
    val temporalSamples: List<TemporalFrameSample> = emptyList(),
    val temporalSummary: LocalTemporalSummary? = null,
    val defectMarkers: List<FrameDefectMarker> = emptyList(),
    val audioAnalysis: AudioAnalysisResult? = null,
    val customAudioAnalysis: AudioAnalysisResult? = null,
    val customAudioName: String? = null,
    val activeReport: AnalysisReport? = null,
    val selectedFrameIndex: Int = 0,
    val compareFrameIndex: Int? = null,
    val seekRequestMs: Long? = null,
    val editPlan: EditPlan = EditPlan(),
    val canUndoEditPlan: Boolean = false,
    val isExporting: Boolean = false,
    val isVerifyingExport: Boolean = false,
    val exportProgressText: String = "",
    val exportProgressFraction: Float? = null,
    val latestExport: ExportResult? = null,
    val latestComparison: ExportInspectionComparison? = null,
    val encoderCapabilities: DeviceEncoderCapabilities? = null,
    // Phase 4: Advanced Video Enhancement state
    val enhancementConfig: EnhancementConfig = EnhancementConfig(),
    val deviceProfile: EnhancementDeviceProfile? = null,
    val modelStatuses: List<InstalledModelStatus> = emptyList(),
    val isEnhancing: Boolean = false,
    val enhanceProgressText: String = "",
    val enhanceProgressFraction: Float? = null,
    val latestEnhancement: EnhancementResult? = null,
    val pendingModelSlot: ModelSlotId? = null,
    val promptStudioOutput: String = "",
    val isGeneratingPrompt: Boolean = false,
    val verifiedInsights: InstagramInsightInput = InstagramInsightInput()
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val db = StudioDatabase.getInstance(appContext)
    private val repository = StudioRepository(db.studioDao())
    private val settingsRepo = SettingsRepository(appContext)
    private val inspector = VideoInspectionEngine(appContext)
    private val editor = VideoEditingEngine(appContext)
    private val modelRegistry = OnnxModelRegistry(appContext)
    private val enhancer = VideoEnhancementEngine(appContext, modelRegistry)
    private val gemini = GeminiAnalysisService()

    val settings: StateFlow<StudioSettings> = settingsRepo.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = StudioSettings()
    )

    val projects: StateFlow<List<ProjectEntity>> = repository.projects.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val references: StateFlow<List<ReferenceImageEntity>> = repository.references.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private var activeAnalysisJob: Job? = null
    private var exportJob: Job? = null
    private var enhanceJob: Job? = null
    @Volatile
    private var sessionGeneration: Long = 0L
    private val editPlanUndoStack = ArrayDeque<EditPlan>()
    private val maxUndoDepth = 20

    private fun nextSession(): Long {
        activeAnalysisJob?.cancel(); activeAnalysisJob = null
        exportJob?.cancel(); exportJob = null
        enhanceJob?.cancel(); enhanceJob = null
        sessionGeneration += 1L
        return sessionGeneration
    }

    private fun pushUndoSnapshot(snapshot: EditPlan) {
        if (editPlanUndoStack.lastOrNull() == snapshot) return
        editPlanUndoStack.addLast(snapshot)
        while (editPlanUndoStack.size > maxUndoDepth) editPlanUndoStack.removeFirst()
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val caps = editor.getDeviceEncoderCapabilities()
            val profile = DeviceCapabilityProfiler.profile(appContext)
            val statuses = modelRegistry.listStatuses()
            _uiState.update {
                it.copy(
                    encoderCapabilities = caps,
                    deviceProfile = profile,
                    modelStatuses = statuses,
                    enhancementConfig = it.enhancementConfig.copy(performanceMode = profile.recommendedMode)
                )
            }
        }
        viewModelScope.launch {
            settingsRepo.settings.collect { s ->
                _uiState.update { st ->
                    if (!st.pipeline.isRunning && st.activeReport == null) {
                        st.copy(
                            analysisMode = s.defaultMode,
                            reportLanguage = s.defaultLanguage,
                            processingPreset = s.processingPreset,
                            ruhiNoirMode = s.ruhiNoirMode,
                            affiliateMode = s.affiliateMode
                        )
                    } else st
                }
            }
        }
    }

    fun navigate(destination: StudioDestination) {
        _uiState.update { it.copy(currentDestination = destination, errorMessage = null) }
    }

    fun clearBannerMessages() {
        _uiState.update { it.copy(errorMessage = null, infoMessage = null, validationError = null) }
    }

    fun setAnalysisMode(mode: AnalysisMode) {
        _uiState.update { st ->
            val defaultSampling = when (mode) {
                AnalysisMode.QUICK -> SamplingOption.FPS_1
                AnalysisMode.DEEP_PRO -> SamplingOption.FPS_2
                AnalysisMode.FULL_FRAME -> SamplingOption.ADAPTIVE
                AnalysisMode.FORENSIC -> SamplingOption.FPS_5
                AnalysisMode.INSTAGRAM_READY -> SamplingOption.FPS_2
            }
            st.copy(analysisMode = mode, samplingOption = defaultSampling)
        }
    }

    fun setSamplingOption(opt: SamplingOption) = _uiState.update { it.copy(samplingOption = opt) }
    fun setProcessingPreset(preset: ProcessingPreset) = _uiState.update { it.copy(processingPreset = preset) }
    fun setReportLanguage(lang: ReportLanguage) = _uiState.update { it.copy(reportLanguage = lang) }
    fun setRuhiNoirMode(enabled: Boolean) = _uiState.update { it.copy(ruhiNoirMode = enabled) }
    fun setAffiliateMode(enabled: Boolean) = _uiState.update { it.copy(affiliateMode = enabled) }

    fun onVideoSelected(uri: Uri) {
        val token = nextSession()
        editPlanUndoStack.clear()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    validationError = null,
                    errorMessage = null,
                    isExporting = false,
                    isVerifyingExport = false,
                    isEnhancing = false,
                    exportProgressText = "",
                    exportProgressFraction = null,
                    enhanceProgressText = "",
                    enhanceProgressFraction = null,
                    infoMessage = "Validating selected video..."
                )
            }
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val result = try {
                withContext(Dispatchers.IO) { inspector.validateVideoUri(uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                Result.failure(SecurityException("Permission denied for selected video. Pick it again using the photo picker.", e))
            }
            if (token != sessionGeneration) return@launch
            result.onSuccess { (name, size) ->
                val meta = try {
                    inspector.extractMetadata(uri, name, size)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Metadata extraction failed for $name", e)
                    null
                }
                if (token != sessionGeneration) return@launch
                _uiState.update {
                    it.copy(
                        activeProjectId = null,
                        selectedVideoUri = uri.toString(),
                        selectedVideoName = name,
                        selectedVideoSize = size,
                        currentMetadata = meta,
                        extractedFrames = emptyList(),
                        temporalSamples = emptyList(),
                        temporalSummary = null,
                        defectMarkers = emptyList(),
                        audioAnalysis = null,
                        activeReport = null,
                        selectedFrameIndex = 0,
                        compareFrameIndex = null,
                        seekRequestMs = null,
                        latestExport = null,
                        latestComparison = null,
                        latestEnhancement = null,
                        promptStudioOutput = "",
                        verifiedInsights = InstagramInsightInput(),
                        pipeline = PipelineProgress(),
                        editPlan = EditPlan(
                            trimStartMs = 0L,
                            trimEndMs = meta?.durationMs ?: 0L,
                            segments = if ((meta?.durationMs ?: 0L) > 0L) {
                                listOf(TimelineSegmentEdit(startMs = 0L, endMs = meta!!.durationMs, label = "Main Clip"))
                            } else emptyList()
                        ),
                        canUndoEditPlan = false,
                        infoMessage = if (meta != null) "Loaded $name (${meta.effectiveWidth}×${meta.effectiveHeight}, ${meta.orientationLabel})" else "Video validated: $name"
                    )
                }
            }.onFailure { err ->
                if (token != sessionGeneration) return@launch
                _uiState.update {
                    it.copy(
                        validationError = err.localizedMessage ?: "Unsupported or unreadable video file.",
                        infoMessage = null
                    )
                }
            }
        }
    }

    fun clearSelectedVideo() {
        nextSession()
        editPlanUndoStack.clear()
        _uiState.update {
            it.copy(
                activeProjectId = null,
                selectedVideoUri = null,
                selectedVideoName = "",
                selectedVideoSize = 0L,
                currentMetadata = null,
                extractedFrames = emptyList(),
                temporalSamples = emptyList(),
                temporalSummary = null,
                defectMarkers = emptyList(),
                audioAnalysis = null,
                activeReport = null,
                selectedFrameIndex = 0,
                compareFrameIndex = null,
                seekRequestMs = null,
                latestExport = null,
                latestComparison = null,
                latestEnhancement = null,
                promptStudioOutput = "",
                verifiedInsights = InstagramInsightInput(),
                isExporting = false,
                isVerifyingExport = false,
                isEnhancing = false,
                pipeline = PipelineProgress(),
                editPlan = EditPlan(),
                canUndoEditPlan = false
            )
        }
    }

    fun startAnalysis() {
        val st = _uiState.value
        val uriStr = st.selectedVideoUri ?: run {
            _uiState.update { it.copy(errorMessage = "Select a video first before starting analysis.") }
            return
        }
        val uri = Uri.parse(uriStr)
        val token = sessionGeneration
        val projectId = UUID.randomUUID().toString()
        val currentSettings = settings.value
        _uiState.update { it.copy(activeProjectId = projectId) }

        activeAnalysisJob?.cancel()
        activeAnalysisJob = viewModelScope.launch {
            val completed = mutableSetOf<AnalysisStage>()
            fun setStage(stage: AnalysisStage, detail: String = "") {
                if (token != sessionGeneration) return
                _uiState.update {
                    it.copy(
                        errorMessage = null,
                        pipeline = PipelineProgress(
                            isRunning = true,
                            currentStage = stage,
                            completedStages = completed.toSet(),
                            statusDetail = detail,
                            framesProcessed = it.pipeline.framesProcessed,
                            framesTotal = it.pipeline.framesTotal
                        )
                    )
                }
            }

            try {
                // Stage 1: Validate
                setStage(AnalysisStage.VALIDATING, "Verifying container & decoding compatibility...")
                val (name, size) = withContext(Dispatchers.IO) {
                    inspector.validateVideoUri(uri).getOrThrow()
                }
                completed.add(AnalysisStage.VALIDATING)

                // Stage 2: Metadata
                setStage(AnalysisStage.METADATA, "Inspecting video/audio tracks, FPS, codecs & HDR...")
                val initialMeta = inspector.extractMetadata(uri, name, size)
                completed.add(AnalysisStage.METADATA)
                _uiState.update { it.copy(currentMetadata = initialMeta) }

                // Stage 3 & 4: Sequential MediaCodec frame decoding + local CV/temporal anomalies
                val isFullFrame = st.analysisMode == AnalysisMode.FULL_FRAME
                setStage(
                    AnalysisStage.EXTRACTING_FRAMES,
                    if (isFullFrame) "Decoding EVERY frame sequentially via MediaCodec..." else "Decoding sequentially at ${st.samplingOption.label}..."
                )
                val maxSavedThumbs = when (st.processingPreset) {
                    ProcessingPreset.ECONOMY -> 12
                    ProcessingPreset.BALANCED -> 24
                    ProcessingPreset.EXPERT -> if (isFullFrame) 48 else 36
                }
                val extraction = inspector.decodeAndInspectFramesSequentially(
                    uri = uri,
                    metadata = initialMeta,
                    projectId = projectId,
                    samplingOption = st.samplingOption,
                    inspectAllFrames = isFullFrame,
                    maxSavedThumbnails = maxSavedThumbs,
                    onProgress = { decoded, estTotal, saved ->
                        _uiState.update { cur ->
                            cur.copy(
                                pipeline = cur.pipeline.copy(
                                    framesProcessed = decoded,
                                    framesTotal = estTotal,
                                    statusDetail = if (isFullFrame) {
                                        "Decoded & inspected $decoded / ~$estTotal frames ($saved thumbnails saved)"
                                    } else {
                                        "Scanned $decoded / ~$estTotal frames ($saved thumbnails saved)"
                                    }
                                )
                            )
                        }
                    }
                )
                completed.add(AnalysisStage.EXTRACTING_FRAMES)
                val tempSum = extraction.temporalSummary
                setStage(
                    AnalysisStage.DETECTING_SCENES,
                    if (tempSum != null) {
                        "Inspected ${tempSum.inspectedFrameCount} frames locally (${tempSum.skippedFrameCount} skipped) • ${extraction.defectMarkers.size} local marker(s)"
                    } else {
                        "Scanned ${extraction.frames.size} frames for cuts, black & frozen segments"
                    }
                )
                completed.add(AnalysisStage.DETECTING_SCENES)

                val metaWithCv = extraction.updatedMetadata
                _uiState.update {
                    it.copy(
                        currentMetadata = metaWithCv,
                        extractedFrames = extraction.frames,
                        temporalSamples = extraction.temporalSamples,
                        temporalSummary = tempSum,
                        defectMarkers = extraction.defectMarkers,
                        selectedFrameIndex = 0
                    )
                }

                // Stage 5: Real PCM Audio Analysis
                setStage(AnalysisStage.AUDIO, "Decoding PCM audio for loudness, clipping & silence...")
                val audioResult = inspector.analyzeAudio(uri, metaWithCv.durationMs, metaWithCv.hasAudio)
                completed.add(AnalysisStage.AUDIO)
                _uiState.update { it.copy(audioAnalysis = audioResult) }

                setStage(AnalysisStage.REFERENCES, "Preparing authorized character references...")
                completed.add(AnalysisStage.REFERENCES)

                ensureFirebaseReady()
                val (report, syncedFrames) = prepareAndSubmitGeminiAnalysis(
                    projectId = projectId,
                    videoUri = uri,
                    meta = metaWithCv,
                    existingFrames = extraction.frames,
                    samples = extraction.temporalSamples,
                    audioResult = audioResult,
                    mode = st.analysisMode,
                    preset = st.processingPreset,
                    language = st.reportLanguage,
                    ruhiNoirMode = st.ruhiNoirMode,
                    affiliateMode = st.affiliateMode,
                    customWeights = currentSettings.customWeights,
                    minAcceptableScore = currentSettings.minAcceptableScore,
                    temporalSummary = tempSum,
                    defectMarkers = extraction.defectMarkers,
                    onStageStatus = { msg -> setStage(AnalysisStage.VISUAL_QUALITY, msg) }
                )
                val updatedFrames = syncedFrames
                _uiState.update { it.copy(extractedFrames = updatedFrames) }

                completed.addAll(
                    listOf(
                        AnalysisStage.VISUAL_QUALITY,
                        AnalysisStage.MOTION,
                        AnalysisStage.HOOK_PACING,
                        AnalysisStage.SCORING,
                        AnalysisStage.RECOMMENDATIONS,
                        AnalysisStage.REPORT
                    )
                )

                // Persist project locally in Room
                val reportJson = WeightedScoringEngine.reportToJson(report)
                val entity = ProjectEntity(
                    id = projectId,
                    title = metaWithCv.displayName,
                    videoUri = uriStr,
                    thumbnailPath = updatedFrames.firstOrNull()?.filePath,
                    createdAtMs = report.analyzedAtMillis,
                    updatedAtMs = report.analyzedAtMillis,
                    durationMs = metaWithCv.durationMs,
                    resolutionLabel = "${metaWithCv.effectiveWidth}×${metaWithCv.effectiveHeight}",
                    fpsLabel = metaWithCv.averageFps?.let { "%.1f fps".format(it) } ?: "N/A",
                    aspectLabel = metaWithCv.displayAspectRatio,
                    analysisMode = st.analysisMode.title,
                    reportLanguage = st.reportLanguage.label,
                    originalScore = report.overallWeightedScore,
                    revisedScore = null,
                    photorealismScore = report.categoryScores.firstOrNull { it.key == "photorealism" }?.score,
                    hookScore = report.categoryScores.firstOrNull { it.key == "hook" }?.score,
                    motionScore = report.categoryScores.firstOrNull { it.key == "motion" }?.score,
                    identityScore = report.categoryScores.firstOrNull { it.key == "character" }?.score,
                    retentionScore = report.categoryScores.firstOrNull { it.key == "retention" }?.score,
                    technicalScore = report.categoryScores.firstOrNull { it.key == "technical" }?.score,
                    criticalIssueCount = report.criticalGates.count { it.triggered },
                    verdict = report.verdict.label,
                    reportJson = reportJson
                )
                if (token != sessionGeneration) return@launch
                repository.saveProject(entity)

                _uiState.update {
                    val preservedPlan = mergeProposedActionsPreservingManualEdits(it.editPlan, report, metaWithCv)
                    it.copy(
                        activeReport = report,
                        editPlan = preservedPlan,
                        pipeline = PipelineProgress(
                            isRunning = false,
                            currentStage = AnalysisStage.REPORT,
                            completedStages = completed,
                            statusDetail = "Analysis complete (${report.modelUsed})"
                        ),
                        infoMessage = "Report saved to Project History • Score ${"%.2f".format(report.overallWeightedScore)} / 10"
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(
                        pipeline = PipelineProgress(isRunning = false, completedStages = completed, statusDetail = "Cancelled"),
                        infoMessage = "Analysis cancelled."
                    )
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Analysis pipeline failed", e)
                val classified = AiErrorClassifier.classify(e)
                val failed = _uiState.value.pipeline.currentStage
                val hasLocal = completed.containsAll(
                    listOf(
                        AnalysisStage.VALIDATING,
                        AnalysisStage.METADATA,
                        AnalysisStage.EXTRACTING_FRAMES,
                        AnalysisStage.DETECTING_SCENES,
                        AnalysisStage.AUDIO
                    )
                )
                if (classified.category == com.example.ai.AiFailureCategory.APP_CHECK) {
                    AppCheckDiagnostics.lastSanitizedError = classified.sanitizedDetail.ifBlank { classified.userMessage }
                }
                _uiState.update {
                    it.copy(
                        pipeline = PipelineProgress(
                            isRunning = false,
                            currentStage = failed,
                            completedStages = completed,
                            failedStage = failed,
                            localResultsPreserved = hasLocal,
                            statusDetail = if (hasLocal) {
                                "Stopped at stage ${failed.index} (${classified.category.label}). Local analysis results preserved."
                            } else {
                                "Failed at stage ${failed.index}: ${classified.category.label}"
                            }
                        ),
                        errorMessage = "${classified.category.label}: ${classified.userMessage}"
                    )
                }
            }
        }
    }

    /**
     * Retries only the cloud AI stages (7-12) using the already-completed local metadata,
     * extracted frames, CV metrics, and PCM audio results.
     */
    fun retryCloudAnalysis() {
        val st = _uiState.value
        val uriStr = st.selectedVideoUri
        val meta = st.currentMetadata
        val frames = st.extractedFrames
        val audio = st.audioAnalysis
        val projectId = st.activeProjectId
        if (uriStr == null || meta == null || frames.isEmpty() || audio == null || projectId == null) {
            startAnalysis()
            return
        }

        val token = sessionGeneration
        val currentSettings = settings.value
        val localStages = setOf(
            AnalysisStage.VALIDATING,
            AnalysisStage.METADATA,
            AnalysisStage.EXTRACTING_FRAMES,
            AnalysisStage.DETECTING_SCENES,
            AnalysisStage.AUDIO,
            AnalysisStage.REFERENCES
        )

        activeAnalysisJob?.cancel()
        activeAnalysisJob = viewModelScope.launch {
            val completed = localStages.toMutableSet()
            fun setStage(stage: AnalysisStage, detail: String) {
                _uiState.update {
                    it.copy(
                        errorMessage = null,
                        pipeline = PipelineProgress(
                            isRunning = true,
                            currentStage = stage,
                            completedStages = completed.toSet(),
                            localResultsPreserved = true,
                            statusDetail = detail
                        )
                    )
                }
            }

            try {
                setStage(AnalysisStage.REFERENCES, "Reloading authorized references & cut-pair frames...")
                ensureFirebaseReady()
                val (report, syncedFrames) = prepareAndSubmitGeminiAnalysis(
                    projectId = projectId,
                    videoUri = Uri.parse(uriStr),
                    meta = meta,
                    existingFrames = frames,
                    samples = st.temporalSamples,
                    audioResult = audio,
                    mode = st.analysisMode,
                    preset = st.processingPreset,
                    language = st.reportLanguage,
                    ruhiNoirMode = st.ruhiNoirMode,
                    affiliateMode = st.affiliateMode,
                    customWeights = currentSettings.customWeights,
                    minAcceptableScore = currentSettings.minAcceptableScore,
                    temporalSummary = st.temporalSummary,
                    defectMarkers = st.defectMarkers,
                    onStageStatus = { msg -> setStage(AnalysisStage.VISUAL_QUALITY, msg) }
                )

                completed.addAll(
                    listOf(
                        AnalysisStage.VISUAL_QUALITY,
                        AnalysisStage.MOTION,
                        AnalysisStage.HOOK_PACING,
                        AnalysisStage.SCORING,
                        AnalysisStage.RECOMMENDATIONS,
                        AnalysisStage.REPORT
                    )
                )

                val reportJson = WeightedScoringEngine.reportToJson(report)
                repository.saveProject(
                    ProjectEntity(
                        id = projectId,
                        title = meta.displayName,
                        videoUri = uriStr,
                        thumbnailPath = syncedFrames.firstOrNull()?.filePath,
                        createdAtMs = report.analyzedAtMillis,
                        updatedAtMs = report.analyzedAtMillis,
                        durationMs = meta.durationMs,
                        resolutionLabel = "${meta.effectiveWidth}×${meta.effectiveHeight}",
                        fpsLabel = meta.averageFps?.let { "%.1f fps".format(it) } ?: "N/A",
                        aspectLabel = meta.displayAspectRatio,
                        analysisMode = st.analysisMode.title,
                        reportLanguage = st.reportLanguage.label,
                        originalScore = report.overallWeightedScore,
                        revisedScore = null,
                        photorealismScore = report.categoryScores.firstOrNull { it.key == "photorealism" }?.score,
                        hookScore = report.categoryScores.firstOrNull { it.key == "hook" }?.score,
                        motionScore = report.categoryScores.firstOrNull { it.key == "motion" }?.score,
                        identityScore = report.categoryScores.firstOrNull { it.key == "character" }?.score,
                        retentionScore = report.categoryScores.firstOrNull { it.key == "retention" }?.score,
                        technicalScore = report.categoryScores.firstOrNull { it.key == "technical" }?.score,
                        criticalIssueCount = report.criticalGates.count { it.triggered },
                        verdict = report.verdict.label,
                        reportJson = reportJson
                    )
                )

                if (token != sessionGeneration) return@launch
                _uiState.update {
                    val preservedPlan = mergeProposedActionsPreservingManualEdits(it.editPlan, report, meta)
                    it.copy(
                        extractedFrames = syncedFrames,
                        activeReport = report,
                        editPlan = preservedPlan,
                        pipeline = PipelineProgress(
                            isRunning = false,
                            currentStage = AnalysisStage.REPORT,
                            completedStages = completed,
                            statusDetail = "Analysis complete (${report.modelUsed})"
                        ),
                        infoMessage = "Report saved to Project History • Score ${"%.2f".format(report.overallWeightedScore)} / 10"
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(
                        pipeline = PipelineProgress(
                            isRunning = false,
                            completedStages = completed,
                            localResultsPreserved = true,
                            statusDetail = "Retry cancelled. Local results preserved."
                        ),
                        infoMessage = "Retry cancelled."
                    )
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Cloud retry failed", e)
                val classified = AiErrorClassifier.classify(e)
                if (classified.category == com.example.ai.AiFailureCategory.APP_CHECK) {
                    AppCheckDiagnostics.lastSanitizedError = classified.sanitizedDetail.ifBlank { classified.userMessage }
                }
                _uiState.update {
                    it.copy(
                        pipeline = PipelineProgress(
                            isRunning = false,
                            currentStage = AnalysisStage.VISUAL_QUALITY,
                            completedStages = completed,
                            failedStage = AnalysisStage.VISUAL_QUALITY,
                            localResultsPreserved = true,
                            statusDetail = "Retry failed at stage 7 (${classified.category.label}). Local analysis results preserved."
                        ),
                        errorMessage = "${classified.category.label}: ${classified.userMessage}"
                    )
                }
            }
        }
    }

    fun cancelAnalysis() {
        activeAnalysisJob?.cancel()
        activeAnalysisJob = null
    }

    fun selectFrame(index: Int) {
        val max = (_uiState.value.extractedFrames.size - 1).coerceAtLeast(0)
        _uiState.update { it.copy(selectedFrameIndex = index.coerceIn(0, max)) }
    }

    fun setCompareFrame(index: Int?) = _uiState.update { it.copy(compareFrameIndex = index) }

    fun extractAndShareFrame(timestampMs: Long) {
        val st = _uiState.value
        val uriStr = st.selectedVideoUri ?: run {
            _uiState.update { it.copy(errorMessage = "Load a video before extracting a frame.") }
            return
        }
        val projectId = st.activeProjectId ?: "frame"
        viewModelScope.launch {
            _uiState.update { it.copy(infoMessage = "Extracting source frame at ${com.example.domain.formatTimecode(timestampMs)}...") }
            inspector.extractSingleHighResFrame(Uri.parse(uriStr), timestampMs, projectId)
                .onSuccess { file ->
                    _uiState.update { it.copy(infoMessage = "Extracted ${file.name}") }
                    shareFile(file.absolutePath, "image/jpeg", "Share Extracted Frame")
                }
                .onFailure { e ->
                    _uiState.update { it.copy(errorMessage = "Frame extraction failed: ${e.localizedMessage ?: "Decode error"}") }
                }
        }
    }

    fun jumpToTimestamp(ms: Long) {
        val frames = _uiState.value.extractedFrames
        val nearestIdx = if (frames.isNotEmpty()) {
            frames.indices.minByOrNull { kotlin.math.abs(frames[it].timestampMs - ms) } ?: 0
        } else 0
        _uiState.update {
            it.copy(
                selectedFrameIndex = nearestIdx,
                seekRequestMs = ms,
                currentDestination = StudioDestination.FRAMES
            )
        }
    }

    fun toggleGateOverride(gateId: String) {
        val report = _uiState.value.activeReport ?: return
        val updatedGates = report.criticalGates.map { g ->
            if (g.id == gateId) g.copy(userOverridden = !g.userOverridden) else g
        }
        val (verdict, reason) = WeightedScoringEngine.resolveVerdict(
            overallScore = report.overallWeightedScore,
            minAcceptableScore = report.minAcceptableScore,
            gates = updatedGates,
            categoryScores = report.categoryScores,
            issues = report.issues
        )
        _uiState.update {
            it.copy(
                activeReport = report.copy(
                    criticalGates = updatedGates,
                    verdict = verdict,
                    verdictReason = reason,
                    scoreBasedRecommendation = verdict == com.example.domain.VerdictType.MAJOR_REEDIT &&
                        report.issues.none { iss -> iss.severity.rank >= com.example.domain.IssueSeverity.MAJOR.rank }
                )
            )
        }
    }

    fun updateEditPlan(transform: (EditPlan) -> EditPlan) {
        _uiState.update { st ->
            val next = transform(st.editPlan)
            if (next != st.editPlan) {
                pushUndoSnapshot(st.editPlan)
            }
            st.copy(editPlan = next, canUndoEditPlan = editPlanUndoStack.isNotEmpty())
        }
    }

    fun undoEditPlan() {
        val prev = editPlanUndoStack.removeLastOrNull() ?: return
        _uiState.update {
            it.copy(
                editPlan = prev,
                canUndoEditPlan = editPlanUndoStack.isNotEmpty(),
                infoMessage = "Undid last edit change."
            )
        }
    }

    fun applyAutoImprovePlan() {
        val st = _uiState.value
        val meta = st.currentMetadata ?: return
        val report = st.activeReport
        val proposed = ColorAndAudioMath.buildProposedActionsFromPhase2(
            meta = meta,
            temporalSummary = st.temporalSummary,
            defectMarkers = st.defectMarkers,
            report = report
        )
        _uiState.update { cur ->
            val updated = cur.editPlan.copy(
                proposedActions = proposed,
                note = if (proposed.isEmpty()) {
                    "No urgent Phase 2 cuts flagged. You can still apply colour presets or manual trims."
                } else {
                    "Review ${proposed.size} proposed edit(s) below before approving destructive cuts."
                }
            )
            cur.copy(
                editPlan = updated,
                infoMessage = if (proposed.isEmpty()) "No destructive cuts recommended by Phase 2." else "${proposed.size} proposed edit(s) ready for your review."
            )
        }
    }

    fun toggleProposedAction(actionId: String) {
        _uiState.update { st ->
            st.copy(
                editPlan = st.editPlan.copy(
                    proposedActions = st.editPlan.proposedActions.map { a ->
                        if (a.id == actionId) a.copy(approved = !a.approved) else a
                    }
                )
            )
        }
    }

    fun applyApprovedProposedActions() {
        val st = _uiState.value
        val meta = st.currentMetadata ?: return
        val approved = st.editPlan.proposedActions.filter { it.approved }
        if (approved.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Select at least one proposed edit to apply.") }
            return
        }
        val cuts = approved.filter { it.destructive && it.endMs > it.startMs }.map { it.startMs to it.endMs }
        val newSegments = if (cuts.isNotEmpty()) {
            val trimmed = ColorAndAudioMath.applyApprovedCutsToSegments(0L, meta.durationMs, cuts)
            if (trimmed.isEmpty()) {
                _uiState.update {
                    it.copy(errorMessage = "Cannot apply cuts: selected ranges remove the entire video. Uncheck one or more cuts.")
                }
                return
            }
            trimmed
        } else {
            st.editPlan.segments
        }
        val applyGrade = approved.any { !it.destructive && it.category == "Colour Grade" }
        val newGrade = if (applyGrade) {
            ColorGradeParams.forPreset(ColorGradePreset.SMARTPHONE_PRO)
        } else {
            st.editPlan.colorGrade
        }
        _uiState.update {
            pushUndoSnapshot(it.editPlan)
            it.copy(
                editPlan = it.editPlan.copy(
                    segments = newSegments,
                    colorGrade = newGrade,
                    exposureOffset = newGrade.exposure,
                    contrastFactor = newGrade.contrast,
                    saturationFactor = newGrade.saturation,
                    warmthOffset = newGrade.temperature,
                    sharpenAmount = newGrade.sharpness,
                    note = "Applied ${approved.size} approved edit(s) non-destructively to timeline."
                ),
                canUndoEditPlan = editPlanUndoStack.isNotEmpty(),
                infoMessage = "Applied ${approved.size} approved edit(s)."
            )
        }
    }

    fun importBackgroundMusic(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val name = withContext(Dispatchers.IO) {
                var n = "music_track"
                appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) n = c.getString(0) ?: n
                }
                n
            }
            val durMs = inspector.readMediaDurationMs(uri).coerceAtLeast(1_000L)
            _uiState.update { st ->
                st.copy(
                    editPlan = st.editPlan.copy(
                        audioConfig = st.editPlan.audioConfig.copy(
                            silentExport = false,
                            musicUriString = uri.toString(),
                            musicDisplayName = name,
                            musicStartMs = 0L,
                            musicEndMs = durMs
                        )
                    ),
                    infoMessage = "Imported music: $name (${com.example.domain.formatTimecode(durMs)})"
                )
            }
        }
    }

    fun clearBackgroundMusic() {
        _uiState.update { st ->
            st.copy(
                editPlan = st.editPlan.copy(
                    audioConfig = st.editPlan.audioConfig.copy(
                        musicUriString = null,
                        musicDisplayName = "",
                        musicStartMs = 0L,
                        musicEndMs = 0L
                    )
                )
            )
        }
    }

    fun exportEditedMp4() {
        val st = _uiState.value
        val uriStr = st.selectedVideoUri ?: run {
            _uiState.update { it.copy(errorMessage = "Load a video before exporting.") }
            return
        }
        val token = sessionGeneration
        val currentSettings = settings.value
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExporting = true,
                    isVerifyingExport = false,
                    exportProgressText = "Starting Media3 export...",
                    exportProgressFraction = 0.01f,
                    errorMessage = null
                )
            }
            try {
                val result = editor.exportEditedVideo(
                    sourceUri = Uri.parse(uriStr),
                    projectName = st.selectedVideoName.substringBeforeLast("."),
                    sourceMeta = st.currentMetadata,
                    sourceAudio = st.audioAnalysis,
                    editPlan = st.editPlan,
                    onProgress = { msg, frac ->
                        if (token == sessionGeneration) {
                            _uiState.update { it.copy(exportProgressText = msg, exportProgressFraction = frac) }
                        }
                    }
                )
                if (token != sessionGeneration) return@launch
                result.onSuccess { export ->
                    var finalExport = export
                    var comparison: ExportInspectionComparison? = null
                    if (st.editPlan.exportSettings.autoInspectAfterExport && st.currentMetadata != null) {
                        _uiState.update {
                            it.copy(
                                isVerifyingExport = true,
                                exportProgressText = "Running Phase 2 verification on exported MP4...",
                                exportProgressFraction = null
                            )
                        }
                        editor.verifyExportedMp4WithPhase2(
                            exportedFilePath = export.filePath,
                            originalMeta = st.currentMetadata,
                            originalTemporal = st.temporalSummary,
                            originalAudio = st.audioAnalysis,
                            scoreTarget = currentSettings.minAcceptableScore,
                            inspector = inspector,
                            onProgress = { msg -> _uiState.update { it.copy(exportProgressText = msg) } }
                        ).onSuccess { cmp ->
                            comparison = cmp
                            finalExport = export.copy(comparison = cmp)
                        }
                    }

                    if (token != sessionGeneration) return@launch
                    _uiState.update {
                        it.copy(
                            isExporting = false,
                            isVerifyingExport = false,
                            exportProgressText = "",
                            exportProgressFraction = null,
                            latestExport = finalExport,
                            latestComparison = comparison,
                            infoMessage = if (comparison?.integrityVerified == true) {
                                "Export verified by Phase 2 inspection: ${finalExport.fileName}"
                            } else {
                                "Export complete: ${finalExport.fileName}"
                            }
                        )
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    if (token != sessionGeneration) return@launch
                    _uiState.update {
                        it.copy(
                            isExporting = false,
                            isVerifyingExport = false,
                            exportProgressText = "",
                            exportProgressFraction = null,
                            errorMessage = "Export failed: ${err.localizedMessage ?: "Unknown codec error"}"
                        )
                    }
                }
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        isVerifyingExport = false,
                        exportProgressText = "",
                        exportProgressFraction = null,
                        infoMessage = "Export cancelled. Partial output deleted."
                    )
                }
                throw e
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
        exportJob = null
    }

    // ---- Phase 4: Advanced Video Enhancement ----

    fun refreshDeviceProfile() {
        viewModelScope.launch(Dispatchers.IO) {
            val profile = DeviceCapabilityProfiler.profile(appContext)
            _uiState.update { it.copy(deviceProfile = profile) }
        }
    }

    fun refreshModelStatuses() {
        viewModelScope.launch(Dispatchers.IO) {
            val statuses = modelRegistry.listStatuses()
            _uiState.update { st ->
                val srValid = statuses.firstOrNull { it.slot == ModelSlotId.SUPER_RESOLUTION }?.isValidated == true
                st.copy(
                    modelStatuses = statuses,
                    enhancementConfig = if (!srValid && st.enhancementConfig.enableOnnxSuperRes) {
                        st.enhancementConfig.copy(enableOnnxSuperRes = false)
                    } else st.enhancementConfig
                )
            }
        }
    }

    fun updateEnhancementConfig(transform: (EnhancementConfig) -> EnhancementConfig) {
        _uiState.update { st ->
            val next = transform(st.enhancementConfig)
            val srValid = st.modelStatuses.firstOrNull { it.slot == ModelSlotId.SUPER_RESOLUTION }?.isValidated == true
            val safeNext = if (next.enableOnnxSuperRes && !srValid) next.copy(enableOnnxSuperRes = false) else next
            st.copy(enhancementConfig = safeNext)
        }
    }

    fun setPendingModelSlot(slot: ModelSlotId?) {
        _uiState.update { it.copy(pendingModelSlot = slot) }
    }

    fun importOnnxModel(slot: ModelSlotId, uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(pendingModelSlot = null, infoMessage = "Validating ${slot.displayName} with ONNX Runtime...") }
            modelRegistry.importModelFromUri(slot, uri)
                .onSuccess { status ->
                    refreshModelStatuses()
                    _uiState.update { it.copy(infoMessage = "Installed & validated: ${status.slot.displayName}") }
                }
                .onFailure { err ->
                    refreshModelStatuses()
                    _uiState.update { it.copy(errorMessage = "Model validation failed: ${err.localizedMessage ?: "Invalid ONNX file"}") }
                }
        }
    }

    fun removeOnnxModel(slot: ModelSlotId) {
        viewModelScope.launch(Dispatchers.IO) {
            modelRegistry.removeModel(slot)
            refreshModelStatuses()
            _uiState.update { it.copy(infoMessage = "Removed ${slot.displayName} from local storage.") }
        }
    }

    fun enhanceVideo() {
        val st = _uiState.value
        val uriStr = st.selectedVideoUri ?: run {
            _uiState.update { it.copy(errorMessage = "Load a video before running enhancement.") }
            return
        }
        val token = sessionGeneration
        val currentSettings = settings.value
        enhanceJob?.cancel()
        enhanceJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isEnhancing = true,
                    enhanceProgressText = "Profiling device & initializing Phase 4 pipeline...",
                    enhanceProgressFraction = 0.02f,
                    errorMessage = null
                )
            }
            try {
                val res = enhancer.enhanceVideo(
                    sourceUri = Uri.parse(uriStr),
                    projectName = st.selectedVideoName.substringBeforeLast("."),
                    sourceMeta = st.currentMetadata,
                    sourceTemporal = st.temporalSummary,
                    sourceAudio = st.audioAnalysis,
                    editedMeta = st.latestComparison?.exportedMeta,
                    editedTemporal = st.latestComparison?.exportedTemporal,
                    editPlan = st.editPlan,
                    config = st.enhancementConfig,
                    scoreTarget = currentSettings.minAcceptableScore,
                    inspector = inspector,
                    onProgress = { msg, frac ->
                        if (token == sessionGeneration) {
                            _uiState.update { it.copy(enhanceProgressText = msg, enhanceProgressFraction = frac) }
                        }
                    }
                )
                if (token != sessionGeneration) return@launch
                res.onSuccess { enhanced ->
                    _uiState.update {
                        it.copy(
                            isEnhancing = false,
                            enhanceProgressText = "",
                            enhanceProgressFraction = null,
                            latestEnhancement = enhanced,
                            infoMessage = "Enhanced MP4 ready & verified: ${enhanced.fileName}"
                        )
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    if (token != sessionGeneration) return@launch
                    _uiState.update {
                        it.copy(
                            isEnhancing = false,
                            enhanceProgressText = "",
                            enhanceProgressFraction = null,
                            errorMessage = "Enhancement failed: ${err.localizedMessage ?: "Unknown processing error"}"
                        )
                    }
                }
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(
                        isEnhancing = false,
                        enhanceProgressText = "",
                        enhanceProgressFraction = null,
                        infoMessage = "Enhancement cancelled. Temporary files deleted."
                    )
                }
                throw e
            }
        }
    }

    fun cancelEnhancement() {
        enhanceJob?.cancel()
        enhanceJob = null
    }

    fun shareFile(filePath: String, mimeType: String, title: String) {
        runCatching {
            val file = File(filePath)
            if (!file.exists() || !file.canRead()) {
                throw IllegalStateException("File is missing or unreadable on disk.")
            }
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(chooser)
        }.onFailure { e ->
            _uiState.update { it.copy(errorMessage = "Unable to share file: ${e.localizedMessage}") }
        }
    }

    fun exportReportJson() {
        val report = _uiState.value.activeReport ?: return
        viewModelScope.launch {
            editor.exportReportJson(report).onSuccess { file ->
                shareFile(file.absolutePath, "application/json", "Export Analysis JSON")
            }.onFailure { e ->
                _uiState.update { it.copy(errorMessage = e.localizedMessage) }
            }
        }
    }

    fun exportReportPdf() {
        val report = _uiState.value.activeReport ?: return
        viewModelScope.launch {
            editor.exportReportPdf(report).onSuccess { file ->
                shareFile(file.absolutePath, "application/pdf", "Export Analysis PDF")
            }.onFailure { e ->
                _uiState.update { it.copy(errorMessage = e.localizedMessage) }
            }
        }
    }

    fun addReferenceImage(uri: Uri, category: ReferenceCategory, isRuhiNoir: Boolean, authorized: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            var dst: File? = null
            try {
                val refsDir = File(appContext.filesDir, "refs").apply { mkdirs() }
                val id = UUID.randomUUID().toString()
                val target = File(refsDir, "${id}.jpg")
                dst = target
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { out -> input.copyTo(out) }
                } ?: throw IllegalStateException("Could not open reference image.")

                if (target.length() <= 0L) {
                    throw IllegalStateException("Selected reference image is empty.")
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(target.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    throw IllegalStateException("Selected file is not a valid image.")
                }

                repository.saveReference(
                    ReferenceImageEntity(
                        id = id,
                        modeTag = if (isRuhiNoir) "RUHI_NOIR" else "UNIVERSAL",
                        category = category.name,
                        localPath = target.absolutePath,
                        label = category.title,
                        authorized = authorized,
                        createdAtMs = System.currentTimeMillis()
                    )
                )
                _uiState.update { it.copy(infoMessage = "Added ${category.shortLabel} reference.") }
            } catch (e: CancellationException) {
                dst?.delete()
                throw e
            } catch (e: Exception) {
                dst?.delete()
                _uiState.update { it.copy(errorMessage = e.localizedMessage ?: "Failed to save reference image.") }
            }
        }
    }

    fun deleteReference(ref: ReferenceImageEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { File(ref.localPath).delete() }
            repository.deleteReference(ref.id)
        }
    }

    fun analyzeCustomAudioTrack(uri: Uri) {
        viewModelScope.launch {
            try {
                var name = "audio_track"
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) name = c.getString(0) ?: name
                    }
                }
                val durationMs = inspector.readMediaDurationMs(uri).coerceAtLeast(1_000L)
                val result = inspector.analyzeAudio(uri, durationMs, true)
                _uiState.update { it.copy(customAudioName = name, customAudioAnalysis = result, infoMessage = "Audio waveform analyzed: $name") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Custom audio analysis failed", e)
                _uiState.update { it.copy(errorMessage = "Audio analysis failed: ${e.localizedMessage ?: "Unsupported audio format"}") }
            }
        }
    }

    fun generatePromptPackage(platformPreset: String, sceneIdea: String) {
        val issuesContext = _uiState.value.activeReport?.issues?.joinToString("; ") {
            "${it.category}: ${it.description}"
        }.orEmpty().ifBlank { "No prior defects loaded; enforce photorealistic anatomy, lighting, and smooth motion." }
        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingPrompt = true, errorMessage = null) }
            try {
                ensureFirebaseReady()
                val output = gemini.generateCustomPrompts(
                    platformPreset = platformPreset,
                    sceneIdea = sceneIdea,
                    issuesContext = issuesContext,
                    ruhiNoirMode = _uiState.value.ruhiNoirMode
                )
                _uiState.update { it.copy(isGeneratingPrompt = false, promptStudioOutput = output) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isGeneratingPrompt = false, errorMessage = formatAiError(e)) }
            }
        }
    }

    private fun ensureFirebaseReady() {
        if (com.google.firebase.FirebaseApp.getApps(appContext).isEmpty()) {
            com.google.firebase.FirebaseApp.initializeApp(appContext)
        }
        if (com.google.firebase.FirebaseApp.getApps(appContext).isEmpty()) {
            throw IllegalStateException(
                "Firebase config (app/google-services.json) is missing from this APK. " +
                    "Export the APK directly from AI Studio Settings, or add the GOOGLE_SERVICES_JSON secret in GitHub Actions and rebuild."
            )
        }
    }

    private fun formatAiError(e: Exception): String {
        val classified = AiErrorClassifier.classify(e)
        return "${classified.category.label}: ${classified.userMessage}"
    }

    fun updateVerifiedInsights(transform: (InstagramInsightInput) -> InstagramInsightInput) {
        _uiState.update { it.copy(verifiedInsights = transform(it.verifiedInsights)) }
    }

    fun deleteProject(project: ProjectEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            project.thumbnailPath?.let { runCatching { File(it).delete() } }
            runCatching { File(appContext.cacheDir, "frames/${project.id}").deleteRecursively() }
            repository.deleteProject(project.id)
        }
    }

    fun saveExportedMp4ToUri(sourceFilePath: String, destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val src = File(sourceFilePath)
                if (!src.exists() || src.length() <= 0L) {
                    throw IllegalStateException("Exported MP4 file is missing or empty.")
                }
                val out = appContext.contentResolver.openOutputStream(destUri)
                    ?: throw IllegalStateException("Could not open destination for saving MP4.")
                out.use { dst ->
                    src.inputStream().use { input -> input.copyTo(dst) }
                }
                _uiState.update { it.copy(infoMessage = "Saved permanent MP4 copy: ${src.name}") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Save MP4 failed: ${e.localizedMessage ?: "Write error"}") }
            }
        }
    }

    fun restoreProjectById(projectId: String) {
        val token = nextSession()
        editPlanUndoStack.clear()
        viewModelScope.launch(Dispatchers.IO) {
            val entity = repository.getProject(projectId)
            if (token != sessionGeneration) return@launch
            if (entity == null) {
                _uiState.update { it.copy(errorMessage = "Saved project not found in local database.") }
                return@launch
            }
            val restored = WeightedScoringEngine.reportFromJson(entity.reportJson, entity.videoUri)
            if (restored == null) {
                _uiState.update { it.copy(errorMessage = "Could not restore saved report JSON for ${entity.title}.") }
                return@launch
            }
            _uiState.update {
                it.copy(
                    activeProjectId = entity.id,
                    selectedVideoUri = entity.videoUri.takeIf { u -> u.isNotBlank() },
                    selectedVideoName = entity.title,
                    selectedVideoSize = restored.metadata.fileSizeBytes,
                    currentMetadata = restored.metadata,
                    extractedFrames = emptyList(),
                    temporalSamples = emptyList(),
                    temporalSummary = null,
                    defectMarkers = emptyList(),
                    audioAnalysis = null,
                    activeReport = restored,
                    selectedFrameIndex = 0,
                    compareFrameIndex = null,
                    seekRequestMs = null,
                    latestExport = null,
                    latestComparison = null,
                    latestEnhancement = null,
                    promptStudioOutput = "",
                    verifiedInsights = InstagramInsightInput(),
                    canUndoEditPlan = false,
                    pipeline = PipelineProgress(
                        isRunning = false,
                        currentStage = AnalysisStage.REPORT,
                        statusDetail = "Restored saved report (${entity.analysisMode})"
                    ),
                    currentDestination = StudioDestination.ANALYZE,
                    infoMessage = "Restored saved report: ${entity.title}"
                )
            }
        }
    }

    fun toggleSendReferencesOptIn(enabled: Boolean) {
        updateSettings { it.copy(sendReferencesToGeminiOptIn = enabled) }
    }

    fun togglePinPrimaryFaceRef(refId: String) {
        updateSettings { cur ->
            cur.copy(pinnedPrimaryFaceRefId = if (cur.pinnedPrimaryFaceRefId == refId) null else refId)
        }
    }

    fun togglePinPrimaryBodyRef(refId: String) {
        updateSettings { cur ->
            cur.copy(pinnedPrimaryBodyRefId = if (cur.pinnedPrimaryBodyRefId == refId) null else refId)
        }
    }

    fun clearAllLocalData() {
        nextSession()
        editPlanUndoStack.clear()
        viewModelScope.launch(Dispatchers.IO) {
            repository.clearProjects()
            repository.clearReferences()
            settingsRepo.clearAll()
            runCatching { File(appContext.filesDir, "refs").deleteRecursively() }
            runCatching { File(appContext.cacheDir, "frames").deleteRecursively() }
            runCatching { File(appContext.cacheDir, "exports").deleteRecursively() }
            _uiState.update {
                StudioUiState(
                    infoMessage = "Cleared app-private local data (refs, cached frames/exports, Room DB, prefs). Externally saved MP4s untouched."
                )
            }
        }
    }

    fun updateSettings(transform: (StudioSettings) -> StudioSettings) {
        viewModelScope.launch { settingsRepo.update(transform) }
    }

    /**
     * Shared selection + Gemini submission helper used identically by [startAnalysis] and [retryCloudAnalysis].
     * Ensures cut boundary pairs are preserved, missing bitmaps are recovered if possible, and
     * [ExtractedFrame.submittedToGemini] is updated ONLY AFTER Gemini succeeds (excluding reference images).
     */
    private suspend fun prepareAndSubmitGeminiAnalysis(
        projectId: String,
        videoUri: Uri,
        meta: VideoTechnicalMetadata,
        existingFrames: List<ExtractedFrame>,
        samples: List<TemporalFrameSample>,
        audioResult: AudioAnalysisResult,
        mode: AnalysisMode,
        preset: ProcessingPreset,
        language: ReportLanguage,
        ruhiNoirMode: Boolean,
        affiliateMode: Boolean,
        customWeights: Map<String, Double>,
        minAcceptableScore: Double,
        temporalSummary: LocalTemporalSummary?,
        defectMarkers: List<FrameDefectMarker>,
        onStageStatus: (String) -> Unit
    ): Pair<AnalysisReport, List<ExtractedFrame>> {
        val geminiCap = minOf(mode.maxGeminiFrames, preset.maxFrameCap)
        val measuredCuts = temporalSummary?.sceneCutTimestampsMs.orEmpty()

        val initialPlan = if (samples.isNotEmpty()) {
            FrameSelectionPlanner.planSelection(samples = samples, cap = geminiCap)
        } else {
            FrameSelectionPlanner.planForFrames(
                frames = existingFrames,
                cap = geminiCap,
                measuredCutTimestampsMs = measuredCuts
            )
        }

        // Recover any planned frames missing from disk via bounded targeted decode
        val workingFrames = if (samples.isNotEmpty()) {
            val targetSamples = initialPlan.selectedSampleIndices.mapNotNull { samples.getOrNull(it) }
            inspector.retrieveFramesForTimestamps(
                uri = videoUri,
                projectId = projectId,
                existingFrames = existingFrames,
                targetSamples = targetSamples,
                maxTotalFrames = maxOf(existingFrames.size, geminiCap + 12)
            )
        } else {
            existingFrames
        }

        val framePlan = FrameSelectionPlanner.planForFrames(
            frames = workingFrames,
            cap = minOf(geminiCap, workingFrames.size),
            measuredCutTimestampsMs = measuredCuts
        )
        val selectedForGemini = framePlan.selectedSampleIndices.mapNotNull { workingFrames.getOrNull(it) }

        val geminiBitmaps = withContext(Dispatchers.IO) {
            selectedForGemini.mapNotNull { frame ->
                inspector.loadBitmapForGemini(frame.filePath, maxSide = 512)?.let { frame to it }
            }
        }
        val activeSettings = settings.value
        val refs = withContext(Dispatchers.IO) {
            val allModeRefs = repository.getReferencesForMode(ruhiNoirMode)
            val chosen = ReferenceSelectionPlanner.selectReferences(
                candidates = allModeRefs.map {
                    ReferenceCandidate(
                        id = it.id,
                        modeTag = it.modeTag,
                        category = it.category,
                        label = it.label,
                        localPath = it.localPath,
                        authorized = it.authorized,
                        createdAtMs = it.createdAtMs
                    )
                },
                ruhiNoirMode = ruhiNoirMode,
                optInEnabled = activeSettings.sendReferencesToGeminiOptIn,
                pinnedPrimaryFaceRefId = activeSettings.pinnedPrimaryFaceRefId,
                pinnedPrimaryBodyRefId = activeSettings.pinnedPrimaryBodyRefId,
                maxCount = 4
            )
            chosen.mapNotNull { c -> allModeRefs.firstOrNull { it.id == c.id } }
        }
        val refBitmaps = withContext(Dispatchers.IO) {
            refs.mapNotNull { ref ->
                inspector.loadBitmapForGemini(ref.localPath, maxSide = 512)?.let { ref.label to it }
            }
        }

        val selectionNotes = buildList {
            add(framePlan.selectionNote)
            if (framePlan.uncoveredCutTimestampsMs.size > initialPlan.uncoveredCutTimestampsMs.size) {
                add("Some local cut timestamps fell outside saved thumbnail availability.")
            }
            val missingCount = selectedForGemini.size - geminiBitmaps.size
            if (missingCount > 0) {
                add("$missingCount selected thumbnail(s) could not be loaded for Gemini submission.")
            }
        }

        onStageStatus("Running multimodal inspection (${geminiBitmaps.size} video frames, ${refBitmaps.size} refs)...")
        val report = try {
            gemini.analyzeVideo(
                projectId = projectId,
                metadata = meta,
                frames = workingFrames,
                frameBitmaps = geminiBitmaps,
                referenceBitmaps = refBitmaps,
                audioResult = audioResult,
                mode = mode,
                preset = preset,
                language = language,
                ruhiNoirMode = ruhiNoirMode,
                affiliateMode = affiliateMode,
                customWeights = customWeights,
                minAcceptableScore = minAcceptableScore,
                temporalSummary = temporalSummary,
                defectMarkers = defectMarkers,
                cutPairs = framePlan.cutPairs,
                selectionNotes = selectionNotes,
                onStatus = { msg ->
                    _uiState.update { cur ->
                        cur.copy(pipeline = cur.pipeline.copy(statusDetail = msg))
                    }
                }
            )
        } finally {
            geminiBitmaps.forEach { if (!it.second.isRecycled) it.second.recycle() }
            refBitmaps.forEach { if (!it.second.isRecycled) it.second.recycle() }
        }

        // Sync submittedToGemini strictly from successful Gemini video-frame submission (excludes reference images!)
        val submittedTimestampsSet = report.coverage.geminiSubmittedTimestampsMs.toSet()
        val submittedDecodedSet = geminiBitmaps.map { it.first.decodedFrameIndex }.toSet()
        val syncedFrames = workingFrames.map { f ->
            val wasSent = f.decodedFrameIndex in submittedDecodedSet && f.timestampMs in submittedTimestampsSet
            f.copy(submittedToGemini = wasSent)
        }
        return report to syncedFrames
    }

    internal fun selectFramesForGemini(
        frames: List<ExtractedFrame>,
        cap: Int,
        measuredCutTimestampsMs: List<Long> = emptyList()
    ): List<ExtractedFrame> =
        FrameSelectionPlanner.selectFramesForGemini(frames, cap, measuredCutTimestampsMs)

    private fun mergeProposedActionsPreservingManualEdits(
        existing: EditPlan,
        report: AnalysisReport,
        meta: VideoTechnicalMetadata
    ): EditPlan {
        val proposed = ColorAndAudioMath.buildProposedActionsFromPhase2(
            meta = meta,
            temporalSummary = report.temporalSummary,
            defectMarkers = report.defectMarkers,
            report = report
        )
        val hasManualEdits = existing.colorGrade != ColorGradeParams() ||
            existing.textLayers.isNotEmpty() ||
            existing.audioConfig.musicUriString != null ||
            existing.audioConfig.silentExport ||
            !existing.audioConfig.preserveOriginalAudio ||
            existing.segments.size > 1 ||
            (existing.segments.size == 1 && (
                existing.segments[0].startMs != 0L ||
                    existing.segments[0].endMs != meta.durationMs ||
                    existing.segments[0].speedFactor != 1f ||
                    !existing.segments[0].enabled
                ))
        if (hasManualEdits) {
            return existing.copy(
                proposedActions = proposed,
                note = "Manual edits preserved. ${proposed.size} updated Phase 2 suggestion(s) available for review."
            )
        }
        return buildAutoImprovePlan(report, meta)
    }

    private fun buildAutoImprovePlan(report: AnalysisReport, meta: VideoTechnicalMetadata): EditPlan {
        val proposed = ColorAndAudioMath.buildProposedActionsFromPhase2(
            meta = meta,
            temporalSummary = report.temporalSummary,
            defectMarkers = report.defectMarkers,
            report = report
        )
        return EditPlan(
            trimStartMs = 0L,
            trimEndMs = meta.durationMs,
            removeBlackFrames = meta.measuredBlackFrames > 0,
            removeFrozenPauses = meta.measuredFrozenFrames > 2,
            segments = if (meta.durationMs > 0L) {
                listOf(TimelineSegmentEdit(startMs = 0L, endMs = meta.durationMs, label = "Main Clip"))
            } else emptyList(),
            proposedActions = proposed,
            note = if (proposed.isNotEmpty()) {
                "${proposed.size} Phase 2 suggestion(s) ready in Editing Studio → Timeline for approval."
            } else {
                "Source looks clean; choose a colour preset or manual cuts in Editing Studio."
            }
        )
    }
}
