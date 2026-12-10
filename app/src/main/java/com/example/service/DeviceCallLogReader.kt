package com.example.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import androidx.core.content.ContextCompat
import com.example.data.local.CallShieldDatabase
import com.example.data.model.ScreeningLog
import com.example.domain.SpamAnalyzer
import com.google.firebase.Timestamp
import java.util.Date

object DeviceCallLogReader {

    fun hasCallLogPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG,
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun readRecentCalls(
        context: Context,
        userId: String,
        localDb: CallShieldDatabase,
        limit: Int = 100,
    ): List<ScreeningLog> {
        if (!hasCallLogPermission(context)) return emptyList()

        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
        )

        val entries = mutableListOf<ScreeningLog>()
        try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC",
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
                val numberIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                val durationIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)

                while (cursor.moveToNext() && entries.size < limit) {
                    val sysId = if (idIdx >= 0) cursor.getLong(idIdx) else entries.size.toLong()
                    val rawNumber = (if (numberIdx >= 0) cursor.getString(numberIdx) else null)
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: "Private Number"
                    val cachedName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                        ?.trim()
                        ?.takeIf {
                            it.isNotEmpty() &&
                                !it.equals("unknown", ignoreCase = true) &&
                                !it.equals("unknown caller", ignoreCase = true) &&
                                !it.equals("private number", ignoreCase = true)
                        }
                    val callType = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.INCOMING_TYPE
                    val callDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else System.currentTimeMillis()
                    val durationSec = if (durationIdx >= 0) cursor.getLong(durationIdx) else 0L

                    val isOutgoing = callType == CallLog.Calls.OUTGOING_TYPE
                    val isBlockedOrRejected = callType == CallLog.Calls.BLOCKED_TYPE ||
                        callType == CallLog.Calls.REJECTED_TYPE
                    val isMissed = callType == CallLog.Calls.MISSED_TYPE

                    val candidates = SpamAnalyzer.candidatePhoneKeys(rawNumber)
                    val last10 = SpamAnalyzer.last10Digits(rawNumber)
                    val normalized = SpamAnalyzer.normalizePhoneKey(rawNumber)
                    val displayNumber = if (rawNumber == "Private Number") rawNumber else SpamAnalyzer.formatDisplayNumber(rawNumber)

                    val blocked = localDb.blockedDao().findByCandidatesOrSuffix(candidates, last10)
                    val directory = localDb.callerDao().findByCandidatesOrSuffix(candidates, last10)
                    val contactName = ContactLookupHelper.lookupDeviceContactName(context, rawNumber) ?: cachedName

                    val isSpamDirectory = directory != null && directory.spamReports > directory.safeReports
                    val isSpam = isBlockedOrRejected || (blocked?.blockCalls == true) || isSpamDirectory

                    val callerName = when {
                        contactName != null -> contactName
                        directory != null -> directory.callerName
                        blocked != null && blocked.label.isNotBlank() -> blocked.label
                        isSpam -> "Suspected Spam"
                        else -> "Unknown Caller"
                    }

                    val category = when {
                        contactName != null -> "verified"
                        directory != null -> directory.category
                        isSpam -> "scam"
                        else -> "other"
                    }

                    val riskScore = when {
                        blocked?.blockCalls == true -> 100L
                        isBlockedOrRejected -> 85L
                        isSpamDirectory -> 80L
                        contactName != null -> 0L
                        else -> 15L
                    }

                    val eventType = when {
                        isOutgoing && isSpam -> "outgoing_spam"
                        isOutgoing && callerName != "Unknown Caller" -> "outgoing_identified"
                        isOutgoing -> "outgoing_unknown"
                        isSpam -> "blocked_call"
                        callerName != "Unknown Caller" -> "identified_call"
                        else -> "allowed_call"
                    }

                    val directionLabel = when {
                        isOutgoing -> "Outgoing call"
                        isBlockedOrRejected -> "Blocked / Rejected call"
                        isMissed -> "Missed call"
                        else -> "Incoming call"
                    }
                    val durationLabel = formatDuration(durationSec)
                    val preview = if (durationLabel != null) {
                        "$directionLabel • $durationLabel"
                    } else {
                        directionLabel
                    }

                    entries.add(
                        ScreeningLog(
                            id = "sys_${sysId}_${callDate}",
                            userId = userId,
                            normalizedNumber = normalized,
                            displayNumber = displayNumber,
                            callerName = callerName,
                            eventType = eventType,
                            category = category,
                            messagePreview = preview,
                            riskScore = riskScore,
                            stirVerification = "unverified",
                            createdAt = Timestamp(Date(callDate)),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return entries
    }

    private fun formatDuration(seconds: Long): String? {
        if (seconds <= 0L) return null
        val mins = seconds / 60L
        val secs = seconds % 60L
        return if (mins > 0L) "${mins}m ${secs}s" else "${secs}s"
    }
}
