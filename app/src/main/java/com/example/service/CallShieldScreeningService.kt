package com.example.service

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import com.example.data.local.CallShieldDatabase
import com.example.data.local.LocalCallerEntity
import com.example.data.local.LocalScreeningLogEntity
import com.example.domain.SpamAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

class CallShieldScreeningService : CallScreeningService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onScreenCall(callDetails: Call.Details) {
        val isOutgoing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            callDetails.callDirection == Call.Details.DIRECTION_OUTGOING
        } else {
            false
        }

        val gatewayNumber = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            callDetails.gatewayInfo?.originalAddress?.schemeSpecificPart
        } else {
            null
        }
        val rawNumber = gatewayNumber?.takeIf { it.isNotBlank() }
            ?: callDetails.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() }
            ?: "Unknown"
        val carrierDisplayName = callDetails.callerDisplayName?.toString()
        val stirStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (callDetails.callerNumberVerificationStatus) {
                Connection.VERIFICATION_STATUS_PASSED -> SpamAnalyzer.STIR_VERIFIED
                Connection.VERIFICATION_STATUS_FAILED -> SpamAnalyzer.STIR_FAILED
                else -> SpamAnalyzer.STIR_NOT_VERIFIED
            }
        } else {
            SpamAnalyzer.STIR_NOT_VERIFIED
        }

        serviceScope.launch {
            var responded = false
            try {
                val appContext = applicationContext
                val db = CallShieldDatabase.getInstance(appContext)
                val countryCode = ContactLookupHelper.deviceCountryCallingCode(appContext)
                val candidates = SpamAnalyzer.candidatePhoneKeys(rawNumber, countryCode)
                val last10 = SpamAnalyzer.last10Digits(rawNumber)
                val blocked = db.blockedDao().findByCandidatesOrSuffix(candidates, last10)
                val cachedDirectory = db.callerDao().findByCandidatesOrSuffix(candidates, last10)
                val contactName = ContactLookupHelper.lookupDeviceContactName(appContext, rawNumber)
                val effectiveCarrierName = carrierDisplayName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: ContactLookupHelper.lookupCallLogCachedName(appContext, rawNumber)
                val prefs = db.prefsDao().getPrefs()

                val uid = prefs?.activeUserId?.takeIf { it.isNotBlank() }.orEmpty()
                val logId = UUID.randomUUID().toString()

                val verdict = SpamAnalyzer.analyzeCall(
                    rawNumber = rawNumber,
                    stirStatus = stirStatus,
                    blockedEntry = blocked,
                    directoryEntry = cachedDirectory,
                    autoBlockSpamCalls = prefs?.autoBlockSpamCalls ?: true,
                    blockAllUnknownCallers = prefs?.blockAllUnknownCallers ?: false,
                    blockedPrefixes = prefs?.prefixList() ?: emptyList(),
                    threshold = prefs?.spamThreshold ?: 70,
                    carrierCallerName = effectiveCarrierName,
                    contactName = contactName,
                    isOutgoing = isOutgoing,
                )

                val now = System.currentTimeMillis()
                if (uid.isNotBlank()) {
                    db.screeningLogDao().insert(
                        LocalScreeningLogEntity(
                            id = logId,
                            userId = uid,
                            normalizedNumber = verdict.normalizedNumber,
                            displayNumber = verdict.displayNumber,
                            callerName = verdict.callerName,
                            eventType = verdict.eventType,
                            category = verdict.category,
                            messagePreview = verdict.reasons.joinToString(" • ").take(300),
                            riskScore = verdict.riskScore,
                            stirVerification = verdict.stirVerification,
                            timestampMillis = now,
                            syncedToCloud = true,
                        )
                    )
                    db.userDao().incrementCounters(
                        userId = uid,
                        spamDelta = if (verdict.shouldBlock) 1L else 0L,
                        now = now,
                    )
                }

                if (verdict.callerName !in setOf("Unknown", "Unknown Caller", "Suspected Spam") &&
                    cachedDirectory == null
                ) {
                    db.callerDao().upsert(
                        LocalCallerEntity(
                            normalizedNumber = verdict.normalizedNumber,
                            displayNumber = verdict.displayNumber,
                            callerName = verdict.callerName,
                            category = verdict.category,
                            lastReportReason = verdict.reasons.firstOrNull() ?: "Caller ID",
                            spamReports = 0L,
                            safeReports = 1L,
                            updatedAtMillis = now,
                        )
                    )
                }

                try {
                    ScreeningNotificationHelper.showCallerIdPopup(appContext, verdict)
                } catch (_: Exception) {
                    // Notification failure must never block respondToCall().
                }

                val response = if (verdict.shouldBlock) {
                    CallResponse.Builder()
                        .setDisallowCall(true)
                        .setRejectCall(true)
                        .setSilenceCall(true)
                        .setSkipCallLog(false)
                        .setSkipNotification(true)
                        .build()
                } else {
                    CallResponse.Builder()
                        .setDisallowCall(false)
                        .setRejectCall(false)
                        .setSilenceCall(false)
                        .setSkipCallLog(false)
                        .setSkipNotification(false)
                        .build()
                }

                respondToCall(callDetails, response)
                responded = true
            } finally {
                if (!responded) {
                    try {
                        respondToCall(callDetails, CallResponse.Builder().build())
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}
