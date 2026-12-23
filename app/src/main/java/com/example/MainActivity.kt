package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppLanguage
import com.example.data.model.ThemeMode
import com.example.data.model.VoiceState
import com.example.ui.components.DiagnosticsDialog
import com.example.ui.components.SettingsDialog
import com.example.ui.screens.AgentsScreen
import com.example.ui.screens.CommandScreen
import com.example.ui.screens.MemoryScreen
import com.example.ui.screens.SystemScreen
import com.example.ui.theme.AmbientEmerald
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.GlowingPurple
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.WarmAmber
import com.example.ui.viewmodel.VoiceAssistantViewModel

private enum class AppTab(
    val label: String,
    val icon: ImageVector,
    val testTag: String
) {
    COMMAND("Command", Icons.Default.GraphicEq, "nav_command"),
    AGENTS("Agents", Icons.Default.Hub, "nav_agents"),
    MEMORY("Memory", Icons.Default.Psychology, "nav_memory"),
    SYSTEM("System", Icons.Default.Memory, "nav_system")
}

class MainActivity : ComponentActivity() {
    private val viewModel: VoiceAssistantViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val micPermissionGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.setMicPermission(micPermissionGranted)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val isDarkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }

            MyApplicationTheme(darkTheme = isDarkTheme) {
                AuraJarvisApp(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val micPermissionGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.setMicPermission(micPermissionGranted)
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackgrounded()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuraJarvisApp(viewModel: VoiceAssistantViewModel) {
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val audioAmp by viewModel.audioAmplitude.collectAsStateWithLifecycle()
    val liveTranscript by viewModel.liveTranscript.collectAsStateWithLifecycle()
    val activeAgent by viewModel.activeAgent.collectAsStateWithLifecycle()
    val activeTaskPlan by viewModel.activeTaskPlan.collectAsStateWithLifecycle()
    val pendingApproval by viewModel.pendingApproval.collectAsStateWithLifecycle()
    val pendingAttachment by viewModel.pendingAttachment.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val taskHistory by viewModel.taskHistory.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val hasMicPermission by viewModel.hasMicPermission.collectAsStateWithLifecycle()
    val isPermissionError by viewModel.isPermissionError.collectAsStateWithLifecycle()
    val isFallbackRecording by viewModel.isFallbackRecording.collectAsStateWithLifecycle()
    val streamingMessage by viewModel.streamingMessage.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val isResponding = streamingMessage != null
    val context = androidx.compose.ui.platform.LocalContext.current

    var currentTab by remember { mutableStateOf(AppTab.COMMAND) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }

    // Return to Command HUD on Back press from secondary tabs
    BackHandler(enabled = currentTab != AppTab.COMMAND) {
        currentTab = AppTab.COMMAND
    }

    // Refresh real device telemetry when entering System tab
    LaunchedEffect(currentTab) {
        if (currentTab == AppTab.SYSTEM) {
            viewModel.refreshTelemetry()
        }
    }

    // Runtime microphone permission flow with clear denial/permanent-denial handling
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        viewModel.setMicPermission(isGranted)
        if (isGranted) {
            viewModel.startListening()
        } else {
            val activity = context as? ComponentActivity
            val canShowRationale = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == true
            viewModel.onMicPermissionDenied(permanentlyDenied = !canShowRationale)
        }
    }

    val requestMicAndListen: () -> Unit = {
        val grantedNow = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (grantedNow) {
            viewModel.setMicPermission(true)
            viewModel.startListening()
        } else {
            viewModel.onMicPermissionRequestStarting()
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Zero-permission Android Photo Picker for multimodal vision analysis
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.attachImageUri(uri)
        }
    }

    // Zero-permission Storage Access Framework picker for documents
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.attachDocumentUri(uri)
        }
    }

    val activeRemindersCount = reminders.count { !it.isDone }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (voiceState) {
                                            VoiceState.IDLE -> NeonCyan
                                            VoiceState.LISTENING -> ElectricBlue
                                            VoiceState.TRANSCRIBING -> ElectricBlue
                                            VoiceState.PLANNING, VoiceState.PROCESSING -> GlowingPurple
                                            VoiceState.AWAITING_APPROVAL, VoiceState.REQUESTING_PERMISSION -> WarmAmber
                                            VoiceState.SPEAKING -> AmbientEmerald
                                            VoiceState.ERROR -> CrimsonRed
                                        }
                                    )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Aura Voice AI",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when (voiceState) {
                                        VoiceState.IDLE -> "${settings.personality.displayName} • ${if (telemetry.isNetworkConnected) "Hybrid" else "Offline"}"
                                        VoiceState.REQUESTING_PERMISSION -> "Awaiting mic access..."
                                        VoiceState.LISTENING -> "Listening to voice..."
                                        VoiceState.TRANSCRIBING -> "Processing speech..."
                                        VoiceState.PLANNING -> "Processing..."
                                        VoiceState.PROCESSING -> if (isResponding) "Responding..." else "${activeAgent?.shortName ?: "Aura"} processing..."
                                        VoiceState.AWAITING_APPROVAL -> "Approval required"
                                        VoiceState.SPEAKING -> if (isResponding) "Responding & speaking..." else "Speaking aloud..."
                                        VoiceState.ERROR -> "Action required"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    val nextLang = when (settings.language) {
                                        AppLanguage.ENGLISH -> AppLanguage.HINDI
                                        AppLanguage.HINDI -> AppLanguage.KANNADA
                                        AppLanguage.KANNADA -> AppLanguage.ENGLISH
                                    }
                                    viewModel.updateLanguage(nextLang)
                                }
                                .testTag("language_switch_button")
                        ) {
                            Text(
                                text = settings.language.code.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeonCyan,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }

                        if (currentTab == AppTab.COMMAND) {
                            IconButton(
                                onClick = { viewModel.clearConversation() },
                                modifier = Modifier.testTag("clear_conversation_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = "Clear Conversation"
                                )
                            }
                        }

                        IconButton(
                            onClick = { showDiagnosticsDialog = true },
                            modifier = Modifier.testTag("diagnostics_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.BugReport,
                                contentDescription = "Voice Diagnostics",
                                tint = NeonCyan
                            )
                        }

                        IconButton(
                            onClick = { showSettingsDialog = true },
                            modifier = Modifier.testTag("settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Voice & Core Settings"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier.padding(
                        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    )
                )
            },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    TabIconWithBadge(
                                        tab = tab,
                                        hasApproval = pendingApproval != null,
                                        activeRemindersCount = activeRemindersCount
                                    )
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        Spacer(modifier = Modifier.padding(top = 8.dp))
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    TabIconWithBadge(
                                        tab = tab,
                                        hasApproval = pendingApproval != null,
                                        activeRemindersCount = activeRemindersCount
                                    )
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    when (currentTab) {
                        AppTab.COMMAND -> CommandScreen(
                            voiceState = voiceState,
                            audioAmp = audioAmp,
                            liveTranscript = liveTranscript,
                            activeAgent = activeAgent,
                            messages = messages,
                            settings = settings,
                            errorMessage = errorMessage,
                            pendingApproval = pendingApproval,
                            pendingAttachment = pendingAttachment,
                            isOnline = telemetry.isNetworkConnected,
                            isGeminiConfigured = viewModel.isGeminiConfigured,
                            isPermissionError = isPermissionError,
                            isFallbackRecording = isFallbackRecording,
                            geminiStatusText = diagnostics.geminiRequestStatus,
                            isResponding = isResponding,
                            onOrbClick = {
                                if (!hasMicPermission && (voiceState == VoiceState.IDLE || voiceState == VoiceState.ERROR)) {
                                    requestMicAndListen()
                                } else {
                                    viewModel.toggleListening()
                                }
                            },
                            onStartListening = {
                                requestMicAndListen()
                            },
                            onStopSpeaking = { viewModel.stopSpeaking() },
                            onCancelAction = {
                                if (voiceState == VoiceState.LISTENING || voiceState == VoiceState.TRANSCRIBING) {
                                    viewModel.cancelListening()
                                } else {
                                    viewModel.cancelProcessing()
                                }
                            },
                            onSubmitText = { viewModel.submitTextQuery(it) },
                            onReplayMessage = { viewModel.replayMessage(it) },
                            onRetry = {
                                if (isPermissionError) {
                                    val activity = context as? ComponentActivity
                                    val canAskAgain = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == true
                                    if (canAskAgain) {
                                        requestMicAndListen()
                                    } else {
                                        viewModel.openSystemSettings("app")
                                    }
                                } else {
                                    viewModel.retryLastAction()
                                }
                            },
                            onDismissError = { viewModel.dismissError() },
                            onApprove = { viewModel.resolvePendingApproval(approved = true) },
                            onDeny = { viewModel.resolvePendingApproval(approved = false) },
                            onPickImage = {
                                imagePickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onPickDocument = {
                                documentPickerLauncher.launch(
                                    arrayOf("text/*", "application/json", "application/xml")
                                )
                            },
                            onClearAttachment = { viewModel.clearPendingAttachment() }
                        )

                        AppTab.AGENTS -> AgentsScreen(
                            activeAgent = activeAgent,
                            activeTaskPlan = activeTaskPlan,
                            taskHistory = taskHistory,
                            onRunPrompt = { prompt ->
                                currentTab = AppTab.COMMAND
                                viewModel.submitTextQuery(prompt)
                            },
                            onClearHistory = { viewModel.clearTaskHistory() }
                        )

                        AppTab.MEMORY -> MemoryScreen(
                            memories = memories,
                            reminders = reminders,
                            onUpsertMemory = { title, content, category, tags, id ->
                                viewModel.addOrUpdateMemory(title, content, category, tags, id)
                            },
                            onToggleMemoryApproved = { viewModel.toggleMemoryApproved(it) },
                            onDeleteMemory = { viewModel.deleteMemory(it) },
                            onAddReminder = { title, time -> viewModel.addManualReminder(title, time) },
                            onToggleReminderDone = { viewModel.toggleReminderDone(it) },
                            onDeleteReminder = { viewModel.deleteReminder(it) },
                            onRunBriefing = {
                                currentTab = AppTab.COMMAND
                                viewModel.submitTextQuery("Give me my daily briefing")
                            }
                        )

                        AppTab.SYSTEM -> SystemScreen(
                            telemetry = telemetry,
                            plugins = plugins,
                            auditLogs = auditLogs,
                            isGeminiConfigured = viewModel.isGeminiConfigured,
                            onRefreshTelemetry = { viewModel.refreshTelemetry() },
                            onTogglePlugin = { id, enabled -> viewModel.togglePlugin(id, enabled) },
                            onOpenSettings = { section -> viewModel.openSystemSettings(section) },
                            onClearAuditLogs = { viewModel.clearAuditLogs() },
                            onOpenDiagnostics = { showDiagnosticsDialog = true },
                            onOpenAppSettings = { showSettingsDialog = true }
                        )
                    }
                }
            }
        }
    }

    if (showDiagnosticsDialog) {
        DiagnosticsDialog(
            diagnostics = diagnostics,
            onDismiss = { showDiagnosticsDialog = false }
        )
    }

    if (showSettingsDialog) {
        SettingsDialog(
            settings = settings,
            onDismiss = { showSettingsDialog = false },
            onLanguageChange = { viewModel.updateLanguage(it) },
            onPersonalityChange = { viewModel.updatePersonality(it) },
            onRateChange = { viewModel.updateSpeechRate(it) },
            onPitchChange = { viewModel.updateSpeechPitch(it) },
            onToggleContinuous = { viewModel.toggleContinuousConversation() },
            onToggleAutoSpeak = { viewModel.toggleAutoSpeak() },
            onToggleAutoLanguage = { viewModel.toggleAutoLanguageSwitch() },
            onToggleWakePhrase = { viewModel.toggleWakePhrase() },
            onIntelligenceModeChange = { viewModel.updateIntelligenceMode(it) },
            onThemeChange = { viewModel.updateThemeMode(it) }
        )
    }
}

@Composable
private fun TabIconWithBadge(
    tab: AppTab,
    hasApproval: Boolean,
    activeRemindersCount: Int
) {
    when {
        tab == AppTab.AGENTS && hasApproval -> {
            BadgedBox(
                badge = {
                    Badge(containerColor = WarmAmber) {
                        Text("!", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            ) {
                Icon(tab.icon, contentDescription = tab.label)
            }
        }
        tab == AppTab.MEMORY && activeRemindersCount > 0 -> {
            BadgedBox(
                badge = {
                    Badge(containerColor = NeonCyan) {
                        Text(activeRemindersCount.toString(), color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            ) {
                Icon(tab.icon, contentDescription = tab.label)
            }
        }
        else -> {
            Icon(tab.icon, contentDescription = tab.label)
        }
    }
}
