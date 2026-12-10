package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.Call
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.domain.CallScreeningVerdict
import com.example.ui.InCallActivity

object ScreeningNotificationHelper {
    private const val CHANNEL_CALLER_ID = "caller_id_alerts"
    private const val CHANNEL_SPAM_BLOCKED = "spam_blocked_logs"
    private const val CHANNEL_ACTIVE_CALL = "active_calls"
    private const val ACTIVE_CALL_NOTIFICATION_ID = 44091

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val callerChannel = NotificationChannel(
                CHANNEL_CALLER_ID,
                context.getString(R.string.channel_caller_id_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_caller_id_desc)
            }
            val spamChannel = NotificationChannel(
                CHANNEL_SPAM_BLOCKED,
                context.getString(R.string.channel_spam_blocked_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.channel_spam_blocked_desc)
            }
            val activeCallChannel = NotificationChannel(
                CHANNEL_ACTIVE_CALL,
                context.getString(R.string.channel_active_call_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_active_call_desc)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(callerChannel)
            manager.createNotificationChannel(spamChannel)
            manager.createNotificationChannel(activeCallChannel)
        }
    }

    fun showActiveCallNotification(context: Context, activeCall: ActiveCallUiState) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val fullScreenIntent = Intent(context, InCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            ACTIVE_CALL_NOTIFICATION_ID,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val answerPendingIntent = PendingIntent.getBroadcast(
            context,
            101,
            Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_ANSWER_CALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val declinePendingIntent = PendingIntent.getBroadcast(
            context,
            102,
            Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE_CALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hangupPendingIntent = PendingIntent.getBroadcast(
            context,
            103,
            Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_HANGUP_CALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val personName = buildString {
            append(activeCall.callerName)
            if (activeCall.isSpamWarning) {
                append(" (Spam Risk)")
            }
        }
        val callerPerson = Person.Builder()
            .setName(personName)
            .setImportant(true)
            .build()

        val callStyle = if (activeCall.state == Call.STATE_RINGING) {
            NotificationCompat.CallStyle.forIncomingCall(
                callerPerson,
                declinePendingIntent,
                answerPendingIntent,
            )
        } else {
            NotificationCompat.CallStyle.forOngoingCall(
                callerPerson,
                hangupPendingIntent,
            )
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.drawable.ic_shield_notification)
            .setContentTitle(personName)
            .setContentText("${activeCall.displayNumber} • ${activeCall.callerSource}")
            .setContentIntent(contentPendingIntent)
            .setFullScreenIntent(contentPendingIntent, activeCall.state == Call.STATE_RINGING)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setStyle(callStyle)
            .addPerson(callerPerson)
            .build()

        NotificationManagerCompat.from(context).notify(ACTIVE_CALL_NOTIFICATION_ID, notification)
    }

    fun dismissActiveCallNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(ACTIVE_CALL_NOTIFICATION_ID)
    }

    fun showCallerIdPopup(context: Context, verdict: CallScreeningVerdict) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            verdict.normalizedNumber.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val isOutgoingSpam = verdict.eventType == "outgoing_spam"
        val title = when {
            verdict.shouldBlock -> "Blocked Call: ${verdict.callerName}"
            isOutgoingSpam -> "Spam Warning (Outgoing): ${verdict.callerName}"
            verdict.isOutgoing -> "Outgoing Call: ${verdict.callerName}"
            else -> "Caller ID: ${verdict.callerName}"
        }
        val stirLabel = when (verdict.stirVerification) {
            "verified" -> "STIR Verified"
            "failed" -> "Spoof Warning"
            else -> "Unverified"
        }
        val body = "${verdict.displayNumber} • Risk ${verdict.riskScore}/100 • $stirLabel"

        val channel = if (verdict.shouldBlock) CHANNEL_SPAM_BLOCKED else CHANNEL_CALLER_ID
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_shield_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$body\n${verdict.reasons.firstOrNull().orEmpty()}"))
            .setPriority(if (verdict.shouldBlock) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(
            verdict.normalizedNumber.hashCode(),
            notification,
        )
    }

    fun showSpamMessageBlocked(context: Context, sender: String, riskScore: Int, reason: String) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            sender.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_SPAM_BLOCKED)
            .setSmallIcon(R.drawable.ic_shield_notification)
            .setContentTitle("Spam Message Blocked ($sender)")
            .setContentText("Risk $riskScore/100 • $reason")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(
            ("sms_$sender").hashCode(),
            notification,
        )
    }

    private fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}
