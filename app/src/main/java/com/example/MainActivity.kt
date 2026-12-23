package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BurstMode
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BurstMode
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.FaceRetouchingNatural
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.domain.ReferenceCategory
import com.example.domain.StudioDestination
import com.example.ui.StudioViewModel
import com.example.ui.screens.AnalyzeVideoScreen
import com.example.ui.screens.AudioMusicScreen
import com.example.ui.screens.CharacterReferencesScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.EditingStudioScreen
import com.example.ui.screens.FrameInspectorScreen
import com.example.ui.screens.InstagramIntelligenceScreen
import com.example.ui.screens.ProjectHistoryScreen
import com.example.ui.screens.PromptStudioScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VideoComparisonScreen
import com.example.ui.theme.RuhiNoirTheme
import com.example.ui.theme.VerdictCrimson
import com.example.ui.theme.VerdictEmerald

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            val viewModel: StudioViewModel = viewModel()
            val settings by viewModel.settings.collectAsStateWithLifecycle()

            RuhiNoirTheme(darkTheme = settings.darkTheme) {
                RuhiNoirStudioApp(viewModel = viewModel)
            }
        }
    }
}

private data class NavEntry(
    val dest: StudioDestination,
    val icon: ImageVector,
    val selectedIcon: ImageVector
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuhiNoirStudioApp(viewModel: StudioViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val references by viewModel.references.collectAsStateWithLifecycle()

    var showMoreSheet by remember { mutableStateOf(false) }
    var pendingRefCategory by remember { mutableStateOf<ReferenceCategory?>(null) }
    var pendingRefAuthorized by remember { mutableStateOf(false) }
    var pendingSaveMp4Path by remember { mutableStateOf<String?>(null) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.onVideoSelected(uri)
            if (uiState.currentDestination == StudioDestination.DASHBOARD) {
                viewModel.navigate(StudioDestination.ANALYZE)
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val cat = pendingRefCategory
        if (uri != null && cat != null) {
            viewModel.addReferenceImage(uri, cat, uiState.ruhiNoirMode, pendingRefAuthorized)
        }
        pendingRefCategory = null
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) viewModel.analyzeCustomAudioTrack(uri)
    }

    val musicImportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) viewModel.importBackgroundMusic(uri)
    }

    val onnxModelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val slot = uiState.pendingModelSlot
        if (uri != null && slot != null) {
            viewModel.importOnnxModel(slot, uri)
        } else {
            viewModel.setPendingModelSlot(null)
        }
    }

    val saveMp4Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { destUri ->
        val srcPath = pendingSaveMp4Path
        if (destUri != null && !srcPath.isNullOrBlank()) {
            viewModel.saveExportedMp4ToUri(srcPath, destUri)
        }
        pendingSaveMp4Path = null
    }

    val launchSaveMp4: (String) -> Unit = { path ->
        pendingSaveMp4Path = path
        val suggestedName = java.io.File(path).name.ifBlank { "ruhi_noir_export.mp4" }
        saveMp4Launcher.launch(suggestedName)
    }

    val launchVideoPicker = {
        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    val primaryTabs = listOf(
        NavEntry(StudioDestination.DASHBOARD, Icons.Outlined.Dashboard, Icons.Filled.Dashboard),
        NavEntry(StudioDestination.ANALYZE, Icons.Outlined.Analytics, Icons.Filled.Analytics),
        NavEntry(StudioDestination.FRAMES, Icons.Outlined.BurstMode, Icons.Filled.BurstMode),
        NavEntry(StudioDestination.EDIT, Icons.Outlined.AutoFixHigh, Icons.Filled.AutoFixHigh)
    )

    val allMenuModules = listOf(
        StudioDestination.REFERENCES to Icons.Outlined.FaceRetouchingNatural,
        StudioDestination.COMPARE to Icons.AutoMirrored.Outlined.CompareArrows,
        StudioDestination.AUDIO to Icons.Outlined.GraphicEq,
        StudioDestination.INSTAGRAM to Icons.Outlined.Insights,
        StudioDestination.PROMPTS to Icons.Outlined.AutoAwesome,
        StudioDestination.HISTORY to Icons.Outlined.History,
        StudioDestination.SETTINGS to Icons.Outlined.Settings
    )

    // Back handler returns secondary screens cleanly to Dashboard
    BackHandler(enabled = uiState.currentDestination != StudioDestination.DASHBOARD) {
        viewModel.navigate(StudioDestination.DASHBOARD)
    }

    if (showMoreSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "All Studio Modules",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                allMenuModules.forEach { (dest, icon) ->
                    val selected = uiState.currentDestination == dest
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showMoreSheet = false
                                viewModel.navigate(dest)
                            }
                            .testTag("sheet_nav_${dest.route}"),
                        shape = MaterialTheme.shapes.medium,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                icon,
                                contentDescription = dest.label,
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = dest.label,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                Spacer(Modifier.size(20.dp))
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 840.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (isExpanded) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Spacer(Modifier.size(12.dp))
                    primaryTabs.forEach { item ->
                        val selected = uiState.currentDestination == item.dest
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.navigate(item.dest) },
                            icon = { Icon(if (selected) item.selectedIcon else item.icon, contentDescription = item.dest.label) },
                            label = { Text(item.dest.label) }
                        )
                    }
                    allMenuModules.take(5).forEach { (dest, icon) ->
                        val selected = uiState.currentDestination == dest
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.navigate(dest) },
                            icon = { Icon(icon, contentDescription = dest.label) },
                            label = { Text(dest.label, maxLines = 1) }
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        ),
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "RUHI NOIR",
                                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Surface(
                                    shape = RoundedCornerShape(5.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = uiState.currentDestination.label.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { viewModel.navigate(StudioDestination.SETTINGS) },
                                modifier = Modifier.testTag("topbar_settings_btn")
                            ) {
                                Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                            }
                        }
                    )
                },
                bottomBar = {
                    if (!isExpanded) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            primaryTabs.forEach { tab ->
                                val selected = uiState.currentDestination == tab.dest
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.navigate(tab.dest) },
                                    icon = {
                                        Icon(
                                            if (selected) tab.selectedIcon else tab.icon,
                                            contentDescription = tab.dest.label
                                        )
                                    },
                                    label = { Text(tab.dest.label, maxLines = 1) },
                                    modifier = Modifier.testTag("nav_${tab.dest.route}")
                                )
                            }
                            val inMore = allMenuModules.any { it.first == uiState.currentDestination }
                            NavigationBarItem(
                                selected = inMore,
                                onClick = { showMoreSheet = true },
                                icon = {
                                    Icon(
                                        if (inMore) Icons.Filled.MoreHoriz else Icons.Outlined.MoreHoriz,
                                        contentDescription = "More modules"
                                    )
                                },
                                label = { Text("More", maxLines = 1) },
                                modifier = Modifier.testTag("nav_more")
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .background(MaterialTheme.colorScheme.background),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Feedback banner for errors / validation / status
                    val bannerMsg = uiState.errorMessage ?: uiState.validationError ?: uiState.infoMessage
                    val isError = uiState.errorMessage != null || uiState.validationError != null
                    if (!bannerMsg.isNullOrBlank()) {
                        val accent = if (isError) VerdictCrimson else VerdictEmerald
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 720.dp)
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            shape = MaterialTheme.shapes.medium,
                            color = accent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isError) {
                                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                }
                                Text(
                                    text = bannerMsg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = viewModel::clearBannerMessages) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Dismiss message", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .widthIn(max = 720.dp)
                    ) {
                        AnimatedContent(
                            targetState = uiState.currentDestination,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "screen_transition"
                        ) { dest ->
                            when (dest) {
                                StudioDestination.DASHBOARD -> DashboardScreen(
                                    uiState = uiState,
                                    settings = settings,
                                    projects = projects,
                                    referenceCount = references.size,
                                    onNavigate = viewModel::navigate,
                                    onPickVideo = launchVideoPicker
                                )

                                StudioDestination.ANALYZE -> AnalyzeVideoScreen(
                                    uiState = uiState,
                                    minAcceptableScore = settings.minAcceptableScore,
                                    onPickVideo = launchVideoPicker,
                                    onClearVideo = viewModel::clearSelectedVideo,
                                    onModeChange = viewModel::setAnalysisMode,
                                    onSamplingChange = viewModel::setSamplingOption,
                                    onPresetChange = viewModel::setProcessingPreset,
                                    onLanguageChange = viewModel::setReportLanguage,
                                    onRuhiNoirToggle = viewModel::setRuhiNoirMode,
                                    onAffiliateToggle = viewModel::setAffiliateMode,
                                    onStartAnalysis = viewModel::startAnalysis,
                                    onRetryCloudAnalysis = viewModel::retryCloudAnalysis,
                                    onCancelAnalysis = viewModel::cancelAnalysis,
                                    onJumpToIssue = viewModel::jumpToTimestamp,
                                    onToggleGateOverride = viewModel::toggleGateOverride,
                                    onExportJson = viewModel::exportReportJson,
                                    onExportPdf = viewModel::exportReportPdf
                                )

                                StudioDestination.FRAMES -> FrameInspectorScreen(
                                    uiState = uiState,
                                    references = references,
                                    onSelectFrame = viewModel::selectFrame,
                                    onSetCompareFrame = viewModel::setCompareFrame,
                                    onExtractFrame = viewModel::extractAndShareFrame,
                                    onNavigate = viewModel::navigate
                                )

                                StudioDestination.REFERENCES -> CharacterReferencesScreen(
                                    references = references,
                                    ruhiNoirMode = uiState.ruhiNoirMode,
                                    sendReferencesOptIn = settings.sendReferencesToGeminiOptIn,
                                    pinnedPrimaryFaceRefId = settings.pinnedPrimaryFaceRefId,
                                    pinnedPrimaryBodyRefId = settings.pinnedPrimaryBodyRefId,
                                    onModeSwitch = viewModel::setRuhiNoirMode,
                                    onToggleSendReferencesOptIn = viewModel::toggleSendReferencesOptIn,
                                    onTogglePinFace = viewModel::togglePinPrimaryFaceRef,
                                    onTogglePinBody = viewModel::togglePinPrimaryBodyRef,
                                    onPickReference = { cat, auth ->
                                        pendingRefCategory = cat
                                        pendingRefAuthorized = auth
                                        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                    onDeleteReference = viewModel::deleteReference
                                )

                                StudioDestination.COMPARE -> VideoComparisonScreen(
                                    projects = projects,
                                    minAcceptableScore = settings.minAcceptableScore,
                                    originalVideoUri = uiState.selectedVideoUri,
                                    exportedFilePath = uiState.latestExport?.filePath,
                                    exportComparison = uiState.latestComparison,
                                    latestEnhancement = uiState.latestEnhancement,
                                    editPlan = uiState.editPlan,
                                    sourceMeta = uiState.currentMetadata,
                                    onNavigate = viewModel::navigate
                                )

                                StudioDestination.EDIT -> EditingStudioScreen(
                                    uiState = uiState,
                                    onPickVideo = launchVideoPicker,
                                    onPickMusic = { musicImportPicker.launch("audio/*") },
                                    onClearMusic = viewModel::clearBackgroundMusic,
                                    onUpdateEditPlan = viewModel::updateEditPlan,
                                    onUndoEditPlan = viewModel::undoEditPlan,
                                    onAutoImprove = viewModel::applyAutoImprovePlan,
                                    onToggleProposal = viewModel::toggleProposedAction,
                                    onApplyApprovedProposals = viewModel::applyApprovedProposedActions,
                                    onExportMp4 = viewModel::exportEditedMp4,
                                    onCancelExport = viewModel::cancelExport,
                                    onShareExport = { path -> viewModel.shareFile(path, "video/mp4", "Share Exported MP4") },
                                    onSaveExportMp4 = launchSaveMp4,
                                    onUpdateEnhancementConfig = viewModel::updateEnhancementConfig,
                                    onRefreshDeviceProfile = viewModel::refreshDeviceProfile,
                                    onImportModel = { slot ->
                                        viewModel.setPendingModelSlot(slot)
                                        onnxModelPicker.launch(arrayOf("*/*"))
                                    },
                                    onRemoveModel = viewModel::removeOnnxModel,
                                    onEnhanceVideo = viewModel::enhanceVideo,
                                    onCancelEnhancement = viewModel::cancelEnhancement,
                                    onNavigate = viewModel::navigate
                                )

                                StudioDestination.AUDIO -> AudioMusicScreen(
                                    uiState = uiState,
                                    onPickVideo = launchVideoPicker,
                                    onPickCustomAudio = { audioPicker.launch("audio/*") }
                                )

                                StudioDestination.INSTAGRAM -> InstagramIntelligenceScreen(
                                    uiState = uiState,
                                    onJumpToTimestamp = viewModel::jumpToTimestamp,
                                    onUpdateInsights = viewModel::updateVerifiedInsights,
                                    onNavigate = viewModel::navigate
                                )

                                StudioDestination.PROMPTS -> PromptStudioScreen(
                                    uiState = uiState,
                                    onGeneratePrompts = viewModel::generatePromptPackage
                                )

                                StudioDestination.HISTORY -> ProjectHistoryScreen(
                                    projects = projects,
                                    minAcceptableScore = settings.minAcceptableScore,
                                    onRestoreProject = viewModel::restoreProjectById,
                                    onDeleteProject = viewModel::deleteProject,
                                    onClearAllData = viewModel::clearAllLocalData,
                                    onNavigate = viewModel::navigate
                                )

                                StudioDestination.SETTINGS -> SettingsScreen(
                                    settings = settings,
                                    onUpdateSettings = viewModel::updateSettings
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
