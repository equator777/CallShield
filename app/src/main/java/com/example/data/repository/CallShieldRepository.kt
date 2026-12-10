package com.example.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.example.data.local.CallShieldDatabase
import com.example.data.local.LocalAiCallSessionEntity
import com.example.data.local.LocalBlockedEntity
import com.example.data.local.LocalCallerEntity
import com.example.data.local.LocalProtectionPrefsEntity
import com.example.data.local.LocalScreeningLogEntity
import com.example.data.local.LocalSpamReportEntity
import com.example.data.local.LocalUserEntity
import com.example.data.model.BlockedNumber
import com.example.data.model.CallerDirectoryEntry
import com.example.data.model.ScreeningLog
import com.example.data.model.SpamReport
import com.example.data.model.UserProfile
import com.example.domain.SpamAnalyzer
import com.example.service.ContactLookupHelper
import com.example.service.PasscodeHasher
import com.google.firebase.Timestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.UUID

class CallShieldRepository(
    private val localDb: CallShieldDatabase,
    private val sessionPrefs: SharedPreferences,
    private val defaultCountryCode: String? = null,
) {
    constructor(context: Context) : this(
        localDb = CallShieldDatabase.getInstance(context.applicationContext),
        sessionPrefs = context.applicationContext.getSharedPreferences(
            SESSION_PREFS_NAME,
            Context.MODE_PRIVATE,
        ),
        defaultCountryCode = ContactLookupHelper.deviceCountryCallingCode(context),
    )

    init {
        val persisted = sessionPrefs.getString(KEY_ACTIVE_USER_ID, null)?.takeIf { it.isNotBlank() }
        if (sharedActiveUserId.value != persisted) {
            sharedActiveUserId.value = persisted
        }
    }

    fun observeActiveUserId(): StateFlow<String?> = sharedActiveUserId.asStateFlow()

    fun getActiveUserId(): String? =
        sharedActiveUserId.value ?: sessionPrefs.getString(KEY_ACTIVE_USER_ID, null)?.takeIf { it.isNotBlank() }

    private fun setActiveUserId(userId: String?) {
        if (userId.isNullOrBlank()) {
            sessionPrefs.edit().remove(KEY_ACTIVE_USER_ID).commit()
            sharedActiveUserId.value = null
        } else {
            sessionPrefs.edit().putString(KEY_ACTIVE_USER_ID, userId).commit()
            sharedActiveUserId.value = userId
        }
    }

    private fun requireUserId(): String {
        return getActiveUserId()
            ?: throw IllegalStateException("Please log in with your phone number and passcode.")
    }

    suspend fun registerUser(
        fullName: String,
        countryCode: String,
        countryIso: String,
        localPhoneNumber: String,
        passcode: String,
        cityState: String,
    ): Result<UserProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = fullName.trim().take(80)
            require(safeName.length >= 2) { "Please enter your full name." }

            val safeDialCode = countryCode.trim().let { if (it.startsWith("+")) it else "+$it" }.take(10)
            val localDigits = localPhoneNumber.filter { it.isDigit() }
            require(localDigits.length in 6..15) { "Enter a valid phone or WhatsApp number (6–15 digits)." }

            val safePasscode = passcode.trim()
            require(safePasscode.length in 4..16) { "Passcode must be 4 to 16 characters." }

            val safeCityState = cityState.trim().take(100)
            require(safeCityState.length >= 2) { "Please enter your city and state." }

            val safeIso = countryIso.trim().uppercase().take(4)
            val rawCombined = "$safeDialCode$localDigits"
            val normalizedPhone = SpamAnalyzer.normalizePhoneKey(rawCombined)
            val displayPhone = SpamAnalyzer.formatDisplayNumber(rawCombined).take(32)

            val existing = localDb.userDao().getByNormalizedPhone(normalizedPhone)
            require(existing == null) {
                "An account with this phone number already exists. Please switch to Log In."
            }

            val hashed = PasscodeHasher.hash(safePasscode)
            val now = System.currentTimeMillis()
            val userId = UUID.randomUUID().toString()
            val entity = LocalUserEntity(
                userId = userId,
                normalizedPhone = normalizedPhone,
                fullName = safeName,
                displayPhone = displayPhone,
                countryCode = safeDialCode,
                countryIso = safeIso,
                cityState = safeCityState,
                passcodeSalt = hashed.saltBase64,
                passcodeHash = hashed.hashBase64,
                permissionsCompleted = false,
                autoBlockSpamCalls = true,
                autoBlockSpamMessages = true,
                blockAllUnknownCallers = false,
                blockedPrefixesCsv = "",
                spamThreshold = 70,
                callsScreenedCount = 0L,
                spamBlockedCount = 0L,
                aiAssistantEnabled = false,
                aiVoiceGender = "female",
                aiPersona = "calm",
                aiLanguage = "english",
                aiAutoAnswerUnknown = false,
                aiAutoAnswerSpam = true,
                createdAtMillis = now,
                updatedAtMillis = now,
            )
            localDb.userDao().upsert(entity)
            syncPrefsToLocal(entity)
            setActiveUserId(userId)
            entity.toUserProfile()
        }
    }

    suspend fun loginUser(
        countryCode: String,
        localPhoneNumber: String,
        passcode: String,
    ): Result<UserProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val now = System.currentTimeMillis()
            val lockoutUntil = sessionPrefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
            if (lockoutUntil > now) {
                val secs = ((lockoutUntil - now) / 1000L).coerceAtLeast(1L)
                throw IllegalStateException("Too many failed attempts. Please wait $secs seconds and try again.")
            }

            val safeDialCode = countryCode.trim().let { if (it.startsWith("+")) it else "+$it" }.take(10)
            val localDigits = localPhoneNumber.filter { it.isDigit() }
            require(localDigits.length in 6..15) { "Enter your registered phone or WhatsApp number." }

            val safePasscode = passcode.trim()
            require(safePasscode.length >= 4) { "Enter your passcode." }

            val candidates = (
                SpamAnalyzer.candidatePhoneKeys("$safeDialCode$localDigits", safeDialCode) +
                    SpamAnalyzer.candidatePhoneKeys(localDigits, safeDialCode)
                ).distinct()
            val user = localDb.userDao().findByPhoneCandidates(candidates)
            val verified = user != null && PasscodeHasher.verify(
                passcode = safePasscode,
                saltBase64 = user.passcodeSalt,
                expectedHashBase64 = user.passcodeHash,
            )

            if (!verified || user == null) {
                val fails = sessionPrefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
                val editor = sessionPrefs.edit().putInt(KEY_FAILED_ATTEMPTS, fails)
                if (fails >= MAX_FAILED_ATTEMPTS) {
                    editor.putLong(KEY_LOCKOUT_UNTIL, now + LOCKOUT_DURATION_MS)
                    editor.putInt(KEY_FAILED_ATTEMPTS, 0)
                }
                editor.apply()
                throw IllegalArgumentException("Incorrect phone number or passcode.")
            }

            sessionPrefs.edit()
                .remove(KEY_FAILED_ATTEMPTS)
                .remove(KEY_LOCKOUT_UNTIL)
                .apply()

            syncPrefsToLocal(user)
            setActiveUserId(user.userId)
            user.toUserProfile()
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        setActiveUserId(null)
    }

    suspend fun markPermissionsCompleted(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = requireUserId()
            val user = localDb.userDao().getById(uid) ?: return@runCatching
            val updated = user.copy(
                permissionsCompleted = true,
                updatedAtMillis = System.currentTimeMillis(),
            )
            localDb.userDao().upsert(updated)
            syncPrefsToLocal(updated)
        }
    }

    suspend fun updateUserProfile(
        fullName: String,
        countryCode: String,
        countryIso: String,
        localPhoneNumber: String,
        cityState: String,
        newPasscode: String = "",
    ): Result<UserProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = requireUserId()
            val current = localDb.userDao().getById(uid)
                ?: throw IllegalStateException("Account not found.")

            val safeName = fullName.trim().take(80)
            require(safeName.length >= 2) { "Please enter your full name." }

            val safeDialCode = countryCode.trim().let { if (it.startsWith("+")) it else "+$it" }.take(10)
            val localDigits = localPhoneNumber.filter { it.isDigit() }
            require(localDigits.length in 6..15) { "Enter a valid phone or WhatsApp number." }

            val safeCityState = cityState.trim().take(100)
            require(safeCityState.length >= 2) { "Please enter your city and state." }

            val safeIso = countryIso.trim().uppercase().take(4)
            val rawCombined = "$safeDialCode$localDigits"
            val normalizedPhone = SpamAnalyzer.normalizePhoneKey(rawCombined)
            val displayPhone = SpamAnalyzer.formatDisplayNumber(rawCombined).take(32)

            val conflict = localDb.userDao().getByNormalizedPhone(normalizedPhone)
            require(conflict == null || conflict.userId == uid) {
                "That phone number is already registered to another account."
            }

            val trimmedNewPass = newPasscode.trim()
            val (nextSalt, nextHash) = if (trimmedNewPass.isNotEmpty()) {
                require(trimmedNewPass.length in 4..16) { "New passcode must be 4 to 16 characters." }
                val hashed = PasscodeHasher.hash(trimmedNewPass)
                hashed.saltBase64 to hashed.hashBase64
            } else {
                current.passcodeSalt to current.passcodeHash
            }

            val updated = current.copy(
                normalizedPhone = normalizedPhone,
                fullName = safeName,
                displayPhone = displayPhone,
                countryCode = safeDialCode,
                countryIso = safeIso,
                cityState = safeCityState,
                passcodeSalt = nextSalt,
                passcodeHash = nextHash,
                permissionsCompleted = true,
                updatedAtMillis = System.currentTimeMillis(),
            )
            localDb.userDao().upsert(updated)
            syncPrefsToLocal(updated)
            updated.toUserProfile()
        }
    }

    suspend fun updateAiAssistantSettings(
        enabled: Boolean,
        voiceGender: String,
        persona: String,
        language: String,
        autoAnswerUnknown: Boolean,
        autoAnswerSpam: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = requireUserId()
            val current = localDb.userDao().getById(uid)
                ?: throw IllegalStateException("Account not found.")
            val safeGender = if (voiceGender.lowercase() == "male") "male" else "female"
            val safePersona = when (persona.lowercase()) {
                "rogue" -> "rogue"
                "rowdy" -> "rowdy"
                else -> "calm"
            }
            val safeLanguage = when (language.lowercase()) {
                "hindi" -> "hindi"
                "marathi" -> "marathi"
                else -> "english"
            }
            val updated = current.copy(
                aiAssistantEnabled = enabled,
                aiVoiceGender = safeGender,
                aiPersona = safePersona,
                aiLanguage = safeLanguage,
                aiAutoAnswerUnknown = autoAnswerUnknown,
                aiAutoAnswerSpam = autoAnswerSpam,
                updatedAtMillis = System.currentTimeMillis(),
            )
            localDb.userDao().upsert(updated)
        }
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> =
        localDb.userDao().observeById(userId).map { it?.toUserProfile() }

    private suspend fun syncPrefsToLocal(user: LocalUserEntity) {
        localDb.prefsDao().savePrefs(
            LocalProtectionPrefsEntity(
                id = 1,
                activeUserId = user.userId,
                autoBlockSpamCalls = user.autoBlockSpamCalls,
                autoBlockSpamMessages = user.autoBlockSpamMessages,
                blockAllUnknownCallers = user.blockAllUnknownCallers,
                blockedPrefixesCsv = user.blockedPrefixesCsv,
                spamThreshold = user.spamThreshold,
            )
        )
    }

    suspend fun updateProtectionSettings(
        autoBlockSpamCalls: Boolean,
        autoBlockSpamMessages: Boolean,
        blockAllUnknownCallers: Boolean,
        blockedPrefixes: List<String>,
        spamThreshold: Int,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = requireUserId()
            val clampedThreshold = spamThreshold.coerceIn(30, 95)
            val cleanPrefixes = blockedPrefixes
                .map { SpamAnalyzer.normalizePrefix(it) }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(25)
            val csv = cleanPrefixes.joinToString(",")

            val current = localDb.userDao().getById(uid)
            if (current != null) {
                val updated = current.copy(
                    autoBlockSpamCalls = autoBlockSpamCalls,
                    autoBlockSpamMessages = autoBlockSpamMessages,
                    blockAllUnknownCallers = blockAllUnknownCallers,
                    blockedPrefixesCsv = csv,
                    spamThreshold = clampedThreshold,
                    updatedAtMillis = System.currentTimeMillis(),
                )
                localDb.userDao().upsert(updated)
                syncPrefsToLocal(updated)
            } else {
                localDb.prefsDao().savePrefs(
                    LocalProtectionPrefsEntity(
                        id = 1,
                        activeUserId = uid,
                        autoBlockSpamCalls = autoBlockSpamCalls,
                        autoBlockSpamMessages = autoBlockSpamMessages,
                        blockAllUnknownCallers = blockAllUnknownCallers,
                        blockedPrefixesCsv = csv,
                        spamThreshold = clampedThreshold,
                    )
                )
            }
        }
    }

    fun observeBlockedNumbers(userId: String): Flow<List<BlockedNumber>> =
        localDb.blockedDao().observeAll().map { list ->
            list.map { item ->
                BlockedNumber(
                    id = item.normalizedNumber,
                    userId = userId,
                    normalizedNumber = item.normalizedNumber,
                    displayNumber = item.displayNumber,
                    label = item.label,
                    reason = item.reason,
                    blockCalls = item.blockCalls,
                    blockMessages = item.blockMessages,
                    createdAt = Timestamp(Date(item.updatedAtMillis)),
                    updatedAt = Timestamp(Date(item.updatedAtMillis)),
                )
            }
        }

    suspend fun blockNumber(
        rawNumber: String,
        label: String,
        reason: String,
        blockCalls: Boolean = true,
        blockMessages: Boolean = true,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            requireUserId()
            val key = SpamAnalyzer.normalizePhoneKey(rawNumber)
            require(key.length >= 3) { "Enter a valid phone number or sender ID." }
            val display = SpamAnalyzer.formatDisplayNumber(rawNumber)
            val safeLabel = label.trim().ifBlank { "Blocked Sender" }.take(80)
            val safeReason = reason.trim().ifBlank { "Manual Block" }.take(160)
            localDb.blockedDao().upsert(
                LocalBlockedEntity(
                    normalizedNumber = key,
                    displayNumber = display,
                    label = safeLabel,
                    reason = safeReason,
                    blockCalls = blockCalls,
                    blockMessages = blockMessages,
                    updatedAtMillis = System.currentTimeMillis(),
                )
            )
            key
        }
    }

    suspend fun unblockNumber(normalizedNumber: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireUserId()
            val key = SpamAnalyzer.normalizePhoneKey(normalizedNumber)
            localDb.blockedDao().deleteByNumber(key)
        }
    }

    fun observeScreeningLogs(userId: String): Flow<List<ScreeningLog>> =
        localDb.screeningLogDao().observeForUser(userId).map { list ->
            list.map { item ->
                ScreeningLog(
                    id = item.id,
                    userId = item.userId,
                    normalizedNumber = item.normalizedNumber,
                    displayNumber = item.displayNumber,
                    callerName = item.callerName,
                    eventType = item.eventType,
                    category = item.category,
                    messagePreview = item.messagePreview,
                    riskScore = item.riskScore.toLong(),
                    stirVerification = item.stirVerification,
                    createdAt = Timestamp(Date(item.timestampMillis)),
                )
            }
        }

    suspend fun recordScreeningLog(
        rawNumber: String,
        callerName: String,
        eventType: String,
        category: String,
        messagePreview: String = "",
        riskScore: Int = 0,
        stirVerification: String = "unverified",
        docId: String = UUID.randomUUID().toString(),
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = requireUserId()
            val key = SpamAnalyzer.normalizePhoneKey(rawNumber)
            val display = SpamAnalyzer.formatDisplayNumber(rawNumber)
            val now = System.currentTimeMillis()
            localDb.screeningLogDao().insert(
                LocalScreeningLogEntity(
                    id = docId,
                    userId = uid,
                    normalizedNumber = key,
                    displayNumber = display,
                    callerName = callerName.trim().ifBlank { "Unknown" }.take(100),
                    eventType = eventType,
                    category = category.trim().ifBlank { "other" }.take(40),
                    messagePreview = messagePreview.trim().take(300),
                    riskScore = riskScore.coerceIn(0, 100),
                    stirVerification = stirVerification,
                    timestampMillis = now,
                    syncedToCloud = true,
                )
            )
            val isBlocked = eventType == "blocked_call" || eventType == "blocked_sms" || eventType == "outgoing_spam"
            localDb.userDao().incrementCounters(
                userId = uid,
                spamDelta = if (isBlocked) 1L else 0L,
                now = now,
            )
            docId
        }
    }

    suspend fun deleteScreeningLog(logId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireUserId()
            localDb.screeningLogDao().deleteById(logId)
        }
    }

    fun observeSpamReports(userId: String): Flow<List<SpamReport>> =
        localDb.spamReportDao().observeForUser(userId).map { list ->
            list.map { item ->
                SpamReport(
                    id = item.id,
                    userId = item.userId,
                    normalizedNumber = item.normalizedNumber,
                    displayNumber = item.displayNumber,
                    callerName = item.callerName,
                    category = item.category,
                    reason = item.reason,
                    source = item.source,
                    createdAt = Timestamp(Date(item.createdAtMillis)),
                )
            }
        }

    suspend fun deleteSpamReport(reportId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireUserId()
            localDb.spamReportDao().deleteById(reportId)
        }
    }

    suspend fun lookupCaller(rawNumber: String): Result<CallerDirectoryEntry?> = withContext(Dispatchers.IO) {
        runCatching {
            val candidates = SpamAnalyzer.candidatePhoneKeys(rawNumber, defaultCountryCode).filter { it.length >= 3 }
            require(candidates.isNotEmpty()) { "Enter at least 3 characters or digits to look up." }
            val last10 = SpamAnalyzer.last10Digits(rawNumber)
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
                    updatedAt = Timestamp(Date(local.updatedAtMillis)),
                )
            }
        }
    }

    suspend fun submitCallerReport(
        rawNumber: String,
        callerName: String,
        category: String,
        reason: String,
        isSpam: Boolean,
        source: String = "manual",
        alsoBlock: Boolean = false,
    ): Result<CallerDirectoryEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = requireUserId()
            val key = SpamAnalyzer.normalizePhoneKey(rawNumber)
            require(key.length >= 3) { "Enter a valid phone number or sender ID." }
            val display = SpamAnalyzer.formatDisplayNumber(rawNumber)
            val safeName = callerName.trim().ifBlank { if (isSpam) "Reported Spam" else "Verified Caller" }.take(100)
            val safeReason = reason.trim().take(300)
            val now = System.currentTimeMillis()

            if (isSpam) {
                localDb.spamReportDao().insert(
                    LocalSpamReportEntity(
                        id = UUID.randomUUID().toString(),
                        userId = uid,
                        normalizedNumber = key,
                        displayNumber = display,
                        callerName = safeName,
                        category = category,
                        reason = safeReason,
                        source = source,
                        createdAtMillis = now,
                    )
                )
            }

            val existing = localDb.callerDao().getByNumber(key)
            val nextSpam = (existing?.spamReports ?: 0L) + if (isSpam) 1L else 0L
            val nextSafe = (existing?.safeReports ?: 0L) + if (isSpam) 0L else 1L
            val updatedEntity = LocalCallerEntity(
                normalizedNumber = key,
                displayNumber = display,
                callerName = safeName,
                category = category,
                lastReportReason = safeReason.ifBlank { existing?.lastReportReason.orEmpty() },
                spamReports = nextSpam,
                safeReports = nextSafe,
                updatedAtMillis = now,
            )
            localDb.callerDao().upsert(updatedEntity)

            if (alsoBlock && isSpam) {
                blockNumber(
                    rawNumber = rawNumber,
                    label = safeName,
                    reason = safeReason.ifBlank { "Spam Report" },
                    blockCalls = true,
                    blockMessages = true,
                ).getOrThrow()
            }

            CallerDirectoryEntry(
                id = key,
                reporterId = uid,
                normalizedNumber = key,
                displayNumber = display,
                callerName = safeName,
                category = category,
                lastReportReason = updatedEntity.lastReportReason,
                spamReports = nextSpam,
                safeReports = nextSafe,
                updatedAt = Timestamp(Date(now)),
            )
        }
    }

    fun observeAiCallSessions(userId: String): Flow<List<LocalAiCallSessionEntity>> =
        localDb.aiCallSessionDao().observeForUser(userId)

    suspend fun saveAiCallSession(
        callerName: String,
        callerNumber: String,
        voiceGender: String,
        persona: String,
        summary: String,
        transcript: String,
        outcome: String,
    ): Result<LocalAiCallSessionEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = requireUserId()
            val entity = LocalAiCallSessionEntity(
                id = UUID.randomUUID().toString(),
                userId = uid,
                callerName = callerName.trim().ifBlank { "Unknown Caller" }.take(80),
                callerNumber = callerNumber.trim().take(32),
                voiceGender = voiceGender,
                persona = persona,
                summary = summary.trim().take(500),
                transcript = transcript.trim().take(4000),
                outcome = outcome.trim().ifBlank { "Screened by AI" }.take(60),
                createdAtMillis = System.currentTimeMillis(),
            )
            localDb.aiCallSessionDao().insert(entity)
            entity
        }
    }

    suspend fun deleteAiCallSession(sessionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireUserId()
            localDb.aiCallSessionDao().deleteById(sessionId)
        }
    }

    private fun LocalUserEntity.toUserProfile(): UserProfile = UserProfile(
        id = userId,
        userId = userId,
        displayName = fullName,
        email = "",
        phoneNumber = displayPhone,
        countryCode = countryCode,
        countryIso = countryIso,
        cityState = cityState,
        onboardingCompleted = permissionsCompleted,
        phoneVerified = true,
        twoStepEnabled = true,
        autoBlockSpamCalls = autoBlockSpamCalls,
        autoBlockSpamMessages = autoBlockSpamMessages,
        blockAllUnknownCallers = blockAllUnknownCallers,
        blockedPrefixes = prefixList(),
        spamThreshold = spamThreshold.toLong(),
        callsScreenedCount = callsScreenedCount,
        spamBlockedCount = spamBlockedCount,
        aiAssistantEnabled = aiAssistantEnabled,
        aiVoiceGender = aiVoiceGender,
        aiPersona = aiPersona,
        aiLanguage = aiLanguage,
        aiAutoAnswerUnknown = aiAutoAnswerUnknown,
        aiAutoAnswerSpam = aiAutoAnswerSpam,
        createdAt = Timestamp(Date(createdAtMillis)),
        updatedAt = Timestamp(Date(updatedAtMillis)),
    )

    companion object {
        private const val SESSION_PREFS_NAME = "callshield_session_prefs"
        private const val KEY_ACTIVE_USER_ID = "active_user_id"
        private const val KEY_FAILED_ATTEMPTS = "failed_login_attempts"
        private const val KEY_LOCKOUT_UNTIL = "login_lockout_until"
        private const val MAX_FAILED_ATTEMPTS = 5
        private const val LOCKOUT_DURATION_MS = 30_000L

        private val sharedActiveUserId = MutableStateFlow<String?>(null)
    }
}
