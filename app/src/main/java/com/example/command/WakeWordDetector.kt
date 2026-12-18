package com.example.command

/**
 * Local transcript-based wake-word detector supporting explicit SUNMIX wake phrases:
 * "Hey Sunmix", "Hello Sunmix", "Wake Up Sunmix", "Okay Sunmix", and "Sunmix"
 * (including Devanagari/phonetic variants and embedded brand mentions inside longer commands).
 *
 * NOTE: This operates on SpeechRecognizer transcripts (NOT hardware DSP hotword silicon).
 * Standalone casual greetings such as "Hi", "Hey", and "Hello" without "Sunmix" are
 * strictly rejected to prevent accidental activations from TV, music, or room chatter.
 */
object WakeWordDetector {

    sealed interface WakeMatch {
        data object WakeOnly : WakeMatch
        data class WakeWithCommand(val command: String) : WakeMatch
        data object NoMatch : WakeMatch
    }

    private val MULTI_WORD_PREFIXES = listOf(
        "hey sunmix",
        "hello sunmix",
        "hi sunmix",
        "hii sunmix",
        "wake up sunmix",
        "okay sunmix",
        "ok sunmix",
        "hey sun mix",
        "hello sun mix",
        "hi sun mix",
        "wake up sun mix",
        "okay sun mix",
        "ok sun mix",
        "ok sanmiks",
        "okay sanmiks",
        "hey sanmiks",
        "hello sanmiks",
        "wake up sanmiks",
        "he sanmiks",
        "he snmiks",
        "he sunmix",
        "ok snmiks",
        "hlo sunmix",
        "hlo snmiks",
        "sun mix",
    )

    private val STRICT_BRAND_TOKENS = setOf(
        "sunmix",
        "sunmiks",
        "sanmiks",
        "snmiks",
        "sonmix",
        "sunmax",
        "samix",
        "sunmics",
        "सनमिक्स",
        "सनमक्स",
        "सनमिकस",
    )

    private val GREETING_ONLY_TOKENS = setOf(
        "hello", "hlo", "helo", "hii", "hi", "hey", "hy", "he",
        "हेलो", "हाय", "हे", "wake", "up", "okay", "ok", "please", "ji",
    )

    /**
     * Checks whether a spoken transcript activates SUNMIX AI during a user-enabled
     * listening session.
     *
     * - Requires the explicit SUNMIX wake word (or a known phonetic/Devanagari variant).
     * - Rejects standalone greetings ("Hi", "Hey", "Hello", "Hii", "हेलो", "हाय", "हे")
     *   and unrelated background chatter.
     * - Supports embedded brand mentions inside longer commands
     *   (e.g., "WhatsApp open karo Sunmix", "SUNMIX, YouTube par Kesariya bajao").
     */
    fun detect(rawTranscript: String): WakeMatch {
        val trimmed = rawTranscript.trim()
        if (trimmed.isBlank()) return WakeMatch.NoMatch

        val normalized = AppAndContactResolver.normalizeText(trimmed)
        if (normalized.isBlank()) return WakeMatch.NoMatch

        val rawWords = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
        val normWords = rawWords.map { AppAndContactResolver.normalizeText(it) }

        // 1. Check multi-word wake phrase prefixes first (longest match wins)
        for (prefix in MULTI_WORD_PREFIXES.sortedByDescending { it.length }) {
            val prefixTokens = prefix.split(" ")
            if (normWords.size >= prefixTokens.size &&
                normWords.subList(0, prefixTokens.size) == prefixTokens
            ) {
                val remainder = cleanRemainder(rawWords.subList(prefixTokens.size, rawWords.size))
                return if (remainder.isBlank()) WakeMatch.WakeOnly else WakeMatch.WakeWithCommand(remainder)
            }
        }

        // 2. Check leading single STRICT brand token ("Sunmix ...", "सनमिक्स ...")
        val firstNorm = normWords.firstOrNull().orEmpty()
        val firstRaw = rawWords.firstOrNull()?.trimEnd(',', '.', '!', '?', '।', ':', '-').orEmpty().lowercase()
        if (firstNorm in STRICT_BRAND_TOKENS || firstRaw in STRICT_BRAND_TOKENS) {
            val remainder = cleanRemainder(rawWords.subList(1, rawWords.size))
            return if (remainder.isBlank()) WakeMatch.WakeOnly else WakeMatch.WakeWithCommand(remainder)
        }

        // 3. Recognize "SUNMIX" anywhere inside a longer command (e.g., "WhatsApp open karo Sunmix")
        val brandIdx = normWords.indexOfFirst { tok ->
            tok in STRICT_BRAND_TOKENS ||
                (tok.length >= 5 && AppAndContactResolver.similarity(tok, "sunmix") >= 0.80)
        }
        if (brandIdx >= 0) {
            val dropEnd = brandIdx + 1
            val dropStart = if (brandIdx > 0 && normWords[brandIdx - 1] in GREETING_ONLY_TOKENS) {
                if (brandIdx > 1 && normWords[brandIdx - 2] == "wake" && normWords[brandIdx - 1] == "up") {
                    brandIdx - 2
                } else {
                    brandIdx - 1
                }
            } else {
                brandIdx
            }
            val remainingWords = rawWords.filterIndexed { index, _ -> index < dropStart || index >= dropEnd }
            val remainder = cleanRemainder(remainingWords)
            return if (remainder.isBlank()) WakeMatch.WakeOnly else WakeMatch.WakeWithCommand(remainder)
        }

        // 4. Split "sun mix" anywhere inside the utterance
        for (i in 0 until normWords.size - 1) {
            if (normWords[i] == "sun" && normWords[i + 1] == "mix") {
                val dropStart = if (i > 0 && normWords[i - 1] in GREETING_ONLY_TOKENS) {
                    if (i > 1 && normWords[i - 2] == "wake" && normWords[i - 1] == "up") i - 2 else i - 1
                } else {
                    i
                }
                val remainingWords = rawWords.filterIndexed { index, _ -> index < dropStart || index > i + 1 }
                val remainder = cleanRemainder(remainingWords)
                return if (remainder.isBlank()) WakeMatch.WakeOnly else WakeMatch.WakeWithCommand(remainder)
            }
        }

        return WakeMatch.NoMatch
    }

    private fun cleanRemainder(words: List<String>): String {
        val cleaned = words
            .joinToString(" ")
            .trim()
            .trimStart(',', '.', '!', '?', '—', '-', ':', '।')
            .trimEnd(',', '.', '!', '?', '—', '-', ':', '।')
            .trim()
        return if (
            cleaned.equals("sunmix", ignoreCase = true) ||
            cleaned.equals("please", ignoreCase = true) ||
            cleaned.equals("जी", ignoreCase = true) ||
            cleaned.equals("ji", ignoreCase = true)
        ) {
            ""
        } else {
            cleaned
        }
    }
}
