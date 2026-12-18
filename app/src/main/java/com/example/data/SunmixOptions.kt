package com.example.data

object SunmixOptions {
    val providers: List<String> = listOf(
        "Google Gemini",
        "OpenAI",
        "Anthropic Claude",
        "OpenRouter",
        "Groq",
        "Mistral",
        "Custom Base URL",
    )

    val voices: List<String> = listOf(
        "Aarav (Warm)",
        "Diya (Calm)",
        "Kabir (Energetic)",
        "Meera (Soft)",
        "Rohan (Deep)",
    )

    val emotions: List<String> = listOf(
        "Adaptive",
        "Natural",
        "Warm",
        "Friendly",
        "Playful",
        "Professional",
        "Calm",
        "Direct",
    )

    const val DEFAULT_VOICE = "Diya (Calm)"
    const val DEFAULT_CONVERSATION_STYLE = "Adaptive"

    fun normalizeConversationStyle(raw: String?): String = when (raw?.trim()) {
        "Adaptive", "Natural", "Warm", "Friendly", "Playful", "Professional", "Calm", "Direct" -> raw.trim()
        "Neutral" -> "Natural"
        "Pyaar se (Warm)" -> "Warm"
        "Hasi-Muskan", "Jalan (Tease)" -> "Playful"
        "Gussa (Firm)" -> "Direct"
        else -> DEFAULT_CONVERSATION_STYLE
    }

    const val DEFAULT_MEMORY_SEED = "Creator: Vishal Sahani • App: SUNMIX AI"

    fun emotionDirective(emotion: String): String = when (normalizeConversationStyle(emotion)) {
        "Natural" -> "Speak naturally, clearly, and effortlessly like a thoughtful human assistant."
        "Warm" -> "Speak warmly, gently, and supportively with genuine care and calm phrasing."
        "Friendly" -> "Speak in an approachable, upbeat, and helpful conversational tone."
        "Playful" -> "Keep the tone lightly witty and engaging while staying respectful and genuinely useful."
        "Professional" -> "Speak with polished, articulate, well-structured, and courteous clarity."
        "Calm" -> "Speak softly, steadily, and soothingly at a relaxed, reassuring pace."
        "Direct" -> "Be crisp, clear, and to the point with confident, concise answers."
        else -> "Adapt your tone naturally to the user's mood, language, and context—never exaggerate emotions."
    }

    fun providerDefaultBaseUrl(provider: String): String = when (provider) {
        "OpenAI" -> "https://api.openai.com/v1"
        "Anthropic Claude" -> "https://api.anthropic.com/v1"
        "OpenRouter" -> "https://openrouter.ai/api/v1"
        "Groq" -> "https://api.groq.com/openai/v1"
        "Mistral" -> "https://api.mistral.ai/v1"
        else -> ""
    }

    fun providerDefaultModel(provider: String): String = when (provider) {
        "OpenAI" -> "gpt-4o-mini"
        "Anthropic Claude" -> "claude-3-5-sonnet-latest"
        "OpenRouter" -> "openai/gpt-4o-mini"
        "Groq" -> "llama-3.3-70b-versatile"
        "Mistral" -> "mistral-small-latest"
        else -> "gpt-4o-mini"
    }

    fun shortProviderChip(provider: String, isCustomConnected: Boolean): String = when {
        !isCustomConnected && provider == "Google Gemini" -> "Ready"
        provider == "Google Gemini" -> "Gemini"
        provider == "Anthropic Claude" -> "Claude"
        provider == "Custom Base URL" -> "Custom"
        else -> provider
    }
}

enum class SunmixTab(val label: String) {
    HOME("Home"),
    TOOLS("Tools"),
    CHAT("Chat"),
    SETTINGS("Settings"),
}

enum class StudioAction(
    val title: String,
    val subtitle: String,
    val promptHint: String,
) {
    GENERATE_IMAGE(
        title = "Generate Image",
        subtitle = "Creator Studio",
        promptHint = "Describe the image you want to create...",
    ),
    BUILD_WEBSITE(
        title = "Build Website",
        subtitle = "Business Studio",
        promptHint = "Describe your website idea, sections, and style...",
    ),
    CREATE_VIDEO(
        title = "Create Video",
        subtitle = "Motion & Scenes",
        promptHint = "Describe your video concept, shots, and mood...",
    ),
    SOLVE_QUESTION(
        title = "Solve Question",
        subtitle = "Learning Studio",
        promptHint = "Type a math, science, or study question...",
    ),
}

enum class ToolModule(
    val title: String,
    val subtitle: String,
    val actionHint: String,
) {
    CALL_CONTROL(
        title = "Call Control",
        subtitle = "Dial & manage calls",
        actionHint = "Enter phone number or contact name to dial",
    ),
    WA_SMS_REPLY(
        title = "WA / SMS Reply",
        subtitle = "Smart quick replies",
        actionHint = "Enter message context to draft & send",
    ),
    YOUTUBE_PLAY(
        title = "YouTube Play",
        subtitle = "Search & play instantly",
        actionHint = "Enter video, song, or channel to play",
    ),
    SCREEN_SHARE_FIX(
        title = "Screen Share Fix",
        subtitle = "Diagnose & optimize",
        actionHint = "Describe your display or screen share issue",
    ),
    SUMMARIZER(
        title = "Summarizer",
        subtitle = "Instant key takeaways",
        actionHint = "Paste long text or notes to summarize",
    ),
    CODE_FIXER(
        title = "Code Fixer",
        subtitle = "Debug & refactor code",
        actionHint = "Paste code or describe the bug to fix",
    ),
}
