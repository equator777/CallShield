package com.example.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.data.local.CallShieldDatabase
import com.example.data.local.LocalScreeningLogEntity
import com.example.domain.SpamAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

class CallShieldNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val smsPackages = setOf(
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.samsung.android.messaging",
        "com.android.messaging",
        "com.oneplus.mms",
        "com.miui.mms",
    )

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == applicationContext.packageName) return

        val notification = sbn.notification ?: return
        val isMessageCategory = notification.category == Notification.CATEGORY_MESSAGE
        val isKnownSmsApp = sbn.packageName in smsPackages
        if (!isMessageCategory && !isKnownSmsApp) return

        val extras = notification.extras ?: return
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()

        if (sender.isBlank() || body.isBlank()) return

        serviceScope.launch {
            val appContext = applicationContext
            val db = CallShieldDatabase.getInstance(appContext)
            val candidates = SpamAnalyzer.candidatePhoneKeys(sender)
            val blocked = candidates.firstNotNullOfOrNull { db.blockedDao().getByNumber(it) }
            val directory = candidates.firstNotNullOfOrNull { db.callerDao().getByNumber(it) }
            val prefs = db.prefsDao().getPrefs()

            val verdict = SpamAnalyzer.analyzeMessage(
                rawSender = sender,
                body = body,
                blockedEntry = blocked,
                directoryEntry = directory,
                autoBlockSpamMessages = prefs?.autoBlockSpamMessages ?: true,
                blockedPrefixes = prefs?.prefixList() ?: emptyList(),
                threshold = prefs?.spamThreshold ?: 70,
            )

            if (verdict.isSpam) {
                try {
                    cancelNotification(sbn.key)
                } catch (_: Exception) {
                    // Notification may have already been dismissed by user/system
                }

                val uid = prefs?.activeUserId?.takeIf { it.isNotBlank() }.orEmpty()
                val logId = UUID.randomUUID().toString()
                val preview = body.take(260)
                val now = System.currentTimeMillis()
                if (uid.isNotBlank()) {
                    db.screeningLogDao().insert(
                        LocalScreeningLogEntity(
                            id = logId,
                            userId = uid,
                            normalizedNumber = verdict.normalizedSender,
                            displayNumber = verdict.displaySender,
                            callerName = verdict.senderLabel,
                            eventType = "blocked_sms",
                            category = verdict.category,
                            messagePreview = preview,
                            riskScore = verdict.riskScore,
                            stirVerification = "unverified",
                            timestampMillis = now,
                            syncedToCloud = true,
                        )
                    )
                    db.userDao().incrementCounters(userId = uid, spamDelta = 1L, now = now)
                }

                ScreeningNotificationHelper.showSpamMessageBlocked(
                    context = appContext,
                    sender = verdict.displaySender,
                    riskScore = verdict.riskScore,
                    reason = verdict.reasons.firstOrNull() ?: "Detected spam pattern",
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}
