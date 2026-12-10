package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.Connection
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import androidx.core.content.ContextCompat
import com.example.data.local.CallShieldDatabase
import com.example.data.local.LocalCallerEntity
import com.example.data.local.LocalScreeningLogEntity
import com.example.domain.SpamAnalyzer
import com.example.ui.InCallActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs

data class ActiveCallUiState(
    val callId: String,
    val rawNumber: String,
    val displayNumber: String,
    val callerName: String,
    val callerSource: String,
    val category: String,
    val riskScore: Int,
    val isSpamWarning: Boolean,
    val stirVerification: String,
    val isOutgoing: Boolean,
    val state: Int,
    val connectTimeMillis: Long,
    val isMuted: Boolean,
    val isSpeakerOn: Boolean,
    val canHold: Boolean,
    val isRecording: Boolean = false,
    val recordingStartedAtMillis: Long = 0L,
    val recordingPermissionNeeded: Boolean = false,
    val recordingError: String? = null,
)

object CallManager {

    private val UNKNOWN_NAMES = setOf("Unknown", "Unknown Caller", "Suspected Spam")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var inCallService: InCallService? = null
    private var activeTelecomCall: Call? = null
    private var activeCallback: Call.Callback? = null

    private val _activeCall = MutableStateFlow<ActiveCallUiState?>(null)
    val activeCall: StateFlow<ActiveCallUiState?> = _activeCall.asStateFlow()

    private val _callHistoryRefreshTick = MutableStateFlow(0L)
    val callHistoryRefreshTick: StateFlow<Long> = _callHistoryRefreshTick.asStateFlow()

    fun attachService(service: InCallService) {
        inCallService = service
    }

    fun detachService(service: InCallService) {
        if (inCallService === service) {
            inCallService = null
        }
    }

    fun onCallAdded(service: InCallService, call: Call) {
        inCallService = service
        activeTelecomCall?.let { prev ->
            activeCallback?.let { cb -> prev.unregisterCallback(cb) }
        }
        activeTelecomCall = call

        val callId = UUID.randomUUID().toString()
        val state = readCallState(call)
        val details = call.details
        val isOutgoing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            details.callDirection == Call.Details.DIRECTION_OUTGOING
        } else {
            state == Call.STATE_DIALING || state == Call.STATE_CONNECTING || state == Call.STATE_SELECT_PHONE_ACCOUNT
        }
        val gatewayNumber = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            details.gatewayInfo?.originalAddress?.schemeSpecificPart
        } else {
            null
        }
        val rawNumber = gatewayNumber?.takeIf { it.isNotBlank() }
            ?: details.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() }
            ?: "Unknown"

        val carrierDisplayName = details.callerDisplayName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val telecomContactName = details.contactDisplayName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val initialDisplayName = telecomContactName ?: carrierDisplayName

        val stirStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (details.callerNumberVerificationStatus) {
                Connection.VERIFICATION_STATUS_PASSED -> SpamAnalyzer.STIR_VERIFIED
                Connection.VERIFICATION_STATUS_FAILED -> SpamAnalyzer.STIR_FAILED
                else -> SpamAnalyzer.STIR_NOT_VERIFIED
            }
        } else {
            SpamAnalyzer.STIR_NOT_VERIFIED
        }

        val initialDisplay = if (rawNumber == "Unknown") "Private Number" else SpamAnalyzer.formatDisplayNumber(rawNumber)
        val audioState = readAudioState(service)
        val canHold = (details.callCapabilities and Call.Details.CAPABILITY_SUPPORT_HOLD) != 0
        val appContext = service.applicationContext

        val initialName = initialDisplayName ?: initialDisplay
        val recResult = if (CallRecorderManager.isAutoRecordEnabled(appContext)) {
            CallRecorderManager.startRecording(
                context = appContext,
                callId = callId,
                rawNumber = rawNumber,
                displayNumber = initialDisplay,
                callerName = initialName,
                isOutgoing = isOutgoing,
            )
        } else {
            null
        }

        val initialUi = ActiveCallUiState(
            callId = callId,
            rawNumber = rawNumber,
            displayNumber = initialDisplay,
            callerName = initialName,
            callerSource = when {
                telecomContactName != null -> "Saved Contact"
                carrierDisplayName != null -> "Carrier Caller ID"
                else -> "Identifying..."
            },
            category = "other",
            riskScore = 0,
            isSpamWarning = false,
            stirVerification = when (stirStatus) {
                SpamAnalyzer.STIR_VERIFIED -> "verified"
                SpamAnalyzer.STIR_FAILED -> "failed"
                else -> "unverified"
            },
            isOutgoing = isOutgoing,
            state = state,
            connectTimeMillis = details.connectTimeMillis,
            isMuted = audioState?.isMuted == true,
            isSpeakerOn = audioState?.route == CallAudioState.ROUTE_SPEAKER,
            canHold = canHold,
            isRecording = recResult?.started == true,
            recordingStartedAtMillis = recResult?.startedAtMillis ?: 0L,
            recordingPermissionNeeded = recResult?.permissionRequired == true,
            recordingError = recResult?.error,
        )
        _activeCall.value = initialUi

        val callback = object : Call.Callback() {
            override fun onStateChanged(call: Call, newState: Int) {
                val current = _activeCall.value ?: return
                val appCtx = inCallService?.applicationContext
                val isEnding = newState == Call.STATE_DISCONNECTED || newState == Call.STATE_DISCONNECTING
                val activeRestart = if (isEnding && appCtx != null) {
                    CallRecorderManager.stopRecording(appCtx, current.callId, saveToDb = true)
                    null
                } else if (newState == Call.STATE_ACTIVE && appCtx != null && current.isRecording) {
                    CallRecorderManager.onCallActivated(appCtx, current.callId)
                } else {
                    null
                }
                val updated = current.copy(
                    state = newState,
                    connectTimeMillis = call.details.connectTimeMillis.takeIf { it > 0L }
                        ?: if (newState == Call.STATE_ACTIVE && current.connectTimeMillis == 0L) System.currentTimeMillis() else current.connectTimeMillis,
                    canHold = (call.details.callCapabilities and Call.Details.CAPABILITY_SUPPORT_HOLD) != 0,
                    isRecording = if (isEnding) false else CallRecorderManager.isRecordingCall(current.callId),
                    recordingStartedAtMillis = activeRestart?.startedAtMillis ?: current.recordingStartedAtMillis,
                    recordingError = activeRestart?.error ?: current.recordingError,
                )
                _activeCall.value = updated
                if (appCtx != null) {
                    if (isEnding) {
                        ScreeningNotificationHelper.dismissActiveCallNotification(appCtx)
                    } else {
                        ScreeningNotificationHelper.showActiveCallNotification(appCtx, updated)
                    }
                }
            }

            override fun onDetailsChanged(call: Call, details: Call.Details) {
                val current = _activeCall.value ?: return
                val updatedConnect = details.connectTimeMillis.takeIf { it > 0L } ?: current.connectTimeMillis
                val updated = current.copy(
                    connectTimeMillis = updatedConnect,
                    canHold = (details.callCapabilities and Call.Details.CAPABILITY_SUPPORT_HOLD) != 0,
                )
                _activeCall.value = updated

                val newGateway = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    details.gatewayInfo?.originalAddress?.schemeSpecificPart
                } else {
                    null
                }
                val newNumber = newGateway?.takeIf { it.isNotBlank() }
                    ?: details.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() }
                    ?: current.rawNumber
                val newCarrierName = details.callerDisplayName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val newContactName = details.contactDisplayName?.toString()?.trim()?.takeIf { it.isNotEmpty() }

                val numberNewlyResolved = newNumber != "Unknown" &&
                    (current.rawNumber == "Unknown" || !SpamAnalyzer.phoneKeysMatch(newNumber, current.rawNumber))
                val nameNewlyResolved = (newCarrierName != null || newContactName != null) &&
                    (current.callerName in UNKNOWN_NAMES || current.callerName == current.displayNumber || current.callerName == "Private Number")

                if (numberNewlyResolved || nameNewlyResolved) {
                    val appCtx = inCallService?.applicationContext ?: return
                    scope.launch {
                        resolveAndLogCall(
                            appContext = appCtx,
                            callId = current.callId,
                            rawNumber = newNumber,
                            carrierDisplayName = newCarrierName,
                            telecomContactName = newContactName,
                            stirStatus = stirStatus,
                            isOutgoing = isOutgoing,
                        )
                    }
                }
            }
        }
        activeCallback = callback
        call.registerCallback(callback)

        val serviceAppContext = service.applicationContext
        ScreeningNotificationHelper.showActiveCallNotification(serviceAppContext, initialUi)
        launchInCallUi(serviceAppContext)

        scope.launch {
            resolveAndLogCall(
                appContext = serviceAppContext,
                callId = callId,
                rawNumber = rawNumber,
                carrierDisplayName = carrierDisplayName,
                telecomContactName = telecomContactName,
                stirStatus = stirStatus,
                isOutgoing = isOutgoing,
            )
        }
    }

    fun onCallRemoved(service: InCallService, call: Call) {
        if (activeTelecomCall === call) {
            val currentId = _activeCall.value?.callId
            CallRecorderManager.stopRecording(service.applicationContext, currentId, saveToDb = true)
            activeCallback?.let { call.unregisterCallback(it) }
            activeTelecomCall = null
            activeCallback = null
            _activeCall.value = _activeCall.value?.copy(
                state = Call.STATE_DISCONNECTED,
                isRecording = false,
            )
            ScreeningNotificationHelper.dismissActiveCallNotification(service.applicationContext)
            _callHistoryRefreshTick.value = System.currentTimeMillis()
            scope.launch {
                kotlinx.coroutines.delay(900L)
                if (activeTelecomCall == null) {
                    _activeCall.value = null
                }
                _callHistoryRefreshTick.value = System.currentTimeMillis()
            }
        } else {
            _callHistoryRefreshTick.value = System.currentTimeMillis()
        }
    }

    @Suppress("DEPRECATION")
    fun onCallAudioStateChanged(audioState: CallAudioState?) {
        val current = _activeCall.value ?: return
        if (audioState == null) return
        _activeCall.value = current.copy(
            isMuted = audioState.isMuted,
            isSpeakerOn = audioState.route == CallAudioState.ROUTE_SPEAKER,
        )
    }

    fun answer() {
        activeTelecomCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    fun reject() {
        val call = activeTelecomCall ?: return
        if (readCallState(call) == Call.STATE_RINGING) {
            call.reject(false, null)
        } else {
            call.disconnect()
        }
    }

    fun disconnect() {
        val call = activeTelecomCall ?: return
        if (readCallState(call) == Call.STATE_RINGING) {
            call.reject(false, null)
        } else {
            call.disconnect()
        }
    }

    fun toggleHold() {
        val call = activeTelecomCall ?: return
        if (readCallState(call) == Call.STATE_HOLDING) {
            call.unhold()
        } else {
            call.hold()
        }
    }

    fun toggleMute() {
        val service = inCallService ?: return
        val nextMuted = !(_activeCall.value?.isMuted ?: false)
        service.setMuted(nextMuted)
        _activeCall.value = _activeCall.value?.copy(isMuted = nextMuted)
    }

    @Suppress("DEPRECATION")
    fun toggleSpeaker() {
        val currentlySpeaker = _activeCall.value?.isSpeakerOn ?: false
        setSpeakerEnabled(!currentlySpeaker)
    }

    @Suppress("DEPRECATION")
    fun setSpeakerEnabled(enabled: Boolean) {
        val service = inCallService ?: return
        val targetRoute = if (enabled) {
            CallAudioState.ROUTE_SPEAKER
        } else {
            CallAudioState.ROUTE_WIRED_OR_EARPIECE
        }
        service.setAudioRoute(targetRoute)
        _activeCall.value = _activeCall.value?.copy(isSpeakerOn = enabled)
    }

    fun playDtmf(digit: Char) {
        activeTelecomCall?.playDtmfTone(digit)
    }

    fun stopDtmf() {
        activeTelecomCall?.stopDtmfTone()
    }

    fun toggleRecording(context: Context) {
        val current = _activeCall.value ?: return
        val appContext = context.applicationContext
        if (CallRecorderManager.isRecordingCall(current.callId)) {
            val saveCaptured = current.state != Call.STATE_RINGING
            CallRecorderManager.stopRecording(appContext, current.callId, saveToDb = saveCaptured)
            _activeCall.value = current.copy(
                isRecording = false,
                recordingStartedAtMillis = 0L,
                recordingError = null,
            )
            _callHistoryRefreshTick.value = System.currentTimeMillis()
        } else {
            val result = CallRecorderManager.startRecording(
                context = appContext,
                callId = current.callId,
                rawNumber = current.rawNumber,
                displayNumber = current.displayNumber,
                callerName = current.callerName,
                isOutgoing = current.isOutgoing,
            )
            _activeCall.value = current.copy(
                isRecording = result.started,
                recordingStartedAtMillis = result.startedAtMillis,
                recordingPermissionNeeded = result.permissionRequired,
                recordingError = result.error,
            )
        }
    }

    fun retryAutoRecordingIfNeeded(context: Context) {
        val current = _activeCall.value ?: return
        if (current.isRecording || current.recordingError == null) return
        if (current.state == Call.STATE_DISCONNECTED || current.state == Call.STATE_DISCONNECTING) return
        val appContext = context.applicationContext
        if (!CallRecorderManager.isAutoRecordEnabled(appContext) ||
            !CallRecorderManager.hasRecordAudioPermission(appContext)
        ) {
            return
        }
        val result = CallRecorderManager.startRecording(
            context = appContext,
            callId = current.callId,
            rawNumber = current.rawNumber,
            displayNumber = current.displayNumber,
            callerName = current.callerName,
            isOutgoing = current.isOutgoing,
        )
        _activeCall.value = current.copy(
            isRecording = result.started,
            recordingStartedAtMillis = result.startedAtMillis,
            recordingPermissionNeeded = result.permissionRequired,
            recordingError = result.error,
        )
    }

    @SuppressLint("MissingPermission")
    fun placeOutgoingCall(context: Context, rawNumber: String): Result<Unit> = runCatching {
        val cleaned = rawNumber.trim()
        require(cleaned.isNotEmpty()) { "Enter a phone number to dial." }
        val uri = Uri.fromParts("tel", cleaned, null)

        val hasCallPhone = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCallPhone) {
            val telecom = context.getSystemService(TelecomManager::class.java)
            if (telecom != null) {
                try {
                    telecom.placeCall(uri, Bundle())
                    return@runCatching
                } catch (_: SecurityException) {
                    // Fall through to ACTION_CALL / ACTION_DIAL below
                }
            }
            val callIntent = Intent(Intent.ACTION_CALL, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(callIntent)
        } else {
            val dialIntent = Intent(Intent.ACTION_DIAL, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(dialIntent)
        }
    }

    private fun launchInCallUi(context: Context) {
        try {
            val intent = Intent(context, InCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            // Foreground CallStyle notification still delivers full-screen / tap access.
        }
    }

    private suspend fun resolveAndLogCall(
        appContext: Context,
        callId: String,
        rawNumber: String,
        carrierDisplayName: String?,
        telecomContactName: String?,
        stirStatus: Int,
        isOutgoing: Boolean,
    ) {
        try {
            val db = CallShieldDatabase.getInstance(appContext)
            val countryCode = ContactLookupHelper.deviceCountryCallingCode(appContext)
            val candidates = SpamAnalyzer.candidatePhoneKeys(rawNumber, countryCode)
            val last10 = SpamAnalyzer.last10Digits(rawNumber)
            val blocked = db.blockedDao().findByCandidatesOrSuffix(candidates, last10)
            val directory = db.callerDao().findByCandidatesOrSuffix(candidates, last10)
            val contactName = ContactLookupHelper.lookupDeviceContactName(appContext, rawNumber) ?: telecomContactName
            val effectiveCarrierName = carrierDisplayName?.trim()?.takeIf { it.isNotEmpty() }
                ?: ContactLookupHelper.lookupCallLogCachedName(appContext, rawNumber)
            val prefs = db.prefsDao().getPrefs()

            val verdict = SpamAnalyzer.analyzeCall(
                rawNumber = rawNumber,
                stirStatus = stirStatus,
                blockedEntry = blocked,
                directoryEntry = directory,
                autoBlockSpamCalls = prefs?.autoBlockSpamCalls ?: true,
                blockAllUnknownCallers = prefs?.blockAllUnknownCallers ?: false,
                blockedPrefixes = prefs?.prefixList() ?: emptyList(),
                threshold = prefs?.spamThreshold ?: 70,
                carrierCallerName = effectiveCarrierName,
                contactName = contactName,
                isOutgoing = isOutgoing,
            )

            val sourceLabel = when {
                blocked != null && blocked.blockCalls -> "Personal Blocklist"
                contactName != null -> "Saved Contact"
                directory != null && directory.spamReports > directory.safeReports ->
                    "${directory.spamReports} Spam Reports"
                directory != null -> "Verified Caller"
                effectiveCarrierName != null -> "Carrier Caller ID"
                verdict.riskScore >= 70 -> "Suspected Spam"
                else -> "Unknown Number"
            }

            CallRecorderManager.updateActiveRecordingMeta(
                callId = callId,
                rawNumber = rawNumber,
                displayNumber = verdict.displayNumber,
                callerName = verdict.callerName,
            )
            if (verdict.callerName !in UNKNOWN_NAMES) {
                try {
                    db.callRecordingDao().updateCallerInfo(callId, verdict.callerName, verdict.displayNumber)
                } catch (_: Exception) {
                }
            }

            if (verdict.callerName !in UNKNOWN_NAMES && directory == null) {
                db.callerDao().upsert(
                    LocalCallerEntity(
                        normalizedNumber = verdict.normalizedNumber,
                        displayNumber = verdict.displayNumber,
                        callerName = verdict.callerName,
                        category = verdict.category,
                        lastReportReason = sourceLabel,
                        spamReports = 0L,
                        safeReports = 1L,
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                )
            }

            _activeCall.value?.let { current ->
                if (current.callId == callId) {
                    val updated = current.copy(
                        rawNumber = rawNumber,
                        displayNumber = verdict.displayNumber,
                        callerName = verdict.callerName,
                        callerSource = sourceLabel,
                        category = verdict.category,
                        riskScore = verdict.riskScore,
                        isSpamWarning = verdict.riskScore >= (prefs?.spamThreshold ?: 70) || blocked?.blockCalls == true,
                        stirVerification = verdict.stirVerification,
                    )
                    _activeCall.value = updated
                    if (updated.state != Call.STATE_DISCONNECTED && updated.state != Call.STATE_DISCONNECTING) {
                        ScreeningNotificationHelper.showActiveCallNotification(appContext, updated)
                    }
                }
            }

            val uid = prefs?.activeUserId?.takeIf { it.isNotBlank() }.orEmpty()
            if (uid.isNotBlank()) {
                val now = System.currentTimeMillis()
                val recentLogs = db.screeningLogDao()
                    .findRecentByCandidatesOrSuffix(uid, candidates, last10)
                    .filter { abs(now - it.timestampMillis) < 15_000L }

                val preview = verdict.reasons.joinToString(" • ").take(300)
                if (recentLogs.isEmpty()) {
                    db.screeningLogDao().insert(
                        LocalScreeningLogEntity(
                            id = callId,
                            userId = uid,
                            normalizedNumber = verdict.normalizedNumber,
                            displayNumber = verdict.displayNumber,
                            callerName = verdict.callerName,
                            eventType = verdict.eventType,
                            category = verdict.category,
                            messagePreview = preview,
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
                } else if (verdict.callerName !in UNKNOWN_NAMES) {
                    val staleEntry = recentLogs.firstOrNull { it.callerName in UNKNOWN_NAMES }
                    if (staleEntry != null) {
                        db.screeningLogDao().insert(
                            staleEntry.copy(
                                callerName = verdict.callerName,
                                eventType = verdict.eventType,
                                category = verdict.category,
                                messagePreview = preview,
                                riskScore = verdict.riskScore,
                            )
                        )
                    }
                }
                _callHistoryRefreshTick.value = System.currentTimeMillis()
            }
        } catch (_: Exception) {
            // Non-fatal: active call UI still stays functional
        }
    }

    @Suppress("DEPRECATION")
    private fun readCallState(call: Call): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details.state
        } else {
            call.state
        }
    }

    @Suppress("DEPRECATION")
    private fun readAudioState(service: InCallService): CallAudioState? {
        return try {
            service.callAudioState
        } catch (_: Exception) {
            null
        }
    }
}
