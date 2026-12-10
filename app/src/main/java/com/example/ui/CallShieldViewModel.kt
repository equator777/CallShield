package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.CallShieldDatabase
import com.example.data.local.LocalAiCallSessionEntity
import com.example.data.local.LocalCallRecordingEntity
import com.example.data.local.LocalCallerEntity
import com.example.data.local.LocalProtectionPrefsEntity
import com.example.data.model.BlockedNumber
import com.example.data.model.CallerDirectoryEntry
import com.example.data.model.ScreeningLog
import com.example.data.model.SpamReport
import com.example.data.model.UserProfile
import com.example.data.repository.CallShieldRepository
import com.example.domain.CallScreeningVerdict
import com.example.domain.MessageScreeningVerdict
import com.example.domain.SpamAnalyzer
import com.example.service.CallManager
import com.example.service.CallRecorderManager
import com.example.ui.components.DialerCallerPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface LookupUiState {
    data object Idle : LookupUiState
    data object Loading : LookupUiState
    data class Found(
        val entry: CallerDirectoryEntry,
        val isBlocked: Boolean,
        val isFromDeviceContacts: Boolean = false,
        val deviceContactName: String? = null,
    ) : LookupUiState
    data class NotFound(
        val normalizedNumber: String,
        val displayNumber: String,
        val hasContactsPermission: Boolean = true,
    ) : LookupUiState
    data class Error(val message: String) : LookupUiState
}

enum class CallLogFilter(val label: String) {
    ALL("All"),
    IDENTIFIED("Identified"),
    UNKNOWN("Unknown"),
    SPAM("Spam"),
    RECORDED("Recorded"),
}

enum class SpamHistoryFilter(val label: String) {
    ALL("All Spam"),
    CALLS("Blocked Calls"),
    MESSAGES("Blocked Messages"),
}

class CallShieldViewModel(
    private val repository: CallShieldRepository,
    private val localDb: CallShieldDatabase,
    private val currentUserId: String,
    private val contactLookup: (String) -> String? = { null },
    private val callLogNameLookup: (String) -> String? = { null },
    private val hasContactsPermission: () -> Boolean = { false },
    private val readDeviceCallLogs: suspend () -> List<ScreeningLog> = { emptyList() },
) : ViewModel() {

    private val _deviceCallLogs = MutableStateFlow<List<ScreeningLog>>(emptyList())

    val userProfile: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing profile", error)
            emit(UiState.Error(error.message ?: "Failed to load profile"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading,
        )

    val aiCallSessions: StateFlow<List<LocalAiCallSessionEntity>> = repository.observeAiCallSessions(currentUserId)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList(),
        )

    val callRecordings: StateFlow<List<LocalCallRecordingEntity>> = localDb.callRecordingDao().observeAll()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList(),
        )

    val autoRecordCalls: StateFlow<Boolean> = CallRecorderManager.autoRecordEnabled
    val playingRecordingId: StateFlow<String?> = CallRecorderManager.playingRecordingId

    val screeningLogs: StateFlow<UiState<List<ScreeningLog>>> = combine(
        repository.observeScreeningLogs(currentUserId),
        _deviceCallLogs,
        localDb.callerDao().observeRecent(),
    ) { shieldLogs, sysLogs, recentCallers ->
        val shieldKeys = shieldLogs.map { log ->
            log.normalizedNumber to (log.createdAt?.toDate()?.time ?: 0L)
        }
        val sysOnly = sysLogs.filter { sys ->
            val sysTime = sys.createdAt?.toDate()?.time ?: 0L
            shieldKeys.none { (norm, shieldTime) ->
                SpamAnalyzer.phoneKeysMatch(norm, sys.normalizedNumber) && abs(sysTime - shieldTime) <= 20_000L
            }
        }

        val callerByKey = recentCallers.associateBy { it.normalizedNumber }
        val callerByLast10 = recentCallers
            .mapNotNull { entry ->
                val tail = SpamAnalyzer.last10Digits(entry.normalizedNumber)
                if (tail.length == 10) tail to entry else null
            }
            .toMap()
        val sysNamedByKey = sysLogs
            .filter { it.callerName !in UNKNOWN_NAMES }
            .associateBy { it.normalizedNumber }
        val sysNamedByLast10 = sysLogs
            .filter { it.callerName !in UNKNOWN_NAMES }
            .mapNotNull { entry ->
                val tail = SpamAnalyzer.last10Digits(entry.normalizedNumber)
                if (tail.length == 10) tail to entry else null
            }
            .toMap()

        val enriched = (shieldLogs + sysOnly).map { log ->
            if (log.callerName !in UNKNOWN_NAMES) {
                log
            } else {
                val numberInput = log.displayNumber.ifBlank { log.normalizedNumber }
                val keys = SpamAnalyzer.candidatePhoneKeys(numberInput) + log.normalizedNumber
                val tail = SpamAnalyzer.last10Digits(numberInput).ifEmpty { SpamAnalyzer.last10Digits(log.normalizedNumber) }
                val resolvedFromSys = keys.firstNotNullOfOrNull { sysNamedByKey[it]?.callerName }
                    ?: sysNamedByLast10[tail]?.callerName
                val resolvedFromDir = keys.firstNotNullOfOrNull { callerByKey[it]?.callerName }
                    ?: callerByLast10[tail]?.callerName
                val resolvedFromContacts = contactLookup(numberInput)
                val resolvedFromCallLog = callLogNameLookup(numberInput)
                val resolvedName = resolvedFromContacts ?: resolvedFromDir ?: resolvedFromSys ?: resolvedFromCallLog
                if (resolvedName != null && resolvedName !in UNKNOWN_NAMES) {
                    val upgradedType = when (log.eventType) {
                        "allowed_call" -> "identified_call"
                        "outgoing_unknown" -> "outgoing_identified"
                        else -> log.eventType
                    }
                    log.copy(
                        callerName = resolvedName,
                        eventType = upgradedType,
                        category = if (log.category == "other") "verified" else log.category,
                    )
                } else {
                    log
                }
            }
        }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }

        UiState.Success(enriched) as UiState<List<ScreeningLog>>
    }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing screening logs", error)
            emit(UiState.Error(error.message ?: "Failed to load screening logs"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading,
        )

    val blockedNumbers: StateFlow<UiState<List<BlockedNumber>>> = repository.observeBlockedNumbers(currentUserId)
        .map<List<BlockedNumber>, UiState<List<BlockedNumber>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing blocked numbers", error)
            emit(UiState.Error(error.message ?: "Failed to load blocklist"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading,
        )

    val spamReports: StateFlow<UiState<List<SpamReport>>> = repository.observeSpamReports(currentUserId)
        .map<List<SpamReport>, UiState<List<SpamReport>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing spam reports", error)
            emit(UiState.Error(error.message ?: "Failed to load spam reports"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading,
        )

    private val _lookupState = MutableStateFlow<LookupUiState>(LookupUiState.Idle)
    val lookupState: StateFlow<LookupUiState> = _lookupState.asStateFlow()

    private val _callFilter = MutableStateFlow(CallLogFilter.ALL)
    val callFilter: StateFlow<CallLogFilter> = _callFilter.asStateFlow()

    private val _spamFilter = MutableStateFlow(SpamHistoryFilter.ALL)
    val spamFilter: StateFlow<SpamHistoryFilter> = _spamFilter.asStateFlow()

    private val _lastCallVerdict = MutableStateFlow<CallScreeningVerdict?>(null)
    val lastCallVerdict: StateFlow<CallScreeningVerdict?> = _lastCallVerdict.asStateFlow()

    private val _lastMessageVerdict = MutableStateFlow<MessageScreeningVerdict?>(null)
    val lastMessageVerdict: StateFlow<MessageScreeningVerdict?> = _lastMessageVerdict.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    init {
        viewModelScope.launch {
            if (localDb.prefsDao().getPrefs() == null) {
                localDb.prefsDao().savePrefs(
                    LocalProtectionPrefsEntity(
                        id = 1,
                        activeUserId = currentUserId,
                        autoBlockSpamCalls = true,
                        autoBlockSpamMessages = true,
                        blockAllUnknownCallers = false,
                        blockedPrefixesCsv = "",
                        spamThreshold = 70,
                    )
                )
            }
            _deviceCallLogs.value = readDeviceCallLogs()
        }
        viewModelScope.launch {
            CallManager.callHistoryRefreshTick.collect {
                _deviceCallLogs.value = readDeviceCallLogs()
            }
        }
        viewModelScope.launch {
            CallRecorderManager.recordingNotice.collect { notice ->
                if (!notice.isNullOrBlank()) {
                    _actionMessage.value = notice
                    CallRecorderManager.clearRecordingNotice()
                }
            }
        }
    }

    fun syncPendingLogs() {
        viewModelScope.launch {
            _deviceCallLogs.value = readDeviceCallLogs()
        }
    }

    fun refreshDeviceCallLogs() {
        viewModelScope.launch {
            _deviceCallLogs.value = readDeviceCallLogs()
        }
    }

    fun markPermissionsCompleted() {
        viewModelScope.launch {
            repository.markPermissionsCompleted()
            _deviceCallLogs.value = readDeviceCallLogs()
        }
    }

    fun updateUserProfile(
        fullName: String,
        countryCode: String,
        countryIso: String,
        localPhoneNumber: String,
        cityState: String,
        newPasscode: String = "",
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        viewModelScope.launch {
            val result = repository.updateUserProfile(
                fullName = fullName,
                countryCode = countryCode,
                countryIso = countryIso,
                localPhoneNumber = localPhoneNumber,
                cityState = cityState,
                newPasscode = newPasscode,
            )
            result.onSuccess {
                _actionMessage.value = if (newPasscode.isNotBlank()) {
                    "Profile and passcode updated."
                } else {
                    "Profile details updated."
                }
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Unable to update profile."
            }
            onResult(result.map { })
        }
    }

    fun updateAiAssistantSettings(
        enabled: Boolean,
        voiceGender: String,
        persona: String,
        language: String,
        autoAnswerUnknown: Boolean,
        autoAnswerSpam: Boolean,
    ) {
        viewModelScope.launch {
            repository.updateAiAssistantSettings(
                enabled = enabled,
                voiceGender = voiceGender,
                persona = persona,
                language = language,
                autoAnswerUnknown = autoAnswerUnknown,
                autoAnswerSpam = autoAnswerSpam,
            ).onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Could not save AI assistant settings."
            }
        }
    }

    fun saveAiCallSession(
        callerName: String,
        callerNumber: String,
        voiceGender: String,
        persona: String,
        summary: String,
        transcript: String,
        outcome: String,
    ) {
        viewModelScope.launch {
            repository.saveAiCallSession(
                callerName = callerName,
                callerNumber = callerNumber,
                voiceGender = voiceGender,
                persona = persona,
                summary = summary,
                transcript = transcript,
                outcome = outcome,
            ).onSuccess {
                _actionMessage.value = "AI call summary saved."
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Could not save AI call summary."
            }
        }
    }

    fun deleteAiCallSession(sessionId: String) {
        viewModelScope.launch {
            repository.deleteAiCallSession(sessionId).onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Could not delete AI call summary."
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
        }
    }

    suspend fun resolveDialerPreview(rawNumber: String): DialerCallerPreview? {
        val trimmed = rawNumber.trim()
        if (trimmed.length < 3) return null
        val candidates = SpamAnalyzer.candidatePhoneKeys(trimmed)
        val last10 = SpamAnalyzer.last10Digits(trimmed)
        val blocked = localDb.blockedDao().findByCandidatesOrSuffix(candidates, last10)
        if (blocked != null && blocked.blockCalls) {
            return DialerCallerPreview(
                callerName = blocked.label.ifBlank { "Blocked Number" },
                subtitle = "On personal blocklist • ${blocked.reason}",
                isSpam = true,
            )
        }
        val contactName = contactLookup(trimmed)
        if (contactName != null) {
            return DialerCallerPreview(
                callerName = contactName,
                subtitle = "Saved in device Contacts",
                isSpam = false,
            )
        }
        val cached = localDb.callerDao().findByCandidatesOrSuffix(candidates, last10)
        if (cached != null) {
            val spam = cached.spamReports > cached.safeReports
            return DialerCallerPreview(
                callerName = cached.callerName,
                subtitle = if (spam) "${cached.spamReports} community spam reports" else "Verified in community directory",
                isSpam = spam,
            )
        }
        val remote = repository.lookupCaller(trimmed).getOrNull()
        if (remote != null) {
            val spam = remote.spamReports > remote.safeReports
            return DialerCallerPreview(
                callerName = remote.callerName,
                subtitle = if (spam) "${remote.spamReports} community spam reports" else "Verified in community directory",
                isSpam = spam,
            )
        }
        val callLogName = callLogNameLookup(trimmed)
        if (callLogName != null) {
            return DialerCallerPreview(
                callerName = callLogName,
                subtitle = "From recent Call History",
                isSpam = false,
            )
        }
        return null
    }

    fun setCallFilter(filter: CallLogFilter) {
        _callFilter.value = filter
    }

    fun setSpamFilter(filter: SpamHistoryFilter) {
        _spamFilter.value = filter
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun lookupNumber(rawNumber: String) {
        val trimmed = rawNumber.trim()
        if (trimmed.isEmpty()) {
            _lookupState.value = LookupUiState.Error("Enter a phone number or sender ID to look up.")
            return
        }
        viewModelScope.launch {
            _lookupState.value = LookupUiState.Loading
            val normalized = SpamAnalyzer.normalizePhoneKey(trimmed)
            val display = SpamAnalyzer.formatDisplayNumber(trimmed)
            val candidates = SpamAnalyzer.candidatePhoneKeys(trimmed)
            val last10 = SpamAnalyzer.last10Digits(trimmed)
            val blockedEntry = localDb.blockedDao().findByCandidatesOrSuffix(candidates, last10)
            val isBlocked = blockedEntry != null
            val contactName = contactLookup(trimmed)
            val callLogCachedName = callLogNameLookup(trimmed)

            val remoteResult = repository.lookupCaller(trimmed)
            val remoteEntry = remoteResult.getOrNull()
            val localCachedEntry = if (remoteEntry == null) {
                localDb.callerDao().findByCandidatesOrSuffix(candidates, last10)?.let { local ->
                    CallerDirectoryEntry(
                        id = local.normalizedNumber,
                        normalizedNumber = local.normalizedNumber,
                        displayNumber = local.displayNumber,
                        callerName = local.callerName,
                        category = local.category,
                        lastReportReason = local.lastReportReason,
                        spamReports = local.spamReports,
                        safeReports = local.safeReports,
                    )
                }
            } else {
                null
            }

            val resolvedDirectory = remoteEntry ?: localCachedEntry
            if (resolvedDirectory != null) {
                _lookupState.value = LookupUiState.Found(
                    entry = resolvedDirectory,
                    isBlocked = isBlocked,
                    isFromDeviceContacts = false,
                    deviceContactName = contactName,
                )
                return@launch
            }

            if (contactName != null) {
                _lookupState.value = LookupUiState.Found(
                    entry = CallerDirectoryEntry(
                        id = normalized,
                        normalizedNumber = normalized,
                        displayNumber = display,
                        callerName = contactName,
                        category = "verified",
                        lastReportReason = "Saved in your device Contacts",
                        spamReports = 0L,
                        safeReports = 1L,
                    ),
                    isBlocked = isBlocked,
                    isFromDeviceContacts = true,
                    deviceContactName = contactName,
                )
                return@launch
            }

            if (callLogCachedName != null) {
                _lookupState.value = LookupUiState.Found(
                    entry = CallerDirectoryEntry(
                        id = normalized,
                        normalizedNumber = normalized,
                        displayNumber = display,
                        callerName = callLogCachedName,
                        category = "verified",
                        lastReportReason = "Identified from device Call History",
                        spamReports = 0L,
                        safeReports = 1L,
                    ),
                    isBlocked = isBlocked,
                    isFromDeviceContacts = false,
                    deviceContactName = null,
                )
                return@launch
            }

            val recentNamedCall = localDb.screeningLogDao()
                .findRecentByCandidatesOrSuffix(currentUserId, candidates, last10)
                .firstOrNull { log ->
                    log.callerName.isNotBlank() &&
                        log.callerName !in UNKNOWN_NAMES
                }
            if (recentNamedCall != null) {
                _lookupState.value = LookupUiState.Found(
                    entry = CallerDirectoryEntry(
                        id = normalized,
                        normalizedNumber = recentNamedCall.normalizedNumber,
                        displayNumber = recentNamedCall.displayNumber,
                        callerName = recentNamedCall.callerName,
                        category = recentNamedCall.category,
                        lastReportReason = recentNamedCall.messagePreview,
                        spamReports = if (recentNamedCall.riskScore >= 70) 1L else 0L,
                        safeReports = if (recentNamedCall.riskScore < 70) 1L else 0L,
                    ),
                    isBlocked = isBlocked,
                    isFromDeviceContacts = false,
                    deviceContactName = null,
                )
                return@launch
            }

            val inMemoryNamedCall = (screeningLogs.value as? UiState.Success)?.data
                ?.firstOrNull { log ->
                    SpamAnalyzer.phoneKeysMatch(log.normalizedNumber, normalized) &&
                        log.callerName.isNotBlank() &&
                        log.callerName !in UNKNOWN_NAMES
                }
                ?: _deviceCallLogs.value.firstOrNull { log ->
                    SpamAnalyzer.phoneKeysMatch(log.normalizedNumber, normalized) &&
                        log.callerName.isNotBlank() &&
                        log.callerName !in UNKNOWN_NAMES
                }
            if (inMemoryNamedCall != null) {
                _lookupState.value = LookupUiState.Found(
                    entry = CallerDirectoryEntry(
                        id = normalized,
                        normalizedNumber = inMemoryNamedCall.normalizedNumber,
                        displayNumber = inMemoryNamedCall.displayNumber,
                        callerName = inMemoryNamedCall.callerName,
                        category = inMemoryNamedCall.category,
                        lastReportReason = inMemoryNamedCall.messagePreview,
                        spamReports = if (inMemoryNamedCall.riskScore >= 70) 1L else 0L,
                        safeReports = if (inMemoryNamedCall.riskScore < 70) 1L else 0L,
                    ),
                    isBlocked = isBlocked,
                    isFromDeviceContacts = false,
                    deviceContactName = null,
                )
                return@launch
            }

            if (blockedEntry != null &&
                blockedEntry.label.isNotBlank() &&
                blockedEntry.label !in UNKNOWN_NAMES &&
                !blockedEntry.label.equals("Blocked Sender", ignoreCase = true)
            ) {
                _lookupState.value = LookupUiState.Found(
                    entry = CallerDirectoryEntry(
                        id = normalized,
                        normalizedNumber = blockedEntry.normalizedNumber,
                        displayNumber = blockedEntry.displayNumber,
                        callerName = blockedEntry.label,
                        category = "scam",
                        lastReportReason = blockedEntry.reason,
                        spamReports = 1L,
                        safeReports = 0L,
                    ),
                    isBlocked = true,
                    isFromDeviceContacts = false,
                    deviceContactName = null,
                )
                return@launch
            }

            val failure = remoteResult.exceptionOrNull()
            if (failure != null && !hasContactsPermission()) {
                _lookupState.value = LookupUiState.Error(failure.localizedMessage ?: "Lookup failed")
            } else {
                _lookupState.value = LookupUiState.NotFound(
                    normalizedNumber = normalized,
                    displayNumber = display,
                    hasContactsPermission = hasContactsPermission(),
                )
            }
        }
    }

    fun screenIncomingCall(rawNumber: String, stirStatus: Int, isOutgoing: Boolean = false) {
        val trimmed = rawNumber.trim()
        if (trimmed.isEmpty()) {
            _actionMessage.value = "Enter a phone number to screen."
            return
        }
        viewModelScope.launch {
            val candidates = SpamAnalyzer.candidatePhoneKeys(trimmed)
            val last10 = SpamAnalyzer.last10Digits(trimmed)
            val blocked = localDb.blockedDao().findByCandidatesOrSuffix(candidates, last10)
            val remoteEntry = repository.lookupCaller(trimmed).getOrNull()
            val directory = if (remoteEntry != null) {
                LocalCallerEntity(
                    normalizedNumber = remoteEntry.normalizedNumber,
                    displayNumber = remoteEntry.displayNumber,
                    callerName = remoteEntry.callerName,
                    category = remoteEntry.category,
                    lastReportReason = remoteEntry.lastReportReason,
                    spamReports = remoteEntry.spamReports,
                    safeReports = remoteEntry.safeReports,
                    updatedAtMillis = System.currentTimeMillis(),
                )
            } else {
                localDb.callerDao().findByCandidatesOrSuffix(candidates, last10)
            }
            val contactName = contactLookup(trimmed)
            val callLogName = callLogNameLookup(trimmed)

            val profile = (userProfile.value as? UiState.Success)?.data
            val verdict = SpamAnalyzer.analyzeCall(
                rawNumber = trimmed,
                stirStatus = stirStatus,
                blockedEntry = blocked,
                directoryEntry = directory,
                autoBlockSpamCalls = profile?.autoBlockSpamCalls ?: true,
                blockAllUnknownCallers = profile?.blockAllUnknownCallers ?: false,
                blockedPrefixes = profile?.blockedPrefixes ?: emptyList(),
                threshold = (profile?.spamThreshold ?: 70L).toInt(),
                carrierCallerName = callLogName,
                contactName = contactName,
                isOutgoing = isOutgoing,
            )
            _lastCallVerdict.value = verdict

            repository.recordScreeningLog(
                rawNumber = trimmed,
                callerName = verdict.callerName,
                eventType = verdict.eventType,
                category = verdict.category,
                messagePreview = verdict.reasons.joinToString(" • "),
                riskScore = verdict.riskScore,
                stirVerification = verdict.stirVerification,
            ).onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Could not save screening log."
            }
        }
    }

    fun scanMessage(rawSender: String, messageBody: String) {
        val sender = rawSender.trim()
        val body = messageBody.trim()
        if (sender.isEmpty() || body.isEmpty()) {
            _actionMessage.value = "Enter both a sender and message text to scan."
            return
        }
        viewModelScope.launch {
            val candidates = SpamAnalyzer.candidatePhoneKeys(sender)
            val last10 = SpamAnalyzer.last10Digits(sender)
            val blocked = localDb.blockedDao().findByCandidatesOrSuffix(candidates, last10)
            val remoteEntry = repository.lookupCaller(sender).getOrNull()
            val directory = if (remoteEntry != null) {
                LocalCallerEntity(
                    normalizedNumber = remoteEntry.normalizedNumber,
                    displayNumber = remoteEntry.displayNumber,
                    callerName = remoteEntry.callerName,
                    category = remoteEntry.category,
                    lastReportReason = remoteEntry.lastReportReason,
                    spamReports = remoteEntry.spamReports,
                    safeReports = remoteEntry.safeReports,
                    updatedAtMillis = System.currentTimeMillis(),
                )
            } else {
                localDb.callerDao().findByCandidatesOrSuffix(candidates, last10)
            }

            val profile = (userProfile.value as? UiState.Success)?.data
            val verdict = SpamAnalyzer.analyzeMessage(
                rawSender = sender,
                body = body,
                blockedEntry = blocked,
                directoryEntry = directory,
                autoBlockSpamMessages = profile?.autoBlockSpamMessages ?: true,
                blockedPrefixes = profile?.blockedPrefixes ?: emptyList(),
                threshold = (profile?.spamThreshold ?: 70L).toInt(),
            )
            _lastMessageVerdict.value = verdict

            val eventType = if (verdict.isSpam) "blocked_sms" else "safe_sms"
            repository.recordScreeningLog(
                rawNumber = sender,
                callerName = verdict.senderLabel,
                eventType = eventType,
                category = verdict.category,
                messagePreview = body.take(260),
                riskScore = verdict.riskScore,
                stirVerification = "unverified",
            ).onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Could not log message scan."
            }
        }
    }

    fun submitCallerReport(
        rawNumber: String,
        callerName: String,
        category: String,
        reason: String,
        isSpam: Boolean,
        source: String,
        alsoBlock: Boolean,
    ) {
        viewModelScope.launch {
            repository.submitCallerReport(
                rawNumber = rawNumber,
                callerName = callerName,
                category = category,
                reason = reason,
                isSpam = isSpam,
                source = source,
                alsoBlock = alsoBlock,
            ).fold(
                onSuccess = { entry ->
                    _actionMessage.value = if (isSpam) {
                        "Spam report saved and synced to community database."
                    } else {
                        "Marked ${entry.displayNumber} as verified safe."
                    }
                    val currentLookup = _lookupState.value
                    if (currentLookup is LookupUiState.Found && currentLookup.entry.normalizedNumber == entry.normalizedNumber) {
                        _lookupState.value = currentLookup.copy(
                            entry = entry,
                            isBlocked = alsoBlock || currentLookup.isBlocked,
                            isFromDeviceContacts = false,
                        )
                    } else if (currentLookup is LookupUiState.NotFound && currentLookup.normalizedNumber == entry.normalizedNumber) {
                        _lookupState.value = LookupUiState.Found(entry, alsoBlock)
                    }
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Failed to submit report."
                }
            )
        }
    }

    fun blockNumber(
        rawNumber: String,
        label: String,
        reason: String,
        blockCalls: Boolean = true,
        blockMessages: Boolean = true,
    ) {
        viewModelScope.launch {
            repository.blockNumber(
                rawNumber = rawNumber,
                label = label,
                reason = reason,
                blockCalls = blockCalls,
                blockMessages = blockMessages,
            ).fold(
                onSuccess = {
                    _actionMessage.value = "${SpamAnalyzer.formatDisplayNumber(rawNumber)} added to your blocklist."
                    val currentLookup = _lookupState.value
                    if (currentLookup is LookupUiState.Found && currentLookup.entry.normalizedNumber == it) {
                        _lookupState.value = currentLookup.copy(isBlocked = true)
                    }
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Could not block number."
                }
            )
        }
    }

    fun unblockNumber(normalizedNumber: String) {
        viewModelScope.launch {
            repository.unblockNumber(normalizedNumber).fold(
                onSuccess = {
                    _actionMessage.value = "Number removed from blocklist."
                    val currentLookup = _lookupState.value
                    if (currentLookup is LookupUiState.Found && currentLookup.entry.normalizedNumber == normalizedNumber) {
                        _lookupState.value = currentLookup.copy(isBlocked = false)
                    }
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Could not remove from blocklist."
                }
            )
        }
    }

    fun deleteScreeningLog(logId: String) {
        viewModelScope.launch {
            repository.deleteScreeningLog(logId).onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Could not delete entry."
            }
        }
    }

    fun deleteSpamReport(reportId: String) {
        viewModelScope.launch {
            repository.deleteSpamReport(reportId).onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Could not delete report."
            }
        }
    }

    fun updateProtectionSettings(
        autoBlockSpamCalls: Boolean,
        autoBlockSpamMessages: Boolean,
        blockAllUnknownCallers: Boolean,
        blockedPrefixes: List<String>,
        spamThreshold: Int,
    ) {
        viewModelScope.launch {
            repository.updateProtectionSettings(
                autoBlockSpamCalls = autoBlockSpamCalls,
                autoBlockSpamMessages = autoBlockSpamMessages,
                blockAllUnknownCallers = blockAllUnknownCallers,
                blockedPrefixes = blockedPrefixes,
                spamThreshold = spamThreshold,
            ).fold(
                onSuccess = {
                    _actionMessage.value = "Spam filtering preferences updated."
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Could not save preferences."
                }
            )
        }
    }

    fun addBlockedPrefix(rawPrefix: String) {
        val clean = SpamAnalyzer.normalizePrefix(rawPrefix)
        if (clean.length < 2) {
            _actionMessage.value = "Prefix must be at least 2 digits/characters."
            return
        }
        val profile = (userProfile.value as? UiState.Success)?.data ?: return
        if (clean in profile.blockedPrefixes) {
            _actionMessage.value = "Prefix $clean is already blocked."
            return
        }
        if (profile.blockedPrefixes.size >= 25) {
            _actionMessage.value = "Maximum 25 blocked prefixes supported."
            return
        }
        updateProtectionSettings(
            autoBlockSpamCalls = profile.autoBlockSpamCalls,
            autoBlockSpamMessages = profile.autoBlockSpamMessages,
            blockAllUnknownCallers = profile.blockAllUnknownCallers,
            blockedPrefixes = profile.blockedPrefixes + clean,
            spamThreshold = profile.spamThreshold.toInt(),
        )
    }

    fun removeBlockedPrefix(prefix: String) {
        val profile = (userProfile.value as? UiState.Success)?.data ?: return
        updateProtectionSettings(
            autoBlockSpamCalls = profile.autoBlockSpamCalls,
            autoBlockSpamMessages = profile.autoBlockSpamMessages,
            blockAllUnknownCallers = profile.blockAllUnknownCallers,
            blockedPrefixes = profile.blockedPrefixes.filterNot { it == prefix },
            spamThreshold = profile.spamThreshold.toInt(),
        )
    }

    fun setAutoRecordCalls(context: android.content.Context, enabled: Boolean) {
        CallRecorderManager.setAutoRecordEnabled(context, enabled)
        _actionMessage.value = if (enabled) {
            "Automatic call recording enabled for incoming & outgoing calls."
        } else {
            "Automatic call recording turned off."
        }
    }

    fun togglePlayRecording(context: android.content.Context, recording: LocalCallRecordingEntity) {
        CallRecorderManager.togglePlayback(
            context = context,
            recording = recording,
            onInfo = { info -> _actionMessage.value = info },
            onError = { err -> _actionMessage.value = err },
        )
    }

    fun deleteRecording(context: android.content.Context, recording: LocalCallRecordingEntity) {
        CallRecorderManager.deleteRecording(context, recording)
        _actionMessage.value = "Call recording deleted."
    }

    private companion object {
        const val TAG = "CallShieldVM"
        const val STOP_TIMEOUT_MS = 5000L
        val UNKNOWN_NAMES = setOf("Unknown", "Unknown Caller", "Suspected Spam")
    }
}
