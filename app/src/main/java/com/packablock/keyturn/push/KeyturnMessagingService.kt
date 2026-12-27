package com.packablock.keyturn.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.packablock.keyturn.R
import com.packablock.keyturn.core.multikey.MultiKeyEventState
import com.packablock.keyturn.core.notifications.ChainNotificationEvent
import com.packablock.keyturn.data.transport.ApprovalKind
import com.packablock.keyturn.data.transport.PendingApproval
import com.packablock.keyturn.sync.TokenSyncWorker
import com.packablock.keyturn.sync.YamlChainSyncWorker
import com.packablock.keyturn.ui.MainActivity

data class ParsedPushWake(
    val schemaVersion: Int,
    val eventType: String,
    val eventId: String,
    val topic: String,
    val intent: String,
    val quorumRequired: Int,
    val quorumCurrent: Int,
    val expiresAtMs: Long,
    val channelId: String,
    val title: String,
    val body: String,
)

object PushEnvelopeParser {
    const val CHANNEL_UNLOCK_QUORUM = "unlock_quorum"
    const val CHANNEL_OTP_PROMPTS = "otp_prompts"
    const val CHANNEL_STATUS = "aicomputer_status"

    /**
     * Parses both v1 Multi-Key / Notification envelopes and legacy {request_id, node_id, kind} wakes.
     * Returns null when malformed or already expired (stale wakes are dropped before rendering).
     */
    fun parseOrNull(data: Map<String, String>, nowMs: Long = System.currentTimeMillis()): ParsedPushWake? {
        val expiresAtMs = data["expires_at_ms"]?.toLongOrNull() ?: 0L
        if (expiresAtMs > 0L && nowMs > expiresAtMs) {
            return null
        }

        val eventType = data["event_type"]?.takeIf { it.isNotBlank() }
        val eventId = data["event_id"]?.takeIf { it.isNotBlank() }
            ?: data["request_id"]?.takeIf { it.isNotBlank() }
            ?: return null

        if (eventType != null) {
            val schemaVersion = data["schema_version"]?.toIntOrNull() ?: 1
            if (schemaVersion < 1) return null
            val topic = data["topic"].orEmpty().ifBlank { "default" }
            val intent = data["intent"].orEmpty().ifBlank { topic.substringBefore("/") }
            val qReq = (data["quorum_required"]?.toIntOrNull() ?: 1).coerceAtLeast(1)
            val qCur = (data["quorum_current"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
            val channel = channelForEventType(eventType)
            val (title, body) = copyForEnvelope(eventType, intent, topic, qCur, qReq)
            return ParsedPushWake(
                schemaVersion = schemaVersion,
                eventType = eventType,
                eventId = eventId,
                topic = topic,
                intent = intent,
                quorumRequired = qReq,
                quorumCurrent = qCur,
                expiresAtMs = expiresAtMs,
                channelId = channel,
                title = title,
                body = body,
            )
        }

        val nodeId = data["node_id"] ?: "paired-server"
        val kind = data["kind"] ?: "2fa"
        val title = if (kind == "block_alert") "Audit alert on $nodeId" else "Approval requested"
        return ParsedPushWake(
            schemaVersion = 1,
            eventType = if (kind == "block_alert") "aicomputer_alert" else "otp_challenge",
            eventId = eventId,
            topic = "approve/$nodeId",
            intent = "approve",
            quorumRequired = 1,
            quorumCurrent = 0,
            expiresAtMs = expiresAtMs,
            channelId = if (kind == "block_alert") CHANNEL_UNLOCK_QUORUM else CHANNEL_OTP_PROMPTS,
            title = title,
            body = "Open Keyturn to review and respond.",
        )
    }

    fun channelForEventType(eventType: String): String = when (eventType) {
        "multi_key_open", "multi_key_turn", "aicomputer_alert" -> CHANNEL_UNLOCK_QUORUM
        "otp_challenge" -> CHANNEL_OTP_PROMPTS
        else -> CHANNEL_STATUS
    }

    private fun copyForEnvelope(
        eventType: String,
        intent: String,
        topic: String,
        qCur: Int,
        qReq: Int,
    ): Pair<String, String> = when (eventType) {
        "multi_key_open", "multi_key_turn" -> {
            val verb = when (intent) {
                "unlock" -> "Timed unlock requested"
                "vote" -> "Vote requested"
                else -> "Multi-key approval requested"
            }
            verb to "$topic ($qCur of $qReq) — open Keyturn to confirm."
        }
        "multi_key_commit" -> "Timed lock completed" to "$topic committed ($qReq of $qReq)."
        "multi_key_timeout" -> "Timed lock expired" to "$topic closed without quorum."
        "aicomputer_alert" -> "Audit alert" to "Open Keyturn to inspect $topic."
        else -> "Approval requested" to "Open Keyturn to review and respond."
    }
}

/**
 * Receives blind FCM wake-up pushes, drops stale wakes, enqueues WorkManager chain sync,
 * and posts tap-to-open-app notifications across the 3 spec channels (no lock-screen breakout in v1).
 */
class KeyturnMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val parsed = PushEnvelopeParser.parseOrNull(message.data) ?: return
        YamlChainSyncWorker.enqueueForTopic(applicationContext, parsed.topic)
        showWakeupNotification(
            context = applicationContext,
            wake = parsed,
        )
    }

    override fun onNewToken(token: String) {
        TokenSyncWorker.enqueue(applicationContext, token)
    }

    companion object {
        const val CHANNEL_ID_QUORUM = PushEnvelopeParser.CHANNEL_UNLOCK_QUORUM
        const val CHANNEL_ID_PROMPTS = PushEnvelopeParser.CHANNEL_OTP_PROMPTS
        const val CHANNEL_ID_STATUS = PushEnvelopeParser.CHANNEL_STATUS
        const val CHANNEL_ID_APPROVALS = CHANNEL_ID_QUORUM

        const val EXTRA_REQUEST_ID = "extra_request_id"
        const val EXTRA_NODE_ID = "extra_node_id"
        const val EXTRA_KIND = "extra_kind"
        const val EXTRA_TOPIC = "extra_topic"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val specs = listOf(
                Triple(
                    CHANNEL_ID_QUORUM,
                    context.getString(R.string.notif_channel_quorum_name),
                    Pair(context.getString(R.string.notif_channel_quorum_desc), NotificationManager.IMPORTANCE_HIGH),
                ),
                Triple(
                    CHANNEL_ID_PROMPTS,
                    context.getString(R.string.notif_channel_prompts_name),
                    Pair(context.getString(R.string.notif_channel_prompts_desc), NotificationManager.IMPORTANCE_DEFAULT),
                ),
                Triple(
                    CHANNEL_ID_STATUS,
                    context.getString(R.string.notif_channel_status_name),
                    Pair(context.getString(R.string.notif_channel_status_desc), NotificationManager.IMPORTANCE_LOW),
                ),
            )

            for ((id, name, descAndImp) in specs) {
                if (nm.getNotificationChannel(id) != null) continue
                val channel = NotificationChannel(id, name, descAndImp.second).apply {
                    description = descAndImp.first
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun canPostNotifications(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun showWakeupNotification(context: Context, wake: ParsedPushWake) {
            if (!canPostNotifications(context)) return
            ensureChannel(context)

            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_REQUEST_ID, wake.eventId)
                putExtra(EXTRA_TOPIC, wake.topic)
                putExtra(EXTRA_KIND, wake.eventType)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                wake.eventId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val priority = when (wake.channelId) {
                CHANNEL_ID_QUORUM -> NotificationCompat.PRIORITY_HIGH
                CHANNEL_ID_PROMPTS -> NotificationCompat.PRIORITY_DEFAULT
                else -> NotificationCompat.PRIORITY_LOW
            }

            val notification = NotificationCompat.Builder(context, wake.channelId)
                .setSmallIcon(R.drawable.ic_stat_keyturn)
                .setColor(0xFFE4007C.toInt())
                .setContentTitle(wake.title)
                .setContentText(wake.body)
                .setPriority(priority)
                .setCategory(
                    if (wake.channelId == CHANNEL_ID_QUORUM) {
                        NotificationCompat.CATEGORY_ALARM
                    } else {
                        NotificationCompat.CATEGORY_STATUS
                    },
                )
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(wake.eventId.hashCode(), notification)
        }

        fun showChainRuleNotification(context: Context, event: ChainNotificationEvent) {
            if (!canPostNotifications(context)) return
            ensureChannel(context)

            val channelId = when (event.channel) {
                CHANNEL_ID_QUORUM, CHANNEL_ID_PROMPTS, CHANNEL_ID_STATUS -> event.channel
                else -> CHANNEL_ID_PROMPTS
            }
            val notifId = "${event.ruleId}:${event.metaHash}".hashCode()
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_NODE_ID, event.ledgerId)
                putExtra(EXTRA_KIND, event.ruleId)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_keyturn)
                .setColor(0xFFE4007C.toInt())
                .setContentTitle(event.title)
                .setContentText(event.body)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(notifId, notification)
        }

        fun showPendingApprovalNotification(context: Context, approval: PendingApproval) {
            if (!canPostNotifications(context)) return
            ensureChannel(context)

            val isAlert = approval.kind == ApprovalKind.BLOCK_ALERT
            val channelId = CHANNEL_ID_QUORUM
            val notifId = "approval:${approval.requestId}".hashCode()
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_REQUEST_ID, approval.requestId)
                putExtra(EXTRA_NODE_ID, approval.ledgerId)
                putExtra(EXTRA_KIND, if (isAlert) "block_alert" else "2fa")
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_keyturn)
                .setColor(0xFFE4007C.toInt())
                .setContentTitle(approval.title)
                .setContentText("${approval.ledgerLabel} · Open Keyturn to review and respond.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(notifId, notification)
        }

        fun showMultiKeyNotification(context: Context, event: MultiKeyEventState) {
            if (!canPostNotifications(context)) return
            ensureChannel(context)

            val notifId = "multikey:${event.eventId}".hashCode()
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_REQUEST_ID, event.eventId)
                putExtra(EXTRA_TOPIC, event.topic)
                putExtra(EXTRA_KIND, "multi_key_open")
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val verb = when (event.intent) {
                "unlock" -> "Timed lock requested"
                "distance_lock" -> "Distance-gated lock requested"
                "vote" -> "Multi-key vote requested"
                else -> "Multi-key approval requested"
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID_QUORUM)
                .setSmallIcon(R.drawable.ic_stat_keyturn)
                .setColor(0xFFE4007C.toInt())
                .setContentTitle(verb)
                .setContentText("${event.message.ifBlank { event.topic }} (${event.validTurns.size} of ${event.quorumRequired} keys)")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(notifId, notification)
        }
    }
}
