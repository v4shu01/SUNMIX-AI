package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.SynthesizedAudio
import com.example.service.SunmixVoiceBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "VoiceReplyPlayer"

/**
 * Reliable audio playback engine for SUNMIX AI voice responses.
 *
 * Key physical-device fixes:
 * - Uses USAGE_MEDIA + CONTENT_TYPE_SPEECH so responses play over the normal media speaker/headset
 *   volume stream on all Android OEMs (USAGE_ASSISTANT is frequently muted or routed silently).
 * - Uses a monotonic playback token so previous stop()/finally calls never kill a newer reply.
 * - Pre-warms Android TextToSpeech (paired with TTS_SERVICE <queries> in AndroidManifest.xml).
 * - Detects muted STREAM_MUSIC volume and reports actionable errors instead of silent playback.
 */
class VoiceReplyPlayer(
    context: Context,
    private val onPlaybackError: ((String) -> Unit)? = null,
    private val onPlaybackComplete: (() -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val speechAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val playbackSequence = AtomicLong(0L)
    private val cancelled = AtomicBoolean(false)

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    @Volatile
    private var activeTempFile: File? = null

    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    @Volatile
    private var ttsFailed = false

    @Volatile
    private var pendingFallbackText: String? = null

    @Volatile
    private var pendingFallbackVoiceProfile: String? = null

    @Volatile
    private var pendingFallbackNotifyComplete: Boolean = true

    @Volatile
    private var pendingFallbackUtteranceId: String? = null

    private val utteranceWaiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val utteranceNotifyFlags = ConcurrentHashMap<String, Boolean>()

    init {
        ensureTtsInitialized()
    }

    fun isMediaVolumeMuted(): Boolean {
        val am = audioManager ?: return false
        return runCatching {
            am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        }.getOrDefault(false)
    }

    private fun ensureTtsInitialized() {
        if (tts != null && !ttsFailed) return
        ttsFailed = false
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    ttsFailed = false
                    tts?.setAudioAttributes(speechAttributes)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            SunmixVoiceBridge.isSpeakingNow.set(true)
                            Log.i(TAG, "Device TTS started utterance=$utteranceId")
                        }
                        override fun onDone(utteranceId: String?) {
                            val shouldNotify = utteranceId?.let { utteranceNotifyFlags.remove(it) } ?: true
                            if (!SunmixVoiceBridge.streamingSpeechActive.get()) {
                                SunmixVoiceBridge.isSpeakingNow.set(false)
                            }
                            Log.i(TAG, "Device TTS completed utterance=$utteranceId notify=$shouldNotify")
                            abandonAudioFocus()
                            utteranceId?.let { utteranceWaiters.remove(it)?.complete(true) }
                            if (shouldNotify && !cancelled.get()) {
                                onPlaybackComplete?.invoke()
                            }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            utteranceId?.let { utteranceNotifyFlags.remove(it) }
                            if (!SunmixVoiceBridge.streamingSpeechActive.get()) {
                                SunmixVoiceBridge.isSpeakingNow.set(false)
                            }
                            Log.e(TAG, "Device TTS error on utterance=$utteranceId")
                            abandonAudioFocus()
                            utteranceId?.let { utteranceWaiters.remove(it)?.complete(false) }
                            onPlaybackError?.invoke("Device text-to-speech failed to play this reply.")
                        }
                    })
                    Log.i(TAG, "Device TextToSpeech engine ready")
                    val queued = pendingFallbackText
                    val queuedVoice = pendingFallbackVoiceProfile
                    val queuedNotify = pendingFallbackNotifyComplete
                    val queuedUtterance = pendingFallbackUtteranceId
                    pendingFallbackText = null
                    pendingFallbackVoiceProfile = null
                    pendingFallbackUtteranceId = null
                    if (!queued.isNullOrBlank() && !cancelled.get()) {
                        speakWithDeviceTtsInternal(queued, queuedVoice, queuedNotify, queuedUtterance)
                    }
                } else {
                    ttsReady = false
                    ttsFailed = true
                    Log.e(TAG, "Device TextToSpeech initialization failed status=$status")
                    pendingFallbackUtteranceId?.let { utteranceWaiters.remove(it)?.complete(false) }
                    pendingFallbackUtteranceId = null
                    if (!pendingFallbackText.isNullOrBlank()) {
                        pendingFallbackText = null
                        onPlaybackError?.invoke("Text-to-speech service is unavailable on this device.")
                    }
                }
            }
        } catch (e: Exception) {
            ttsReady = false
            ttsFailed = true
            Log.e(TAG, "Exception creating TextToSpeech engine", e)
        }
    }

    suspend fun playAudio(
        audio: SynthesizedAudio,
        notifyComplete: Boolean = true,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val myToken = playbackSequence.incrementAndGet()
        stopInternal(resetToken = false)
        cancelled.set(false)

        if (audio.bytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Audio buffer is empty."))
        }

        if (isMediaVolumeMuted()) {
            Log.w(TAG, "STREAM_MUSIC volume is 0; audio will be inaudible")
            onPlaybackError?.invoke("Media volume is muted. Raise the volume to hear voice replies.")
        }

        SunmixVoiceBridge.isSpeakingNow.set(true)
        requestAudioFocus()
        try {
            val mime = audio.mimeType.lowercase(Locale.ROOT)
            val isEncoded = isRiffWav(audio.bytes) ||
                isMp3(audio.bytes) ||
                isOgg(audio.bytes) ||
                isFlac(audio.bytes) ||
                mime.contains("wav") ||
                mime.contains("mpeg") ||
                mime.contains("mp3") ||
                mime.contains("mp4") ||
                mime.contains("aac") ||
                mime.contains("ogg") ||
                mime.contains("webm") ||
                mime.contains("flac")

            Log.i(TAG, "Playing synthesized audio bytes=${audio.bytes.size} mime=$mime encoded=$isEncoded")
            if (isEncoded) {
                playEncodedContainer(audio.bytes, mime, myToken)
            } else {
                val sampleRate = parseSampleRate(mime) ?: 24_000
                val channels = parseChannels(mime) ?: 1
                playPcm16(audio.bytes, sampleRate, channels, myToken)
            }
            if (notifyComplete && !cancelled.get() && playbackSequence.get() == myToken) {
                SunmixVoiceBridge.isSpeakingNow.set(false)
                onPlaybackComplete?.invoke()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            if (playbackSequence.get() == myToken) stopInternal(resetToken = false)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Audio playback failed (mime=${audio.mimeType}, size=${audio.bytes.size})", e)
            if (playbackSequence.get() == myToken) stopInternal(resetToken = false)
            Result.failure(e)
        } finally {
            if (playbackSequence.get() == myToken) {
                if (notifyComplete || !SunmixVoiceBridge.streamingSpeechActive.get()) {
                    SunmixVoiceBridge.isSpeakingNow.set(false)
                }
                abandonAudioFocus()
            }
        }
    }

    fun speakWithDeviceTts(
        text: String,
        voiceProfile: String? = null,
        notifyComplete: Boolean = true,
    ): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        playbackSequence.incrementAndGet()
        stopInternal(resetToken = false)
        cancelled.set(false)

        if (isMediaVolumeMuted()) {
            onPlaybackError?.invoke("Media volume is muted. Raise the volume to hear voice replies.")
        }

        val utteranceId = "sunmix_${UUID.randomUUID()}"
        return if (ttsReady && tts != null && !ttsFailed) {
            speakWithDeviceTtsInternal(clean, voiceProfile, notifyComplete, utteranceId)
        } else {
            pendingFallbackText = clean
            pendingFallbackVoiceProfile = voiceProfile
            pendingFallbackNotifyComplete = notifyComplete
            pendingFallbackUtteranceId = utteranceId
            ensureTtsInitialized()
            !ttsFailed
        }
    }

    suspend fun speakWithDeviceTtsAndWait(
        text: String,
        voiceProfile: String? = null,
        notifyComplete: Boolean = false,
        timeoutMs: Long = 20_000L,
    ): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val utteranceId = "sunmix_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        utteranceWaiters[utteranceId] = deferred
        utteranceNotifyFlags[utteranceId] = notifyComplete

        playbackSequence.incrementAndGet()
        stopInternal(resetToken = false)
        cancelled.set(false)

        if (isMediaVolumeMuted()) {
            onPlaybackError?.invoke("Media volume is muted. Raise the volume to hear voice replies.")
        }

        val started = if (ttsReady && tts != null && !ttsFailed) {
            speakWithDeviceTtsInternal(clean, voiceProfile, notifyComplete, utteranceId)
        } else {
            pendingFallbackText = clean
            pendingFallbackVoiceProfile = voiceProfile
            pendingFallbackNotifyComplete = notifyComplete
            pendingFallbackUtteranceId = utteranceId
            ensureTtsInitialized()
            !ttsFailed
        }
        if (!started) {
            utteranceWaiters.remove(utteranceId)
            utteranceNotifyFlags.remove(utteranceId)
            return false
        }
        return withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
    }

    private fun speakWithDeviceTtsInternal(
        text: String,
        voiceProfile: String?,
        notifyComplete: Boolean = true,
        forcedUtteranceId: String? = null,
    ): Boolean {
        val engine = tts ?: return false
        return try {
            requestAudioFocus()
            val locale = detectBestLocale(text)
            val result = engine.setLanguage(locale)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                val enIn = engine.setLanguage(Locale.forLanguageTag("en-IN"))
                if (enIn == TextToSpeech.LANG_MISSING_DATA || enIn == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setLanguage(Locale.getDefault())
                }
            }
            selectNaturalVoice(engine, locale, voiceProfile)
            engine.setSpeechRate(0.96f)
            engine.setPitch(1.0f)

            val utteranceId = forcedUtteranceId ?: "sunmix_${UUID.randomUUID()}"
            utteranceNotifyFlags[utteranceId] = notifyComplete

            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            }
            val code = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            if (code != TextToSpeech.SUCCESS) {
                utteranceWaiters.remove(utteranceId)?.complete(false)
                utteranceNotifyFlags.remove(utteranceId)
                Log.e(TAG, "TextToSpeech.speak returned error code=$code")
                onPlaybackError?.invoke("Voice playback couldn't start on this device.")
                abandonAudioFocus()
                false
            } else {
                true
            }
        } catch (e: Exception) {
            forcedUtteranceId?.let {
                utteranceWaiters.remove(it)?.complete(false)
                utteranceNotifyFlags.remove(it)
            }
            Log.e(TAG, "Device TTS speak failed", e)
            onPlaybackError?.invoke("Voice playback failed: ${e.localizedMessage ?: "TTS error"}")
            abandonAudioFocus()
            false
        }
    }

    private fun selectNaturalVoice(
        engine: TextToSpeech,
        targetLocale: Locale,
        voiceProfile: String?,
    ) {
        runCatching {
            val voices = engine.voices ?: return
            val preferMale = voiceProfile?.let {
                it.startsWith("Aarav") || it.startsWith("Kabir") || it.startsWith("Rohan")
            } ?: false
            val best = voices
                .filter { v ->
                    v.locale.language.equals(targetLocale.language, ignoreCase = true) &&
                        !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                }
                .sortedWith(
                    compareByDescending<android.speech.tts.Voice> { v ->
                        when (preferMale) {
                            true -> v.name.contains("male", true) || v.name.contains("iom", true) || v.name.contains("iob", true)
                            false -> v.name.contains("female", true) || v.name.contains("iof", true) || v.name.contains("sfg", true) || v.name.contains("ena", true)
                        }
                    }
                        .thenByDescending { it.quality }
                        .thenByDescending { it.locale.country.equals("IN", ignoreCase = true) }
                        .thenByDescending { it.name.contains("network", true) || it.isNetworkConnectionRequired }
                )
                .firstOrNull()
            if (best != null) {
                engine.voice = best
                Log.d(TAG, "Selected device TTS voice=${best.name} locale=${best.locale}")
            }
        }
    }

    private fun detectBestLocale(text: String): Locale {
        val hasDevanagari = text.any { ch -> ch in '\u0900'..'\u097F' }
        if (hasDevanagari) {
            val lower = text.lowercase(Locale.ROOT)
            val isMarathi = listOf("आहे", "नाही", "तुम्ही", "मला", "काय", "कसे", "छान", "ळ").any { it in lower }
            return if (isMarathi) Locale.forLanguageTag("mr-IN") else Locale.forLanguageTag("hi-IN")
        }
        return Locale.forLanguageTag("en-IN")
    }

    private fun playPcm16(pcmBytes: ByteArray, sampleRate: Int, channels: Int, myToken: Long) {
        val channelConfig = if (channels >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val bytesPerFrame = 2 * channels.coerceAtLeast(1)
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelConfig, encoding)
        if (minBuf <= 0) {
            throw IllegalStateException("AudioTrack.getMinBufferSize failed ($minBuf) for rate=$sampleRate ch=$channels")
        }
        val bufferSize = maxOf(minBuf * 2, sampleRate / 2, 16_384)

        val format = AudioFormat.Builder()
            .setEncoding(encoding)
            .setSampleRate(sampleRate)
            .setChannelMask(channelConfig)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(speechAttributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            throw IllegalStateException("AudioTrack failed to initialize (state=${track.state}).")
        }

        activeTrack = track
        try {
            track.setVolume(AudioTrack.getMaxVolume())
            track.play()

            val totalBytes = pcmBytes.size - (pcmBytes.size % bytesPerFrame)
            var offset = 0
            val chunkSize = 4096
            while (offset < totalBytes && !cancelled.get() && playbackSequence.get() == myToken) {
                val toWrite = minOf(chunkSize, totalBytes - offset)
                val written = track.write(pcmBytes, offset, toWrite, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) {
                    throw IllegalStateException("AudioTrack.write returned $written")
                }
                offset += written
            }

            if (!cancelled.get() && playbackSequence.get() == myToken) {
                val frameCount = totalBytes / bytesPerFrame
                val expectedMs = (frameCount * 1000L) / sampleRate.coerceAtLeast(1)
                val start = System.currentTimeMillis()
                while (
                    !cancelled.get() &&
                    playbackSequence.get() == myToken &&
                    track.playbackHeadPosition < frameCount &&
                    (System.currentTimeMillis() - start) < expectedMs + 1500L
                ) {
                    Thread.sleep(40L)
                }
            }
            Log.i(TAG, "Finished PCM playback (${totalBytes} bytes @ ${sampleRate}Hz, ch=$channels)")
        } finally {
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                }
                track.stop()
            }
            runCatching { track.release() }
            if (activeTrack === track) activeTrack = null
        }
    }

    private fun playEncodedContainer(bytes: ByteArray, mime: String, myToken: Long) {
        val ext = when {
            isRiffWav(bytes) || mime.contains("wav") -> ".wav"
            isOgg(bytes) || mime.contains("ogg") -> ".ogg"
            isFlac(bytes) || mime.contains("flac") -> ".flac"
            mime.contains("mp4") || mime.contains("aac") -> ".m4a"
            else -> ".mp3"
        }
        val tempFile = File.createTempFile("sunmix_tts_", ext, appContext.cacheDir)
        activeTempFile = tempFile
        tempFile.writeBytes(bytes)

        val latch = CountDownLatch(1)
        var playbackFailure: String? = null
        val player = MediaPlayer().apply {
            setAudioAttributes(speechAttributes)
            setVolume(1.0f, 1.0f)
            setDataSource(tempFile.absolutePath)
            setOnCompletionListener { latch.countDown() }
            setOnErrorListener { _, what, extra ->
                val msg = "MediaPlayer error what=$what extra=$extra"
                playbackFailure = msg
                Log.e(TAG, msg)
                latch.countDown()
                true
            }
            prepare()
            start()
        }
        activeMediaPlayer = player

        try {
            while (!cancelled.get() && playbackSequence.get() == myToken && latch.count > 0) {
                if (latch.await(100, TimeUnit.MILLISECONDS)) break
            }
            if (playbackFailure != null) {
                throw IllegalStateException(playbackFailure)
            }
        } finally {
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
            if (activeMediaPlayer === player) activeMediaPlayer = null
            runCatching { tempFile.delete() }
            if (activeTempFile === tempFile) activeTempFile = null
        }
    }

    private fun parseSampleRate(mime: String): Int? =
        Regex("rate=(\\d+)").find(mime)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 8000..48000 }

    private fun parseChannels(mime: String): Int? =
        Regex("channels=(\\d+)").find(mime)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..2 }

    private fun isRiffWav(b: ByteArray): Boolean =
        b.size >= 12 && b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'A'.code.toByte() &&
            b[10] == 'V'.code.toByte() && b[11] == 'E'.code.toByte()

    private fun isMp3(b: ByteArray): Boolean =
        (b.size >= 3 && b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte()) ||
            (b.size >= 2 && b[0] == 0xFF.toByte() && (b[1].toInt() and 0xE0) == 0xE0)

    private fun isOgg(b: ByteArray): Boolean =
        b.size >= 4 && b[0] == 'O'.code.toByte() && b[1] == 'g'.code.toByte() &&
            b[2] == 'g'.code.toByte() && b[3] == 'S'.code.toByte()

    private fun isFlac(b: ByteArray): Boolean =
        b.size >= 4 && b[0] == 'f'.code.toByte() && b[1] == 'L'.code.toByte() &&
            b[2] == 'a'.code.toByte() && b[3] == 'C'.code.toByte()

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(speechAttributes)
                .setAcceptsDelayedFocusGain(false)
                .build()
            activeFocusRequest = req
            runCatching { am.requestAudioFocus(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activeFocusRequest?.let { req ->
                runCatching { am.abandonAudioFocusRequest(req) }
            }
            activeFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(null) }
        }
    }

    fun stop() {
        playbackSequence.incrementAndGet()
        stopInternal(resetToken = false)
    }

    private fun stopInternal(resetToken: Boolean) {
        if (resetToken) playbackSequence.incrementAndGet()
        cancelled.set(true)
        SunmixVoiceBridge.isSpeakingNow.set(false)
        pendingFallbackText = null
        pendingFallbackVoiceProfile = null
        activeTrack?.let { track ->
            runCatching { track.pause(); track.flush(); track.stop() }
        }
        activeMediaPlayer?.let { player ->
            runCatching { if (player.isPlaying) player.stop(); player.release() }
            activeMediaPlayer = null
        }
        activeTempFile?.let { file ->
            runCatching { file.delete() }
            activeTempFile = null
        }
        runCatching { tts?.stop() }
        abandonAudioFocus()
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
    }
}
