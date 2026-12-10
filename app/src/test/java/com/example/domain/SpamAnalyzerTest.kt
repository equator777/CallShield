package com.example.domain

import com.example.data.local.LocalBlockedEntity
import com.example.data.local.LocalCallerEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpamAnalyzerTest {

    @Test
    fun analyzeCall_incomingAndOutgoing_resolvesNamesFromContactDirectoryAndCnap() {
        val dirEntry = LocalCallerEntity(
            normalizedNumber = "18005550199",
            displayNumber = "+1 (800) 555-0199",
            callerName = "Acme Warranty Scam",
            category = "robocall",
            lastReportReason = "Extended warranty robocall",
            spamReports = 12,
            safeReports = 0,
            updatedAtMillis = System.currentTimeMillis(),
        )

        val incomingSpam = SpamAnalyzer.analyzeCall(
            rawNumber = "+1 800-555-0199",
            stirStatus = SpamAnalyzer.STIR_FAILED,
            blockedEntry = null,
            directoryEntry = dirEntry,
            autoBlockSpamCalls = true,
            blockAllUnknownCallers = false,
            blockedPrefixes = emptyList(),
            threshold = 70,
            isOutgoing = false,
        )
        assertEquals("Acme Warranty Scam", incomingSpam.callerName)
        assertEquals("blocked_call", incomingSpam.eventType)
        assertTrue(incomingSpam.shouldBlock)

        val outgoingContact = SpamAnalyzer.analyzeCall(
            rawNumber = "+1 650-555-0100",
            stirStatus = SpamAnalyzer.STIR_NOT_VERIFIED,
            blockedEntry = null,
            directoryEntry = null,
            autoBlockSpamCalls = true,
            blockAllUnknownCallers = true,
            blockedPrefixes = emptyList(),
            threshold = 70,
            contactName = "Dr. Maya Patel",
            isOutgoing = true,
        )
        assertEquals("Dr. Maya Patel", outgoingContact.callerName)
        assertEquals("outgoing_identified", outgoingContact.eventType)
        assertFalse(outgoingContact.shouldBlock)

        val incomingCnap = SpamAnalyzer.analyzeCall(
            rawNumber = "+1 415-555-0144",
            stirStatus = SpamAnalyzer.STIR_VERIFIED,
            blockedEntry = null,
            directoryEntry = null,
            autoBlockSpamCalls = true,
            blockAllUnknownCallers = false,
            blockedPrefixes = emptyList(),
            threshold = 70,
            carrierCallerName = "City Pharmacy",
            isOutgoing = false,
        )
        assertEquals("City Pharmacy", incomingCnap.callerName)
        assertEquals("identified_call", incomingCnap.eventType)
        assertFalse(incomingCnap.shouldBlock)

        val blocked = LocalBlockedEntity(
            normalizedNumber = "19005550111",
            displayNumber = "+1 (900) 555-0111",
            label = "Scam Line",
            reason = "Manual block",
            blockCalls = true,
            blockMessages = true,
            updatedAtMillis = System.currentTimeMillis(),
        )
        val outgoingWarning = SpamAnalyzer.analyzeCall(
            rawNumber = "9005550111",
            stirStatus = SpamAnalyzer.STIR_NOT_VERIFIED,
            blockedEntry = blocked,
            directoryEntry = null,
            autoBlockSpamCalls = true,
            blockAllUnknownCallers = false,
            blockedPrefixes = emptyList(),
            threshold = 70,
            isOutgoing = true,
        )
        assertEquals("Scam Line", outgoingWarning.callerName)
        assertEquals("outgoing_spam", outgoingWarning.eventType)
        assertFalse(outgoingWarning.shouldBlock)
    }

    @Test
    fun phoneKeysMatch_handlesCountryCodesAndTrunkPrefixes() {
        assertTrue(SpamAnalyzer.phoneKeysMatch("+91 98765 43210", "9876543210"))
        assertTrue(SpamAnalyzer.phoneKeysMatch("09876543210", "919876543210"))
        assertTrue(SpamAnalyzer.phoneKeysMatch("tel:+1-650-555-0100;ext=2", "6505550100"))
        assertFalse(SpamAnalyzer.phoneKeysMatch("9876543210", "9876543219"))
        assertEquals("9876543210", SpamAnalyzer.last10Digits("+91 98765 43210"))
    }

    @Test
    fun formatDisplayNumber_formatsIndianAndUsNumbersCleanly() {
        assertEquals("+91 79696 63663", SpamAnalyzer.formatDisplayNumber("+917969663663"))
        assertEquals("+1 (650) 555-0100", SpamAnalyzer.formatDisplayNumber("tel:+16505550100;ext=1"))
        assertEquals("Private Number", SpamAnalyzer.formatDisplayNumber("Private Number"))
    }
}
