package com.example.audio

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale

private const val TAG = "VoiceInputManager"
private const val PERF_TAG = "SunmixPerf"

/**
 * Low-latency multilingual SpeechRecognizer wrapper for continuous voice conversations.
 *
 * - Supports live partial results for real-time on-screen transcript (Hindi Devanagari, English, Hinglish).
 * - On Android 14+ (API 34+), enables automatic language detection across hi-IN and en-IN.
 * - Tuned silence windows for snappy response turnaround without cutting off natural sentences.
 * - Returns all ranked candidate transcripts and distinguishes silence from hard errors.
 */
class VoiceInputManager(
    context: Context,
    private val onListeningStateChanged: (Boolean) -> Unit,
    private val onPartialResult: (String) -> Unit,
    private val onFinalCandidates: (List<String>) -> Unit,
    private val onSilenceOrNoMatch: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var listenStartedAtMs: Long = 0L

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(appContext)

    private fun ensureRecognizer(): SpeechRecognizer? {
        if (!isAvailable()) return null
        recognizer?.let { return it }
        return runCatching {
            SpeechRecognizer.createSpeechRecognizer(appContext).also { sr ->
                sr.setRecognitionListener(listener)
                recognizer = sr
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed to create SpeechRecognizer", e)
        }.getOrNull()
    }

    private fun recreateRecognizer() {
        runCatching { recognizer?.destroy() }
        recognizer = null
        ensureRecognizer()
    }

    fun startListening() {
        val sr = ensureRecognizer()
        if (sr == null) {
            onListeningStateChanged(false)
            onError("Speech recognition service isn't available on this device.")
            return
        }

        val deviceLang = Locale.getDefault().language
        val preferredTag = when {
            deviceLang.equals("mr", ignoreCase = true) -> "mr-IN"
            deviceLang.equals("hi", ignoreCase = true) -> "hi-IN"
            else -> "en-IN"
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, preferredTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, preferredTag)
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Snappier end-of-speech windows for low-latency AI turnaround without cutting natural pauses
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1150L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 850L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1600L)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "SUNMIX AI is listening...")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                    arrayListOf("hi-IN", "en-IN", "mr-IN"),
                )
            }
        }

        listenStartedAtMs = SystemClock.elapsedRealtime()
        onListeningStateChanged(true)
        runCatching {
            sr.startListening(intent)
            Log.i(TAG, "Started continuous listening (lang=$preferredTag, autoDetect=${Build.VERSION.SDK_INT >= 34})")
        }.onFailure { e ->
            Log.e(TAG, "startListening failed", e)
            onListeningStateChanged(false)
            onError("Couldn't start voice recognition: ${e.localizedMessage ?: "unknown error"}")
            recreateRecognizer()
        }
    }

    fun stopListening() {
        runCatching { recognizer?.stopListening() }
        onListeningStateChanged(false)
    }

    fun cancelListening() {
        runCatching { recognizer?.cancel() }
        onListeningStateChanged(false)
    }

    fun destroy() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            Log.d(TAG, "SpeechRecognizer ready")
        }

        override fun onBeginningOfSpeech() {
            Log.d(TAG, "Speech began")
        }

        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            Log.d(TAG, "End of speech detected; waiting for final hypotheses")
        }

        override fun onError(error: Int) {
            onListeningStateChanged(false)
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    Log.d(TAG, "Silence/no-match (code=$error)")
                    onSilenceOrNoMatch()
                }
                SpeechRecognizer.ERROR_AUDIO ->
                    onError("Audio recording error. Please check your microphone.")
                SpeechRecognizer.ERROR_CLIENT -> {
                    recreateRecognizer()
                    onSilenceOrNoMatch()
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    onError("Microphone permission is required for voice commands.")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    onError("Network error during voice recognition.")
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    recreateRecognizer()
                    onSilenceOrNoMatch()
                }
                SpeechRecognizer.ERROR_SERVER ->
                    onError("Speech service had a temporary error. Please try again.")
                else ->
                    onError("Voice recognition failed (code $error).")
            }
        }

        override fun onResults(results: Bundle?) {
            val elapsed = SystemClock.elapsedRealtime() - listenStartedAtMs
            onListeningStateChanged(false)
            val candidates = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            Log.i(PERF_TAG, "stt_ms=$elapsed candidates=${candidates.size}")
            Log.i(TAG, "STT final candidates ($candidates)")
            if (candidates.isEmpty()) {
                onSilenceOrNoMatch()
            } else {
                onFinalCandidates(candidates)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
            if (!partial.isNullOrEmpty()) {
                onPartialResult(partial)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}
