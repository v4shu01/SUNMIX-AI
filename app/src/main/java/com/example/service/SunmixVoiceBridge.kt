package com.example.service

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Process-wide reactive bridge decoupling SunmixVoiceService and SunmixScreenShareService
 * from Activity lifecycle changes so voice conversations and visual guidance continue cleanly
 * when switching to WhatsApp, YouTube, or other apps.
 */
object SunmixVoiceBridge {

    sealed interface VoiceServiceEvent {
        data class FinalCandidates(val candidates: List<String>) : VoiceServiceEvent
        data object WakeGreetingDetected : VoiceServiceEvent
        data object SilenceOrNoMatch : VoiceServiceEvent
        data class Error(val message: String) : VoiceServiceEvent
        data object StoppedByUser : VoiceServiceEvent
        data class PausedChanged(val paused: Boolean) : VoiceServiceEvent
    }

    data class VoiceServiceState(
        val isServiceRunning: Boolean = false,
        val isPaused: Boolean = false,
        val isListening: Boolean = false,
        val isWakeStandby: Boolean = false,
        val isScreenSharing: Boolean = false,
        val isScreenFrameProtected: Boolean = false,
        val liveTranscript: String = "",
    )

    private val _state = MutableStateFlow(VoiceServiceState())
    val state: StateFlow<VoiceServiceState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<VoiceServiceEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<VoiceServiceEvent> = _events.asSharedFlow()

    // Strict echo-guard flags checked on audio threads without blocking Compose state
    val isSpeakingNow = AtomicBoolean(false)
    val streamingSpeechActive = AtomicBoolean(false)
    val isProcessingNow = AtomicBoolean(false)

    // Timestamp until which conversational follow-ups skip requiring the wake phrase
    @Volatile
    var followUpOpenUntilMs: Long = 0L

    // In-memory latest screen frame only (NEVER written to disk by default)
    private val latestScreenFrame = AtomicReference<Bitmap?>(null)

    @Volatile
    private var latestScreenFrameTimestampMs: Long = 0L

    const val MAX_FRESH_FRAME_AGE_MS = 15_000L

    fun updateServiceRunning(running: Boolean) {
        _state.update {
            it.copy(
                isServiceRunning = running,
                isPaused = if (running) it.isPaused else false,
                isListening = if (running) it.isListening else false,
                isWakeStandby = if (running) it.isWakeStandby else false,
            )
        }
    }

    fun updatePaused(paused: Boolean) {
        _state.update { it.copy(isPaused = paused, isListening = if (paused) false else it.isListening) }
        _events.tryEmit(VoiceServiceEvent.PausedChanged(paused))
    }

    fun updateListening(listening: Boolean, wakeStandby: Boolean = _state.value.isWakeStandby) {
        _state.update { it.copy(isListening = listening, isWakeStandby = wakeStandby) }
    }

    fun updateTranscript(text: String) {
        val cleaned = text.trim()
        if (cleaned.isNotEmpty()) {
            _state.update { it.copy(liveTranscript = cleaned) }
        }
    }

    fun clearTranscript() {
        _state.update { it.copy(liveTranscript = "") }
    }

    fun updateScreenSharing(active: Boolean, protectedFrame: Boolean = false) {
        _state.update {
            it.copy(
                isScreenSharing = active,
                isScreenFrameProtected = if (active) protectedFrame else false,
            )
        }
        if (!active) {
            clearScreenFrame()
        }
    }

    fun storeScreenFrame(
        bitmap: Bitmap?,
        isProtected: Boolean = false,
        capturedAtMs: Long = System.currentTimeMillis(),
    ) {
        if (isProtected) {
            latestScreenFrame.set(null)
            latestScreenFrameTimestampMs = capturedAtMs
            _state.update { it.copy(isScreenFrameProtected = true) }
            return
        }
        latestScreenFrame.set(bitmap)
        latestScreenFrameTimestampMs = if (bitmap != null) capturedAtMs else 0L
        _state.update { it.copy(isScreenFrameProtected = false) }
    }

    fun getLatestScreenFrame(): Bitmap? = latestScreenFrame.get()

    fun getLatestFreshScreenFrame(nowMs: Long = System.currentTimeMillis()): Bitmap? {
        val frame = latestScreenFrame.get() ?: return null
        val ageMs = nowMs - latestScreenFrameTimestampMs
        return if (latestScreenFrameTimestampMs > 0L && ageMs in 0L..MAX_FRESH_FRAME_AGE_MS) frame else null
    }

    fun clearScreenFrame() {
        latestScreenFrame.set(null)
        latestScreenFrameTimestampMs = 0L
    }

    fun emitFinalCandidates(candidates: List<String>) {
        _events.tryEmit(VoiceServiceEvent.FinalCandidates(candidates))
    }

    fun emitWakeGreeting() {
        _events.tryEmit(VoiceServiceEvent.WakeGreetingDetected)
    }

    fun emitSilence() {
        _events.tryEmit(VoiceServiceEvent.SilenceOrNoMatch)
    }

    fun emitError(message: String) {
        _events.tryEmit(VoiceServiceEvent.Error(message))
    }

    fun emitStoppedByUser() {
        _events.tryEmit(VoiceServiceEvent.StoppedByUser)
    }
}
