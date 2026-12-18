package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.example.command.AppAndContactResolver
import java.util.concurrent.ConcurrentHashMap

/**
 * Authorized WhatsApp notification reply listener using Android's standard
 * [NotificationListenerService] + [RemoteInput] APIs.
 *
 * Requires the user to explicitly grant Notification Access in Android Settings.
 * Does NOT use Accessibility hacks or bypass WhatsApp security.
 */
class SunmixNotificationReplyService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        // Hydrate currently active WhatsApp notifications on connect
        try {
            activeNotifications?.forEach { cacheIfReplyable(it) }
        } catch (_: Throwable) {
            // Safe guard if system blocks activeNotifications during transient bind
        }
    }

    override fun onListenerDisconnected() {
        activeTargets.clear()
        instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        activeTargets.clear()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) {
            cacheIfReplyable(sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) {
            activeTargets.remove(sbn.key)
        }
    }

    private fun cacheIfReplyable(sbn: StatusBarNotification) {
        if (sbn.packageName !in WHATSAPP_PACKAGES) return
        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val actions = notification.actions ?: return
        val replyAction = actions.firstOrNull { action ->
            action.actionIntent != null && action.remoteInputs?.any { ri ->
                ri.allowFreeFormInput && !ri.resultKey.isNullOrBlank()
            } == true
        } ?: return

        val remoteInput = replyAction.remoteInputs.firstOrNull { ri ->
            ri.allowFreeFormInput && !ri.resultKey.isNullOrBlank()
        } ?: return

        val extras = notification.extras ?: Bundle.EMPTY
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?.toString()?.trim().orEmpty()
        val senderName = conversationTitle.ifBlank { title }
        if (senderName.isBlank()) return

        activeTargets[sbn.key] = CachedReplyTarget(
            key = sbn.key,
            senderName = senderName,
            altTitle = if (conversationTitle.isNotBlank()) title else "",
            packageName = sbn.packageName,
            remoteInput = remoteInput,
            actionIntent = replyAction.actionIntent,
            postedAtMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
    }

    data class CachedReplyTarget(
        val key: String,
        val senderName: String,
        val altTitle: String,
        val packageName: String,
        val remoteInput: RemoteInput,
        val actionIntent: PendingIntent,
        val postedAtMs: Long
    )

    internal data class ReplyTargetCandidate(
        val key: String,
        val senderName: String,
        val altTitle: String = "",
        val postedAtMs: Long
    )

    sealed interface ReplyResult {
        data class Sent(val senderName: String) : ReplyResult
        data object NoMatchingNotification : ReplyResult
        data object NotEnabled : ReplyResult
        data class Failed(val reason: String) : ReplyResult
    }

    companion object {
        private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        private const val MAX_NOTIFICATION_AGE_MS = 6L * 60L * 60L * 1000L

        private val activeTargets = ConcurrentHashMap<String, CachedReplyTarget>()

        @Volatile
        private var instance: SunmixNotificationReplyService? = null

        fun isAccessEnabled(context: Context): Boolean {
            return try {
                NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.packageName)
            } catch (_: Throwable) {
                false
            }
        }

        fun replyToSender(
            context: Context,
            senderQuery: String,
            messageBody: String
        ): ReplyResult {
            if (!isAccessEnabled(context)) return ReplyResult.NotEnabled
            val service = instance ?: return ReplyResult.NotEnabled
            val body = messageBody.trim()
            if (body.isBlank()) return ReplyResult.Failed("Message is empty.")

            val now = System.currentTimeMillis()
            // Drop expired entries
            activeTargets.entries.removeIf { now - it.value.postedAtMs > MAX_NOTIFICATION_AGE_MS }

            // Refresh active notifications from the service if cache is sparse
            try {
                service.activeNotifications?.forEach { service.cacheIfReplyable(it) }
            } catch (_: Throwable) {
                // Keep existing cache
            }

            val candidates = activeTargets.values.map {
                ReplyTargetCandidate(
                    key = it.key,
                    senderName = it.senderName,
                    altTitle = it.altTitle,
                    postedAtMs = it.postedAtMs
                )
            }
            val matched = matchBestCandidate(senderQuery, candidates)
                ?: return ReplyResult.NoMatchingNotification
            val target = activeTargets[matched.key]
                ?: return ReplyResult.NoMatchingNotification

            return try {
                val fillInIntent = Intent()
                val resultsBundle = Bundle().apply {
                    putCharSequence(target.remoteInput.resultKey, body)
                }
                RemoteInput.addResultsToIntent(
                    arrayOf(target.remoteInput),
                    fillInIntent,
                    resultsBundle
                )
                target.actionIntent.send(service, 0, fillInIntent)
                activeTargets.remove(target.key)
                ReplyResult.Sent(target.senderName)
            } catch (t: Throwable) {
                ReplyResult.Failed(t.message ?: "Notification reply failed.")
            }
        }

        internal fun matchBestCandidate(
            query: String,
            candidates: List<ReplyTargetCandidate>
        ): ReplyTargetCandidate? {
            val cleanQuery = AppAndContactResolver.normalizeText(query)
            if (cleanQuery.isBlank() || candidates.isEmpty()) return null
            val queryPhonetic = AppAndContactResolver.phoneticKey(cleanQuery)
            val queryTokens = cleanQuery.split(' ').filter { it.isNotBlank() }

            return candidates
                .mapNotNull { candidate ->
                    val score = scoreCandidate(cleanQuery, queryPhonetic, queryTokens, candidate)
                    if (score > 0) candidate to score else null
                }
                .sortedWith(
                    compareByDescending<Pair<ReplyTargetCandidate, Int>> { it.second }
                        .thenByDescending { it.first.postedAtMs }
                )
                .firstOrNull()
                ?.first
        }

        private fun scoreCandidate(
            cleanQuery: String,
            queryPhonetic: String,
            queryTokens: List<String>,
            candidate: ReplyTargetCandidate
        ): Int {
            val names = listOf(candidate.senderName, candidate.altTitle)
                .map { AppAndContactResolver.normalizeText(it) }
                .filter { it.isNotBlank() }
            var best = 0
            for (name in names) {
                if (name == cleanQuery) {
                    best = maxOf(best, 100)
                    continue
                }
                val nameTokens = name.split(' ').filter { it.isNotBlank() }
                if (queryTokens.size == 1 && nameTokens.any { it == cleanQuery }) {
                    best = maxOf(best, 85)
                    continue
                }
                if (queryTokens.isNotEmpty() && queryTokens.all { qt -> nameTokens.any { it == qt } }) {
                    best = maxOf(best, 80)
                    continue
                }
                val namePhonetic = AppAndContactResolver.phoneticKey(name)
                if (queryPhonetic.length >= 3 && queryPhonetic == namePhonetic) {
                    best = maxOf(best, 72)
                    continue
                }
                if (queryTokens.size == 1 && nameTokens.any { token ->
                        val tp = AppAndContactResolver.phoneticKey(token)
                        queryPhonetic.length >= 3 && tp == queryPhonetic
                    }
                ) {
                    best = maxOf(best, 65)
                }
            }
            return best
        }
    }
}
