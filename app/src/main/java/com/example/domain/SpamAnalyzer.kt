package com.example.domain

import com.example.data.local.LocalBlockedEntity
import com.example.data.local.LocalCallerEntity
import java.util.Locale

data class CallScreeningVerdict(
    val normalizedNumber: String,
    val displayNumber: String,
    val callerName: String,
    val eventType: String,
    val category: String,
    val riskScore: Int,
    val shouldBlock: Boolean,
    val stirVerification: String,
    val reasons: List<String>,
    val isOutgoing: Boolean = false,
)

data class MessageScreeningVerdict(
    val normalizedSender: String,
    val displaySender: String,
    val senderLabel: String,
    val category: String,
    val riskScore: Int,
    val isSpam: Boolean,
    val reasons: List<String>,
)

object SpamAnalyzer {

    const val STIR_VERIFIED = 1
    const val STIR_FAILED = 2
    const val STIR_NOT_VERIFIED = 0

    private val phishingDomains = listOf(
        "bit.ly", "tinyurl.com", "t.co", "rb.gy", "is.gd", "ow.ly", "cutt.ly",
        "tiny.cc", "shorturl.at", "soo.gd"
    )

    private val highRiskTlds = listOf(
        ".xyz", ".top", ".click", ".tk", ".ml", ".ga", ".cf", ".gq", ".icu", ".buzz", ".loan"
    )

    private val urgentScamPhrases = listOf(
        "account suspended" to 32,
        "verify your account" to 28,
        "unusual activity" to 24,
        "confirm your identity" to 25,
        "bank account" to 20,
        "wire transfer" to 28,
        "gift card" to 35,
        "crypto" to 22,
        "irs" to 30,
        "tax refund" to 26,
        "social security" to 35,
        "claim your prize" to 34,
        "you have won" to 30,
        "congratulations" to 18,
        "urgent action required" to 28,
        "act immediately" to 24,
        "final notice" to 25,
        "package delivery failed" to 28,
        "customs fee" to 30,
        "unpaid toll" to 32,
        "ezpass" to 26,
        "usps" to 18,
        "suspended card" to 30,
        "password expired" to 24,
        "loan approved" to 26,
        "debt relief" to 24,
        "extended warranty" to 28,
        "click here" to 18,
        "reply stop" to 10,
    )

    private val urlRegex = Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE)

    fun normalizePhoneKey(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "unknown"
        val digitsOnly = trimmed.filter { it.isDigit() }
        if (digitsOnly.length >= 5) {
            return if (digitsOnly.length == 10 && !trimmed.startsWith("+")) {
                "1$digitsOnly"
            } else {
                digitsOnly
            }
        }
        val sanitized = trimmed.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            .trim('_')
            .take(40)
        return if (sanitized.length >= 3) sanitized.lowercase(Locale.US) else "sender_${sanitized.ifEmpty { "000" }}"
    }

    fun candidatePhoneKeys(raw: String, extraCountryCode: String? = null): List<String> {
        val cleaned = raw.trim()
            .removePrefix("tel:")
            .substringBefore(";")
            .substringBefore("@")
            .trim()
        val primary = normalizePhoneKey(cleaned)
        val digitsOnly = cleaned.filter { it.isDigit() }
        val candidates = linkedSetOf(primary)
        if (digitsOnly.length >= 5) {
            candidates.add(digitsOnly)
            val withoutLeadingZeros = digitsOnly.trimStart('0')
            if (withoutLeadingZeros.length >= 5) {
                candidates.add(withoutLeadingZeros)
            }
            if (digitsOnly.length >= 10) {
                val last10 = digitsOnly.takeLast(10)
                candidates.add(last10)
                val cc = extraCountryCode?.filter { it.isDigit() }.orEmpty()
                if (cc.isNotEmpty()) {
                    candidates.add("$cc$last10")
                }
                candidates.add("1$last10")
            }
        }
        return candidates.toList()
    }

    fun last10Digits(raw: String): String {
        val digits = raw.trim().filter { it.isDigit() }
        return if (digits.length >= 10) digits.takeLast(10) else ""
    }

    fun phoneKeysMatch(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        if (a == b) return true
        val lastA = last10Digits(a)
        val lastB = last10Digits(b)
        if (lastA.length == 10 && lastA == lastB) return true
        val candA = candidatePhoneKeys(a)
        val candB = candidatePhoneKeys(b).toSet()
        return candA.any { it in candB }
    }

    fun normalizePrefix(raw: String): String {
        val trimmed = raw.trim()
        val digits = trimmed.filter { it.isDigit() }
        return if (digits.isNotEmpty()) digits.take(15) else trimmed.replace(Regex("[^a-zA-Z0-9]"), "").take(15)
    }

    fun matchesBlockedPrefix(rawNumber: String, normalizedNumber: String, blockedPrefixes: List<String>): String? {
        if (blockedPrefixes.isEmpty()) return null
        val rawDigits = rawNumber.filter { it.isDigit() }
        val localDigits = if (rawDigits.length == 11 && rawDigits.startsWith("1")) rawDigits.drop(1) else rawDigits
        for (prefix in blockedPrefixes) {
            val cleanPrefix = normalizePrefix(prefix)
            if (cleanPrefix.isEmpty()) continue
            if (normalizedNumber.startsWith(cleanPrefix, ignoreCase = true) ||
                rawDigits.startsWith(cleanPrefix) ||
                localDigits.startsWith(cleanPrefix)
            ) {
                return prefix
            }
        }
        return null
    }

    fun formatDisplayNumber(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("tel:")
            .substringBefore(";")
            .substringBefore("@")
            .trim()
        if (trimmed.isEmpty()) return "Unknown"
        if (trimmed.equals("Private Number", ignoreCase = true) ||
            trimmed.equals("Unknown", ignoreCase = true)
        ) {
            return trimmed
        }
        val digits = trimmed.filter { it.isDigit() }
        val country = Locale.getDefault().country.uppercase(Locale.US)
        val useNanpParens = country == "US" || country == "CA"
        return when {
            digits.length == 10 && useNanpParens ->
                "(${digits.substring(0, 3)}) ${digits.substring(3, 6)}-${digits.substring(6)}"
            digits.length == 10 ->
                "${digits.substring(0, 5)} ${digits.substring(5)}"
            digits.length == 11 && digits.startsWith("1") ->
                "+1 (${digits.substring(1, 4)}) ${digits.substring(4, 7)}-${digits.substring(7)}"
            digits.length == 12 && digits.startsWith("91") ->
                "+91 ${digits.substring(2, 7)} ${digits.substring(7)}"
            digits.length > 7 && trimmed.startsWith("+") -> trimmed
            digits.length > 7 -> "+$digits"
            else -> trimmed
        }
    }

    fun analyzeCall(
        rawNumber: String,
        stirStatus: Int,
        blockedEntry: LocalBlockedEntity?,
        directoryEntry: LocalCallerEntity?,
        autoBlockSpamCalls: Boolean,
        blockAllUnknownCallers: Boolean,
        blockedPrefixes: List<String>,
        threshold: Int,
        carrierCallerName: String? = null,
        contactName: String? = null,
        isOutgoing: Boolean = false,
    ): CallScreeningVerdict {
        val normalized = normalizePhoneKey(rawNumber)
        val display = formatDisplayNumber(rawNumber)
        val reasons = mutableListOf<String>()
        var score = 12

        if (isOutgoing) {
            reasons.add("Outgoing call monitored")
        }

        val stirText = when (stirStatus) {
            STIR_VERIFIED -> {
                score -= 10
                reasons.add("Carrier STIR/SHAKEN verified")
                "verified"
            }
            STIR_FAILED -> {
                score += 40
                reasons.add("STIR/SHAKEN spoofing check failed")
                "failed"
            }
            else -> "unverified"
        }

        val cleanContactName = contactName
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) }

        val cleanCarrierName = carrierCallerName
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) }

        if (blockedEntry != null && blockedEntry.blockCalls) {
            val resolvedName = blockedEntry.label.ifBlank {
                directoryEntry?.callerName ?: cleanContactName ?: cleanCarrierName ?: "Blocked Caller"
            }
            reasons.add("In personal blocklist (${blockedEntry.reason})")
            return CallScreeningVerdict(
                normalizedNumber = normalized,
                displayNumber = display,
                callerName = resolvedName,
                eventType = if (isOutgoing) "outgoing_spam" else "blocked_call",
                category = "scam",
                riskScore = 100,
                shouldBlock = !isOutgoing,
                stirVerification = stirText,
                reasons = reasons,
                isOutgoing = isOutgoing,
            )
        }

        val matchedPrefix = matchesBlockedPrefix(rawNumber, normalized, blockedPrefixes)
        if (matchedPrefix != null) {
            reasons.add("Matched blocked prefix \"$matchedPrefix\"")
            return CallScreeningVerdict(
                normalizedNumber = normalized,
                displayNumber = display,
                callerName = directoryEntry?.callerName ?: cleanContactName ?: cleanCarrierName ?: "Prefix Blocked ($matchedPrefix)",
                eventType = if (isOutgoing) "outgoing_spam" else "blocked_call",
                category = directoryEntry?.category ?: "telemarketer",
                riskScore = 95,
                shouldBlock = !isOutgoing,
                stirVerification = stirText,
                reasons = reasons,
                isOutgoing = isOutgoing,
            )
        }

        var callerName = "Unknown Caller"
        var category = "other"
        var isIdentifiedSafe = false

        if (cleanContactName != null) {
            callerName = cleanContactName
            category = "verified"
            isIdentifiedSafe = true
            score = (score - 12).coerceAtLeast(0)
            reasons.add("Saved Contact: $cleanContactName")
        }

        if (directoryEntry != null) {
            if (cleanContactName == null) {
                callerName = directoryEntry.callerName
                category = directoryEntry.category
            }
            val total = directoryEntry.spamReports + directoryEntry.safeReports
            if (directoryEntry.spamReports > directoryEntry.safeReports) {
                val ratio = directoryEntry.spamReports.toFloat() / total.coerceAtLeast(1)
                val boost = (35 + (ratio * 35)).toInt().coerceAtMost(70)
                score += boost
                isIdentifiedSafe = false
                reasons.add("${directoryEntry.spamReports} community spam reports (${directoryEntry.callerName})")
                if (directoryEntry.lastReportReason.isNotBlank()) {
                    reasons.add("Latest report: ${directoryEntry.lastReportReason}")
                }
            } else if (directoryEntry.safeReports > 0) {
                isIdentifiedSafe = true
                score = (score - 25).coerceAtLeast(0)
                reasons.add("Verified by ${directoryEntry.safeReports} community members")
            }
        } else if (cleanContactName == null && cleanCarrierName != null) {
            callerName = cleanCarrierName
            category = "verified"
            reasons.add("Carrier caller ID (CNAP): $cleanCarrierName")
        }

        if (normalized.endsWith("0000") || normalized.contains("55501")) {
            score += 18
            reasons.add("Suspicious sequential/masked number pattern")
        }

        val clampedScore = score.coerceIn(0, 100)
        val spamFlagged = clampedScore >= threshold
        val spamBlock = !isOutgoing && autoBlockSpamCalls && spamFlagged
        val unknownBlock = !isOutgoing && blockAllUnknownCallers && !isIdentifiedSafe && callerName == "Unknown Caller"
        val shouldBlock = spamBlock || unknownBlock

        if (unknownBlock && !spamBlock) {
            reasons.add("Blocked by \"Block All Unknown Callers\" rule")
        }

        if (callerName == "Unknown Caller" && spamFlagged) {
            callerName = "Suspected Spam"
            if (category == "other") category = "robocall"
        }

        val eventType = if (isOutgoing) {
            when {
                spamFlagged -> "outgoing_spam"
                callerName != "Unknown Caller" -> "outgoing_identified"
                else -> "outgoing_unknown"
            }
        } else {
            when {
                shouldBlock -> "blocked_call"
                callerName != "Unknown Caller" -> "identified_call"
                else -> "allowed_call"
            }
        }

        if (reasons.isEmpty()) {
            reasons.add("No negative community reports found")
        }

        return CallScreeningVerdict(
            normalizedNumber = normalized,
            displayNumber = display,
            callerName = callerName,
            eventType = eventType,
            category = category,
            riskScore = clampedScore,
            shouldBlock = shouldBlock,
            stirVerification = stirText,
            reasons = reasons,
            isOutgoing = isOutgoing,
        )
    }

    fun analyzeMessage(
        rawSender: String,
        body: String,
        blockedEntry: LocalBlockedEntity?,
        directoryEntry: LocalCallerEntity?,
        autoBlockSpamMessages: Boolean,
        blockedPrefixes: List<String>,
        threshold: Int,
    ): MessageScreeningVerdict {
        val normalized = normalizePhoneKey(rawSender)
        val display = formatDisplayNumber(rawSender)
        val lowerBody = body.lowercase(Locale.US)
        val reasons = mutableListOf<String>()
        var score = 5

        if (blockedEntry != null && blockedEntry.blockMessages) {
            reasons.add("Sender is on your personal blocklist")
            return MessageScreeningVerdict(
                normalizedSender = normalized,
                displaySender = display,
                senderLabel = blockedEntry.label.ifBlank { display },
                category = "scam",
                riskScore = 100,
                isSpam = true,
                reasons = reasons,
            )
        }

        val matchedPrefix = matchesBlockedPrefix(rawSender, normalized, blockedPrefixes)
        if (matchedPrefix != null) {
            reasons.add("Sender matches blocked prefix \"$matchedPrefix\"")
            return MessageScreeningVerdict(
                normalizedSender = normalized,
                displaySender = display,
                senderLabel = directoryEntry?.callerName ?: "Blocked Prefix ($matchedPrefix)",
                category = "telemarketer",
                riskScore = 95,
                isSpam = autoBlockSpamMessages,
                reasons = reasons,
            )
        }

        val senderLabel = directoryEntry?.callerName ?: display
        var category = directoryEntry?.category ?: "other"

        if (directoryEntry != null) {
            if (directoryEntry.spamReports > directoryEntry.safeReports) {
                score += 45
                reasons.add("Sender flagged by community (${directoryEntry.spamReports} reports)")
                if (directoryEntry.lastReportReason.isNotBlank()) {
                    reasons.add("Reason: ${directoryEntry.lastReportReason}")
                }
            } else if (directoryEntry.safeReports > directoryEntry.spamReports) {
                score = (score - 15).coerceAtLeast(0)
                reasons.add("Recognized safe sender (${directoryEntry.callerName})")
            }
        }

        for ((phrase, weight) in urgentScamPhrases) {
            if (lowerBody.contains(phrase)) {
                score += weight
                reasons.add("Matched scam phrase: \"$phrase\"")
            }
        }

        val urls = urlRegex.findAll(lowerBody).map { it.value }.toList()
        if (urls.isNotEmpty()) {
            for (url in urls) {
                if (url.startsWith("http://")) {
                    score += 18
                    reasons.add("Insecure HTTP link detected")
                }
                if (phishingDomains.any { url.contains(it) }) {
                    score += 32
                    reasons.add("Shortened URL detected (common in smishing)")
                }
                if (highRiskTlds.any { url.contains(it) }) {
                    score += 30
                    reasons.add("High-risk domain TLD in link")
                }
            }
        }

        if (body.count { it == '!' } >= 3 || (body.length > 20 && body.count { it.isUpperCase() } > body.length * 0.55)) {
            score += 14
            reasons.add("Excessive urgency punctuation or capitalization")
        }

        val clampedScore = score.coerceIn(0, 100)
        val isSpam = autoBlockSpamMessages && clampedScore >= threshold
        if (clampedScore >= threshold && category == "other") {
            category = if (urls.isNotEmpty()) "scam" else "telemarketer"
        }
        if (reasons.isEmpty()) {
            reasons.add("Message content appears safe")
        }

        return MessageScreeningVerdict(
            normalizedSender = normalized,
            displaySender = display,
            senderLabel = senderLabel,
            category = category,
            riskScore = clampedScore,
            isSpam = isSpam,
            reasons = reasons,
        )
    }
}
