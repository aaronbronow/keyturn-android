package com.packablock.keyturn.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.packablock.keyturn.R
import com.packablock.keyturn.ui.MainActivity

/**
 * Receives blind FCM wake-up pushes ({request_id, node_id, kind}) and posts a high-priority
 * tap-to-open-app notification (no lock-screen decryption or lock-screen action buttons in v1).
 * Gracefully dormant when google-services.json is absent.
 */
class KeyturnMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val requestId = data["request_id"] ?: return
        val nodeId = data["node_id"] ?: "paired-server"
        val kind = data["kind"] ?: "2fa"

        showWakeupNotification(
            context = applicationContext,
            requestId = requestId,
            nodeId = nodeId,
            kind = kind,
        )
    }

    override fun onNewToken(token: String) {
        // Token registration with paired aicomputer / packablock relays occurs once paired.
    }

    companion object {
        const val CHANNEL_ID_APPROVALS = "keyturn_approvals"
        const val EXTRA_REQUEST_ID = "extra_request_id"
        const val EXTRA_NODE_ID = "extra_node_id"
        const val EXTRA_KIND = "extra_kind"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.getNotificationChannel(CHANNEL_ID_APPROVALS) != null) return
                val channel = NotificationChannel(
                    CHANNEL_ID_APPROVALS,
                    context.getString(R.string.notif_channel_approvals_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.notif_channel_approvals_desc)
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun showWakeupNotification(
            context: Context,
            requestId: String,
            nodeId: String,
            kind: String,
        ) {
            ensureChannel(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_REQUEST_ID, requestId)
                putExtra(EXTRA_NODE_ID, nodeId)
                putExtra(EXTRA_KIND, kind)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                requestId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val title = if (kind == "block_alert") "Audit alert on $nodeId" else "Approval requested"
            val body = "Open Keyturn to review and respond."

            val notification = NotificationCompat.Builder(context, CHANNEL_ID_APPROVALS)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(requestId.hashCode(), notification)
        }
    }
}
