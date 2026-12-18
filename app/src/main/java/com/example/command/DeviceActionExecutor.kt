package com.example.command

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import com.example.data.SunmixTab
import com.example.service.SunmixNotificationReplyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val TAG = "SunmixExecutor"

/**
 * Executes real Android intents and system controls with pre-flight resolution checks
 * and post-action verification. Never silently launches an unrelated application and
 * never claims success when an action failed or could not be resolved.
 */
class DeviceActionExecutor(
    private val context: Context,
    private val resolver: AppAndContactResolver,
    private val httpClient: OkHttpClient = sharedHttpClient,
) {
    private val pm = context.packageManager
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /**
     * Async execution entry point supporting fast YouTube videoId resolution for true auto-play
     * without blocking the main thread.
     */
    suspend fun executeAsync(command: ParsedCommand): ExecutionResult {
        if (command.action == IntentAction.MEDIA_PLAY) {
            val query = command.query.orEmpty().trim()
            val targetApp = resolveOptionalApp(command.appQuery)
            val isYouTube = targetApp?.packageName?.contains("youtube", ignoreCase = true) == true ||
                command.appQuery.equals("youtube", ignoreCase = true)
            if (isYouTube && query.isNotBlank() && targetApp != null) {
                val videoId = fetchFirstYouTubeVideoId(query)
                if (videoId != null) {
                    val watchIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/watch?v=$videoId"),
                    ).apply {
                        setPackage(targetApp.packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (watchIntent.resolveActivity(pm) != null) {
                        return launchVerified(
                            intent = watchIntent,
                            successSpoken = "Opening $query on ${targetApp.label} to play.",
                            statusNote = "Playing $query on ${targetApp.label}",
                            failureSpoken = "Couldn't open that video on ${targetApp.label}.",
                        )
                    }
                }
            }
        }
        return execute(command)
    }

    private suspend fun fetchFirstYouTubeVideoId(query: String): String? = withContext(Dispatchers.IO) {
        val url = "https://www.youtube.com/results?search_query=${Uri.encode(query)}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Mobile Safari/537.36")
            .header("Accept-Language", "en-IN,hi;q=0.9,en;q=0.8")
            .get()
            .build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "YouTube lookup HTTP ${resp.code}")
                    return@withContext null
                }
                val body = resp.body?.string().orEmpty()
                val id = extractBestYouTubeVideoId(body, query)
                Log.i(TAG, "YouTube videoId lookup for '$query' -> $id")
                id
            }
        }.onFailure { e ->
            Log.w(TAG, "YouTube videoId lookup failed (falling back to intent): ${e.localizedMessage}")
        }.getOrNull()
    }

    fun execute(command: ParsedCommand): ExecutionResult {
        Log.i(
            TAG,
            "Executing action=${command.action} app=${command.appQuery} query=${command.query} contact=${command.contactQuery} src=${command.parserSource}",
        )
        return when (command.action) {
            IntentAction.OPEN_APP -> openApp(command.appQuery.orEmpty())
            IntentAction.MEDIA_PLAY -> playMedia(command.query.orEmpty(), command.appQuery, command.mediaType)
            IntentAction.MEDIA_SEARCH -> searchMedia(command.query.orEmpty(), command.appQuery)
            IntentAction.MEDIA_CONTROL -> controlMedia(command.mediaControl)
            IntentAction.SEND_MESSAGE -> prepareMessage(command)
            IntentAction.CALL_CONTACT -> prepareCall(command)
            IntentAction.SET_ALARM -> setAlarm(command)
            IntentAction.SET_TIMER -> setTimer(command)
            IntentAction.ADJUST_VOLUME -> adjustVolume(command)
            IntentAction.ADJUST_BRIGHTNESS -> adjustBrightness(command)
            IntentAction.OPEN_SETTINGS -> openSettings(command.settingTarget ?: SettingTarget.GENERAL)
            IntentAction.WEB_SEARCH -> webSearch(command.query.orEmpty())
            IntentAction.OPEN_URL -> openUrl(command.url.orEmpty())
            IntentAction.OPEN_CAMERA -> openCamera(command.cameraMode ?: CameraMode.PHOTO)
            IntentAction.NAVIGATE_MAPS -> navigateMaps(command.query.orEmpty())
            IntentAction.APP_ACTION -> runAppAction(command)
            IntentAction.NAVIGATE_TAB -> {
                val tab = command.targetTab ?: SunmixTab.HOME
                ExecutionResult.Executed(
                    spokenConfirmation = "Opening ${tab.label}.",
                    statusNote = "Switched to ${tab.label}",
                )
            }
            IntentAction.CLARIFY -> ExecutionResult.NeedsClarification(
                command.clarificationQuestion ?: "Could you repeat that with a bit more detail?"
            )
            IntentAction.CHAT -> ExecutionResult.Failed(
                spokenError = "",
                technicalReason = "Not a device command",
            )
        }
    }

    fun executeConfirmedAction(action: ConfirmableAction): ExecutionResult {
        return when (action) {
            is ConfirmableAction.PlaceCall -> {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(action.phoneNumber)}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                launchVerified(
                    intent = intent,
                    successSpoken = "Opening dialer for ${action.displayName}.",
                    statusNote = "Dialer opened for ${action.displayName}",
                    failureSpoken = "No phone dialer app is available on this device.",
                )
            }
            is ConfirmableAction.SendMessage -> {
                if (action.isSms || action.targetPackage == null) {
                    val uri = Uri.parse("smsto:${action.phoneNumber.orEmpty()}")
                    val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
                        putExtra("sms_body", action.body)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    launchVerified(
                        intent = intent,
                        successSpoken = "Opening SMS draft for ${action.recipientLabel}.",
                        statusNote = "SMS draft opened for ${action.recipientLabel}",
                        failureSpoken = "No SMS messaging app is available on this device.",
                    )
                } else {
                    val isWhatsAppPkg = action.targetPackage.contains("whatsapp", ignoreCase = true)
                    if (isWhatsAppPkg && SunmixNotificationReplyService.isAccessEnabled(context)) {
                        when (
                            val replyResult = SunmixNotificationReplyService.replyToSender(
                                context = context,
                                senderQuery = action.recipientLabel,
                                messageBody = action.body,
                            )
                        ) {
                            is SunmixNotificationReplyService.ReplyResult.Sent -> {
                                return ExecutionResult.Executed(
                                    spokenConfirmation = "Message bhej diya.",
                                    statusNote = "WhatsApp reply sent to ${replyResult.senderName} via notification reply",
                                )
                            }
                            is SunmixNotificationReplyService.ReplyResult.Failed -> {
                                Log.w(TAG, "Notification reply failed: ${replyResult.reason}")
                            }
                            SunmixNotificationReplyService.ReplyResult.NoMatchingNotification,
                            SunmixNotificationReplyService.ReplyResult.NotEnabled -> Unit
                        }
                    }

                    val rawDigits = action.phoneNumber.orEmpty().filter { it.isDigit() }
                    val digits = if (rawDigits.length == 10 && !action.phoneNumber.orEmpty().startsWith("+")) {
                        "91$rawDigits"
                    } else {
                        rawDigits
                    }
                    val directChatIntent = if (digits.length >= 7) {
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=${Uri.encode(action.body)}"),
                        ).apply {
                            setPackage(action.targetPackage)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    } else null

                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, action.body)
                        setPackage(action.targetPackage)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }

                    val chosen = when {
                        directChatIntent != null && directChatIntent.resolveActivity(pm) != null -> directChatIntent
                        shareIntent.resolveActivity(pm) != null -> shareIntent
                        else -> null
                    }
                    if (chosen == null) {
                        return ExecutionResult.Failed(
                            spokenError = "${action.targetAppLabel} doesn't support preparing this message directly from here.",
                            technicalReason = "No matching send intent resolved for ${action.targetPackage}",
                        )
                    }
                    launchVerified(
                        intent = chosen,
                        successSpoken = "Opened ${action.targetAppLabel} with \"${action.body}\" ready for ${action.recipientLabel}. Tap Send in ${action.targetAppLabel} to finish.",
                        statusNote = "Opened ${action.targetAppLabel} for ${action.recipientLabel} — tap Send to finish",
                        failureSpoken = "Could not open ${action.targetAppLabel} to prepare the message.",
                    )
                }
            }
        }
    }

    private fun openApp(appQuery: String): ExecutionResult {
        if (appQuery.isBlank()) {
            return ExecutionResult.NeedsClarification("Which app would you like me to open?")
        }
        val apps = resolver.getInstalledApps()
        return when (val match = resolver.findBestApp(appQuery, apps)) {
            is AppAndContactResolver.AppMatchResult.Unique -> {
                val launchIntent = pm.getLaunchIntentForPackage(match.app.packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                } ?: if (match.app.activityName.isNotBlank()) {
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        setClassName(match.app.packageName, match.app.activityName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    }
                } else {
                    null
                }
                if (launchIntent == null) {
                    ExecutionResult.Failed(
                        spokenError = "I found ${match.app.label}, but it cannot be launched directly.",
                        technicalReason = "getLaunchIntentForPackage returned null for ${match.app.packageName}",
                    )
                } else {
                    launchVerified(
                        intent = launchIntent,
                        successSpoken = "Opening ${match.app.label}.",
                        statusNote = "Opened ${match.app.label}",
                        failureSpoken = "I couldn't open ${match.app.label}.",
                    )
                }
            }
            is AppAndContactResolver.AppMatchResult.Ambiguous -> {
                val names = match.candidates.joinToString(", ") { it.label }
                ExecutionResult.NeedsClarification("I found multiple matching apps: $names. Which one should I open?")
            }
            AppAndContactResolver.AppMatchResult.NotFound -> {
                ExecutionResult.Failed(
                    spokenError = "I couldn't find $appQuery installed on this device.",
                    technicalReason = "No installed launchable app matched '$appQuery' across ${apps.size} apps",
                )
            }
        }
    }

    private fun playMedia(query: String, appQuery: String?, mediaType: String?): ExecutionResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return if (!appQuery.isNullOrBlank()) openApp(appQuery)
            else ExecutionResult.NeedsClarification("Which song or video would you like me to play?")
        }

        val targetApp = resolveOptionalApp(appQuery)
        if (appQuery != null && targetApp == null) {
            return ExecutionResult.Failed(
                spokenError = "I couldn't find $appQuery installed on this device.",
                technicalReason = "Requested media app '$appQuery' not installed",
            )
        }

        val pkg = targetApp?.packageName
        val appLabel = targetApp?.label

        // 1. Official Android media play intent (asks the target app to search & start playing)
        val playFromSearch = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(SearchManager.QUERY, cleanQuery)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, if (mediaType == "song") "vnd.android.cursor.item/audio" else "vnd.android.cursor.item/*")
            if (mediaType == "song") putExtra(MediaStore.EXTRA_MEDIA_TITLE, cleanQuery)
            if (pkg != null) setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        // 2. Scoped in-app search intent (never leaks to an unrelated app when pkg is specified)
        val scopedSearch = if (pkg != null) {
            Intent(Intent.ACTION_SEARCH).apply {
                putExtra(SearchManager.QUERY, cleanQuery)
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else null

        // 3. YouTube web-URI intent scoped to matching app if that app handles YouTube links
        val videoUriIntent = if (pkg != null) {
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(cleanQuery)}"),
            ).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else null

        val chosen = when {
            playFromSearch.resolveActivity(pm) != null ->
                playFromSearch to "Requested ${appLabel ?: "media app"} to play $cleanQuery."
            scopedSearch != null && scopedSearch.resolveActivity(pm) != null ->
                scopedSearch to "Auto-play isn't available directly, so I opened search results for $cleanQuery on $appLabel."
            videoUriIntent != null && videoUriIntent.resolveActivity(pm) != null ->
                videoUriIntent to "Auto-play isn't available directly, so I opened $appLabel search results for $cleanQuery."
            else -> null
        }

        if (chosen != null) {
            return launchVerified(
                intent = chosen.first,
                successSpoken = chosen.second,
                statusNote = chosen.second,
                failureSpoken = "Couldn't play $cleanQuery${appLabel?.let { " on $it" }.orEmpty()}.",
            )
        }

        // If user asked for a specific app that doesn't accept play/search intents, launch that app
        // and clearly tell the user why auto-play couldn't be triggered.
        if (targetApp != null) {
            val launch = pm.getLaunchIntentForPackage(targetApp.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch != null) {
                return launchVerified(
                    intent = launch,
                    successSpoken = "Opening ${targetApp.label}. Auto-play isn't supported directly by that app, so please search for $cleanQuery.",
                    statusNote = "Opened ${targetApp.label} for $cleanQuery",
                    failureSpoken = "Couldn't open ${targetApp.label}.",
                )
            }
        }

        return ExecutionResult.Failed(
            spokenError = "No installed app can play $cleanQuery right now.",
            technicalReason = "No activity resolved MEDIA_PLAY_FROM_SEARCH for '$cleanQuery' (app=$appQuery)",
        )
    }

    private fun searchMedia(query: String, appQuery: String?): ExecutionResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return if (!appQuery.isNullOrBlank()) openApp(appQuery)
            else ExecutionResult.NeedsClarification("What would you like me to search for?")
        }
        val targetApp = resolveOptionalApp(appQuery)
        if (appQuery != null && targetApp == null) {
            return ExecutionResult.Failed(
                spokenError = "I couldn't find $appQuery installed on this device.",
                technicalReason = "Requested search app '$appQuery' not installed",
            )
        }
        val pkg = targetApp?.packageName
        if (pkg != null) {
            val scopedSearch = Intent(Intent.ACTION_SEARCH).apply {
                putExtra(SearchManager.QUERY, cleanQuery)
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val scopedUri = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(cleanQuery)}"),
            ).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chosen = when {
                scopedSearch.resolveActivity(pm) != null -> scopedSearch
                scopedUri.resolveActivity(pm) != null -> scopedUri
                else -> null
            }
            if (chosen != null) {
                return launchVerified(
                    intent = chosen,
                    successSpoken = "Searching $cleanQuery on ${targetApp.label}.",
                    statusNote = "Searching $cleanQuery on ${targetApp.label}",
                    failureSpoken = "Couldn't search on ${targetApp.label}.",
                )
            }
            return ExecutionResult.Failed(
                spokenError = "${targetApp.label} doesn't support external search queries.",
                technicalReason = "No ACTION_SEARCH/VIEW handler inside $pkg",
            )
        }
        return webSearch(cleanQuery)
    }

    private fun controlMedia(control: MediaControlType?): ExecutionResult {
        val am = audioManager ?: return ExecutionResult.Failed(
            spokenError = "Audio controls are unavailable on this device.",
            technicalReason = "AudioManager service is null",
        )
        val keyCode = when (control) {
            MediaControlType.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaControlType.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaControlType.RESUME -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaControlType.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaControlType.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            MediaControlType.STOP -> KeyEvent.KEYCODE_MEDIA_STOP
            null -> return ExecutionResult.NeedsClarification("Do you want to pause, play, skip, or go back?")
        }
        return runCatching {
            val now = System.currentTimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            val label = when (control) {
                MediaControlType.PLAY, MediaControlType.RESUME -> "Playing media."
                MediaControlType.PAUSE -> "Paused media."
                MediaControlType.NEXT -> "Skipped to next track."
                MediaControlType.PREVIOUS -> "Going back to previous track."
                MediaControlType.STOP -> "Stopped media."
            }
            ExecutionResult.Executed(spokenConfirmation = label, statusNote = label)
        }.getOrElse { e ->
            Log.e(TAG, "dispatchMediaKeyEvent failed", e)
            ExecutionResult.Failed(
                spokenError = "I couldn't control media playback right now.",
                technicalReason = e.localizedMessage ?: "Media key dispatch error",
            )
        }
    }

    private fun prepareCall(command: ParsedCommand): ExecutionResult {
        val rawNumber = command.phoneNumber?.filter { it.isDigit() || it == '+' }.orEmpty()
        if (rawNumber.length >= 3) {
            return ExecutionResult.NeedsConfirmation(
                action = ConfirmableAction.PlaceCall(
                    displayName = command.contactQuery ?: rawNumber,
                    phoneNumber = rawNumber,
                ),
                spokenPrompt = "Should I open the dialer to call ${command.contactQuery ?: rawNumber}?",
            )
        }
        val name = command.contactQuery?.trim().orEmpty()
        if (name.isBlank()) {
            return ExecutionResult.NeedsClarification("Whom would you like me to call?")
        }
        if (!resolver.hasContactsPermission()) {
            return ExecutionResult.PermissionRequired(
                permission = Manifest.permission.READ_CONTACTS,
                rationale = "Contacts permission is needed to find $name.",
                pendingCommand = command,
            )
        }
        val matches = resolver.searchContacts(name)
        return when {
            matches.isEmpty() -> ExecutionResult.Failed(
                spokenError = "I couldn't find $name in your contacts.",
                technicalReason = "ContactsContract returned 0 matches for '$name'",
            )
            matches.size > 1 && matches.map { it.displayName.lowercase(Locale.ROOT) }.distinct().size > 1 -> {
                val names = matches.take(3).joinToString(", ") { it.displayName }
                ExecutionResult.NeedsClarification("I found multiple contacts: $names. Which one should I call?")
            }
            else -> {
                val best = matches.first()
                ExecutionResult.NeedsConfirmation(
                    action = ConfirmableAction.PlaceCall(best.displayName, best.phoneNumber),
                    spokenPrompt = "Should I open the dialer to call ${best.displayName}?",
                )
            }
        }
    }

    private fun prepareMessage(command: ParsedCommand): ExecutionResult {
        val body = command.messageBody?.trim().orEmpty()
        if (body.isBlank()) {
            val who = command.contactQuery?.takeIf { it.isNotBlank() }
            return ExecutionResult.NeedsClarification(
                if (who != null) "What message would you like to send to $who?"
                else "Whom should I message, and what should I send?",
            )
        }

        val appQuery = command.appQuery?.trim()
        val isExplicitSms = appQuery.equals("sms", ignoreCase = true) ||
            appQuery.equals("messages", ignoreCase = true) ||
            appQuery.equals("text", ignoreCase = true)

        val targetApp = if (!isExplicitSms && !appQuery.isNullOrBlank()) {
            val match = resolver.findBestApp(appQuery)
            when (match) {
                is AppAndContactResolver.AppMatchResult.Unique -> match.app
                is AppAndContactResolver.AppMatchResult.Ambiguous -> {
                    val names = match.candidates.joinToString(", ") { it.label }
                    return ExecutionResult.NeedsClarification("Multiple messaging apps matched: $names. Which one should I use?")
                }
                AppAndContactResolver.AppMatchResult.NotFound -> {
                    return ExecutionResult.Failed(
                        spokenError = "$appQuery is not installed on this device, so I didn't send it through SMS instead.",
                        technicalReason = "Requested messaging app '$appQuery' not installed",
                    )
                }
            }
        } else null

        val rawNumber = command.phoneNumber?.filter { it.isDigit() || it == '+' }.orEmpty()
        val contactName = command.contactQuery?.trim().orEmpty()

        var resolvedNumber: String? = rawNumber.takeIf { it.length >= 3 }
        var recipientLabel = contactName.ifBlank { rawNumber }

        if (resolvedNumber == null && contactName.isNotBlank()) {
            if (!resolver.hasContactsPermission()) {
                return ExecutionResult.PermissionRequired(
                    permission = Manifest.permission.READ_CONTACTS,
                    rationale = "Contacts permission is needed to find $contactName.",
                    pendingCommand = command,
                )
            }
            val matches = resolver.searchContacts(contactName)
            if (matches.isEmpty()) {
                return ExecutionResult.Failed(
                    spokenError = "I couldn't find $contactName in your contacts.",
                    technicalReason = "ContactsContract returned 0 matches for '$contactName'",
                )
            }
            if (matches.size > 1 && matches.map { it.displayName.lowercase(Locale.ROOT) }.distinct().size > 1) {
                val names = matches.take(3).joinToString(", ") { it.displayName }
                return ExecutionResult.NeedsClarification("I found multiple contacts: $names. Which one should I message?")
            }
            resolvedNumber = matches.first().phoneNumber
            recipientLabel = matches.first().displayName
        }

        if (recipientLabel.isBlank()) {
            return ExecutionResult.NeedsClarification("Whom should I send that message to?")
        }

        val appLabel = targetApp?.label ?: "SMS"
        val isWhatsApp = targetApp?.packageName?.contains("whatsapp", ignoreCase = true) == true ||
            appLabel.equals("WhatsApp", ignoreCase = true)
        val prompt = if (isWhatsApp) {
            "Should I open $appLabel with \"$body\" prepared for $recipientLabel? You'll tap Send in $appLabel to finish."
        } else {
            "Should I open $appLabel with \"$body\" drafted for $recipientLabel?"
        }
        return ExecutionResult.NeedsConfirmation(
            action = ConfirmableAction.SendMessage(
                recipientLabel = recipientLabel,
                phoneNumber = resolvedNumber,
                body = body,
                targetPackage = targetApp?.packageName,
                targetAppLabel = appLabel,
                isSms = targetApp == null,
            ),
            spokenPrompt = prompt,
        )
    }

    private fun setAlarm(command: ParsedCommand): ExecutionResult {
        val hour = command.hour
        val minute = command.minute ?: 0
        if (hour == null || hour !in 0..23 || minute !in 0..59) {
            return ExecutionResult.NeedsClarification("What time should I set the alarm for?")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, command.label ?: "SUNMIX Alarm")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val formattedTime = String.format(Locale.ROOT, "%02d:%02d", hour, minute)
        return launchVerified(
            intent = intent,
            successSpoken = "Opening alarm setup for $formattedTime.",
            statusNote = "Alarm set for $formattedTime",
            failureSpoken = "No clock app is available to set an alarm.",
        )
    }

    private fun setTimer(command: ParsedCommand): ExecutionResult {
        val seconds = command.durationSeconds
        if (seconds == null || seconds <= 0) {
            return ExecutionResult.NeedsClarification("How long should the timer run?")
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, command.label ?: "SUNMIX Timer")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val friendly = when {
            seconds >= 3600 -> "${seconds / 3600} hour${if (seconds / 3600 > 1) "s" else ""}"
            seconds >= 60 -> "${seconds / 60} minute${if (seconds / 60 > 1) "s" else ""}"
            else -> "$seconds second${if (seconds > 1) "s" else ""}"
        }
        return launchVerified(
            intent = intent,
            successSpoken = "Starting a timer for $friendly.",
            statusNote = "Timer set for $friendly",
            failureSpoken = "No clock app is available to set a timer.",
        )
    }

    private fun adjustVolume(command: ParsedCommand): ExecutionResult {
        val am = audioManager ?: return ExecutionResult.Failed(
            spokenError = "Volume controls are unavailable on this device.",
            technicalReason = "AudioManager is null",
        )
        val stream = when (command.streamTarget) {
            AudioStreamTarget.MEDIA -> AudioManager.STREAM_MUSIC
            AudioStreamTarget.RING -> AudioManager.STREAM_RING
            AudioStreamTarget.ALARM -> AudioManager.STREAM_ALARM
            AudioStreamTarget.CALL -> AudioManager.STREAM_VOICE_CALL
        }
        val streamName = command.streamTarget.name.lowercase(Locale.ROOT)
        return try {
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val before = am.getStreamVolume(stream)
            when (command.adjustDirection) {
                AdjustDirection.UP -> {
                    val step = (max / 5).coerceAtLeast(1)
                    am.setStreamVolume(stream, (before + step).coerceAtMost(max), AudioManager.FLAG_SHOW_UI)
                }
                AdjustDirection.DOWN -> {
                    val step = (max / 5).coerceAtLeast(1)
                    am.setStreamVolume(stream, (before - step).coerceAtLeast(0), AudioManager.FLAG_SHOW_UI)
                }
                AdjustDirection.MAX -> am.setStreamVolume(stream, max, AudioManager.FLAG_SHOW_UI)
                AdjustDirection.MUTE -> am.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
                AdjustDirection.UNMUTE -> {
                    val target = if (before == 0) (max / 2).coerceAtLeast(1) else before
                    am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                }
                AdjustDirection.SET -> {
                    val pct = (command.levelPercent ?: 50).coerceIn(0, 100)
                    val target = ((pct / 100.0) * max).toInt().coerceIn(0, max)
                    am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                }
                else -> return ExecutionResult.NeedsClarification("Should I turn the volume up, down, or to a specific percentage?")
            }
            val after = am.getStreamVolume(stream)
            val pctAfter = ((after * 100.0) / max).toInt()
            ExecutionResult.Executed(
                spokenConfirmation = "$streamName volume is now at $pctAfter percent.".replaceFirstChar { it.uppercase() },
                statusNote = "${streamName.replaceFirstChar { it.uppercase() }} volume: $pctAfter%",
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Volume adjustment blocked (likely DND policy)", e)
            ExecutionResult.Failed(
                spokenError = "Do Not Disturb is blocking $streamName volume changes right now.",
                technicalReason = e.localizedMessage ?: "SecurityException",
            )
        }
    }

    private fun adjustBrightness(command: ParsedCommand): ExecutionResult {
        if (!Settings.System.canWrite(context)) {
            val manageIntent = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(manageIntent) }
            return ExecutionResult.Failed(
                spokenError = "Please allow Modify System Settings so I can adjust screen brightness.",
                technicalReason = "Settings.System.canWrite returned false",
            )
        }
        return runCatching {
            val cr = context.contentResolver
            if (command.adjustDirection == AdjustDirection.AUTO) {
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
                return ExecutionResult.Executed(
                    spokenConfirmation = "Auto brightness is turned on.",
                    statusNote = "Auto brightness enabled",
                )
            }
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            val current = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
            val target = when (command.adjustDirection) {
                AdjustDirection.UP -> (current + 51).coerceAtMost(255)
                AdjustDirection.DOWN -> (current - 51).coerceAtLeast(10)
                AdjustDirection.SET -> (((command.levelPercent ?: 60).coerceIn(5, 100) / 100.0) * 255).toInt().coerceIn(10, 255)
                AdjustDirection.MAX -> 255
                else -> current
            }
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, target)
            val verified = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, target)
            val pct = ((verified / 255.0) * 100).toInt()
            ExecutionResult.Executed(
                spokenConfirmation = "Screen brightness is now at $pct percent.",
                statusNote = "Brightness: $pct%",
            )
        }.getOrElse { e ->
            Log.e(TAG, "Brightness update failed", e)
            ExecutionResult.Failed(
                spokenError = "I couldn't change the screen brightness.",
                technicalReason = e.localizedMessage ?: "Brightness write failed",
            )
        }
    }

    private fun openSettings(target: SettingTarget): ExecutionResult {
        val (action, label) = when (target) {
            SettingTarget.WIFI -> Settings.ACTION_WIFI_SETTINGS to "Wi-Fi settings"
            SettingTarget.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth settings"
            SettingTarget.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS to "Display settings"
            SettingTarget.DARK_MODE -> Settings.ACTION_DISPLAY_SETTINGS to "Display settings"
            SettingTarget.SOUND -> Settings.ACTION_SOUND_SETTINGS to "Sound settings"
            SettingTarget.APPS -> Settings.ACTION_APPLICATION_SETTINGS to "App settings"
            SettingTarget.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS to "Location settings"
            SettingTarget.BATTERY -> Settings.ACTION_BATTERY_SAVER_SETTINGS to "Battery saver settings"
            SettingTarget.AIRPLANE -> Settings.ACTION_AIRPLANE_MODE_SETTINGS to "Airplane mode settings"
            SettingTarget.HOTSPOT -> Settings.ACTION_WIRELESS_SETTINGS to "Wireless settings"
            SettingTarget.NOTIFICATION -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS to "Notification settings"
            SettingTarget.DATE -> Settings.ACTION_DATE_SETTINGS to "Date and time settings"
            SettingTarget.SECURITY -> Settings.ACTION_SECURITY_SETTINGS to "Security settings"
            SettingTarget.ACCESSIBILITY -> Settings.ACTION_ACCESSIBILITY_SETTINGS to "Accessibility settings"
            SettingTarget.GENERAL -> Settings.ACTION_SETTINGS to "Settings"
        }
        val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        val resolved = if (intent.resolveActivity(pm) != null) intent else Intent(Settings.ACTION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val note = if (target == SettingTarget.WIFI || target == SettingTarget.BLUETOOTH || target == SettingTarget.AIRPLANE) {
            "Opening $label so you can toggle it."
        } else {
            "Opening $label."
        }
        return launchVerified(
            intent = resolved,
            successSpoken = note,
            statusNote = "Opened $label",
            failureSpoken = "Couldn't open $label.",
        )
    }

    private fun webSearch(query: String): ExecutionResult {
        if (query.isBlank()) return ExecutionResult.NeedsClarification("What should I search for on the web?")
        val webSearch = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(SearchManager.QUERY, query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val browserFallback = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chosen = if (webSearch.resolveActivity(pm) != null) webSearch else browserFallback
        return launchVerified(
            intent = chosen,
            successSpoken = "Searching the web for $query.",
            statusNote = "Web search: $query",
            failureSpoken = "No browser is available to run a web search.",
        )
    }

    private fun openUrl(rawUrl: String): ExecutionResult {
        val clean = rawUrl.trim()
        if (!clean.startsWith("https://") && !clean.startsWith("http://")) {
            return ExecutionResult.Failed(
                spokenError = "That web link isn't valid.",
                technicalReason = "Rejected non-http(s) URL: $clean",
            )
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchVerified(
            intent = intent,
            successSpoken = "Opening that link.",
            statusNote = "Opened link",
            failureSpoken = "No browser app is available to open that link.",
        )
    }

    private fun openCamera(mode: CameraMode): ExecutionResult {
        val action = when (mode) {
            CameraMode.VIDEO -> MediaStore.INTENT_ACTION_VIDEO_CAMERA
            CameraMode.PHOTO, CameraMode.SELFIE -> MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        }
        val intent = Intent(action).apply {
            if (mode == CameraMode.SELFIE) {
                putExtra("android.intent.extras.CAMERA_FACING", 1)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchVerified(
            intent = intent,
            successSpoken = if (mode == CameraMode.VIDEO) "Opening video camera." else "Opening camera.",
            statusNote = "Camera opened",
            failureSpoken = "No camera app is available on this device.",
        )
    }

    private fun navigateMaps(destination: String): ExecutionResult {
        if (destination.isBlank()) return ExecutionResult.NeedsClarification("Where would you like directions to?")
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(destination)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val webFallback = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(destination)}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chosen = if (intent.resolveActivity(pm) != null) intent else webFallback
        return launchVerified(
            intent = chosen,
            successSpoken = "Opening directions for $destination.",
            statusNote = "Directions: $destination",
            failureSpoken = "Couldn't open maps for $destination.",
        )
    }

    private fun runAppAction(command: ParsedCommand): ExecutionResult {
        val query = command.query?.trim().orEmpty()
        val app = command.appQuery?.trim().orEmpty()
        if (query.isNotBlank()) return searchMedia(query, app.takeIf { it.isNotBlank() })
        if (app.isNotBlank()) return openApp(app)
        return ExecutionResult.NeedsClarification(
            command.clarificationQuestion ?: "Which app and action would you like me to run?"
        )
    }

    private fun resolveOptionalApp(appQuery: String?): InstalledAppInfo? {
        if (appQuery.isNullOrBlank()) return null
        return when (val m = resolver.findBestApp(appQuery)) {
            is AppAndContactResolver.AppMatchResult.Unique -> m.app
            else -> null
        }
    }

    private fun launchVerified(
        intent: Intent,
        successSpoken: String,
        statusNote: String,
        failureSpoken: String,
    ): ExecutionResult {
        val resolved = intent.resolveActivity(pm)
        if (resolved == null) {
            Log.w(TAG, "Unresolvable intent action=${intent.action} pkg=${intent.`package`} data=${intent.data}")
            return ExecutionResult.Failed(
                spokenError = failureSpoken,
                technicalReason = "resolveActivity returned null for action=${intent.action} pkg=${intent.`package`}",
            )
        }
        return try {
            context.startActivity(intent)
            Log.i(TAG, "Verified launch component=$resolved action=${intent.action}")
            ExecutionResult.Executed(spokenConfirmation = successSpoken, statusNote = statusNote)
        } catch (e: Exception) {
            Log.e(TAG, "startActivity failed for component=$resolved", e)
            ExecutionResult.Failed(
                spokenError = failureSpoken,
                technicalReason = e.localizedMessage ?: "startActivity failed",
            )
        }
    }

    companion object {
        private val VIDEO_ID_REGEX = Regex(""""videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""")
        private val VIDEO_RENDERER_REGEX = Regex(
            """"videoRenderer"\s*:\s*\{\s*"videoId"\s*:\s*"([A-Za-z0-9_-]{11})".{0,1600}?"title"\s*:\s*\{\s*"runs"\s*:\s*\[\s*\{\s*"text"\s*:\s*"([^"]+)"""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        private val WORD_SPLIT_REGEX = Regex("""[^\p{L}\p{N}]+""")

        private val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(2500, TimeUnit.MILLISECONDS)
                .readTimeout(3000, TimeUnit.MILLISECONDS)
                .followRedirects(true)
                .build()
        }

        fun extractFirstYouTubeVideoId(html: String): String? =
            VIDEO_ID_REGEX.find(html)?.groupValues?.getOrNull(1)

        /**
         * Scores YouTube `videoRenderer` entries against the requested query so we launch the
         * actual matching song/video instead of an unrelated ad or Shorts clip.
         */
        fun extractBestYouTubeVideoId(html: String, query: String): String? {
            val queryTokens = query.lowercase(Locale.ROOT)
                .split(WORD_SPLIT_REGEX)
                .filter { it.length >= 2 }
                .toSet()

            val scored = VIDEO_RENDERER_REGEX.findAll(html).take(15).mapIndexed { index, match ->
                val id = match.groupValues[1]
                val rawTitle = match.groupValues[2].lowercase(Locale.ROOT)
                val titleTokens = rawTitle.split(WORD_SPLIT_REGEX).filter { it.length >= 2 }.toSet()
                var score = 0
                if (queryTokens.isNotEmpty()) {
                    val overlap = queryTokens.count { qt -> titleTokens.any { it == qt || it.contains(qt) } }
                    score += overlap * 20
                    if (rawTitle.contains(query.trim().lowercase(Locale.ROOT))) {
                        score += 35
                    }
                }
                if (rawTitle.contains("#shorts") || rawTitle.contains("shorts")) {
                    score -= 15
                }
                if (rawTitle.contains("official") || rawTitle.contains("song") || rawTitle.contains("audio") || rawTitle.contains("lyrical")) {
                    score += 8
                }
                // Slight preference for higher YouTube search ranking on ties
                score -= index
                Triple(id, score, index)
            }.toList()

            return scored.maxByOrNull { it.second }?.first ?: extractFirstYouTubeVideoId(html)
        }
    }
}
