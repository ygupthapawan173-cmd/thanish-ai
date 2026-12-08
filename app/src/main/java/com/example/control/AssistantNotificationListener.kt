package com.example.control

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReplyActionHandle(val pendingIntent: PendingIntent, val remoteInput: RemoteInput)

data class CapturedNotification(
    val key: String,
    val appName: String,
    val title: String,
    val body: String,
    val timeLabel: String,
    val canDirectReply: Boolean = false,
    val priority: Boolean = false
)

data class PendingNotificationReply(
    val senderOrApp: String,
    val resolvedTitle: String,
    val appName: String,
    val replyText: String,
    val notificationKey: String = "",
    val approvalId: String = java.util.UUID.randomUUID().toString()
)

internal enum class PrivatePriorityAlert {
    VERIFICATION, FINANCIAL, URGENT;
    fun message(telugu: Boolean): String = when (this) {
        VERIFICATION -> if (telugu) "బాస్, ధృవీకరణ నోటిఫికేషన్ వచ్చింది. వివరాలు మీ ఫోన్‌లో చూడండి." else "Boss, a verification notification arrived. Check your phone privately."
        FINANCIAL -> if (telugu) "బాస్, బ్యాంకింగ్ నోటిఫికేషన్ వచ్చింది. వివరాలు మీ ఫోన్‌లో చూడండి." else "Boss, a financial notification arrived. Check your phone privately."
        URGENT -> if (telugu) "బాస్, ముఖ్యమైన నోటిఫికేషన్ వచ్చింది." else "Boss, an important notification arrived."
    }
    companion object {
        fun classify(title: String, body: String): PrivatePriorityAlert? {
            val text = "$title $body".lowercase(java.util.Locale.ROOT)
            return when {
                Regex("\\b(?:otp|one[- ]time (?:password|code)|verification code|security code|authentication code|login code|sign.in code|passcode|pin)\\b|ఓటీపీ|ఓటిపి|పాస్‌వర్డ్").containsMatchIn(text) -> VERIFICATION
                Regex("\\b(?:debited|credited|upi|transaction|bank|account balance|payment received|payment successful|card ending)\\b|బ్యాంక్|బ్యాంకు|డెబిట్|క్రెడిట్").containsMatchIn(text) -> FINANCIAL
                Regex("\\b(?:urgent|emergency|meeting|flight|delivery)\\b|అర్జెంట్|అత్యవసరం").containsMatchIn(text) -> URGENT
                else -> null
            }
        }
    }
}

object NotificationInbox {
    private val _connection = MutableStateFlow(false)
    internal val connection = _connection.asStateFlow()
    internal val listenerConnected: Boolean get() = _connection.value

    @Synchronized internal fun setListenerConnected(connected: Boolean) {
        _connection.value = connected
        if (!connected) {
            _pendingReply.value = null
            replyHandles.clear()
            _items.value = emptyList()
            recentAlerts.clear()
        }
    }
    internal fun prioritySummary(te: Boolean): String {
        if (!listenerConnected) return if (te) "Notification listener కనెక్ట్ కాలేదు; సమరీ అందుబాటులో లేదు." else "Notification listener is not connected; summary unavailable."
        val current = _items.value
        val important = current.count { it.priority }
        return if (te) "ప్రస్తుతం capture చేసిన ${current.size} నోటిఫికేషన్లలో ముఖ్యమైనవి $important. ఇది capture చేసిన వాటి సంఖ్య మాత్రమే; unread count కాదు."
        else "Captured notifications: ${current.size}. Priority: $important. This is a bounded captured count, not an unread count."
    }

    private val _priorityAlerts = kotlinx.coroutines.flow.MutableSharedFlow<PrivatePriorityAlert>(extraBufferCapacity = 4)
    internal val priorityAlerts = _priorityAlerts.asSharedFlow()
    private val recentAlerts = LinkedHashMap<PrivatePriorityAlert, Long>()
    @Synchronized internal fun publishPriority(alert: PrivatePriorityAlert) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (recentAlerts[alert]?.let { now - it in 0L..15_000L } == true) return
        recentAlerts[alert] = now
        _priorityAlerts.tryEmit(alert)
    }

    private val _items = MutableStateFlow<List<CapturedNotification>>(emptyList())
    val items: StateFlow<List<CapturedNotification>> = _items.asStateFlow()

    private val _pendingReply = MutableStateFlow<PendingNotificationReply?>(null)
    val pendingReply: StateFlow<PendingNotificationReply?> = _pendingReply.asStateFlow()

    private val replyHandles = LinkedHashMap<String, ReplyActionHandle>()

    @Synchronized
    fun add(item: CapturedNotification, replyHandle: ReplyActionHandle? = null) {
        // A replaced notification requires a new approval, even if Android reuses its key.
        if (_pendingReply.value?.notificationKey == item.key) _pendingReply.value = null
        val current = _items.value.filterNot { it.key == item.key }
        _items.value = (listOf(item) + current).take(25)
        if (replyHandle != null) replyHandles[item.key] = replyHandle
        else replyHandles.remove(item.key)
        val retained = _items.value.map { it.key }.toSet()
        replyHandles.keys.retainAll(retained)
        if (_pendingReply.value?.notificationKey?.let { it !in retained } == true) _pendingReply.value = null
    }

    @Synchronized
    fun removeByKey(key: String) {
        _items.value = _items.value.filterNot { it.key == key }
        replyHandles.remove(key)
        if (_pendingReply.value?.notificationKey == key) _pendingReply.value = null
    }

    fun formatForAgent(limit: Int = 6): String {
        val recent = _items.value.take(limit.coerceIn(0, 25))
        if (recent.isEmpty()) return "No unread notifications captured yet."
        return recent.joinToString("\n") { n ->
            val tag = if (n.canDirectReply) " [Replyable]" else ""
            "[${n.timeLabel}] ${n.appName} - ${n.title}: ${n.body}$tag"
        }
    }

    @Synchronized
    fun queueReplyForConfirmation(senderOrAppQuery: String, replyText: String): String {
        val q = senderOrAppQuery.trim().lowercase()
        if (q.isBlank() || replyText.isBlank() || replyText.length > 4000) return "Invalid reply or recipient."
        val matches = _items.value.filter { n ->
            n.canDirectReply && (n.title.lowercase().contains(q) || n.appName.lowercase().contains(q))
        }
        if (matches.size > 1) return "Multiple matching notifications; specify a unique recipient."
        val target = matches.singleOrNull() ?: return "No replyable notification found matching '$senderOrAppQuery'."

        _pendingReply.value = PendingNotificationReply(
            senderOrApp = senderOrAppQuery,
            resolvedTitle = target.title,
            appName = target.appName,
            replyText = replyText,
            notificationKey = target.key
        )
        return "Reply drafted for ${target.title} (${target.appName}): \"$replyText\". Waiting for your confirmation tap."
    }

    @Synchronized
    fun clearPendingReply() {
        _pendingReply.value = null
    }

    @Synchronized
    fun sendApprovedReply(context: Context, pending: PendingNotificationReply): String {
        if (_pendingReply.value != pending || pending.notificationKey.isBlank() || !AgentHudBus.isAppInForeground.value)
            return "Reply approval expired; request confirmation again."
        _pendingReply.value = null
        return sendDirectReply(context, pending.senderOrApp, pending.replyText, pending.notificationKey)
    }

    /** Direct voice replies require an exact unique sender title, not a fuzzy app match. */
    @Synchronized
    internal fun sendExactDirectReply(context: Context, sender: String, replyText: String): String {
        val q = sender.trim()
        if (q.isBlank() || replyText.isBlank() || replyText.length > 4000 || !AgentHudBus.isAppInForeground.value)
            return "Invalid reply or recipient."
        val matches = _items.value.filter { it.canDirectReply && it.title.equals(q, ignoreCase = true) }
        val target = matches.singleOrNull() ?: return if (matches.isEmpty())
            "No replyable notification found for the exact sender." else "Multiple matching notifications; specify a unique recipient."
        if (PrivatePriorityAlert.classify(target.title, target.body) in setOf(PrivatePriorityAlert.VERIFICATION, PrivatePriorityAlert.FINANCIAL))
            return "Open the original app to reply to this private notification."
        return sendDirectReply(context, q, replyText, target.key)
    }

    @Synchronized
    fun sendDirectReply(context: Context, senderOrAppQuery: String, replyText: String, expectedKey: String? = null): String {
        val q = senderOrAppQuery.trim().lowercase()
        if (q.isBlank() || replyText.isBlank() || replyText.length > 4000) return "Invalid reply or recipient."
        if (runCatching { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false }.getOrDefault(true))
            return "Device locked; reply blocked."
        val matches = _items.value.filter { n ->
            n.canDirectReply && (expectedKey == null || n.key == expectedKey) &&
                (n.title.lowercase().contains(q) || n.appName.lowercase().contains(q))
        }
        if (matches.size > 1) return "Multiple matching notifications; specify a unique recipient."
        val target = matches.singleOrNull() ?: return "No replyable notification found matching '$senderOrAppQuery'."

        val handle = replyHandles[target.key] ?: return "Reply handle expired for ${target.title}."
        return try {
            val fillIntent = Intent()
            val bundle = Bundle().apply { putCharSequence(handle.remoteInput.resultKey, replyText) }
            RemoteInput.addResultsToIntent(arrayOf(handle.remoteInput), fillIntent, bundle)
            handle.pendingIntent.send(context, 0, fillIntent)
            _pendingReply.value = null
            "Sent reply to ${target.title} on ${target.appName}: \"$replyText\"."
        } catch (e: Exception) {
            "Direct reply failed: ${e.message}"
        }
    }
}

/** Opt-in on-device notification heuristic; never include message, sender or link in alerts. */
internal object PhishingNotificationMonitor {
    private const val PREF = "jarvis_phishing_monitor"
    private const val CHANNEL = "jarvis_phishing_warning"
    private var lastWarning: Long? = null
    fun enabled(context: Context): Boolean = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .getBoolean("enabled", false)
    @Synchronized fun setEnabled(context: Context, enabled: Boolean): Boolean {
        val saved = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).commit()
        if (saved && !enabled) context.getSystemService(android.app.NotificationManager::class.java)?.cancel(1944)
        return saved
    }
    @Synchronized fun inspect(context: Context, title: String, body: String) {
        if (!enabled(context) || !com.example.ai.CyberSentinelEngine.notificationRisk(title, body)) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastWarning?.let { now - it in 0L..120_000L } == true) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(android.app.NotificationChannel(CHANNEL, "Phishing risk warnings",
                android.app.NotificationManager.IMPORTANCE_LOW))
            if (manager.getNotificationChannel(CHANNEL)?.importance == android.app.NotificationManager.IMPORTANCE_NONE) return
        }
        val notification = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(com.example.R.drawable.mic_ic_jarvis_helmet)
            .setContentTitle("Possible suspicious notification")
            .setContentText("A local heuristic found warning signs. Check the original app independently.")
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_SECRET)
            .setAutoCancel(true).build()
        if (runCatching { manager.notify(1944, notification) }.isSuccess) lastWarning = now
    }
}

class AssistantNotificationListener : NotificationListenerService() {
    private val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationInbox.setListenerConnected(true)
    }

    override fun onListenerDisconnected() {
        NotificationInbox.setListenerConnected(false)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        NotificationInbox.setListenerConnected(false)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (!NotificationInbox.listenerConnected || sbn == null || sbn.isOngoing || sbn.packageName == packageName) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        runCatching { PhishingNotificationMonitor.inspect(this, title, text) }

        val appLabel = runCatching {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(sbn.packageName)

        val priority = PrivatePriorityAlert.classify(title, text) ?: if (sbn.notification.category in setOf(
            Notification.CATEGORY_ALARM, Notification.CATEGORY_CALL, Notification.CATEGORY_EVENT, Notification.CATEGORY_REMINDER)) PrivatePriorityAlert.URGENT else null
        val sensitive = priority == PrivatePriorityAlert.VERIFICATION || priority == PrivatePriorityAlert.FINANCIAL ||
            sbn.notification.visibility == Notification.VISIBILITY_SECRET
        val handle = if (sensitive) null else extractReplyAction(sbn.notification)
        NotificationInbox.add(
            CapturedNotification(
                key = sbn.key,
                appName = appLabel,
                title = if (sensitive) "Private notification" else title.ifBlank { appLabel },
                body = if (sensitive) "Open the original app to view private details." else text.take(2000),
                timeLabel = timeFormat.format(Date(sbn.postTime)),
                canDirectReply = handle != null,
                priority = priority != null || sbn.notification.category in setOf(Notification.CATEGORY_ALARM, Notification.CATEGORY_CALL, Notification.CATEGORY_EVENT, Notification.CATEGORY_REMINDER)
            ),
            replyHandle = handle
        )
        if (NotificationInbox.listenerConnected) priority?.let { NotificationInbox.publishPriority(it) }
    }

    private fun extractReplyAction(notification: Notification): ReplyActionHandle? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val firstInput = action.remoteInputs?.firstOrNull() ?: continue
            val pi = action.actionIntent ?: continue
            return ReplyActionHandle(pi, firstInput)
        }
        return null
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) NotificationInbox.removeByKey(sbn.key)
    }
}

/** User-selected Android role. Allow every call; only report a failed carrier verification.
 * No caller number or call audio is captured, stored or uploaded. */
class JarvisCallScreeningService : android.telecom.CallScreeningService() {
    override fun onScreenCall(callDetails: android.telecom.Call.Details) {
        if (android.os.Build.VERSION.SDK_INT < 29 ||
            callDetails.callDirection != android.telecom.Call.Details.DIRECTION_INCOMING) return
        respondToCall(callDetails, android.telecom.CallScreeningService.CallResponse.Builder().setDisallowCall(false).build())
        if (android.os.Build.VERSION.SDK_INT < 30 ||
            callDetails.callerNumberVerificationStatus != android.telecom.Connection.VERIFICATION_STATUS_FAILED) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(android.app.NotificationManager::class.java) ?: return
        val channel = "jarvis_call_verification"
        manager.createNotificationChannel(android.app.NotificationChannel(channel, "Call verification", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val notice = Notification.Builder(this, channel)
            .setSmallIcon(com.example.R.drawable.mic_ic_jarvis_helmet)
            .setContentTitle("Caller verification warning")
            .setContentText("Carrier verification failed. Verify the caller independently.")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true).build()
        runCatching { manager.notify(1943, notice) }
    }
}
