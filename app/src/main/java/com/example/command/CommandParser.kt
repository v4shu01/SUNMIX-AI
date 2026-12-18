package com.example.command

import com.example.data.SunmixTab
import java.util.Locale

/**
 * Language-agnostic structural parser & sanitizer for English, Hindi (Devanagari), and Hinglish.
 * ZERO hardcoded songs, artists, contacts, videos, or specific app names:
 * app recognition is driven exclusively by the dynamically discovered [installedApps] list
 * plus generic grammatical extraction.
 */
object CommandParser {

    private val POLITE_FILLERS = setOf(
        "please", "pls", "plz", "kindly", "hey", "hi", "ok", "okay", "sunmix", "jarvis",
        "zara", "thoda", "yaar", "bhai", "bro", "dude", "mujhe", "mere", "liye", "abhi",
        "ek", "baar", "can", "could", "would", "you", "will", "just", "quickly",
    )

    private val LAUNCH_VERBS = setOf(
        "open", "launch", "start", "kholo", "khol", "kholna", "kholde", "kholdo",
        "chalu", "chaloo", "on",
    )

    private val AUX_VERBS = setOf(
        "karo", "kar", "kardo", "krdo", "karna", "kariye", "kijiye", "de", "do", "dena",
        "dijiye", "karke", "krke", "bhi", "toh", "to", "na", "app", "application", "please",
        "pls", "zara", "abhi", "mera", "meri", "mere", "ye", "yeh",
    )

    private val PLAY_VERBS = setOf(
        "play", "chalao", "chala", "chalado", "chalaao", "lagao", "laga", "lagado",
        "bajao", "baja", "bajado", "sunao", "suna", "sunado", "suno", "sunna", "listen",
        "watch", "dekho", "dikhao", "dikhado",
    )

    private val SEARCH_VERBS = setOf(
        "search", "find", "lookup", "dhoondo", "dhundo", "dhoond", "dhund", "khojo",
        "khoj", "talaash", "talash", "batana", "batao", "show",
    )

    private val MESSAGE_VERBS = setOf(
        "message", "msg", "text", "sms", "dm", "reply", "bhejo", "bhej", "bhejdo",
        "bhejna", "send", "likho", "likh", "likhdo", "likhna", "bolo", "bol", "bata",
        "batado", "inform", "tell",
    )

    private val CALL_VERBS = setOf(
        "call", "dial", "phone", "ring", "milao", "mila", "milado", "lagao",
    )

    private val PREPOSITIONS = setOf(
        "on", "in", "at", "from", "via", "using", "with", "to", "for", "about",
        "pe", "par", "per", "me", "mein", "men", "mai", "main", "se", "ko", "ke", "ka", "ki", "wala",
    )

    private val MEDIA_NOUNS = setOf(
        "song", "songs", "gaana", "gana", "gaane", "gane", "music", "video", "videos",
        "track", "audio", "podcast", "playlist", "clip", "reel", "reels", "shorts",
    )

    private val COMMAND_ONLY_WORDS: Set<String> =
        LAUNCH_VERBS + AUX_VERBS + PLAY_VERBS + SEARCH_VERBS + MESSAGE_VERBS +
            POLITE_FILLERS + PREPOSITIONS + MEDIA_NOUNS

    private val QUESTION_PREFIXES = listOf(
        "what ", "why ", "how ", "who ", "when ", "where ", "which ", "explain ",
        "define ", "tell me about ", "write a ", "write an ", "summarize ", "translate ",
        "kya ", "kyun ", "kyu ", "kaise ", "kaun ", "kab ", "kahan ", "bataiye ",
    )

    /**
     * Picks the best STT transcript from multiple SpeechRecognizer alternatives by favoring
     * hypotheses that preserve dynamically installed app names or clear command verbs.
     */
    fun selectBestCandidate(
        candidates: List<String>,
        installedApps: List<InstalledAppInfo>,
    ): String {
        val cleaned = candidates.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleaned.isEmpty()) return ""
        if (cleaned.size == 1) return cleaned.first()

        return cleaned.withIndex().maxByOrNull { (index, candidate) ->
            val norm = AppAndContactResolver.normalizeText(candidate)
            val appMatches = AppAndContactResolver.findMentionedApps(candidate, installedApps)
            val tokens = norm.split(" ").filter { it.isNotBlank() }

            var score = 0.0
            // Slight preference for recognizer's own top rank
            score += (cleaned.size - index) * 0.4
            // Strongly prefer candidates that did NOT drop an installed app name
            if (appMatches.isNotEmpty()) score += 4.0 + appMatches.maxOf { it.second.length } * 0.1
            // Reward clear command verbs when present
            if (tokens.any { it in LAUNCH_VERBS || it in PLAY_VERBS || it in SEARCH_VERBS || it in CALL_VERBS || it in MESSAGE_VERBS }) {
                score += 1.5
            }
            // Slightly reward richer (non-truncated) utterances up to a sane length
            score += minOf(tokens.size, 12) * 0.15
            score
        }?.value ?: cleaned.first()
    }

    /**
     * Fast, zero-latency structural parser for unambiguous commands.
     * Returns null when a sentence is conversational or needs Gemini structured JSON NLU.
     */
    fun parseFastPath(
        rawText: String,
        installedApps: List<InstalledAppInfo>,
    ): ParsedCommand? {
        val parsed = parseStructural(rawText, installedApps) ?: return null
        return if (parsed.confidence >= 0.85f) parsed else null
    }

    /**
     * Full structural fallback parser (used both for fast-path and when cloud NLU is unavailable).
     */
    fun parseStructural(
        rawText: String,
        installedApps: List<InstalledAppInfo>,
    ): ParsedCommand? {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return null

        val norm = AppAndContactResolver.normalizeText(trimmed)
        val tokens = norm.split(" ").filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null

        // 1. Explicit URL
        val urlMatch = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(trimmed)
        if (urlMatch != null && tokens.any { it in LAUNCH_VERBS || it == "go" || it == "visit" || it == "browse" }) {
            return ParsedCommand(
                action = IntentAction.OPEN_URL,
                rawText = trimmed,
                url = urlMatch.value,
                confidence = 0.96f,
            )
        }

        // 2. Explicit app-internal tab navigation (ONLY when user clearly asks for an internal screen)
        parseTabNavigation(trimmed, tokens)?.let { return it }

        // 3. Direct media transport controls ("pause", "next song", "agla gaana", "stop music")
        parseMediaControl(trimmed, norm, tokens, installedApps)?.let { return it }

        // 4. Volume controls ("volume badhao", "volume 60 percent", "mute karo")
        parseVolume(trimmed, norm, tokens)?.let { return it }

        // 5. Brightness controls ("brightness kam karo", "brightness 70%", "auto brightness")
        parseBrightness(trimmed, norm, tokens)?.let { return it }

        // 6. Alarms and Timers ("set alarm for 7:30 am", "5 minute ka timer lagao")
        parseTimer(trimmed, norm, tokens)?.let { return it }
        parseAlarm(trimmed, norm, tokens)?.let { return it }

        // 7. System Settings ("wifi settings kholo", "bluetooth on karo", "display settings")
        parseSettings(trimmed, norm, tokens)?.let { return it }

        // 8. Camera ("open camera", "take selfie", "record video", "photo khicho")
        parseCamera(trimmed, norm, tokens)?.let { return it }

        // 9. Maps navigation ("navigate to Delhi", "Delhi ka rasta dikhao")
        parseMaps(trimmed, norm, tokens)?.let { return it }

        // Dynamically detect any installed app mentioned in the complete sentence
        val mentionedApps = AppAndContactResolver.findMentionedApps(trimmed, installedApps)
        val primaryApp = mentionedApps.firstOrNull()

        // 10. Messaging intent (STRICT: requires an explicit messaging verb OR clear recipient + message text!)
        parseMessaging(trimmed, norm, tokens, primaryApp)?.let { return it }

        // 11. Call intent ("call Rahul", "Rahul ko call karo", "dial 9876543210")
        parseCall(trimmed, norm, tokens)?.let { return it }

        // 12. Open app intent ("WhatsApp open karo", "open WhatsApp", "Instagram khol do")
        // Checked BEFORE media/search so "<App> open karo" NEVER becomes search or SMS!
        parseOpenApp(trimmed, norm, tokens, primaryApp)?.let { return it }

        // 13. Media play / media search (supports dynamic app name anywhere in sentence)
        parseMediaPlayOrSearch(trimmed, norm, tokens, primaryApp)?.let { return it }

        // 14. Web search ("search ... on Google", "google ...")
        parseWebSearch(trimmed, norm, tokens)?.let { return it }

        // 15. Obvious questions / conversational queries → CHAT
        if (trimmed.endsWith("?") || QUESTION_PREFIXES.any { norm.startsWith(it) }) {
            return ParsedCommand(
                action = IntentAction.CHAT,
                rawText = trimmed,
                confidence = 0.70f,
            )
        }

        return null
    }

    /**
     * Validates and cleans any parsed command (especially Gemini NLU output) so instruction
     * words never leak into search queries or message bodies, and "<app> open karo" can never
     * be misclassified as SEND_MESSAGE.
     */
    fun sanitizeCommand(
        rawText: String,
        command: ParsedCommand,
        installedApps: List<InstalledAppInfo>,
    ): ParsedCommand {
        val norm = AppAndContactResolver.normalizeText(rawText)
        val tokens = norm.split(" ").filter { it.isNotBlank() }
        val mentionedApps = AppAndContactResolver.findMentionedApps(rawText, installedApps)
        val matchedApp = mentionedApps.firstOrNull()

        // Hard safety guard: never treat "<app> open karo" as a message send!
        if (command.action == IntentAction.SEND_MESSAGE) {
            val bodyNorm = AppAndContactResolver.normalizeText(command.messageBody.orEmpty())
            val bodyTokens = bodyNorm.split(" ").filter { it.isNotBlank() }
            val bodyIsOnlyCommandWords = bodyTokens.isEmpty() || bodyTokens.all { it in COMMAND_ONLY_WORDS }
            val hasLaunchVerb = tokens.any { it in LAUNCH_VERBS }
            val hasMessageVerb = tokens.any { it in MESSAGE_VERBS }

            if (bodyIsOnlyCommandWords && hasLaunchVerb && !hasMessageVerb && (matchedApp != null || !command.appQuery.isNullOrBlank())) {
                return ParsedCommand(
                    action = IntentAction.OPEN_APP,
                    rawText = rawText,
                    appQuery = matchedApp?.first?.label ?: command.appQuery,
                    confidence = 0.98f,
                    parserSource = "${command.parserSource}+guard",
                )
            }
            if (bodyIsOnlyCommandWords && !command.contactQuery.isNullOrBlank()) {
                return ParsedCommand(
                    action = IntentAction.CLARIFY,
                    rawText = rawText,
                    contactQuery = command.contactQuery,
                    appQuery = command.appQuery,
                    clarificationQuestion = "What message would you like to send to ${command.contactQuery}?",
                    confidence = 0.9f,
                    parserSource = "${command.parserSource}+guard",
                )
            }
            if (command.contactQuery.isNullOrBlank() && command.phoneNumber.isNullOrBlank()) {
                return ParsedCommand(
                    action = IntentAction.CLARIFY,
                    rawText = rawText,
                    appQuery = command.appQuery,
                    messageBody = command.messageBody?.takeIf { !bodyIsOnlyCommandWords },
                    clarificationQuestion = "Whom should I send that message to?",
                    confidence = 0.9f,
                    parserSource = "${command.parserSource}+guard",
                )
            }
        }

        // Clean search/media queries of leaked app names and wrapper command verbs
        if (command.action == IntentAction.MEDIA_PLAY ||
            command.action == IntentAction.MEDIA_SEARCH ||
            command.action == IntentAction.WEB_SEARCH
        ) {
            val cleanedQuery = cleanMediaOrSearchQuery(
                rawQuery = command.query.orEmpty().ifBlank { rawText },
                appQuery = command.appQuery ?: matchedApp?.first?.label,
                appSpan = matchedApp?.second,
            )
            if (cleanedQuery.isBlank()) {
                return if (!command.appQuery.isNullOrBlank() || matchedApp != null) {
                    ParsedCommand(
                        action = IntentAction.OPEN_APP,
                        rawText = rawText,
                        appQuery = matchedApp?.first?.label ?: command.appQuery,
                        confidence = 0.88f,
                        parserSource = "${command.parserSource}+guard",
                    )
                } else {
                    ParsedCommand(
                        action = IntentAction.CLARIFY,
                        rawText = rawText,
                        clarificationQuestion = "What would you like me to search or play?",
                        confidence = 0.85f,
                        parserSource = "${command.parserSource}+guard",
                    )
                }
            }
            return command.copy(
                query = cleanedQuery,
                appQuery = command.appQuery?.takeIf { it.isNotBlank() } ?: matchedApp?.first?.label,
            )
        }

        if (command.action == IntentAction.OPEN_APP && command.appQuery.isNullOrBlank()) {
            val fallbackApp = matchedApp?.first?.label
            return if (fallbackApp != null) {
                command.copy(appQuery = fallbackApp)
            } else {
                ParsedCommand(
                    action = IntentAction.CLARIFY,
                    rawText = rawText,
                    clarificationQuestion = "Which app would you like me to open?",
                    confidence = 0.8f,
                )
            }
        }

        return command
    }

    /**
     * Strips ONLY edge wrapper command words, prepositions, media nouns, and the target app name.
     * Leaves words inside the actual song/video/search title untouched.
     */
    fun cleanMediaOrSearchQuery(
        rawQuery: String,
        appQuery: String?,
        appSpan: String?,
    ): String {
        var text = rawQuery.trim()
        // Remove app name occurrences safely (e.g. "on YouTube", "YouTube par", "YouTube")
        val appTerms = listOfNotNull(appSpan, appQuery)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.ROOT) }
        for (term in appTerms) {
            val escaped = Regex.escape(term)
            text = text
                .replace(Regex("\\b(?:on|in|at|from|via|using)\\s+$escaped\\b", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("\\b$escaped\\s+(?:pe|par|per|me|mein|mai|main|par|khol\\s*ke|kholke|open\\s*karke|open\\s*krke)\\b", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("\\b$escaped\\b", RegexOption.IGNORE_CASE), " ")
        }
        text = text.replace(Regex("\\s+"), " ").trim()

        val words = text.split(" ").filter { it.isNotBlank() }.toMutableList()
        val leadingStrip = LAUNCH_VERBS + PLAY_VERBS + SEARCH_VERBS + AUX_VERBS + POLITE_FILLERS + PREPOSITIONS +
            setOf("google", "web", "internet", "net", "aur", "and", "then", "phir", "fir", "karke", "krke", "kholke", "wala", "wali")
        val trailingStrip = LAUNCH_VERBS + PLAY_VERBS + SEARCH_VERBS + AUX_VERBS + (PREPOSITIONS - setOf("main")) +
            MEDIA_NOUNS + setOf("google", "web", "internet", "online", "aur", "and", "then", "phir", "fir", "wala", "wali")

        while (words.isNotEmpty()) {
            val w = AppAndContactResolver.normalizeText(words.first())
            if (w in leadingStrip || w.isEmpty()) words.removeAt(0) else break
        }
        while (words.isNotEmpty()) {
            val w = AppAndContactResolver.normalizeText(words.last())
            if (w in trailingStrip || w.isEmpty()) words.removeAt(words.lastIndex) else break
        }

        // Remove dangling leading media noun like "song Kesariya" -> "Kesariya" only if extra words remain
        if (words.size >= 2 && AppAndContactResolver.normalizeText(words.first()) in MEDIA_NOUNS) {
            words.removeAt(0)
        }
        return words.joinToString(" ").trim()
    }

    private fun parseTabNavigation(raw: String, tokens: List<String>): ParsedCommand? {
        val hasNavVerb = tokens.any { it in LAUNCH_VERBS || it in setOf("go", "show", "switch", "open", "jao", "dikhado", "dikhao") }
        if (!hasNavVerb) return null
        val meaningful = tokens.filterNot { it in POLITE_FILLERS || it in AUX_VERBS || it in LAUNCH_VERBS || it in setOf("go", "show", "switch", "screen", "tab", "page", "jao", "dikhao", "dikhado", "par", "pe", "me", "mein") }
        if (meaningful.size != 1) return null
        val target = when (meaningful.first()) {
            "chat", "conversation" -> SunmixTab.CHAT
            "tools", "tool", "modules" -> SunmixTab.TOOLS
            "home" -> SunmixTab.HOME
            else -> null
        } ?: return null
        return ParsedCommand(
            action = IntentAction.NAVIGATE_TAB,
            rawText = raw,
            targetTab = target,
            confidence = 0.92f,
        )
    }

    private fun parseMediaControl(
        raw: String,
        norm: String,
        tokens: List<String>,
        installedApps: List<InstalledAppInfo>,
    ): ParsedCommand? {
        // Skip if sentence names a specific app or looks like a specific song/video request
        if (AppAndContactResolver.findMentionedApps(raw, installedApps).isNotEmpty()) return null
        val meaningful = tokens.filterNot { it in POLITE_FILLERS || it in AUX_VERBS || it in MEDIA_NOUNS || it in setOf("the", "this", "current") }
        if (meaningful.isEmpty() || meaningful.size > 3) return null

        val phrase = meaningful.joinToString(" ")
        val control = when {
            meaningful == listOf("pause") || meaningful == listOf("roko") || meaningful == listOf("rok") ||
                phrase in setOf("pause music", "pause song", "gaana roko", "gana roko") ||
                norm.contains("pause music") || norm.contains("pause song") || norm.contains("gaana roko") || norm.contains("gana roko") ->
                MediaControlType.PAUSE
            meaningful == listOf("resume") || meaningful == listOf("continue") || meaningful == listOf("unpause") ->
                MediaControlType.RESUME
            meaningful == listOf("next") || phrase in setOf("next", "skip", "agla") ||
                norm.contains("next song") || norm.contains("next track") || norm.contains("skip song") ||
                norm.contains("agla gaana") || norm.contains("agla gana") || norm.contains("next gaana") || norm.contains("next gana") ->
                MediaControlType.NEXT
            meaningful == listOf("previous") || meaningful == listOf("prev") || (meaningful == listOf("back") && tokens.any { it in MEDIA_NOUNS }) ||
                norm.contains("previous song") || norm.contains("previous track") || norm.contains("last song") ||
                norm.contains("pichla gaana") || norm.contains("pichhla gaana") || norm.contains("pichla gana") || norm.contains("pichhla gana") ->
                MediaControlType.PREVIOUS
            meaningful == listOf("stop") || phrase in setOf("stop", "band") ||
                norm.contains("stop music") || norm.contains("stop song") || norm.contains("gaana band") || norm.contains("gana band") || norm.contains("music band") ->
                MediaControlType.STOP
            else -> null
        } ?: return null

        return ParsedCommand(
            action = IntentAction.MEDIA_CONTROL,
            rawText = raw,
            mediaControl = control,
            confidence = 0.94f,
        )
    }

    private fun parseVolume(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        val mentionsVolume = tokens.any { it in setOf("volume", "vol", "sound", "awaz", "awaaz", "aawaz") }
        val isMute = tokens.any { it in setOf("mute", "silent", "chup") }
        val isUnmute = tokens.any { it in setOf("unmute") }
        if (!mentionsVolume && !isMute && !isUnmute) return null

        val stream = when {
            tokens.any { it in setOf("ring", "ringtone", "ringer") } -> AudioStreamTarget.RING
            tokens.any { it in setOf("alarm") } -> AudioStreamTarget.ALARM
            tokens.any { it in setOf("call") } -> AudioStreamTarget.CALL
            else -> AudioStreamTarget.MEDIA
        }

        val percentMatch = Regex("(\\d{1,3})\\s*(%|percent|pratishat)?").find(norm)
        val hasPercentWord = norm.contains("%") || norm.contains("percent") || norm.contains("pratishat") ||
            tokens.any { it in setOf("set", "karo", "pe", "par", "to") }

        if (isUnmute) {
            return ParsedCommand(
                action = IntentAction.ADJUST_VOLUME,
                rawText = raw,
                adjustDirection = AdjustDirection.UNMUTE,
                streamTarget = stream,
                confidence = 0.94f,
            )
        }
        if (isMute) {
            return ParsedCommand(
                action = IntentAction.ADJUST_VOLUME,
                rawText = raw,
                adjustDirection = AdjustDirection.MUTE,
                streamTarget = stream,
                confidence = 0.94f,
            )
        }
        if (tokens.any { it in setOf("max", "full", "maximum", "poora", "pura") }) {
            return ParsedCommand(
                action = IntentAction.ADJUST_VOLUME,
                rawText = raw,
                adjustDirection = AdjustDirection.MAX,
                levelPercent = 100,
                streamTarget = stream,
                confidence = 0.95f,
            )
        }
        if (percentMatch != null && hasPercentWord) {
            val pct = percentMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
            if (pct != null && tokens.none { it in setOf("increase", "up", "badhao", "badha", "decrease", "down", "kam", "low") }) {
                return ParsedCommand(
                    action = IntentAction.ADJUST_VOLUME,
                    rawText = raw,
                    adjustDirection = AdjustDirection.SET,
                    levelPercent = pct,
                    streamTarget = stream,
                    confidence = 0.94f,
                )
            }
        }
        val up = tokens.any { it in setOf("up", "increase", "raise", "higher", "louder", "badhao", "badha", "badhado", "zyada", "jyada", "tez") }
        val down = tokens.any { it in setOf("down", "decrease", "lower", "quieter", "kam", "low", "ghatao", "ghata", "dheere", "dhime") }
        return when {
            up -> ParsedCommand(IntentAction.ADJUST_VOLUME, raw, adjustDirection = AdjustDirection.UP, streamTarget = stream, confidence = 0.95f)
            down -> ParsedCommand(IntentAction.ADJUST_VOLUME, raw, adjustDirection = AdjustDirection.DOWN, streamTarget = stream, confidence = 0.95f)
            else -> null
        }
    }

    private fun parseBrightness(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        val mentionsBrightness = tokens.any { it in setOf("brightness", "roshni", "chamk", "screenlight") }
        if (!mentionsBrightness) return null

        if (tokens.any { it in setOf("auto", "automatic", "adaptive") }) {
            return ParsedCommand(IntentAction.ADJUST_BRIGHTNESS, raw, adjustDirection = AdjustDirection.AUTO, confidence = 0.94f)
        }
        if (tokens.any { it in setOf("max", "full", "maximum") }) {
            return ParsedCommand(IntentAction.ADJUST_BRIGHTNESS, raw, adjustDirection = AdjustDirection.SET, levelPercent = 100, confidence = 0.94f)
        }
        if (tokens.any { it in setOf("min", "minimum", "dim") }) {
            return ParsedCommand(IntentAction.ADJUST_BRIGHTNESS, raw, adjustDirection = AdjustDirection.SET, levelPercent = 15, confidence = 0.92f)
        }
        val pct = Regex("(\\d{1,3})\\s*(%|percent|pratishat)?").find(norm)?.groupValues?.get(1)?.toIntOrNull()
        val up = tokens.any { it in setOf("up", "increase", "raise", "higher", "badhao", "badha", "badhado", "zyada", "jyada", "tez") }
        val down = tokens.any { it in setOf("down", "decrease", "lower", "kam", "low", "ghatao", "ghata") }
        return when {
            pct != null && !up && !down -> ParsedCommand(IntentAction.ADJUST_BRIGHTNESS, raw, adjustDirection = AdjustDirection.SET, levelPercent = pct.coerceIn(1, 100), confidence = 0.94f)
            up -> ParsedCommand(IntentAction.ADJUST_BRIGHTNESS, raw, adjustDirection = AdjustDirection.UP, confidence = 0.94f)
            down -> ParsedCommand(IntentAction.ADJUST_BRIGHTNESS, raw, adjustDirection = AdjustDirection.DOWN, confidence = 0.94f)
            else -> null
        }
    }

    private fun parseTimer(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        if (!tokens.any { it in setOf("timer", "countdown") }) return null
        val hours = Regex("(\\d+)\\s*(?:hour|hours|hr|hrs|ghanta|ghante)").find(norm)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val minutes = Regex("(\\d+)\\s*(?:minute|minutes|min|mins|minat)").find(norm)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val seconds = Regex("(\\d+)\\s*(?:second|seconds|sec|secs|sekand)").find(norm)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val total = hours * 3600 + minutes * 60 + seconds
        if (total <= 0) {
            return ParsedCommand(
                action = IntentAction.CLARIFY,
                rawText = raw,
                clarificationQuestion = "For how many minutes or seconds should I set the timer?",
                confidence = 0.9f,
            )
        }
        return ParsedCommand(
            action = IntentAction.SET_TIMER,
            rawText = raw,
            durationSeconds = total,
            label = "SUNMIX Timer",
            confidence = 0.96f,
        )
    }

    private fun parseAlarm(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        if (!tokens.any { it in setOf("alarm", "alaram", "wakeup") }) return null
        // Preserve ':' from raw text (normalizeText strips punctuation, turning "6:30" into "6 30")
        val timeSource = AppAndContactResolver.transliterateDevanagari(raw).lowercase(Locale.ROOT)
        val timeMatch = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|baje)?").find(timeSource)
        if (timeMatch == null) {
            return ParsedCommand(
                action = IntentAction.CLARIFY,
                rawText = raw,
                clarificationQuestion = "What time should I set the alarm for?",
                confidence = 0.88f,
            )
        }
        var hour = timeMatch.groupValues[1].toIntOrNull() ?: return null
        val minute = timeMatch.groupValues[2].toIntOrNull() ?: 0
        val meridiem = timeMatch.groupValues[3]
        if (hour !in 0..23 || minute !in 0..59) return null

        val isEvening = meridiem == "pm" || tokens.any { it in setOf("shaam", "sham", "raat", "rat", "evening", "night", "dopahar") }
        val isMorning = meridiem == "am" || tokens.any { it in setOf("subah", "morning") }
        if (isEvening && hour in 1..11) hour += 12
        if (isMorning && hour == 12) hour = 0

        return ParsedCommand(
            action = IntentAction.SET_ALARM,
            rawText = raw,
            hour = hour,
            minute = minute,
            label = "SUNMIX Alarm",
            confidence = 0.94f,
        )
    }

    private fun parseSettings(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        val mentionsSettings = tokens.any { it in setOf("setting", "settings") }
        val target = when {
            tokens.any { it in setOf("wifi", "wi-fi", "hotspot") } && tokens.contains("hotspot") -> SettingTarget.HOTSPOT
            norm.contains("wi fi") || tokens.contains("wifi") -> SettingTarget.WIFI
            tokens.contains("bluetooth") -> SettingTarget.BLUETOOTH
            tokens.any { it in setOf("airplane", "flight") } -> SettingTarget.AIRPLANE
            tokens.any { it in setOf("dark", "night") } && tokens.any { it in setOf("mode", "display", "theme") } && mentionsSettings -> SettingTarget.DARK_MODE
            tokens.contains("display") -> SettingTarget.DISPLAY
            tokens.contains("battery") -> SettingTarget.BATTERY
            tokens.any { it in setOf("location", "gps") } -> SettingTarget.LOCATION
            tokens.any { it in setOf("notification", "notifications") } -> SettingTarget.NOTIFICATION
            tokens.contains("accessibility") -> SettingTarget.ACCESSIBILITY
            tokens.contains("security") || tokens.contains("privacy") -> SettingTarget.SECURITY
            tokens.contains("sound") && mentionsSettings -> SettingTarget.SOUND
            tokens.contains("apps") && mentionsSettings -> SettingTarget.APPS
            tokens.contains("date") && mentionsSettings -> SettingTarget.DATE
            mentionsSettings && tokens.none { it in setOf("sunmix", "theme") } -> SettingTarget.GENERAL
            else -> null
        } ?: return null

        val hasActionVerb = tokens.any { it in LAUNCH_VERBS || it in setOf("turn", "enable", "disable", "toggle", "band", "show", "go", "karo", "kardo") }
        if (!mentionsSettings && !hasActionVerb) return null

        return ParsedCommand(
            action = IntentAction.OPEN_SETTINGS,
            rawText = raw,
            settingTarget = target,
            confidence = if (mentionsSettings) 0.96f else 0.88f,
        )
    }

    private fun parseCamera(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        val mentionsSelfie = tokens.contains("selfie")
        val mentionsCamera = tokens.contains("camera") || mentionsSelfie ||
            (tokens.any { it in setOf("photo", "picture", "pic") } && tokens.any { it in setOf("take", "click", "capture", "khicho", "khinch", "lo") })
        if (!mentionsCamera) return null
        val isVideo = tokens.any { it in setOf("video", "record") }
        val mode = when {
            mentionsSelfie -> CameraMode.SELFIE
            isVideo -> CameraMode.VIDEO
            else -> CameraMode.PHOTO
        }
        return ParsedCommand(
            action = IntentAction.OPEN_CAMERA,
            rawText = raw,
            cameraMode = mode,
            confidence = 0.93f,
        )
    }

    private fun parseMaps(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        val pattern1 = Regex("^(?:navigate|directions|route)\\s+(?:to|for)\\s+(.+)$", RegexOption.IGNORE_CASE).find(raw.trim())
        val pattern2 = Regex("^(.+?)\\s+(?:ka\\s+)?(?:rasta|raasta|route|directions)\\s*(?:dikhao|dikhado|batao|bata)?$", RegexOption.IGNORE_CASE).find(raw.trim())
        val destination = (pattern1?.groupValues?.get(1) ?: pattern2?.groupValues?.get(1))?.trim()
        if (destination.isNullOrBlank()) return null
        return ParsedCommand(
            action = IntentAction.NAVIGATE_MAPS,
            rawText = raw,
            query = destination,
            confidence = 0.90f,
        )
    }

    private fun parseMessaging(
        raw: String,
        norm: String,
        tokens: List<String>,
        primaryApp: Pair<InstalledAppInfo, String>?,
    ): ParsedCommand? {
        val hasMessageVerb = tokens.any { it in MESSAGE_VERBS }
        // CRITICAL FIX: Without an explicit messaging verb, NEVER classify as SEND_MESSAGE!
        if (!hasMessageVerb) return null

        val mentionsSms = tokens.any { it in setOf("sms", "text") }
        val appLabel = primaryApp?.first?.label ?: if (mentionsSms) "SMS" else null

        // Pattern A (English): "send [a] [message/whatsapp] to <contact> [saying/that/:] <body>"
        Regex("(?:send|write|text|message|msg|dm)\\s+(?:a\\s+)?(?:message|msg|text|sms|whatsapp|wa)?\\s*to\\s+([^,:]+?)(?:\\s+(?:saying|that|:|message|msg)\\s+|[,:])(.+)$", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val contact = cleanRecipient(m.groupValues[1], appLabel)
                val body = cleanMessageBody(m.groupValues[2])
                if (contact.isNotBlank() && body.isNotBlank()) {
                    return ParsedCommand(
                        action = IntentAction.SEND_MESSAGE,
                        rawText = raw,
                        contactQuery = contact,
                        messageBody = body,
                        appQuery = appLabel,
                        confidence = 0.93f,
                    )
                }
            }

        // Pattern B (Hinglish & Devanagari): "<contact> ko [<app> pe] message/msg/bolo/bhejo <body>"
        val rawWords = raw.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val koIndexRaw = rawWords.indexOfFirst { AppAndContactResolver.normalizeText(it) == "ko" }
        if (koIndexRaw > 0) {
            val rawRecipient = rawWords.subList(0, koIndexRaw).joinToString(" ")
            val recipient = cleanRecipient(rawRecipient, appLabel)
            val afterKoRaw = rawWords.subList(koIndexRaw + 1, rawWords.size).joinToString(" ")
            val withoutApp = removeAppClause(afterKoRaw, primaryApp?.second)
                .let { if (primaryApp != null && primaryApp.first.label.isNotBlank()) removeAppClause(it, primaryApp.first.label) else it }
            val body = cleanMessageBody(withoutApp)
            if (recipient.isNotBlank()) {
                return if (body.isNotBlank()) {
                    ParsedCommand(
                        action = IntentAction.SEND_MESSAGE,
                        rawText = raw,
                        contactQuery = recipient,
                        messageBody = body,
                        appQuery = appLabel,
                        confidence = 0.90f,
                    )
                } else {
                    ParsedCommand(
                        action = IntentAction.CLARIFY,
                        rawText = raw,
                        contactQuery = recipient,
                        appQuery = appLabel,
                        clarificationQuestion = "What message would you like to send to $recipient?",
                        confidence = 0.88f,
                    )
                }
            }
        }

        // If user ONLY said "message bhejo" / "send a message" without recipient
        val nonWrapper = tokens.filterNot { it in COMMAND_ONLY_WORDS }
        if (nonWrapper.isEmpty()) {
            return ParsedCommand(
                action = IntentAction.CLARIFY,
                rawText = raw,
                appQuery = appLabel,
                clarificationQuestion = "Whom should I message, and what would you like to say?",
                confidence = 0.86f,
            )
        }
        return null
    }

    private fun parseCall(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        val hasCallVerb = tokens.any { it in CALL_VERBS }
        if (!hasCallVerb) return null
        // Avoid colliding with "alarm lagao", "timer lagao", "song lagao"
        if (tokens.contains("lagao") && !tokens.any { it in setOf("call", "phone", "dial") }) return null

        val digitsMatch = Regex("\\+?\\d[\\d\\s-]{5,}\\d").find(raw)
        if (digitsMatch != null) {
            val number = digitsMatch.value.filter { it.isDigit() || it == '+' }
            return ParsedCommand(
                action = IntentAction.CALL_CONTACT,
                rawText = raw,
                phoneNumber = number,
                confidence = 0.96f,
            )
        }

        // Hinglish: "<name> ko call karo"
        val koIndex = tokens.indexOf("ko")
        if (koIndex > 0) {
            val target = tokens.subList(0, koIndex)
                .filterNot { it in POLITE_FILLERS || it in CALL_VERBS || it in AUX_VERBS }
                .joinToString(" ")
                .trim()
            if (target.isNotBlank()) {
                return ParsedCommand(
                    action = IntentAction.CALL_CONTACT,
                    rawText = raw,
                    contactQuery = target,
                    confidence = 0.94f,
                )
            }
        }

        // English: "call <name>" / "dial <name>"
        val verbIdx = tokens.indexOfFirst { it in setOf("call", "dial", "ring") }
        if (verbIdx >= 0 && verbIdx < tokens.lastIndex) {
            val target = tokens.subList(verbIdx + 1, tokens.size)
                .filterNot { it in POLITE_FILLERS || it in AUX_VERBS || it in setOf("karo", "lagao", "ko", "number") }
                .joinToString(" ")
                .trim()
            if (target.isNotBlank()) {
                return ParsedCommand(
                    action = IntentAction.CALL_CONTACT,
                    rawText = raw,
                    contactQuery = target,
                    confidence = 0.94f,
                )
            }
        }
        return null
    }

    private fun parseOpenApp(
        raw: String,
        norm: String,
        tokens: List<String>,
        primaryApp: Pair<InstalledAppInfo, String>?,
    ): ParsedCommand? {
        val hasLaunchVerb = tokens.any { it in LAUNCH_VERBS }
        val hasPlayOrSearch = tokens.any { it in PLAY_VERBS || it in SEARCH_VERBS }
        val hasMessage = tokens.any { it in MESSAGE_VERBS }
        if (!hasLaunchVerb || hasMessage) return null

        // If the sentence contains a matched installed app and NO play/search query content -> OPEN_APP
        if (primaryApp != null) {
            val leftover = removeAppClause(norm, primaryApp.second)
                .split(" ")
                .filter { it.isNotBlank() && it !in LAUNCH_VERBS && it !in AUX_VERBS && it !in POLITE_FILLERS && it !in PREPOSITIONS }
            if (leftover.isEmpty() && !hasPlayOrSearch) {
                return ParsedCommand(
                    action = IntentAction.OPEN_APP,
                    rawText = raw,
                    appQuery = primaryApp.first.label,
                    confidence = 0.98f,
                )
            }
        }

        // Generic "<X> open karo" or "open <X>" even if X isn't installed on this device,
        // so the executor honestly reports "X is not installed" instead of launching SMS or Chat!
        if (!hasPlayOrSearch && tokens.size <= 5) {
            val candidateTokens = tokens.filterNot { it in LAUNCH_VERBS || it in AUX_VERBS || it in POLITE_FILLERS || it in PREPOSITIONS }
            if (candidateTokens.size in 1..2) {
                val appCandidate = candidateTokens.joinToString(" ")
                if (appCandidate.length >= 2) {
                    return ParsedCommand(
                        action = IntentAction.OPEN_APP,
                        rawText = raw,
                        appQuery = appCandidate,
                        confidence = 0.87f,
                    )
                }
            }
        }
        return null
    }

    private fun parseMediaPlayOrSearch(
        raw: String,
        norm: String,
        tokens: List<String>,
        primaryApp: Pair<InstalledAppInfo, String>?,
    ): ParsedCommand? {
        val hasPlay = tokens.any { it in PLAY_VERBS }
        val hasSearch = tokens.any { it in SEARCH_VERBS }
        if (!hasPlay && !hasSearch) return null
        // Avoid hijacking "alarm lagao" / "timer lagao" / "call lagao"
        if (tokens.any { it in setOf("alarm", "timer", "call", "volume", "brightness") }) return null
        // Avoid hijacking "search on Google" (handled by parseWebSearch)
        if (primaryApp == null && tokens.contains("google") && hasSearch && !hasPlay) return null

        val cleaned = cleanMediaOrSearchQuery(
            rawQuery = raw,
            appQuery = primaryApp?.first?.label,
            appSpan = primaryApp?.second,
        )
        if (cleaned.isBlank()) return null

        val isPlay = hasPlay
        return ParsedCommand(
            action = if (isPlay) IntentAction.MEDIA_PLAY else IntentAction.MEDIA_SEARCH,
            rawText = raw,
            appQuery = primaryApp?.first?.label,
            query = cleaned,
            mediaType = when {
                tokens.any { it in setOf("video", "videos", "clip", "shorts") } -> "video"
                tokens.any { it in setOf("song", "songs", "gaana", "gana", "music", "track") } -> "song"
                else -> "any"
            },
            // Only high-confidence fast-path when an installed app was explicitly matched
            // or a clean simple "play <query>" phrase was spoken.
            confidence = if (primaryApp != null || (isPlay && tokens.size <= 6)) 0.90f else 0.72f,
        )
    }

    private fun parseWebSearch(raw: String, norm: String, tokens: List<String>): ParsedCommand? {
        val mentionsGoogle = tokens.any { it in setOf("google", "web", "browser", "internet") }
        val hasSearch = tokens.any { it in SEARCH_VERBS }
        if (!mentionsGoogle && !(hasSearch && tokens.firstOrNull() == "search")) return null
        val cleaned = cleanMediaOrSearchQuery(raw, appQuery = "google", appSpan = "google")
        if (cleaned.isBlank()) return null
        return ParsedCommand(
            action = IntentAction.WEB_SEARCH,
            rawText = raw,
            query = cleaned,
            confidence = if (mentionsGoogle) 0.92f else 0.80f,
        )
    }

    private fun removeAppClause(text: String, appSpan: String?): String {
        if (appSpan.isNullOrBlank()) return text
        return text
            .replace(Regex("\\b${Regex.escape(appSpan)}\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun isDevanagariPostposition(rawToken: String, normalized: String): Boolean {
        val trimmed = rawToken.trim().trimEnd('.', '।', ',', '!', '?')
        return trimmed in setOf("पर", "पे", "में", "मे", "से", "को", "के", "का", "की") ||
            (trimmed.any { it in '\u0900'..'\u097F' } && normalized in setOf("pr", "kr", "kro", "bhj", "bhejo"))
    }

    private fun cleanRecipient(raw: String, appLabel: String?): String {
        var text = raw.trim()
        if (!appLabel.isNullOrBlank()) {
            text = text.replace(Regex("\\b${Regex.escape(appLabel)}\\b", RegexOption.IGNORE_CASE), " ")
        }
        return text
            .split(" ")
            .filter { token ->
                val n = AppAndContactResolver.normalizeText(token)
                n.isNotBlank() &&
                    !isDevanagariPostposition(token, n) &&
                    n !in POLITE_FILLERS &&
                    n !in PREPOSITIONS &&
                    n !in MESSAGE_VERBS &&
                    n !in LAUNCH_VERBS
            }
            .joinToString(" ")
            .trim()
    }

    private fun cleanMessageBody(raw: String): String {
        val words = raw.trim().split(" ").filter { it.isNotBlank() }.toMutableList()
        val leading = MESSAGE_VERBS + PREPOSITIONS + setOf("pe", "par", "me", "mein", "ki", "that", "saying", "a", "an", "the")
        val trailing = MESSAGE_VERBS + AUX_VERBS + setOf("please", "pls", "plz")
        while (words.isNotEmpty()) {
            val first = words.first()
            val norm = AppAndContactResolver.normalizeText(first)
            if (norm in leading || isDevanagariPostposition(first, norm)) words.removeAt(0) else break
        }
        while (words.isNotEmpty()) {
            val last = words.last()
            val norm = AppAndContactResolver.normalizeText(last)
            if (norm in trailing || isDevanagariPostposition(last, norm)) words.removeAt(words.lastIndex) else break
        }
        return words.joinToString(" ").trim()
    }
}
