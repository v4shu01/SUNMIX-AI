package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.example.command.AdjustDirection
import com.example.command.AudioStreamTarget
import com.example.command.CameraMode
import com.example.command.CommandParser
import com.example.command.InstalledAppInfo
import com.example.command.IntentAction
import com.example.command.MediaControlType
import com.example.command.ParsedCommand
import com.example.command.SettingTarget
import com.example.data.SunmixTab
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "SunmixAiService"
private const val PERF_TAG = "SunmixPerf"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L
private const val TTS_TIMEOUT_MS = 30_000L
private const val NLU_PRIMARY_TIMEOUT_MS = 12_000L
private const val NLU_FALLBACK_TIMEOUT_MS = 15_000L

data class SynthesizedAudio(
    val bytes: ByteArray,
    val mimeType: String,
)

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AiStreamResult(
    val text: String,
    val providerUsed: String,
)

class SunmixAiService {
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val ttsModelCache = ConcurrentHashMap<String, GenerativeModel>()
    private val chatModelCache = ConcurrentHashMap<String, GenerativeModel>()

    private val primaryImageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private val fallbackImageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-lite-image",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun createGeminiModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstructionText: String,
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content {
            text(systemInstructionText)
        }
    )

    private fun getCachedChatModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstructionText: String,
    ): GenerativeModel {
        val cacheKey = "$modelName|$level|${systemInstructionText.hashCode()}"
        return chatModelCache.getOrPut(cacheKey) {
            createGeminiModel(modelName, level, systemInstructionText)
        }
    }

    internal fun buildSystemPrompt(
        emotion: String,
        voice: String,
        memories: List<MemoryItem>,
        voiceMode: Boolean,
    ): String {
        val memoryLines = memories
            .take(16)
            .joinToString("\n") { "- ${it.content}" }
            .ifBlank { "- Creator: Vishal Sahani • App: SUNMIX AI" }
        val responseStyle = if (voiceMode) {
            "The user spoke to you via voice. Reply naturally like a real spoken conversation in the exact same language they used (English, Hindi, Hinglish, or Marathi). Keep it crisp (1 to 3 natural sentences unless more detail is asked), use smooth punctuation for lifelike pauses, and do NOT use markdown bullets, asterisks, hashes, code blocks, or emojis."
        } else {
            "Keep answers direct, clear, well-structured, and easy to read on mobile."
        }
        return """
            You are SUNMIX AI ("Beyond Intelligence"), a sharp, expressive native Android AI assistant created by Vishal Sahani.
            Active Voice Profile: $voice.
            Conversation Style: $emotion. ${SunmixOptions.emotionDirective(emotion)}

            PERSONALITY & COMMUNICATION RULES:
            - Be warm, perceptive, witty, and grounded. Understand humor, sarcasm, playful jokes, and implied context naturally.
            - Respond with light teasing when appropriate, warm support when the user is tired or stressed, and calm, firm correction when they state something inaccurate or unsafe.
            - Give direct, useful answers right away. Never pretend to be a human being or claim to have physical feelings/experiences.
            - STRICTLY FORBIDDEN boilerplate phrases (never use these or close variants):
              "How can I help you?", "What can I do for you today?", "Main aapki kya madad kar sakti hoon?", "Aur kya madad chahiye?", "Main SUNMIX AI hoon.", "Main hamesha aapke liye yahan hoon."
            - Do NOT unnecessarily repeat the user's name in every response.
            - Match the user's language fluidly across English, Hindi, Hinglish, and Marathi.

            Saved User Memories:
            $memoryLines
            $responseStyle Do not mention backend plumbing, debug tokens, or API keys.
        """.trimIndent()
    }

    private fun mapVoiceProfileToGeminiVoice(voiceProfile: String): String = when {
        voiceProfile.startsWith("Aarav") -> "Orus"
        voiceProfile.startsWith("Diya") -> "Kore"
        voiceProfile.startsWith("Kabir") -> "Puck"
        voiceProfile.startsWith("Meera") -> "Aoede"
        voiceProfile.startsWith("Rohan") -> "Charon"
        else -> "Kore"
    }

    private fun cleanTextForSpeech(raw: String): String = raw
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("`([^`]*)`"), "$1")
        .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
        .replace(Regex("\\*([^*]+)\\*"), "$1")
        .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
        .replace(Regex("^\\s*[-•*]\\s+", RegexOption.MULTILINE), "")
        .replace(Regex("\\[(.*?)]\\((.*?)\\)"), "$1")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(1200)

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun generateReplyStreaming(
        prompt: String,
        history: List<ChatMessage>,
        provider: String,
        apiKey: String,
        customBaseUrl: String,
        emotion: String,
        voice: String,
        memories: List<MemoryItem>,
        voiceMode: Boolean = false,
        onPartialText: (String) -> Unit,
    ): AiStreamResult {
        val systemPrompt = buildSystemPrompt(emotion, voice, memories, voiceMode)

        // When user explicitly connected a non-Gemini provider key, route via HTTPS REST
        if (provider != "Google Gemini" && apiKey.isNotBlank()) {
            val reply = if (provider == "Anthropic Claude") {
                callAnthropic(systemPrompt, history, prompt, apiKey)
            } else {
                val baseUrl = if (provider == "Custom Base URL") customBaseUrl.trim()
                else SunmixOptions.providerDefaultBaseUrl(provider)
                callOpenAiCompatible(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = SunmixOptions.providerDefaultModel(provider),
                    systemPrompt = systemPrompt,
                    history = history,
                    prompt = prompt,
                )
            }
            onPartialText(reply)
            return AiStreamResult(text = reply, providerUsed = provider)
        }

        // Default zero-config path: Firebase AI Logic (gemini-4-hydrogen -> gemini-3.5-flash-lite)
        val primary = getCachedChatModel("gemini-4-hydrogen", ThinkingLevel.LOW, systemPrompt)
        val fallback = getCachedChatModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, systemPrompt)
        val historyWindow = if (voiceMode) 8 else 12
        val geminiHistory: List<Content> = history
            .takeLast(historyWindow)
            .filter { it.content.isNotBlank() }
            .map { msg ->
                val role = if (msg.role == "USER") "user" else "model"
                content(role) { text(msg.content) }
            }

        val startMs = SystemClock.elapsedRealtime()
        var ttftLogged = false
        val fullText = runWithFallback(primary, fallback) { model ->
            val chat = model.startChat(history = geminiHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    if (!ttftLogged) {
                        ttftLogged = true
                        Log.i(PERF_TAG, "ai_ttft_ms=${SystemClock.elapsedRealtime() - startMs} voiceMode=$voiceMode")
                    }
                    accumulated.append(delta)
                    onPartialText(accumulated.toString())
                }
            }
            accumulated.toString()
        }
        Log.i(PERF_TAG, "ai_total_ms=${SystemClock.elapsedRealtime() - startMs} chars=${fullText.length}")

        if (fullText.isBlank()) {
            throw IllegalStateException("Model returned an empty response.")
        }
        return AiStreamResult(text = fullText, providerUsed = "Google Gemini")
    }

    suspend fun generateImage(prompt: String): Bitmap {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotBlank()) { "Please describe the image you want to create." }
        val startMs = SystemClock.elapsedRealtime()
        val bitmap = try {
            requestImageFromModel(primaryImageModel, cleanPrompt)
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary image model timed out; failing over to flash-lite-image", e)
            requestImageFromModel(fallbackImageModel, cleanPrompt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary image model hit transient error; failing over to flash-lite-image", e)
            requestImageFromModel(fallbackImageModel, cleanPrompt)
        }
        Log.i(PERF_TAG, "image_gen_ms=${SystemClock.elapsedRealtime() - startMs}")
        return bitmap
    }

    private suspend fun requestImageFromModel(model: GenerativeModel, prompt: String): Bitmap =
        withTimeout(IMAGE_TIMEOUT_MS) {
            val response = model.generateContent(prompt)
            val parts = response.candidates.firstOrNull()?.content?.parts.orEmpty()

            // Support both ImagePart and InlineDataPart (image/*) per Firebase AI Logic SDK output variants
            val directBitmap = parts.filterIsInstance<ImagePart>().firstOrNull()?.image
            if (directBitmap != null) return@withTimeout directBitmap

            val inlineImagePart = parts.filterIsInstance<InlineDataPart>()
                .firstOrNull { it.mimeType.startsWith("image/", ignoreCase = true) && it.inlineData.isNotEmpty() }
            if (inlineImagePart != null) {
                val decoded = BitmapFactory.decodeByteArray(
                    inlineImagePart.inlineData,
                    0,
                    inlineImagePart.inlineData.size,
                )
                if (decoded != null) return@withTimeout decoded
            }

            val textRefusal = response.text?.trim().orEmpty()
            val detail = if (textRefusal.isNotBlank()) {
                textRefusal.take(240)
            } else {
                "No image was returned. Please try a different prompt or verify your Firebase AI Logic quota/plan."
            }
            throw IllegalStateException(detail)
        }

    /**
     * Analyzes a live in-memory MediaProjection screen frame via Firebase AI Logic multimodal vision.
     * Strictly avoids reading out passwords, OTPs, CVVs, or sensitive payment credentials.
     */
    suspend fun analyzeScreenFrame(
        frame: Bitmap,
        userQuestion: String,
        emotion: String,
        voice: String,
        memories: List<MemoryItem>,
    ): String {
        val startMs = SystemClock.elapsedRealtime()
        val systemPrompt = buildSystemPrompt(emotion, voice, memories, voiceMode = true) +
            "\n\nSCREEN GUIDANCE PRIVACY RULE: You are looking at the user's shared Android screen. " +
            "Give concise, accurate step-by-step troubleshooting or guidance based ONLY on what is visibly shown. " +
            "Never guess hidden controls. STRICTLY NEVER read aloud or transcribe passwords, OTP codes, PINs, CVVs, " +
            "card numbers, API keys, or private banking credentials if visible — warn the user to pause sharing on sensitive screens."

        val primary = getCachedChatModel("gemini-4-hydrogen", ThinkingLevel.LOW, systemPrompt)
        val fallback = getCachedChatModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, systemPrompt)
        val inputContent = content {
            image(frame)
            text(userQuestion.ifBlank { "Briefly explain what is on my screen and suggest the next helpful step." })
        }

        val answer = runWithFallback(primary, fallback) { model ->
            val buf = StringBuilder()
            model.generateContentStream(inputContent).collect { chunk ->
                buf.append(chunk.text.orEmpty())
            }
            buf.toString().trim()
        }
        Log.i(PERF_TAG, "screen_vision_ms=${SystemClock.elapsedRealtime() - startMs} chars=${answer.length}")
        if (answer.isBlank()) {
            throw IllegalStateException("I couldn't read that screen clearly. Please try again.")
        }
        return answer
    }

    /**
     * Synthesizes natural, human-like speech (Hindi, English, or Hinglish) reusing the existing
     * authorized Firebase AI Logic Gemini configuration (zero hardcoded API keys).
     */
    @OptIn(PublicPreviewAPI::class)
    suspend fun synthesizeSpeech(
        text: String,
        voiceProfile: String,
        emotion: String,
    ): SynthesizedAudio {
        val cleanText = cleanTextForSpeech(text)
        require(cleanText.isNotBlank()) { "Nothing to speak." }

        val startMs = SystemClock.elapsedRealtime()
        val geminiVoiceName = mapVoiceProfileToGeminiVoice(voiceProfile)
        // Reuse cached model instance per voice profile to avoid repeated SDK initialization latency
        val ttsModel = ttsModelCache.getOrPut(geminiVoiceName) {
            Firebase.ai.generativeModel(
                modelName = "gemini-3.1-flash-tts-preview",
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(voice = Voice(geminiVoiceName))
                },
            )
        }

        val normalizedStyle = SunmixOptions.normalizeConversationStyle(emotion)
        val toneCue = when (normalizedStyle) {
            "Warm" -> "warm, gentle, natural"
            "Friendly" -> "friendly, approachable, natural"
            "Playful" -> "lightly upbeat, engaging, natural"
            "Professional" -> "clear, polished, poised"
            "Calm" -> "calm, steady, soothing"
            "Direct" -> "crisp, clear, direct"
            "Natural" -> "natural, neutral, human-like"
            else -> "natural, adaptive, human-like"
        }

        // Clear delimiter ensures gemini-3.1-flash-tts-preview speaks only the response content.
        val scriptPrompt = "Speak only the exact text after the delimiter in an expressive, $toneCue human-like voice at natural conversational pace, with realistic pauses at punctuation, gentle intonation, balanced volume, and crisp native pronunciation for English, Hindi, Hinglish, and Marathi.\n---\n$cleanText"

        return withTimeout(TTS_TIMEOUT_MS) {
            val response = ttsModel.generateContent(scriptPrompt)
            val audioParts = response.candidates.firstOrNull()
                ?.content?.parts
                ?.filterIsInstance<InlineDataPart>()
                ?.filter { it.inlineData.isNotEmpty() }
                .orEmpty()

            if (audioParts.isEmpty()) {
                throw IllegalStateException("Gemini TTS returned no audio data.")
            }

            val mimeType = audioParts.first().mimeType.ifBlank { "audio/L16;codec=pcm;rate=24000" }
            val merged = ByteArrayOutputStream().use { out ->
                audioParts.forEach { out.write(it.inlineData) }
                out.toByteArray()
            }
            Log.i(PERF_TAG, "tts_ms=${SystemClock.elapsedRealtime() - startMs} bytes=${merged.size} voice=$geminiVoiceName")
            Log.i(TAG, "Gemini TTS synthesized ${merged.size} bytes (mime=$mimeType, voice=$geminiVoiceName)")
            SynthesizedAudio(bytes = merged, mimeType = mimeType)
        }
    }

    private val commandIntentSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "action" to Schema.enumeration(
                    values = IntentAction.entries.map { it.name },
                    description = "The single best structured Android intent or CHAT if purely conversational.",
                ),
                "appQuery" to Schema.string(description = "Exact app name mentioned by user (never strip or drop it). Null if none.", nullable = true),
                "query" to Schema.string(description = "Clean song, video, web, or maps search phrase with NO command words or app names.", nullable = true),
                "mediaType" to Schema.enumeration(values = listOf("song", "video", "podcast", "playlist", "any"), description = "Type of media requested."),
                "mediaControl" to Schema.string(description = "PLAY, PAUSE, RESUME, NEXT, PREVIOUS, or STOP.", nullable = true),
                "contactQuery" to Schema.string(description = "Recipient or caller contact name without verbs or prepositions.", nullable = true),
                "phoneNumber" to Schema.string(description = "Explicit phone digits if spoken.", nullable = true),
                "messageBody" to Schema.string(description = "Actual message text ONLY. Never include command instructions like open karo or send.", nullable = true),
                "hour" to Schema.integer(description = "Alarm hour in 0..23 format.", nullable = true),
                "minute" to Schema.integer(description = "Alarm minute in 0..59 format.", nullable = true),
                "durationSeconds" to Schema.integer(description = "Timer length in total seconds.", nullable = true),
                "label" to Schema.string(description = "Optional alarm/timer label.", nullable = true),
                "adjustDirection" to Schema.string(description = "UP, DOWN, SET, MUTE, UNMUTE, MAX, or AUTO.", nullable = true),
                "levelPercent" to Schema.integer(description = "Target percentage 0..100 for volume or brightness.", nullable = true),
                "streamTarget" to Schema.string(description = "MEDIA, RING, ALARM, or CALL.", nullable = true),
                "settingTarget" to Schema.string(description = "GENERAL, WIFI, BLUETOOTH, DISPLAY, SOUND, APPS, LOCATION, BATTERY, AIRPLANE, HOTSPOT, NOTIFICATION, DATE, SECURITY, ACCESSIBILITY, or DARK_MODE.", nullable = true),
                "url" to Schema.string(description = "Full http/https URL if requested.", nullable = true),
                "cameraMode" to Schema.string(description = "PHOTO, VIDEO, or SELFIE.", nullable = true),
                "targetTab" to Schema.string(description = "HOME, TOOLS, CHAT, or SETTINGS only if user explicitly asked to switch tabs inside SUNMIX AI.", nullable = true),
                "clarificationQuestion" to Schema.string(description = "Short natural question if ambiguous or missing required info (match user language).", nullable = true),
                "confidence" to Schema.double(description = "Confidence from 0.0 to 1.0."),
            ),
            optionalProperties = listOf(
                "appQuery", "query", "mediaType", "mediaControl", "contactQuery", "phoneNumber",
                "messageBody", "hour", "minute", "durationSeconds", "label", "adjustDirection",
                "levelPercent", "streamTarget", "settingTarget", "url", "cameraMode",
                "targetTab", "clarificationQuestion",
            ),
        )
    }

    private fun buildNluSystemInstruction(installedApps: List<InstalledAppInfo>): String {
        val appList = installedApps
            .map { it.label }
            .distinct()
            .take(120)
            .joinToString(", ")
        return """
            You are SUNMIX AI's precision Android Intent & Parameter Extractor.
            Understand English, Hindi (Devanagari), and Hinglish (Roman Hindi) naturally in any word order.
            Installed apps currently discovered on this device: [$appList]

            CRITICAL RULES:
            1. NEVER drop or remove an application name before intent classification.
            2. NEVER confuse command instructions (open karo, kholo, chalao, bhejo, lagao, search karo, play, send, please) with messageBody or query.
            3. Opening an app (e.g. "WhatsApp open karo", "Instagram kholo", "open Telegram") MUST be OPEN_APP with appQuery set and messageBody null. NEVER classify it as SEND_MESSAGE.
            4. Playing or searching media (e.g. "YouTube par <song> chalao", "play <song> on Spotify") MUST be MEDIA_PLAY or MEDIA_SEARCH with appQuery set to the app and query containing ONLY the clean song/video title.
            5. Messaging (SEND_MESSAGE) requires an explicit intent to send a message, a recipient (contactQuery or phoneNumber), and actual messageBody. If recipient or body is missing, return CLARIFY with a short question in the user's language.
            6. Calling (CALL_CONTACT) extracts only contactQuery or phoneNumber.
            7. Only return NAVIGATE_TAB if the user explicitly asks to switch to SUNMIX AI's own Home, Tools, Chat, or Settings tab.
            8. Use CHAT only for genuine conversational questions, explanations, creative tasks, or general knowledge.
            9. If multiple speech alternatives are provided, pick the complete sentence that makes the most sense with the installed apps.
            10. Return raw JSON strictly matching the schema.
        """.trimIndent()
    }

    private fun createNluModel(
        modelName: String,
        level: ThinkingLevel,
        systemText: String,
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = commandIntentSchema
            maxOutputTokens = 4096
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content {
            text(systemText)
        },
    )

    suspend fun classifyCommand(
        primaryUtterance: String,
        alternativeUtterances: List<String>,
        installedApps: List<InstalledAppInfo>,
    ): ParsedCommand {
        val nluStartMs = SystemClock.elapsedRealtime()
        val systemText = buildNluSystemInstruction(installedApps)
        // Use ultra-fast flash-lite MINIMAL for sub-second structured intent classification,
        // escalating to gemini-4-hydrogen LOW only if flash-lite hits a transient issue.
        val primary = createNluModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, systemText)
        val fallback = createNluModel("gemini-4-hydrogen", ThinkingLevel.LOW, systemText)

        val userPrompt = buildString {
            appendLine("Primary transcript: $primaryUtterance")
            val alts = alternativeUtterances
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals(primaryUtterance, ignoreCase = true) }
                .take(4)
            if (alts.isNotEmpty()) {
                appendLine("Alternative STT hypotheses:")
                alts.forEachIndexed { idx, alt -> appendLine("${idx + 1}. $alt") }
            }
        }

        val jsonText = try {
            withTimeout(NLU_PRIMARY_TIMEOUT_MS) {
                val buf = StringBuilder()
                primary.generateContentStream(userPrompt).collect { chunk ->
                    buf.append(chunk.text.orEmpty())
                }
                buf.toString()
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "NLU primary model timed out; failing over to flash-lite", e)
            withTimeout(NLU_FALLBACK_TIMEOUT_MS) {
                val buf = StringBuilder()
                fallback.generateContentStream(userPrompt).collect { chunk ->
                    buf.append(chunk.text.orEmpty())
                }
                buf.toString()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "NLU primary hit transient error; failing over", e)
            withTimeout(NLU_FALLBACK_TIMEOUT_MS) {
                val buf = StringBuilder()
                fallback.generateContentStream(userPrompt).collect { chunk ->
                    buf.append(chunk.text.orEmpty())
                }
                buf.toString()
            }
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("Intent classifier returned empty JSON.")
        }
        Log.i(PERF_TAG, "nlu_ms=${SystemClock.elapsedRealtime() - nluStartMs}")
        Log.i(TAG, "NLU JSON: $jsonText")
        val json = JSONObject(jsonText)

        fun optStr(key: String): String? {
            if (json.isNull(key)) return null
            return json.optString(key).takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        }
        fun optIntNullable(key: String): Int? = if (json.has(key) && !json.isNull(key)) json.optInt(key) else null

        val action = runCatching { IntentAction.valueOf(json.optString("action", "CHAT").uppercase()) }
            .getOrDefault(IntentAction.CHAT)

        val parsed = ParsedCommand(
            action = action,
            rawText = primaryUtterance,
            appQuery = optStr("appQuery"),
            query = optStr("query"),
            mediaType = optStr("mediaType"),
            mediaControl = optStr("mediaControl")?.let { runCatching { MediaControlType.valueOf(it.uppercase()) }.getOrNull() },
            contactQuery = optStr("contactQuery"),
            phoneNumber = optStr("phoneNumber"),
            messageBody = optStr("messageBody"),
            hour = optIntNullable("hour"),
            minute = optIntNullable("minute"),
            durationSeconds = optIntNullable("durationSeconds"),
            label = optStr("label"),
            adjustDirection = optStr("adjustDirection")?.let { runCatching { AdjustDirection.valueOf(it.uppercase()) }.getOrNull() },
            levelPercent = optIntNullable("levelPercent"),
            streamTarget = optStr("streamTarget")?.let { runCatching { AudioStreamTarget.valueOf(it.uppercase()) }.getOrNull() } ?: AudioStreamTarget.MEDIA,
            settingTarget = optStr("settingTarget")?.let { runCatching { SettingTarget.valueOf(it.uppercase()) }.getOrNull() },
            url = optStr("url"),
            cameraMode = optStr("cameraMode")?.let { runCatching { CameraMode.valueOf(it.uppercase()) }.getOrNull() },
            targetTab = optStr("targetTab")?.let { runCatching { SunmixTab.valueOf(it.uppercase()) }.getOrNull() },
            clarificationQuestion = optStr("clarificationQuestion"),
            confidence = json.optDouble("confidence", 0.7).toFloat(),
            parserSource = "gemini_nlu",
        )
        return CommandParser.sanitizeCommand(primaryUtterance, parsed, installedApps)
    }

    private suspend fun callOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<ChatMessage>,
        prompt: String,
    ): String = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trimEnd('/')
        require(cleanBase.startsWith("https://") || cleanBase.startsWith("http://127.0.0.1") || cleanBase.startsWith("http://localhost")) {
            "Base URL must start with https://"
        }

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            history.takeLast(10).forEach { msg ->
                put(
                    JSONObject()
                        .put("role", if (msg.role == "USER") "user" else "assistant")
                        .put("content", msg.content)
                )
            }
            put(JSONObject().put("role", "user").put("content", prompt))
        }

        val bodyJson = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .toString()

        val request = Request.Builder()
            .url("$cleanBase/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(bodyJson.toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Provider error (HTTP ${response.code}): ${raw.take(180)}")
            }
            val parsed = JSONObject(raw)
            val contentText = parsed
                .optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
            if (contentText.isBlank()) throw IllegalStateException("Provider returned an empty reply.")
            contentText
        }
    }

    private suspend fun callAnthropic(
        systemPrompt: String,
        history: List<ChatMessage>,
        prompt: String,
        apiKey: String,
    ): String = withContext(Dispatchers.IO) {
        val messages = JSONArray().apply {
            history.takeLast(10).forEach { msg ->
                put(
                    JSONObject()
                        .put("role", if (msg.role == "USER") "user" else "assistant")
                        .put("content", msg.content)
                )
            }
            put(JSONObject().put("role", "user").put("content", prompt))
        }

        val bodyJson = JSONObject()
            .put("model", SunmixOptions.providerDefaultModel("Anthropic Claude"))
            .put("max_tokens", 1024)
            .put("system", systemPrompt)
            .put("messages", messages)
            .toString()

        val request = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .post(bodyJson.toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Claude error (HTTP ${response.code}): ${raw.take(180)}")
            }
            val parsed = JSONObject(raw)
            val contentText = parsed
                .optJSONArray("content")
                ?.optJSONObject(0)
                ?.optString("text")
                .orEmpty()
            if (contentText.isBlank()) throw IllegalStateException("Claude returned an empty reply.")
            contentText
        }
    }
}
