package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.VoiceInputManager
import com.example.command.WakeWordDetector

private const val TAG = "SunmixVoiceService"
private const val CHANNEL_ID = "sunmix_voice_session_channel"
private const val NOTIFICATION_ID = 4101

/**
 * Dedicated microphone foreground service that decouples continuous SUNMIX AI voice sessions
 * from MainActivity's lifecycle.
 *
 * - Keeps listening across app switches (WhatsApp, YouTube, Home) during an explicitly started session.
 * - Shows a persistent notification with Pause/Resume and Stop controls.
 * - Handles audio focus conflicts (calls/other apps) and temporary network drops gracefully.
 * - Never listens while SUNMIX AI is speaking (echo guard) and transitions smoothly into
 *   local wake-word standby after the conversational follow-up window expires.
 */
class SunmixVoiceService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var voiceInputManager: VoiceInputManager? = null
    private var audioManager: AudioManager? = null
    private var connectivityManager: ConnectivityManager? = null
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    private var sessionActive = false

    @Volatile
    private var pausedByUser = false

    @Volatile
    private var pausedForAudioConflict = false

    @Volatile
    private var networkAvailable = true

    @Volatile
    private var resumePending = false

    private val restartRunnable = Runnable {
        if (sessionActive && !pausedByUser && !pausedForAudioConflict) {
            startRecognitionCycle()
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (!SunmixVoiceBridge.isSpeakingNow.get()) {
                    Log.i(TAG, "Audio focus lost ($focusChange); pausing mic capture safely")
                    pausedForAudioConflict = true
                    cancelRecognitionOnly()
                    updateNotification("Paused • Another app is using audio")
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedForAudioConflict) {
                    pausedForAudioConflict = false
                    Log.i(TAG, "Audio focus regained; resuming listening")
                    scheduleRestart(450L)
                }
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val wasOffline = !networkAvailable
            networkAvailable = true
            if (wasOffline && sessionActive && !pausedByUser && !SunmixVoiceBridge.isSpeakingNow.get()) {
                Log.i(TAG, "Network restored; refreshing listening cycle")
                scheduleRestart(350L)
            }
        }

        override fun onLost(network: Network) {
            networkAvailable = false
            updateNotification("Offline • Wake word local standby")
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        createNotificationChannel()
        registerNetworkMonitor()
        initVoiceInputManager()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!hasMicPermission()) {
                    SunmixVoiceBridge.emitError("Microphone permission is required for background voice mode.")
                    stopSessionAndSelf(emitUserStop = false)
                    return START_NOT_STICKY
                }
                startForegroundWithMicType("Listening • Say Hey Sunmix or speak")
                sessionActive = true
                pausedByUser = false
                pausedForAudioConflict = false
                requestAudioFocusMonitor()
                SunmixVoiceBridge.updateServiceRunning(true)
                SunmixVoiceBridge.updatePaused(false)
                // Open immediate follow-up window since user just activated the session
                SunmixVoiceBridge.followUpOpenUntilMs = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS
                startRecognitionCycle()
            }
            ACTION_RESUME_CYCLE -> {
                if (sessionActive && !pausedByUser && hasMicPermission()) {
                    pausedForAudioConflict = false
                    val delayMs = intent.getLongExtra(EXTRA_DELAY_MS, ECHO_GUARD_MS)
                    val openFollowUp = intent.getBooleanExtra(EXTRA_OPEN_FOLLOW_UP, true)
                    if (openFollowUp) {
                        SunmixVoiceBridge.followUpOpenUntilMs = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS
                    }
                    scheduleRestart(delayMs)
                }
            }
            ACTION_PAUSE_FOR_SPEECH -> {
                cancelRecognitionOnly()
                updateNotification("Speaking • Tap orb or pause anytime")
            }
            ACTION_TOGGLE_PAUSE -> {
                if (!sessionActive) return START_NOT_STICKY
                pausedByUser = !pausedByUser
                SunmixVoiceBridge.updatePaused(pausedByUser)
                if (pausedByUser) {
                    mainHandler.removeCallbacks(restartRunnable)
                    cancelRecognitionOnly()
                    updateNotification("Paused • Tap Resume to listen")
                } else {
                    pausedForAudioConflict = false
                    requestAudioFocusMonitor()
                    SunmixVoiceBridge.followUpOpenUntilMs = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS
                    updateNotification("Listening • Say Hey Sunmix or speak")
                    startRecognitionCycle()
                }
            }
            ACTION_STOP -> {
                stopSessionAndSelf(emitUserStop = true)
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun startForegroundWithMicType(statusText: String) {
        val notification = buildNotification(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun initVoiceInputManager() {
        voiceInputManager = VoiceInputManager(
            context = this,
            onListeningStateChanged = { listening ->
                val isWakeStandby = System.currentTimeMillis() > SunmixVoiceBridge.followUpOpenUntilMs
                SunmixVoiceBridge.updateListening(listening, wakeStandby = isWakeStandby)
            },
            onPartialResult = { partial ->
                if (!SunmixVoiceBridge.isSpeakingNow.get() && partial.isNotBlank()) {
                    SunmixVoiceBridge.updateTranscript(partial)
                }
            },
            onFinalCandidates = { candidates ->
                handleFinalSpeech(candidates)
            },
            onSilenceOrNoMatch = {
                if (!sessionActive || pausedByUser || pausedForAudioConflict) return@VoiceInputManager
                if (SunmixVoiceBridge.isSpeakingNow.get() || SunmixVoiceBridge.isProcessingNow.get()) return@VoiceInputManager
                SunmixVoiceBridge.emitSilence()
                // Stay alive smoothly in wake-word standby or active listening
                scheduleRestart(420L)
            },
            onError = { errorMsg ->
                Log.w(TAG, "Recognizer error: $errorMsg")
                if (!hasMicPermission()) {
                    SunmixVoiceBridge.emitError("Microphone permission was revoked.")
                    stopSessionAndSelf(emitUserStop = false)
                } else if (sessionActive && !pausedByUser) {
                    // Transient mic/service conflict — retry calmly instead of killing the session
                    updateNotification("Reconnecting microphone...")
                    scheduleRestart(1200L)
                }
            },
        )
    }

    private fun handleFinalSpeech(candidates: List<String>) {
        if (!sessionActive || pausedByUser) return
        // Strict echo guard: never feed SUNMIX AI's own TTS audio back into NLU
        if (SunmixVoiceBridge.isSpeakingNow.get() || SunmixVoiceBridge.streamingSpeechActive.get()) {
            Log.d(TAG, "Ignored transcript captured during TTS playback")
            return
        }
        val cleaned = candidates.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) {
            scheduleRestart(350L)
            return
        }

        val now = System.currentTimeMillis()
        val inFollowUpWindow = now <= SunmixVoiceBridge.followUpOpenUntilMs

        // First check if any hypothesis contains a wake word (even mid-command)
        for (candidate in cleaned) {
            when (val match = WakeWordDetector.detect(candidate)) {
                is WakeWordDetector.WakeMatch.WakeWithCommand -> {
                    Log.i(TAG, "WakeWithCommand detected: '${match.command}'")
                    SunmixVoiceBridge.followUpOpenUntilMs = now + FOLLOW_UP_WINDOW_MS
                    SunmixVoiceBridge.updateTranscript(match.command)
                    SunmixVoiceBridge.emitFinalCandidates(listOf(match.command) + cleaned)
                    updateNotification("Thinking...")
                    return
                }
                WakeWordDetector.WakeMatch.WakeOnly -> {
                    Log.i(TAG, "WakeOnly greeting detected")
                    SunmixVoiceBridge.followUpOpenUntilMs = now + FOLLOW_UP_WINDOW_MS
                    SunmixVoiceBridge.emitWakeGreeting()
                    updateNotification("Listening • I'm here")
                    return
                }
                WakeWordDetector.WakeMatch.NoMatch -> Unit
            }
        }

        // If inside the active conversational window right after activation/reply, accept natural follow-ups directly
        if (inFollowUpWindow) {
            // Keep follow-up window open across multi-turn conversations and confirmation replies
            SunmixVoiceBridge.followUpOpenUntilMs = now + FOLLOW_UP_WINDOW_MS
            SunmixVoiceBridge.emitFinalCandidates(cleaned)
            updateNotification("Thinking...")
        } else {
            // Wake-word standby: ignore background TV/music/unrelated speech and keep listening locally
            Log.d(TAG, "Ignored non-wake background speech during standby")
            SunmixVoiceBridge.clearTranscript()
            scheduleRestart(320L)
        }
    }

    private fun startRecognitionCycle() {
        mainHandler.removeCallbacks(restartRunnable)
        if (!sessionActive || pausedByUser || pausedForAudioConflict) return
        if (!hasMicPermission()) {
            stopSessionAndSelf(emitUserStop = false)
            return
        }
        if (SunmixVoiceBridge.isSpeakingNow.get() ||
            SunmixVoiceBridge.streamingSpeechActive.get() ||
            SunmixVoiceBridge.isProcessingNow.get()
        ) {
            scheduleRestart(400L)
            return
        }
        if (resumePending) return
        resumePending = true
        mainHandler.post {
            resumePending = false
            val isWakeStandby = System.currentTimeMillis() > SunmixVoiceBridge.followUpOpenUntilMs
            val label = when {
                !networkAvailable -> "Offline • Say Hey Sunmix when ready"
                isWakeStandby -> "Standby • Say Hey Sunmix"
                else -> "Listening • Hands-free active"
            }
            updateNotification(label)
            voiceInputManager?.startListening()
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (!sessionActive || pausedByUser || pausedForAudioConflict) return
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun cancelRecognitionOnly() {
        mainHandler.removeCallbacks(restartRunnable)
        voiceInputManager?.cancelListening()
    }

    private fun stopSessionAndSelf(emitUserStop: Boolean) {
        sessionActive = false
        pausedByUser = false
        pausedForAudioConflict = false
        mainHandler.removeCallbacks(restartRunnable)
        voiceInputManager?.cancelListening()
        SunmixVoiceBridge.updateServiceRunning(false)
        if (emitUserStop) {
            SunmixVoiceBridge.emitStoppedByUser()
        }
        abandonAudioFocusMonitor()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    private fun registerNetworkMonitor() {
        runCatching {
            val req = NetworkRequest.Builder().build()
            connectivityManager?.registerNetworkCallback(req, networkCallback)
        }
    }

    private fun requestAudioFocusMonitor() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (focusRequest == null) {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs)
                        .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
                        .setWillPauseWhenDucked(false)
                        .build()
                }
                val req = focusRequest ?: return@runCatching
                val result = am.requestAudioFocus(req)
                if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    pausedForAudioConflict = false
                    Log.i(TAG, "Audio focus monitor granted")
                } else {
                    Log.w(TAG, "Audio focus monitor request delayed/denied (result=$result)")
                }
            } else {
                @Suppress("DEPRECATION")
                val result = am.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                )
                if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    pausedForAudioConflict = false
                }
            }
        }.onFailure { e ->
            Log.w(TAG, "requestAudioFocusMonitor failed", e)
        }
    }

    private fun abandonAudioFocusMonitor() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { req -> runCatching { am.abandonAudioFocusRequest(req) } }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusChangeListener) }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SUNMIX AI Voice Session",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Active hands-free SUNMIX AI microphone session controls."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(statusText: String) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(statusText))
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleIntent = Intent(this, SunmixVoiceService::class.java).apply { action = ACTION_TOGGLE_PAUSE }
        val togglePending = PendingIntent.getService(
            this,
            1,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, SunmixVoiceService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val pauseLabel = if (pausedByUser) "Resume" else "Pause"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_splash_orb)
            .setContentTitle("SUNMIX AI")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .addAction(0, pauseLabel, togglePending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
        voiceInputManager?.destroy()
        voiceInputManager = null
        SunmixVoiceBridge.updateServiceRunning(false)
        abandonAudioFocusMonitor()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.service.ACTION_START_VOICE"
        const val ACTION_STOP = "com.example.service.ACTION_STOP_VOICE"
        const val ACTION_TOGGLE_PAUSE = "com.example.service.ACTION_TOGGLE_PAUSE_VOICE"
        const val ACTION_PAUSE_FOR_SPEECH = "com.example.service.ACTION_PAUSE_FOR_SPEECH"
        const val ACTION_RESUME_CYCLE = "com.example.service.ACTION_RESUME_VOICE_CYCLE"
        const val EXTRA_DELAY_MS = "extra_delay_ms"
        const val EXTRA_OPEN_FOLLOW_UP = "extra_open_follow_up"

        private const val ECHO_GUARD_MS = 450L
        private const val FOLLOW_UP_WINDOW_MS = 18_000L

        fun start(context: Context) {
            val intent = Intent(context, SunmixVoiceService::class.java).apply { action = ACTION_START }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SunmixVoiceService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }

        fun pauseForSpeech(context: Context) {
            if (!SunmixVoiceBridge.state.value.isServiceRunning) return
            val intent = Intent(context, SunmixVoiceService::class.java).apply { action = ACTION_PAUSE_FOR_SPEECH }
            runCatching { context.startService(intent) }
        }

        fun resumeAfterSpeech(context: Context, delayMs: Long = ECHO_GUARD_MS, openFollowUp: Boolean = true) {
            if (!SunmixVoiceBridge.state.value.isServiceRunning) return
            val intent = Intent(context, SunmixVoiceService::class.java).apply {
                action = ACTION_RESUME_CYCLE
                putExtra(EXTRA_DELAY_MS, delayMs)
                putExtra(EXTRA_OPEN_FOLLOW_UP, openFollowUp)
            }
            runCatching { context.startService(intent) }
        }

        fun togglePause(context: Context) {
            if (!SunmixVoiceBridge.state.value.isServiceRunning) return
            val intent = Intent(context, SunmixVoiceService::class.java).apply { action = ACTION_TOGGLE_PAUSE }
            runCatching { context.startService(intent) }
        }
    }
}
