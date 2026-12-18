package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.VoiceReplyPlayer
import com.example.command.AppAndContactResolver
import com.example.command.CommandParser
import com.example.command.CommandSource
import com.example.command.ConfirmableAction
import com.example.command.DeviceActionExecutor
import com.example.command.ExecutionResult
import com.example.command.IntentAction
import com.example.command.ParsedCommand
import com.example.data.ChatMessage
import com.example.data.LocalKeyStore
import com.example.data.MemoryItem
import com.example.data.StudioAction
import com.example.data.SunmixAiService
import com.example.data.SunmixOptions
import com.example.data.SunmixRepository
import com.example.data.SunmixTab
import com.example.data.ToolModule
import com.example.data.UserPreferences
import com.example.service.SunmixVoiceBridge
import com.example.ui.theme.OrbPreset
import com.example.ui.theme.OrbPresets
import com.example.ui.theme.SunmixThemeMode
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "SunmixViewModel"
private const val PERF_TAG = "SunmixPerf"
private const val ECHO_GUARD_MS = 450L
private const val MAX_CONSECUTIVE_SILENCE_RETRIES = 2
private val SENTENCE_BOUNDARY_REGEX = Regex("(?<=[.!?।\\n])\\s+")

enum class VoicePhase {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
}

enum class HomeQuickAction {
    CALL,
    WHATSAPP,
    MUSIC,
    SCREEN_SHARE,
}

enum class ConfirmationDecision {
    APPROVE,
    DECLINE,
    OTHER,
}

sealed interface ImageGenUiState {
    data object Idle : ImageGenUiState
    data object Loading : ImageGenUiState
    data class Success(val bitmap: Bitmap, val prompt: String) : ImageGenUiState
    data class Error(val message: String) : ImageGenUiState
}

data class SunmixUiState(
    val activeTab: SunmixTab = SunmixTab.HOME,
    val themeMode: SunmixThemeMode = SunmixThemeMode.WHITE,
    val activeOrb: OrbPreset = OrbPresets.default,
    val selectedProvider: String = "Google Gemini",
    val customBaseUrl: String = "",
    val hasCustomKeyForProvider: Boolean = false,
    val selectedVoice: String = SunmixOptions.DEFAULT_VOICE,
    val selectedEmotion: String = SunmixOptions.DEFAULT_CONVERSATION_STYLE,
    val isListening: Boolean = false,
    val isGenerating: Boolean = false,
    val isServiceRunning: Boolean = false,
    val isWakeStandby: Boolean = false,
    val isScreenSharing: Boolean = false,
    val isScreenFrameProtected: Boolean = false,
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val voiceConversationActive: Boolean = false,
    val liveTranscript: String = "",
    val pendingResumeListening: Boolean = false,
    val streamingReply: String = "",
    val lastStatusNote: String? = null,
    val errorMessage: String? = null,
    val activeStudioSheet: StudioAction? = null,
    val activeToolSheet: ToolModule? = null,
    val imageGenState: ImageGenUiState = ImageGenUiState.Idle,
    val pendingExternalIntent: PendingDeviceAction? = null,
    val pendingConfirmation: ConfirmableAction? = null,
    val pendingPermissionRequest: ExecutionResult.PermissionRequired? = null,
)

sealed interface PendingDeviceAction {
    data class Dial(val number: String) : PendingDeviceAction
    data class Sms(val message: String) : PendingDeviceAction
    data class YouTube(val query: String) : PendingDeviceAction
}

class SunmixViewModel(
    private val repository: SunmixRepository,
    private val aiService: SunmixAiService,
    private val keyStore: LocalKeyStore,
    private val voicePlayer: VoiceReplyPlayer,
    private val resolver: AppAndContactResolver,
    private val executor: DeviceActionExecutor,
    private val currentUserId: String,
) : ViewModel() {

    @Volatile
    private var lastCommandSource: CommandSource = CommandSource.TYPED_HOME

    private var resumeListeningJob: Job? = null
    private var activeVoiceRequestJob: Job? = null
    private var consecutiveSilenceCount: Int = 0
    private var pauseVoiceAfterCurrentSpeech: Boolean = false
    private var wakeReplyIndex: Int = 0

    var onRequestPauseServiceForSpeech: (() -> Unit)? = null
    var onRequestResumeServiceAfterSpeech: ((Long, Boolean) -> Unit)? = null

    private val _uiState = MutableStateFlow(
        SunmixUiState(
            themeMode = SunmixThemeMode.fromStored(keyStore.getThemeMode()),
            activeOrb = OrbPresets.byId(keyStore.getOrbId()),
            selectedVoice = keyStore.getVoiceProfile(),
            selectedEmotion = SunmixOptions.normalizeConversationStyle(keyStore.getConversationStyle()),
            customBaseUrl = keyStore.getCustomBaseUrl(),
            hasCustomKeyForProvider = keyStore.hasKey("Google Gemini"),
        )
    )
    val uiState: StateFlow<SunmixUiState> = _uiState.asStateFlow()

    val memories: StateFlow<List<MemoryItem>> = repository.observeMemories(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing memories", firestoreError ?: error)
            emit(emptyList())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = listOf(
                MemoryItem(
                    id = "seed_creator",
                    userId = currentUserId,
                    content = SunmixOptions.DEFAULT_MEMORY_SEED,
                    pinned = true,
                )
            )
        )

    val messages: StateFlow<List<ChatMessage>> = repository.observeMessages(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing messages", firestoreError ?: error)
            emit(emptyList())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    init {
        viewModelScope.launch {
            repository.ensureDefaultsInitialized(currentUserId)
            observeUserPreferences()
        }
        observeVoiceBridge()
    }

    private fun observeVoiceBridge() {
        viewModelScope.launch {
            SunmixVoiceBridge.state.collect { svc ->
                _uiState.update { state ->
                    state.copy(
                        isServiceRunning = svc.isServiceRunning,
                        isWakeStandby = svc.isWakeStandby,
                        isScreenSharing = svc.isScreenSharing,
                        isScreenFrameProtected = svc.isScreenFrameProtected,
                        isListening = if (svc.isServiceRunning) svc.isListening else state.isListening,
                        voiceConversationActive = if (svc.isServiceRunning) !svc.isPaused else state.voiceConversationActive,
                        liveTranscript = if (svc.liveTranscript.isNotBlank()) svc.liveTranscript else state.liveTranscript,
                        voicePhase = when {
                            SunmixVoiceBridge.isSpeakingNow.get() -> VoicePhase.SPEAKING
                            SunmixVoiceBridge.isProcessingNow.get() -> VoicePhase.THINKING
                            svc.isServiceRunning && svc.isListening -> VoicePhase.LISTENING
                            svc.isServiceRunning && !svc.isListening && state.voicePhase == VoicePhase.LISTENING -> VoicePhase.IDLE
                            else -> state.voicePhase
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            SunmixVoiceBridge.events.collect { event ->
                when (event) {
                    is SunmixVoiceBridge.VoiceServiceEvent.FinalCandidates -> {
                        runVoiceCommand(event.candidates)
                    }
                    SunmixVoiceBridge.VoiceServiceEvent.WakeGreetingDetected -> {
                        handleWakeGreeting()
                    }
                    SunmixVoiceBridge.VoiceServiceEvent.SilenceOrNoMatch -> {
                        if (!_uiState.value.isServiceRunning) {
                            onSpeechSilenceOrNoMatch()
                        }
                    }
                    is SunmixVoiceBridge.VoiceServiceEvent.Error -> {
                        showError(event.message)
                    }
                    SunmixVoiceBridge.VoiceServiceEvent.StoppedByUser -> {
                        stopVoiceSession()
                    }
                    is SunmixVoiceBridge.VoiceServiceEvent.PausedChanged -> {
                        if (event.paused) {
                            voicePlayer.stop()
                            _uiState.update { it.copy(voicePhase = VoicePhase.IDLE, isListening = false) }
                        }
                    }
                }
            }
        }
    }

    private fun handleWakeGreeting() {
        val prompts = listOf("Yes?", "Haan, boliye.", "Listening.", "Ji, sun rahi hoon.")
        val reply = prompts[wakeReplyIndex % prompts.size]
        wakeReplyIndex += 1
        pauseVoiceAfterCurrentSpeech = false
        _uiState.update { it.copy(liveTranscript = "", voicePhase = VoicePhase.SPEAKING) }
        speakTextWithGeminiOrFallback(reply)
    }

    private fun observeUserPreferences() {
        viewModelScope.launch {
            repository.observePreferences(currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Error observing preferences", firestoreError ?: error)
                }
                .collect { prefs: UserPreferences? ->
                    if (prefs != null) {
                        val provider = prefs.selectedProvider.ifBlank { "Google Gemini" }
                        val resolvedTheme = SunmixThemeMode.fromStored(prefs.themeMode)
                        val resolvedOrb = OrbPresets.byId(prefs.activeOrbId)
                        val resolvedStyle = SunmixOptions.normalizeConversationStyle(prefs.selectedEmotion)
                        val resolvedVoice = prefs.selectedVoice.ifBlank { SunmixOptions.DEFAULT_VOICE }
                        keyStore.saveThemeMode(resolvedTheme.name)
                        keyStore.saveOrbId(resolvedOrb.id)
                        keyStore.saveConversationStyle(resolvedStyle)
                        keyStore.saveVoiceProfile(resolvedVoice)
                        _uiState.update { state ->
                            state.copy(
                                themeMode = resolvedTheme,
                                activeOrb = resolvedOrb,
                                selectedProvider = provider,
                                customBaseUrl = prefs.customBaseUrl.ifBlank { keyStore.getCustomBaseUrl() },
                                hasCustomKeyForProvider = keyStore.hasKey(provider),
                                selectedVoice = resolvedVoice,
                                selectedEmotion = resolvedStyle,
                            )
                        }
                    }
                }
        }
    }

    fun selectTab(tab: SunmixTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setThemeMode(mode: SunmixThemeMode) {
        keyStore.saveThemeMode(mode.name)
        _uiState.update { it.copy(themeMode = mode) }
        viewModelScope.launch {
            repository.updatePreferences(currentUserId, themeMode = mode.name)
                .onFailure { showError("Couldn't sync theme: ${it.localizedMessage}") }
        }
    }

    fun selectOrb(preset: OrbPreset) {
        keyStore.saveOrbId(preset.id)
        _uiState.update { it.copy(activeOrb = preset) }
        viewModelScope.launch {
            repository.updatePreferences(currentUserId, activeOrbId = preset.id)
                .onFailure { showError("Couldn't sync orb preset: ${it.localizedMessage}") }
        }
    }

    fun selectVoice(voice: String) {
        keyStore.saveVoiceProfile(voice)
        _uiState.update { it.copy(selectedVoice = voice, lastStatusNote = "Voice set to $voice") }
        viewModelScope.launch {
            repository.updatePreferences(currentUserId, selectedVoice = voice)
                .onFailure { showError("Couldn't sync voice: ${it.localizedMessage}") }
        }
    }

    fun selectEmotion(emotion: String) {
        val normalized = SunmixOptions.normalizeConversationStyle(emotion)
        keyStore.saveConversationStyle(normalized)
        _uiState.update { it.copy(selectedEmotion = normalized, lastStatusNote = "Style set to $normalized") }
        viewModelScope.launch {
            repository.updatePreferences(currentUserId, selectedEmotion = normalized)
                .onFailure { showError("Couldn't sync conversation style: ${it.localizedMessage}") }
        }
    }

    fun selectProvider(provider: String) {
        _uiState.update {
            it.copy(
                selectedProvider = provider,
                hasCustomKeyForProvider = keyStore.hasKey(provider),
            )
        }
        viewModelScope.launch {
            repository.updatePreferences(currentUserId, selectedProvider = provider)
        }
    }

    fun connectProvider(provider: String, apiKeyInput: String, customBaseUrl: String) {
        val cleanUrl = customBaseUrl.trim()
        if (provider == "Custom Base URL" && cleanUrl.isNotBlank() &&
            !cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://localhost") && !cleanUrl.startsWith("http://127.0.0.1")
        ) {
            showError("Custom Base URL must start with https://")
            return
        }
        if (apiKeyInput.isNotBlank()) {
            keyStore.saveKey(provider, apiKeyInput.trim())
        }
        if (provider == "Custom Base URL") {
            keyStore.saveCustomBaseUrl(cleanUrl)
        }
        val connected = keyStore.hasKey(provider) || provider == "Google Gemini"
        _uiState.update {
            it.copy(
                selectedProvider = provider,
                customBaseUrl = if (provider == "Custom Base URL") cleanUrl else it.customBaseUrl,
                hasCustomKeyForProvider = keyStore.hasKey(provider),
                lastStatusNote = if (connected) "Connected to $provider" else "Saved $provider (enter key to activate)",
            )
        }
        viewModelScope.launch {
            repository.updatePreferences(
                currentUserId,
                selectedProvider = provider,
                customBaseUrl = if (provider == "Custom Base URL") cleanUrl else null,
            )
        }
    }

    fun getSavedApiKey(provider: String): String = keyStore.getKey(provider)

    fun startVoiceSession() {
        resumeListeningJob?.cancel()
        activeVoiceRequestJob?.cancel()
        SunmixVoiceBridge.isProcessingNow.set(false)
        consecutiveSilenceCount = 0
        pauseVoiceAfterCurrentSpeech = false
        voicePlayer.stop()
        _uiState.update {
            it.copy(
                voiceConversationActive = true,
                voicePhase = VoicePhase.LISTENING,
                liveTranscript = "",
                pendingResumeListening = false,
                errorMessage = null,
            )
        }
    }

    fun stopVoiceSession() {
        resumeListeningJob?.cancel()
        activeVoiceRequestJob?.cancel()
        SunmixVoiceBridge.isProcessingNow.set(false)
        SunmixVoiceBridge.streamingSpeechActive.set(false)
        SunmixVoiceBridge.isSpeakingNow.set(false)
        consecutiveSilenceCount = 0
        pauseVoiceAfterCurrentSpeech = true
        voicePlayer.stop()
        _uiState.update {
            it.copy(
                voiceConversationActive = false,
                isListening = false,
                voicePhase = VoicePhase.IDLE,
                pendingResumeListening = false,
            )
        }
    }

    fun consumePendingResumeListening() {
        _uiState.update { it.copy(pendingResumeListening = false) }
    }

    fun updateLiveTranscript(text: String) {
        val cleaned = text.trim()
        if (cleaned.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    liveTranscript = cleaned,
                    errorMessage = null,
                )
            }
        }
    }

    fun onSpeechSilenceOrNoMatch() {
        val state = _uiState.value
        if (!state.voiceConversationActive ||
            state.voicePhase == VoicePhase.THINKING ||
            state.voicePhase == VoicePhase.SPEAKING ||
            state.pendingConfirmation != null ||
            state.pendingPermissionRequest != null
        ) {
            return
        }
        consecutiveSilenceCount += 1
        if (consecutiveSilenceCount <= MAX_CONSECUTIVE_SILENCE_RETRIES) {
            resumeListeningJob?.cancel()
            resumeListeningJob = viewModelScope.launch {
                delay(400L)
                val latest = _uiState.value
                if (latest.voiceConversationActive &&
                    latest.voicePhase != VoicePhase.THINKING &&
                    latest.voicePhase != VoicePhase.SPEAKING &&
                    latest.pendingConfirmation == null &&
                    latest.pendingPermissionRequest == null
                ) {
                    _uiState.update { it.copy(pendingResumeListening = true) }
                }
            }
        } else {
            stopVoiceSession()
            _uiState.update { it.copy(lastStatusNote = "Paused after silence. Tap orb to continue.") }
        }
    }

    fun onVoicePlaybackComplete() {
        viewModelScope.launch {
            SunmixVoiceBridge.isSpeakingNow.set(false)
            val snapshot = _uiState.value
            if (pauseVoiceAfterCurrentSpeech) {
                pauseVoiceAfterCurrentSpeech = false
                _uiState.update {
                    it.copy(
                        voicePhase = VoicePhase.IDLE,
                        isListening = false,
                    )
                }
                if (snapshot.isServiceRunning) {
                    onRequestResumeServiceAfterSpeech?.invoke(ECHO_GUARD_MS, false)
                }
                return@launch
            }
            if (snapshot.pendingPermissionRequest != null) {
                _uiState.update { it.copy(voicePhase = VoicePhase.IDLE) }
                return@launch
            }
            if (snapshot.pendingConfirmation != null && !snapshot.isServiceRunning) {
                _uiState.update { it.copy(voicePhase = VoicePhase.IDLE) }
                return@launch
            }
            if (snapshot.isServiceRunning) {
                _uiState.update { it.copy(voicePhase = VoicePhase.IDLE, liveTranscript = "") }
                onRequestResumeServiceAfterSpeech?.invoke(ECHO_GUARD_MS, true)
                return@launch
            }
            if (!snapshot.voiceConversationActive) {
                _uiState.update { it.copy(voicePhase = VoicePhase.IDLE) }
                return@launch
            }
            // Brief echo-guard window so trailing speaker audio doesn't trigger self-capture
            delay(ECHO_GUARD_MS)
            val after = _uiState.value
            if (after.voiceConversationActive &&
                !after.isListening &&
                !after.isGenerating &&
                !pauseVoiceAfterCurrentSpeech &&
                after.pendingConfirmation == null &&
                after.pendingPermissionRequest == null
            ) {
                _uiState.update {
                    it.copy(
                        voicePhase = VoicePhase.IDLE,
                        liveTranscript = "",
                        pendingResumeListening = true,
                    )
                }
            } else {
                _uiState.update { it.copy(voicePhase = VoicePhase.IDLE) }
            }
        }
    }

    fun toggleListening(forceState: Boolean? = null) {
        _uiState.update { state ->
            val next = forceState ?: !state.isListening
            val nextPhase = when {
                next -> VoicePhase.LISTENING
                state.voicePhase == VoicePhase.LISTENING -> VoicePhase.IDLE
                else -> state.voicePhase
            }
            state.copy(isListening = next, voicePhase = nextPhase)
        }
    }

    fun stopVoicePlayback() {
        voicePlayer.stop()
        _uiState.update {
            if (it.voicePhase == VoicePhase.SPEAKING) it.copy(voicePhase = VoicePhase.IDLE) else it
        }
    }

    fun reportVoiceInputError(message: String) {
        if (message.isNotBlank()) {
            _uiState.update {
                it.copy(
                    errorMessage = message,
                    voiceConversationActive = false,
                    isListening = false,
                    voicePhase = VoicePhase.IDLE,
                    pendingResumeListening = false,
                )
            }
        }
    }

    fun showVoiceDiagnostic(message: String) {
        if (message.isNotBlank()) {
            _uiState.update { it.copy(errorMessage = message) }
        }
    }

    fun executeQuickAction(action: HomeQuickAction) {
        when (action) {
            HomeQuickAction.CALL -> openToolModule(ToolModule.CALL_CONTROL)
            HomeQuickAction.WHATSAPP -> {
                viewModelScope.launch {
                    val result = executor.executeAsync(
                        ParsedCommand(
                            action = IntentAction.OPEN_APP,
                            rawText = "Open WhatsApp",
                            appQuery = "WhatsApp",
                            confidence = 1.0f,
                            parserSource = "quick_action",
                        )
                    )
                    handleExecutionResult(result, source = CommandSource.TYPED_HOME)
                }
            }
            HomeQuickAction.MUSIC -> openToolModule(ToolModule.YOUTUBE_PLAY)
            HomeQuickAction.SCREEN_SHARE -> openToolModule(ToolModule.SCREEN_SHARE_FIX)
        }
    }

    fun addMemory(content: String) {
        val clean = content.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repository.addMemory(currentUserId, clean)
                .onSuccess {
                    _uiState.update { it.copy(lastStatusNote = "Memory saved") }
                }
                .onFailure {
                    showError(it.localizedMessage ?: "Failed to save memory")
                }
        }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch {
            repository.deleteMemory(currentUserId, memoryId)
                .onFailure { showError(it.localizedMessage ?: "Failed to delete memory") }
        }
    }

    fun openStudioAction(action: StudioAction?) {
        _uiState.update {
            it.copy(
                activeStudioSheet = action,
                imageGenState = if (action == StudioAction.GENERATE_IMAGE) it.imageGenState else ImageGenUiState.Idle,
            )
        }
    }

    fun openToolModule(tool: ToolModule?) {
        _uiState.update { it.copy(activeToolSheet = tool) }
    }

    fun consumePendingDeviceAction() {
        _uiState.update { it.copy(pendingExternalIntent = null) }
    }

    fun clearStatusNote() {
        _uiState.update { it.copy(lastStatusNote = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun showError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun clearChatHistory() {
        viewModelScope.launch {
            repository.clearMessages(currentUserId)
                .onSuccess { _uiState.update { it.copy(lastStatusNote = "Conversation cleared") } }
                .onFailure { showError(it.localizedMessage ?: "Couldn't clear messages") }
        }
    }

    /**
     * Handles voice input from the microphone button with multi-hypothesis STT ranking.
     * NEVER redirects to the Chat tab automatically; responds via voice on the current screen.
     */
    fun runVoiceCommand(candidates: List<String>) {
        val cleaned = candidates.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return
        resumeListeningJob?.cancel()
        activeVoiceRequestJob?.cancel()
        consecutiveSilenceCount = 0
        pauseVoiceAfterCurrentSpeech = false
        voicePlayer.stop()
        SunmixVoiceBridge.isProcessingNow.set(true)
        onRequestPauseServiceForSpeech?.invoke()
        lastCommandSource = CommandSource.VOICE
        _uiState.update {
            it.copy(
                isListening = false,
                pendingResumeListening = false,
                voicePhase = VoicePhase.THINKING,
                liveTranscript = cleaned.first(),
            )
        }
        activeVoiceRequestJob = viewModelScope.launch {
            try {
                val apps = resolver.getInstalledApps()
                val best = CommandParser.selectBestCandidate(cleaned, apps)
                _uiState.update { it.copy(liveTranscript = best) }
                Log.i(TAG, "Voice best='$best' from ${cleaned.size} candidates")
                if (_uiState.value.pendingConfirmation != null) {
                    when (parseSpokenConfirmation(best)) {
                        ConfirmationDecision.APPROVE -> {
                            confirmPendingAction()
                            return@launch
                        }
                        ConfirmationDecision.DECLINE -> {
                            dismissPendingAction()
                            return@launch
                        }
                        ConfirmationDecision.OTHER -> Unit
                    }
                }
                processCommand(best, cleaned, CommandSource.VOICE)
            } finally {
                SunmixVoiceBridge.isProcessingNow.set(false)
            }
        }
    }

    fun runVoiceCommand(rawCommand: String) {
        runVoiceCommand(listOf(rawCommand))
    }

    fun runCommand(rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return
        lastCommandSource = CommandSource.TYPED_HOME
        viewModelScope.launch {
            processCommand(cmd, listOf(cmd), CommandSource.TYPED_HOME)
        }
    }

    fun confirmPendingAction() {
        val action = _uiState.value.pendingConfirmation ?: return
        _uiState.update { it.copy(pendingConfirmation = null) }
        val result = executor.executeConfirmedAction(action)
        handleExecutionResult(result, source = lastCommandSource)
    }

    fun dismissPendingAction() {
        val action = _uiState.value.pendingConfirmation ?: return
        _uiState.update { it.copy(pendingConfirmation = null, lastStatusNote = "Cancelled") }
        if (lastCommandSource == CommandSource.VOICE) {
            speakTextWithGeminiOrFallback("Okay, cancelled ${action.confirmLabel.lowercase()}.")
        }
    }

    fun onPermissionRequestResolved(granted: Boolean) {
        val req = _uiState.value.pendingPermissionRequest ?: return
        _uiState.update { it.copy(pendingPermissionRequest = null) }
        if (granted) {
            val result = executor.execute(req.pendingCommand)
            handleExecutionResult(result, source = lastCommandSource)
        } else {
            val msg = "Permission denied, so I couldn't complete that action."
            showError(msg)
            if (lastCommandSource == CommandSource.VOICE) {
                speakTextWithGeminiOrFallback(msg)
            }
        }
    }

    private suspend fun processCommand(
        primaryUtterance: String,
        candidates: List<String>,
        source: CommandSource,
    ) {
        val turnStartNs = System.nanoTime()
        val apps = resolver.getInstalledApps()

        // 1. Zero-latency fast path for clear structural commands (also works offline)
        val fastPath = CommandParser.parseFastPath(primaryUtterance, apps)
        val parsed = if (fastPath != null) {
            CommandParser.sanitizeCommand(primaryUtterance, fastPath, apps)
        } else {
            // 2. Gemini structured JSON NLU for natural Hindi/English/Hinglish multi-clause commands
            try {
                _uiState.update {
                    it.copy(
                        isGenerating = true,
                        voicePhase = if (source == CommandSource.VOICE) VoicePhase.THINKING else it.voicePhase,
                        errorMessage = null,
                    )
                }
                aiService.classifyCommand(
                    primaryUtterance = primaryUtterance,
                    alternativeUtterances = candidates,
                    installedApps = apps,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Gemini NLU failed; falling back to structural parser", e)
                val structural = CommandParser.parseStructural(primaryUtterance, apps)
                if (structural != null) {
                    CommandParser.sanitizeCommand(primaryUtterance, structural, apps)
                } else {
                    // Surface real AI error when command couldn't be classified structurally
                    val rawMsg = e.localizedMessage ?: "Couldn't understand that command."
                    val msg = if (rawMsg.contains("app check", ignoreCase = true)) {
                        "$rawMsg — Please verify your network connection and app integrity."
                    } else {
                        rawMsg
                    }
                    showError(msg)
                    if (source == CommandSource.VOICE) {
                        _uiState.update { it.copy(voicePhase = VoicePhase.SPEAKING) }
                        val spoke = voicePlayer.speakWithDeviceTts(
                            "Sorry, I couldn't reach the AI service to process that command.",
                            _uiState.value.selectedVoice,
                        )
                        if (!spoke) {
                            _uiState.update { it.copy(voicePhase = VoicePhase.IDLE) }
                        }
                    }
                    _uiState.update { it.copy(isGenerating = false) }
                    return
                }
            } finally {
                _uiState.update { it.copy(isGenerating = false) }
            }
        }

        val nluElapsedMs = (System.nanoTime() - turnStartNs) / 1_000_000L
        Log.i(
            PERF_TAG,
            "cmd_nlu_ms=$nluElapsedMs intent=${parsed.action} src=${parsed.parserSource}",
        )
        Log.i(TAG, "Parsed intent=${parsed.action} app=${parsed.appQuery} query=${parsed.query} src=${parsed.parserSource}")

        if (source == CommandSource.VOICE &&
            SunmixVoiceBridge.state.value.isScreenSharing &&
            shouldUseScreenVision(primaryUtterance, parsed.action)
        ) {
            handleScreenShareQuestion(primaryUtterance)
            return
        }

        // Keep active session running in wake standby when launching WhatsApp/YouTube/etc.
        // Only fall back to stopping when SunmixVoiceService is not running.
        when (parsed.action) {
            IntentAction.CHAT -> {
                if (source == CommandSource.TYPED_HOME) {
                    _uiState.update { it.copy(activeTab = SunmixTab.CHAT) }
                    sendMessage(primaryUtterance, speakResponse = false)
                } else {
                    // Stay on the Mic Orb / current tab and answer via voice automatically
                    sendMessage(primaryUtterance, speakResponse = true)
                }
            }
            IntentAction.NAVIGATE_TAB -> {
                val tab = parsed.targetTab ?: SunmixTab.HOME
                _uiState.update { it.copy(activeTab = tab, lastStatusNote = "Opened ${tab.label}") }
                if (source == CommandSource.VOICE) {
                    speakTextWithGeminiOrFallback("Opening ${tab.label}.")
                }
            }
            else -> {
                val result = executor.executeAsync(parsed)
                val launchesExternal = result is ExecutionResult.Executed && isExternalAppLaunch(parsed.action)
                if (launchesExternal && !_uiState.value.isServiceRunning) {
                    pauseVoiceAfterCurrentSpeech = true
                    _uiState.update { it.copy(voiceConversationActive = false, pendingResumeListening = false) }
                }
                handleExecutionResult(result, source)
            }
        }
    }

    private suspend fun handleScreenShareQuestion(question: String) {
        val bridgeState = SunmixVoiceBridge.state.value
        val frame = SunmixVoiceBridge.getLatestFreshScreenFrame()
        if (bridgeState.isScreenFrameProtected) {
            val honestMsg = "This screen is protected by Android for your privacy, so I can't view its contents."
            _uiState.update { it.copy(lastStatusNote = honestMsg) }
            speakTextWithGeminiOrFallback(honestMsg)
            return
        }
        if (frame == null) {
            val honestMsg = "I don't have a fresh screen frame right now. Please wait a second or restart screen sharing."
            _uiState.update { it.copy(lastStatusNote = honestMsg) }
            speakTextWithGeminiOrFallback(honestMsg)
            return
        }
        val stateSnapshot = _uiState.value
        _uiState.update { it.copy(isGenerating = true, voicePhase = VoicePhase.THINKING, errorMessage = null) }
        try {
            val guidance = aiService.analyzeScreenFrame(
                frame = frame,
                userQuestion = question,
                emotion = stateSnapshot.selectedEmotion,
                voice = stateSnapshot.selectedVoice,
                memories = memories.value,
            )
            repository.addMessage(
                userId = currentUserId,
                role = "USER",
                content = "[Screen View] $question",
                providerLabel = stateSnapshot.selectedProvider,
                emotionTag = stateSnapshot.selectedEmotion,
            )
            repository.addMessage(
                userId = currentUserId,
                role = "AI",
                content = guidance,
                providerLabel = "Google Gemini Vision",
                emotionTag = stateSnapshot.selectedEmotion,
            )
            synthesizeAndPlay(guidance, stateSnapshot.selectedVoice, stateSnapshot.selectedEmotion)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Screen vision analysis failed", e)
            val err = e.localizedMessage ?: "Couldn't analyze the shared screen right now."
            showError(err)
            speakTextWithGeminiOrFallback("Sorry, I couldn't read the shared screen right now.")
        } finally {
            _uiState.update { it.copy(isGenerating = false) }
        }
    }

    private fun isExternalAppLaunch(action: IntentAction): Boolean = when (action) {
        IntentAction.OPEN_APP,
        IntentAction.MEDIA_PLAY,
        IntentAction.MEDIA_SEARCH,
        IntentAction.WEB_SEARCH,
        IntentAction.OPEN_URL,
        IntentAction.OPEN_CAMERA,
        IntentAction.NAVIGATE_MAPS,
        IntentAction.OPEN_SETTINGS,
        IntentAction.SET_ALARM,
        IntentAction.SET_TIMER,
        IntentAction.APP_ACTION -> true
        else -> false
    }

    private fun handleExecutionResult(result: ExecutionResult, source: CommandSource) {
        when (result) {
            is ExecutionResult.Executed -> {
                _uiState.update { it.copy(lastStatusNote = result.statusNote) }
                if (source == CommandSource.VOICE) {
                    speakTextWithGeminiOrFallback(result.spokenConfirmation)
                }
            }
            is ExecutionResult.NeedsConfirmation -> {
                val keepListeningHandsFree = source == CommandSource.VOICE && _uiState.value.isServiceRunning
                pauseVoiceAfterCurrentSpeech = !keepListeningHandsFree
                _uiState.update {
                    it.copy(
                        pendingConfirmation = result.action,
                        voiceConversationActive = keepListeningHandsFree,
                        pendingResumeListening = false,
                    )
                }
                if (source == CommandSource.VOICE) {
                    speakTextWithGeminiOrFallback(result.spokenPrompt)
                }
            }
            is ExecutionResult.NeedsClarification -> {
                _uiState.update { it.copy(lastStatusNote = result.question) }
                if (source == CommandSource.VOICE) {
                    speakTextWithGeminiOrFallback(result.question)
                }
            }
            is ExecutionResult.PermissionRequired -> {
                pauseVoiceAfterCurrentSpeech = true
                _uiState.update {
                    it.copy(
                        pendingPermissionRequest = result,
                        voiceConversationActive = false,
                        pendingResumeListening = false,
                    )
                }
                if (source == CommandSource.VOICE) {
                    speakTextWithGeminiOrFallback(result.rationale)
                }
            }
            is ExecutionResult.Failed -> {
                Log.w(TAG, "Execution failed: ${result.technicalReason}")
                if (result.spokenError.isNotBlank()) {
                    showError(result.spokenError)
                    if (source == CommandSource.VOICE) {
                        speakTextWithGeminiOrFallback(result.spokenError)
                    }
                }
            }
        }
    }

    fun runStudioPrompt(action: StudioAction, input: String) {
        val prompt = input.trim()
        if (prompt.isEmpty()) return
        if (action == StudioAction.GENERATE_IMAGE) {
            generateStudioImage(prompt)
            return
        }
        val framedPrompt = when (action) {
            StudioAction.BUILD_WEBSITE -> "Design a modern, responsive website plan and clean starter HTML/CSS structure for: $prompt"
            StudioAction.CREATE_VIDEO -> "Create a detailed video production storyboard (scene-by-scene shots, narration, transitions, music mood) for: $prompt"
            StudioAction.SOLVE_QUESTION -> "Solve this clearly step-by-step and highlight the final answer: $prompt"
            StudioAction.GENERATE_IMAGE -> prompt
        }
        _uiState.update {
            it.copy(
                activeStudioSheet = null,
                activeTab = SunmixTab.CHAT,
            )
        }
        sendMessage(framedPrompt)
    }

    fun runToolAction(tool: ToolModule, input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        when (tool) {
            ToolModule.CALL_CONTROL -> {
                _uiState.update {
                    it.copy(
                        activeToolSheet = null,
                        pendingExternalIntent = PendingDeviceAction.Dial(text),
                        lastStatusNote = "Launching dialer",
                    )
                }
            }
            ToolModule.WA_SMS_REPLY -> {
                _uiState.update {
                    it.copy(
                        activeToolSheet = null,
                        activeTab = SunmixTab.CHAT,
                    )
                }
                sendMessage("Write 3 short, natural WhatsApp/SMS replies for this message context: $text")
            }
            ToolModule.YOUTUBE_PLAY -> {
                _uiState.update {
                    it.copy(
                        activeToolSheet = null,
                        pendingExternalIntent = PendingDeviceAction.YouTube(text),
                        lastStatusNote = "Opening YouTube",
                    )
                }
            }
            ToolModule.SCREEN_SHARE_FIX -> {
                _uiState.update {
                    it.copy(
                        activeToolSheet = null,
                        activeTab = SunmixTab.CHAT,
                    )
                }
                sendMessage("Diagnose this Android screen share / display issue and give quick numbered fixes: $text")
            }
            ToolModule.SUMMARIZER -> {
                _uiState.update {
                    it.copy(
                        activeToolSheet = null,
                        activeTab = SunmixTab.CHAT,
                    )
                }
                sendMessage("Summarize the following text into crisp bullet points and key takeaways:\n\n$text")
            }
            ToolModule.CODE_FIXER -> {
                _uiState.update {
                    it.copy(
                        activeToolSheet = null,
                        activeTab = SunmixTab.CHAT,
                    )
                }
                sendMessage("Find bugs, explain what went wrong briefly, and provide the corrected code:\n\n$text")
            }
        }
    }

    fun generateStudioImage(prompt: String) {
        if (_uiState.value.imageGenState is ImageGenUiState.Loading) return
        viewModelScope.launch {
            _uiState.update { it.copy(imageGenState = ImageGenUiState.Loading) }
            try {
                val bitmap = aiService.generateImage(prompt)
                _uiState.update { it.copy(imageGenState = ImageGenUiState.Success(bitmap, prompt)) }
            } catch (e: TimeoutCancellationException) {
                _uiState.update {
                    it.copy(imageGenState = ImageGenUiState.Error("Image generation timed out after 60 seconds."))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                _uiState.update {
                    it.copy(
                        imageGenState = ImageGenUiState.Error(
                            e.localizedMessage ?: "Image generation failed."
                        )
                    )
                }
            }
        }
    }

    fun sendMessage(rawText: String, speakResponse: Boolean = false) {
        val text = rawText.trim()
        if (text.isEmpty() || _uiState.value.isGenerating) return

        if (speakResponse) {
            voicePlayer.stop()
        }

        val stateSnapshot = _uiState.value
        val activeProvider = stateSnapshot.selectedProvider
        val activeEmotion = stateSnapshot.selectedEmotion
        val activeVoice = stateSnapshot.selectedVoice
        val historySnapshot = messages.value
        val memoriesSnapshot = memories.value
        val apiKey = keyStore.getKey(activeProvider)
        val customBaseUrl = stateSnapshot.customBaseUrl.ifBlank { keyStore.getCustomBaseUrl() }

        viewModelScope.launch {
            val turnStartNs = System.nanoTime()
            _uiState.update {
                it.copy(
                    isGenerating = true,
                    voicePhase = if (speakResponse) VoicePhase.THINKING else it.voicePhase,
                    streamingReply = "",
                    errorMessage = null,
                )
            }
            repository.addMessage(
                userId = currentUserId,
                role = "USER",
                content = text,
                providerLabel = activeProvider,
                emotionTag = activeEmotion,
            )

            // Sentence-boundary streaming TTS queue so voice starts speaking sentence #1
            // while Gemini is still streaming sentence #2+.
            val sentenceChannel = if (speakResponse) Channel<String>(Channel.UNLIMITED) else null
            var ttsConsumerJob: Job? = null
            var firstSentenceDispatched = false
            var streamedCursor = 0

            if (speakResponse && sentenceChannel != null) {
                SunmixVoiceBridge.streamingSpeechActive.set(true)
                ttsConsumerJob = launch {
                    var spokenCount = 0
                    try {
                        for (sentence in sentenceChannel) {
                            if (spokenCount == 0) {
                                val firstMs = (System.nanoTime() - turnStartNs) / 1_000_000L
                                Log.i(PERF_TAG, "tts_first_ms=$firstMs")
                            }
                            synthesizeAndPlay(
                                text = sentence,
                                voiceProfile = activeVoice,
                                emotion = activeEmotion,
                                notifyComplete = false,
                            )
                            spokenCount += 1
                        }
                    } finally {
                        SunmixVoiceBridge.streamingSpeechActive.set(false)
                        SunmixVoiceBridge.isSpeakingNow.set(false)
                    }
                    if (spokenCount > 0) {
                        onVoicePlaybackComplete()
                    }
                }
            }

            var willSpeak = false
            try {
                val result = aiService.generateReplyStreaming(
                    prompt = text,
                    history = historySnapshot,
                    provider = activeProvider,
                    apiKey = apiKey,
                    customBaseUrl = customBaseUrl,
                    emotion = activeEmotion,
                    voice = activeVoice,
                    memories = memoriesSnapshot,
                    voiceMode = speakResponse,
                    onPartialText = { partial ->
                        _uiState.update { it.copy(streamingReply = partial) }
                        if (sentenceChannel != null && partial.length > streamedCursor) {
                            val unseen = partial.substring(streamedCursor)
                            val boundaryMatch = SENTENCE_BOUNDARY_REGEX.find(unseen)
                            if (boundaryMatch != null) {
                                val candidate = unseen.substring(0, boundaryMatch.range.first).trim()
                                if (candidate.length >= 12) {
                                    streamedCursor += boundaryMatch.range.last + 1
                                    firstSentenceDispatched = true
                                    willSpeak = true
                                    sentenceChannel.trySend(candidate)
                                }
                            }
                        }
                    }
                )
                repository.addMessage(
                    userId = currentUserId,
                    role = "AI",
                    content = result.text,
                    providerLabel = result.providerUsed,
                    emotionTag = activeEmotion,
                )
                if (speakResponse && sentenceChannel != null) {
                    val remaining = if (streamedCursor < result.text.length) {
                        result.text.substring(streamedCursor).trim()
                    } else ""
                    if (remaining.isNotBlank()) {
                        willSpeak = true
                        sentenceChannel.trySend(remaining)
                    } else if (!firstSentenceDispatched && result.text.isNotBlank()) {
                        willSpeak = true
                        sentenceChannel.trySend(result.text.trim())
                    }
                    sentenceChannel.close()
                }
            } catch (e: TimeoutCancellationException) {
                sentenceChannel?.close()
                Log.e(TAG, "AI reply timed out", e)
                showError("Response timed out. Please try again.")
            } catch (e: CancellationException) {
                sentenceChannel?.close()
                ttsConsumerJob?.cancel()
                throw e
            } catch (e: Exception) {
                sentenceChannel?.close()
                Log.e(TAG, "AI reply failed", e)
                val rawMessage = e.localizedMessage ?: "Could not generate a response."
                val message = if (rawMessage.contains("app check", ignoreCase = true)) {
                    "$rawMessage — Please verify your network connection and app integrity."
                } else {
                    rawMessage
                }
                showError(message)
            } finally {
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        streamingReply = "",
                        voicePhase = if (speakResponse && !willSpeak) VoicePhase.IDLE else it.voicePhase,
                    )
                }
            }
        }
    }

    private fun speakTextWithGeminiOrFallback(text: String) {
        val snapshot = _uiState.value
        viewModelScope.launch {
            synthesizeAndPlay(text, snapshot.selectedVoice, snapshot.selectedEmotion, notifyComplete = true)
        }
    }

    private suspend fun synthesizeAndPlay(
        text: String,
        voiceProfile: String,
        emotion: String,
        notifyComplete: Boolean = true,
    ) {
        val ttsStartNs = System.nanoTime()
        onRequestPauseServiceForSpeech?.invoke()
        SunmixVoiceBridge.isSpeakingNow.set(true)
        _uiState.update { it.copy(voicePhase = VoicePhase.SPEAKING) }
        try {
            // Retry Gemini TTS once on transient failure before falling back to device TTS
            val audio = try {
                aiService.synthesizeSpeech(
                    text = text,
                    voiceProfile = voiceProfile,
                    emotion = emotion,
                )
            } catch (firstErr: CancellationException) {
                throw firstErr
            } catch (firstErr: Exception) {
                Log.w(TAG, "Gemini TTS attempt 1 failed; retrying once before fallback", firstErr)
                delay(280L)
                aiService.synthesizeSpeech(
                    text = text,
                    voiceProfile = voiceProfile,
                    emotion = emotion,
                )
            }
            val ttsSynthMs = (System.nanoTime() - ttsStartNs) / 1_000_000L
            Log.i(PERF_TAG, "voice_tts_synth_ms=$ttsSynthMs chars=${text.length}")
            voicePlayer.playAudio(audio, notifyComplete = notifyComplete).onFailure { err ->
                Log.w(TAG, "Gemini TTS playback error; falling back to device TTS", err)
                _uiState.update { it.copy(lastStatusNote = "Cloud voice playback failed — using device voice fallback") }
                val spoke = if (notifyComplete) {
                    voicePlayer.speakWithDeviceTts(text, voiceProfile, notifyComplete = true)
                } else {
                    voicePlayer.speakWithDeviceTtsAndWait(text, voiceProfile, notifyComplete = false)
                }
                if (!spoke && notifyComplete) {
                    SunmixVoiceBridge.isSpeakingNow.set(false)
                    _uiState.update { it.copy(voicePhase = VoicePhase.IDLE) }
                    showError("Voice playback failed: ${err.localizedMessage ?: "Audio error"}")
                }
            }
        } catch (e: CancellationException) {
            if (notifyComplete) {
                SunmixVoiceBridge.isSpeakingNow.set(false)
            }
            throw e
        } catch (e: Exception) {
            val msg = e.localizedMessage.orEmpty()
            Log.w(TAG, "Gemini TTS synthesis failed after retry ($msg); falling back to device TTS", e)
            val fallbackHint = if (msg.contains("app check", ignoreCase = true) || msg.contains("403")) {
                "Voice service verification failed — using device voice fallback."
            } else {
                "Cloud voice unavailable — using device voice fallback."
            }
            _uiState.update { it.copy(lastStatusNote = fallbackHint) }
            val spoke = if (notifyComplete) {
                voicePlayer.speakWithDeviceTts(text, voiceProfile, notifyComplete = true)
            } else {
                voicePlayer.speakWithDeviceTtsAndWait(text, voiceProfile, notifyComplete = false)
            }
            if (!spoke && notifyComplete) {
                SunmixVoiceBridge.isSpeakingNow.set(false)
                _uiState.update { it.copy(voicePhase = VoicePhase.IDLE) }
                showError("Voice reply unavailable: ${msg.ifBlank { "TTS service failed" }}")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        SunmixVoiceBridge.streamingSpeechActive.set(false)
        SunmixVoiceBridge.isSpeakingNow.set(false)
        resumeListeningJob?.cancel()
        voicePlayer.release()
    }

    companion object {
        private val APPROVE_PHRASES = setOf(
            "yes", "yeah", "yep", "sure", "ok", "okay", "confirm", "send", "send it",
            "send kar do", "send karo", "bhej do", "bhejdo", "haan", "ha", "han",
            "haan bhej do", "ha bhej do", "kar do", "kardo", "call karo", "open karo",
            "हाँ", "हां", "भेज दो", "कर दो", "होय", "पाठव",
        )
        private val DECLINE_PHRASES = setOf(
            "no", "nope", "cancel", "stop", "don't", "dont", "do not", "abort",
            "nahi", "nhi", "mat bhejo", "mat karo", "ruko", "cancel karo",
            "नहीं", "मत भेजो", "रद्द", "नको",
        )
        private val SCREEN_VISION_KEYWORDS = listOf(
            "screen", "display", "visible", "button", "error", "setting", "menu",
            "read", "explain", "fix", "tap", "click", "option", "what is", "where is",
            "this", "kya", "yeh", "ye ", "dikh", "batao", "dekho", "kaise", "kahan",
            "स्क्रीन", "दिख", "बटन", "क्या",
        )

        internal fun parseSpokenConfirmation(rawText: String): ConfirmationDecision {
            val cleaned = rawText.lowercase()
                .replace(Regex("[.,!?;:।\"']"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.isEmpty()) return ConfirmationDecision.OTHER
            if (cleaned in DECLINE_PHRASES) return ConfirmationDecision.DECLINE
            if (cleaned in APPROVE_PHRASES) return ConfirmationDecision.APPROVE
            if (DECLINE_PHRASES.any { cleaned.startsWith("$it ") || cleaned.endsWith(" $it") }) {
                return ConfirmationDecision.DECLINE
            }
            if (APPROVE_PHRASES.any { cleaned.startsWith("$it ") || cleaned.endsWith(" $it") }) {
                return ConfirmationDecision.APPROVE
            }
            return ConfirmationDecision.OTHER
        }

        internal fun shouldUseScreenVision(rawUtterance: String, action: IntentAction): Boolean {
            if (action == IntentAction.CHAT || action == IntentAction.CLARIFY) return true
            val normalized = rawUtterance.lowercase()
            return SCREEN_VISION_KEYWORDS.any { normalized.contains(it) }
        }
    }
}
