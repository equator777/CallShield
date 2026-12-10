package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val phoneNumber: String = "",
    val countryCode: String = "",
    val countryIso: String = "",
    val cityState: String = "",
    val onboardingCompleted: Boolean = false,
    val phoneVerified: Boolean = false,
    val twoStepEnabled: Boolean = false,
    val aiAssistantEnabled: Boolean = false,
    val aiVoiceGender: String = "female",
    val aiPersona: String = "calm",
    val aiLanguage: String = "english",
    val aiAutoAnswerUnknown: Boolean = false,
    val aiAutoAnswerSpam: Boolean = true,
    val autoBlockSpamCalls: Boolean = true,
    val autoBlockSpamMessages: Boolean = true,
    val blockAllUnknownCallers: Boolean = false,
    val blockedPrefixes: List<String> = emptyList(),
    val spamThreshold: Long = 70L,
    val callsScreenedCount: Long = 0L,
    val spamBlockedCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class BlockedNumber(
    @DocumentId val id: String = "",
    val userId: String = "",
    val normalizedNumber: String = "",
    val displayNumber: String = "",
    val label: String = "",
    val reason: String = "",
    val blockCalls: Boolean = true,
    val blockMessages: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ScreeningLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val normalizedNumber: String = "",
    val displayNumber: String = "",
    val callerName: String = "",
    val eventType: String = "identified_call",
    val category: String = "other",
    val messagePreview: String = "",
    val riskScore: Long = 0L,
    val stirVerification: String = "unverified",
    @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class SpamReport(
    @DocumentId val id: String = "",
    val userId: String = "",
    val normalizedNumber: String = "",
    val displayNumber: String = "",
    val callerName: String = "",
    val category: String = "scam",
    val reason: String = "",
    val source: String = "manual",
    @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class CallerDirectoryEntry(
    @DocumentId val id: String = "",
    val reporterId: String = "",
    val normalizedNumber: String = "",
    val displayNumber: String = "",
    val callerName: String = "",
    val category: String = "other",
    val lastReportReason: String = "",
    val spamReports: Long = 0L,
    val safeReports: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

enum class CallerCategory(val wireValue: String, val label: String) {
    SCAM("scam", "Scam / Fraud"),
    ROBOCALL("robocall", "Robocall"),
    TELEMARKETER("telemarketer", "Telemarketer"),
    FINANCE("finance", "Finance / Bank"),
    DELIVERY("delivery", "Delivery"),
    BUSINESS("business", "Business"),
    VERIFIED("verified", "Verified"),
    OTHER("other", "Other");

    companion object {
        fun fromWire(value: String): CallerCategory =
            entries.firstOrNull { it.wireValue == value } ?: OTHER
    }
}
