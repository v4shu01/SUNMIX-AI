package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.audio.VoiceInputManager
import com.example.audio.VoiceReplyPlayer
import com.example.auth.signOutUser
import com.example.command.AppAndContactResolver
import com.example.command.DeviceActionExecutor
import com.example.data.LocalKeyStore
import com.example.data.SunmixAiService
import com.example.data.SunmixOptions
import com.example.data.SunmixRepository
import com.example.data.SunmixTab
import com.example.data.configureAppCheck
import com.example.screen.SunmixScreenShareService
import com.example.service.SunmixVoiceService
import com.example.ui.components.SunmixBottomDock
import com.example.ui.components.SunmixSplashOverlay
import com.example.ui.components.SunmixTopBar
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioActionSheet
import com.example.ui.screens.ToolActionSheet
import com.example.ui.screens.ToolsScreen
import com.example.ui.theme.OrbPresets
import com.example.ui.theme.SunmixTheme
import com.example.ui.theme.SunmixThemeMode
import com.example.ui.theme.SunmixThemeTokens
import com.example.viewmodel.PendingDeviceAction
import com.example.viewmodel.SunmixViewModel
import com.example.viewmodel.VoicePhase
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Mandatory: configure App Check with launch intent BEFORE setContent, ViewModels, or Firebase ops.
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            SunmixRootApp()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
    }
}

@Composable
private fun SunmixRootApp() {
    val context = LocalContext.current
    val initialKeyStore = remember(context) { LocalKeyStore(context.applicationContext) }
    val initialTheme = remember(initialKeyStore) { SunmixThemeMode.fromStored(initialKeyStore.getThemeMode()) }
    val initialOrb = remember(initialKeyStore) { OrbPresets.byId(initialKeyStore.getOrbId()) }

    var showSplash by remember { mutableStateOf(true) }
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val user = currentUser
        if (user == null) {
            SunmixTheme(themeMode = initialTheme, activeOrb = initialOrb) {
                AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
            }
        } else {
            key(user.uid) {
                val viewModel: SunmixViewModel = viewModel(
                    key = user.uid,
                    factory = viewModelFactory {
                        initializer {
                            val app = checkNotNull(this[APPLICATION_KEY]) {
                                "APPLICATION_KEY missing from CreationExtras"
                            }
                            val databaseId = app.getString(R.string.firestore_database_id)
                            val db = FirebaseFirestore.getInstance(databaseId)
                            val resolver = AppAndContactResolver(app)
                            val executor = DeviceActionExecutor(app, resolver)
                            lateinit var vmRef: SunmixViewModel
                            val voicePlayer = VoiceReplyPlayer(
                                context = app,
                                onPlaybackError = { errMsg ->
                                    runCatching { vmRef.showVoiceDiagnostic(errMsg) }
                                },
                                onPlaybackComplete = {
                                    runCatching { vmRef.onVoicePlaybackComplete() }
                                },
                            )
                            SunmixViewModel(
                                repository = SunmixRepository(db),
                                aiService = SunmixAiService(),
                                keyStore = LocalKeyStore(app),
                                voicePlayer = voicePlayer,
                                resolver = resolver,
                                executor = executor,
                                currentUserId = user.uid,
                            ).also { vm ->
                                vmRef = vm
                                vm.onRequestPauseServiceForSpeech = {
                                    SunmixVoiceService.pauseForSpeech(app)
                                }
                                vm.onRequestResumeServiceAfterSpeech = { delayMs, openFollowUp ->
                                    SunmixVoiceService.resumeAfterSpeech(app, delayMs, openFollowUp)
                                }
                            }
                        }
                    }
                )
                SunmixMainShell(
                    viewModel = viewModel,
                    userEmail = user.email,
                )
            }
        }

        if (showSplash) {
            SunmixSplashOverlay(
                themeMode = initialTheme,
                onFinished = { showSplash = false },
            )
        }
    }
}

@Composable
private fun SunmixMainShell(
    viewModel: SunmixViewModel,
    userEmail: String?,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }

    // Fallback system speech recognizer activity for devices without inline SpeechRecognizer
    val speechActivityLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.toggleListening(false)
        if (result.resultCode == Activity.RESULT_OK) {
            val candidates = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            if (candidates.isNotEmpty()) {
                viewModel.runVoiceCommand(candidates)
            }
        }
    }

    // Inline availability check only (actual continuous mic runs inside SunmixVoiceService so it
    // survives app switches to WhatsApp, YouTube, or Home while the user keeps the session active).
    val voiceInputProbe = remember(context) {
        VoiceInputManager(
            context = context,
            onListeningStateChanged = {},
            onPartialResult = {},
            onFinalCandidates = {},
            onSilenceOrNoMatch = {},
            onError = {},
        )
    }

    DisposableEffect(voiceInputProbe) {
        onDispose { voiceInputProbe.destroy() }
    }

    // Optional notification permission request on Android 13+ (never blocks mic capture if denied)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Service still runs cleanly regardless of optional notification banner denial */ }

    // Real MediaProjection system consent launcher for live visual screen guidance
    val screenShareLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            SunmixScreenShareService.start(context, result.resultCode, data)
            Toast.makeText(context, "Live screen sharing active — ask me anything about your screen.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Screen sharing cancelled.", Toast.LENGTH_SHORT).show()
        }
    }

    val handleToggleScreenShare: () -> Unit = {
        if (uiState.isScreenSharing) {
            SunmixScreenShareService.stop(context)
            Toast.makeText(context, "Screen sharing stopped.", Toast.LENGTH_SHORT).show()
        } else {
            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            if (mgr != null) {
                runCatching { screenShareLauncher.launch(mgr.createScreenCaptureIntent()) }
                    .onFailure {
                        Toast.makeText(context, "Screen sharing is unavailable on this device.", Toast.LENGTH_SHORT).show()
                    }
            } else {
                Toast.makeText(context, "Screen sharing is unavailable on this device.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun startContinuousVoice() {
        viewModel.startVoiceSession()
        if (voiceInputProbe.isAvailable()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val notifGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!notifGranted) {
                    runCatching { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
            }
            SunmixVoiceService.start(context)
        } else {
            val fallbackIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "SUNMIX AI is listening...")
            }
            viewModel.toggleListening(true)
            runCatching { speechActivityLauncher.launch(fallbackIntent) }
                .onFailure {
                    viewModel.stopVoiceSession()
                    Toast.makeText(context, "No speech recognition service available.", Toast.LENGTH_SHORT).show()
                }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startContinuousVoice()
        } else {
            Toast.makeText(context, "Microphone permission is needed for live voice capture.", Toast.LENGTH_SHORT).show()
            viewModel.stopVoiceSession()
        }
    }

    val runtimeActionPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onPermissionRequestResolved(granted)
    }

    LaunchedEffect(uiState.pendingPermissionRequest) {
        val req = uiState.pendingPermissionRequest ?: return@LaunchedEffect
        val alreadyGranted = ContextCompat.checkSelfPermission(
            context,
            req.permission,
        ) == PackageManager.PERMISSION_GRANTED
        if (alreadyGranted) {
            viewModel.onPermissionRequestResolved(true)
        } else {
            runtimeActionPermissionLauncher.launch(req.permission)
        }
    }

    val handleOrbToggle: () -> Unit = {
        when {
            // Barge-in: tapping orb while AI is speaking interrupts TTS and immediately starts listening
            uiState.voicePhase == VoicePhase.SPEAKING -> {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted || !voiceInputProbe.isAvailable()) {
                    startContinuousVoice()
                } else {
                    SunmixVoiceService.stop(context)
                    viewModel.stopVoiceSession()
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
            // Active listening or foreground service session -> Stop completely
            uiState.isListening || uiState.voiceConversationActive || uiState.isServiceRunning -> {
                SunmixVoiceService.stop(context)
                viewModel.stopVoiceSession()
            }
            // Idle -> Start continuous background-capable multi-turn voice session
            else -> {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted || !voiceInputProbe.isAvailable()) {
                    startContinuousVoice()
                } else {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }

    // Back navigation from secondary tabs returns to Home
    if (uiState.activeTab != SunmixTab.HOME) {
        BackHandler { viewModel.selectTab(SunmixTab.HOME) }
    }

    // Launch external Android intents (Call, SMS, YouTube)
    LaunchedEffect(uiState.pendingExternalIntent) {
        val action = uiState.pendingExternalIntent ?: return@LaunchedEffect
        when (action) {
            is PendingDeviceAction.Dial -> {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(action.number)}"))
                runCatching { context.startActivity(intent) }
                    .onFailure { Toast.makeText(context, "No dialer app available.", Toast.LENGTH_SHORT).show() }
            }
            is PendingDeviceAction.Sms -> {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply {
                    putExtra("sms_body", action.message)
                }
                runCatching { context.startActivity(intent) }
                    .onFailure { Toast.makeText(context, "No messaging app available.", Toast.LENGTH_SHORT).show() }
            }
            is PendingDeviceAction.YouTube -> {
                val uri = Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(action.query)}")
                val intent = Intent(Intent.ACTION_VIEW, uri)
                runCatching { context.startActivity(intent) }
                    .onFailure { Toast.makeText(context, "Couldn't open YouTube.", Toast.LENGTH_SHORT).show() }
            }
        }
        viewModel.consumePendingDeviceAction()
    }

    // Snackbar notes and real errors
    LaunchedEffect(uiState.lastStatusNote) {
        val note = uiState.lastStatusNote ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(note)
        viewModel.clearStatusNote()
    }
    LaunchedEffect(uiState.errorMessage) {
        val err = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(err)
        viewModel.clearError()
    }

    SunmixTheme(
        themeMode = uiState.themeMode,
        activeOrb = uiState.activeOrb,
    ) {
        val palette = SunmixThemeTokens.palette
        val chipLabel = SunmixOptions.shortProviderChip(
            provider = uiState.selectedProvider,
            isCustomConnected = uiState.hasCustomKeyForProvider,
        )

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.canvas),
            containerColor = palette.canvas,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(bottom = 86.dp),
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.canvas),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 680.dp)
                        .align(Alignment.TopCenter),
                ) {
                    SunmixTopBar(
                        providerChipLabel = chipLabel,
                        onLogoClick = { viewModel.selectTab(SunmixTab.HOME) },
                        onStatusClick = { viewModel.selectTab(SunmixTab.SETTINGS) },
                    )

                    if (uiState.isScreenSharing) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .testTag("active_screen_share_banner"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.CastConnected,
                                        contentDescription = "Screen sharing active",
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (uiState.isScreenFrameProtected) {
                                            "Screen Sharing • Protected screen hidden"
                                        } else {
                                            "Screen Sharing Active • In-memory only"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                                Text(
                                    text = "Stop",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { SunmixScreenShareService.stop(context) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("stop_screen_share_banner_button"),
                                )
                            }
                        }
                    }

                    Crossfade(
                        targetState = uiState.activeTab,
                        animationSpec = tween(220),
                        label = "tab_crossfade",
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) { tab ->
                        when (tab) {
                            SunmixTab.HOME -> HomeScreen(
                                uiState = uiState,
                                onToggleListening = handleOrbToggle,
                                onStudioClick = { viewModel.openStudioAction(it) },
                                onRunCommand = { viewModel.runCommand(it) },
                                onQuickAction = { viewModel.executeQuickAction(it) },
                            )
                            SunmixTab.TOOLS -> ToolsScreen(
                                onToolClick = { viewModel.openToolModule(it) },
                            )
                            SunmixTab.CHAT -> ChatScreen(
                                messages = messages,
                                uiState = uiState,
                                onSendMessage = { viewModel.sendMessage(it) },
                                onClearChat = { viewModel.clearChatHistory() },
                            )
                            SunmixTab.SETTINGS -> SettingsScreen(
                                uiState = uiState,
                                memories = memories,
                                userEmail = userEmail,
                                onThemeModeChange = { viewModel.setThemeMode(it) },
                                onSelectOrb = { viewModel.selectOrb(it) },
                                onSelectProvider = { viewModel.selectProvider(it) },
                                onConnectProvider = { provider, key, url ->
                                    viewModel.connectProvider(provider, key, url)
                                },
                                getSavedApiKey = { viewModel.getSavedApiKey(it) },
                                onSelectVoice = { viewModel.selectVoice(it) },
                                onSelectEmotion = { viewModel.selectEmotion(it) },
                                onAddMemory = { viewModel.addMemory(it) },
                                onDeleteMemory = { viewModel.deleteMemory(it) },
                                onToggleScreenShare = handleToggleScreenShare,
                                onSignOut = {
                                    SunmixVoiceService.stop(context)
                                    SunmixScreenShareService.stop(context)
                                    signOutUser(
                                        credentialManager = credentialManager,
                                        scope = scope,
                                    )
                                },
                            )
                        }
                    }
                }

                SunmixBottomDock(
                    activeTab = uiState.activeTab,
                    isListening = uiState.isListening,
                    onSelectTab = { viewModel.selectTab(it) },
                    onCenterOrbClick = handleOrbToggle,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        // Studio Action Bottom Sheet
        uiState.activeStudioSheet?.let { studio ->
            StudioActionSheet(
                action = studio,
                imageGenState = uiState.imageGenState,
                onSubmit = { prompt -> viewModel.runStudioPrompt(studio, prompt) },
                onDismiss = { viewModel.openStudioAction(null) },
            )
        }

        // Tool Module Bottom Sheet
        uiState.activeToolSheet?.let { tool ->
            ToolActionSheet(
                tool = tool,
                isScreenSharing = uiState.isScreenSharing,
                onToggleScreenShare = if (tool == com.example.data.ToolModule.SCREEN_SHARE_FIX) handleToggleScreenShare else null,
                onExecute = { input -> viewModel.runToolAction(tool, input) },
                onDismiss = { viewModel.openToolModule(null) },
            )
        }

        // Transient system-style confirmation dialog for calls & messages (zero UI layout changes)
        uiState.pendingConfirmation?.let { pending ->
            AlertDialog(
                onDismissRequest = { viewModel.dismissPendingAction() },
                title = { Text(pending.title) },
                text = { Text(pending.message) },
                confirmButton = {
                    TextButton(onClick = { viewModel.confirmPendingAction() }) {
                        Text(pending.confirmLabel)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissPendingAction() }) {
                        Text("Cancel")
                    }
                },
            )
        }
    }
}
