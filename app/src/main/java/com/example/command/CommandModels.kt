package com.example.command

import com.example.data.SunmixTab

enum class IntentAction {
    OPEN_APP,
    MEDIA_PLAY,
    MEDIA_SEARCH,
    MEDIA_CONTROL,
    SEND_MESSAGE,
    CALL_CONTACT,
    SET_ALARM,
    SET_TIMER,
    ADJUST_VOLUME,
    ADJUST_BRIGHTNESS,
    OPEN_SETTINGS,
    WEB_SEARCH,
    OPEN_URL,
    OPEN_CAMERA,
    NAVIGATE_MAPS,
    APP_ACTION,
    NAVIGATE_TAB,
    CLARIFY,
    CHAT,
}

enum class MediaControlType {
    PLAY,
    PAUSE,
    RESUME,
    NEXT,
    PREVIOUS,
    STOP,
}

enum class AdjustDirection {
    UP,
    DOWN,
    SET,
    MUTE,
    UNMUTE,
    MAX,
    AUTO,
}

enum class AudioStreamTarget {
    MEDIA,
    RING,
    ALARM,
    CALL,
}

enum class SettingTarget {
    GENERAL,
    WIFI,
    BLUETOOTH,
    DISPLAY,
    SOUND,
    APPS,
    LOCATION,
    BATTERY,
    AIRPLANE,
    HOTSPOT,
    NOTIFICATION,
    DATE,
    SECURITY,
    ACCESSIBILITY,
    DARK_MODE,
}

enum class CameraMode {
    PHOTO,
    VIDEO,
    SELFIE,
}

enum class CommandSource {
    VOICE,
    TYPED_HOME,
}

data class InstalledAppInfo(
    val label: String,
    val packageName: String,
    val activityName: String,
)

data class ContactMatch(
    val displayName: String,
    val phoneNumber: String,
)

data class ParsedCommand(
    val action: IntentAction,
    val rawText: String,
    val appQuery: String? = null,
    val query: String? = null,
    val mediaType: String? = null,
    val mediaControl: MediaControlType? = null,
    val contactQuery: String? = null,
    val phoneNumber: String? = null,
    val messageBody: String? = null,
    val hour: Int? = null,
    val minute: Int? = null,
    val durationSeconds: Int? = null,
    val label: String? = null,
    val adjustDirection: AdjustDirection? = null,
    val levelPercent: Int? = null,
    val streamTarget: AudioStreamTarget = AudioStreamTarget.MEDIA,
    val settingTarget: SettingTarget? = null,
    val url: String? = null,
    val cameraMode: CameraMode? = null,
    val actionDescription: String? = null,
    val targetTab: SunmixTab? = null,
    val clarificationQuestion: String? = null,
    val spokenResponse: String? = null,
    val confidence: Float = 0.0f,
    val parserSource: String = "structural",
)

sealed interface ConfirmableAction {
    val title: String
    val message: String
    val confirmLabel: String

    data class PlaceCall(
        val displayName: String,
        val phoneNumber: String,
        override val title: String = "Confirm Call",
        override val message: String = "Open dialer to call $displayName ($phoneNumber)?",
        override val confirmLabel: String = "Call",
    ) : ConfirmableAction

    data class SendMessage(
        val recipientLabel: String,
        val phoneNumber: String?,
        val body: String,
        val targetPackage: String?,
        val targetAppLabel: String,
        val isSms: Boolean,
        override val title: String = "Confirm Message",
        override val message: String = "Send via $targetAppLabel to $recipientLabel:\n\"$body\"",
        override val confirmLabel: String = "Send",
    ) : ConfirmableAction
}

sealed interface ExecutionResult {
    data class Executed(
        val spokenConfirmation: String,
        val statusNote: String,
    ) : ExecutionResult

    data class NeedsConfirmation(
        val action: ConfirmableAction,
        val spokenPrompt: String,
    ) : ExecutionResult

    data class NeedsClarification(
        val question: String,
    ) : ExecutionResult

    data class PermissionRequired(
        val permission: String,
        val rationale: String,
        val pendingCommand: ParsedCommand,
    ) : ExecutionResult

    data class Failed(
        val spokenError: String,
        val technicalReason: String,
    ) : ExecutionResult
}
