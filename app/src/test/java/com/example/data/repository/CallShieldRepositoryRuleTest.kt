package com.example.data.repository

import com.example.base.FirestoreEmulatorTestBase
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class CallShieldRepositoryRuleTest : FirestoreEmulatorTestBase() {

    @Test
    fun ensureUserProfile_updateAdvancedFilters_andBlockNumber_succeedForOwner() = runBlocking {
        val runId = UUID.randomUUID().toString().take(8)
        val uid = signInTestUser("alice.$runId@test.com")
        val repository = CallShieldRepository(db = firestore, auth = auth, localDb = null)

        val profileResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.ensureUserProfile("Alice Shield")
        }
        assertTrue("ensureUserProfile failed: ${profileResult.exceptionOrNull()}", profileResult.isSuccess)
        assertEquals(uid, profileResult.getOrThrow().userId)

        val updatePrefsResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.updateProtectionSettings(
                autoBlockSpamCalls = true,
                autoBlockSpamMessages = true,
                blockAllUnknownCallers = true,
                blockedPrefixes = listOf("1800", "1888", "140"),
                spamThreshold = 65,
            )
        }
        assertTrue("updateProtectionSettings failed: ${updatePrefsResult.exceptionOrNull()}", updatePrefsResult.isSuccess)

        val updatedProfile = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeUserProfile(uid).first { it != null && it.blockAllUnknownCallers }
        }
        assertNotNull(updatedProfile)
        assertEquals(listOf("1800", "1888", "140"), updatedProfile?.blockedPrefixes)

        val uniqueSuffix = UUID.randomUUID().toString().take(4).map {
            ((it.code % 10) + '0'.code).toChar()
        }.joinToString("")
        val testPhone = "+1 800-555-$uniqueSuffix"

        val blockResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.blockNumber(
                rawNumber = testPhone,
                label = "Robocall Test",
                reason = "Telemarketer",
            )
        }
        assertTrue(blockResult.isSuccess)
        val normalizedKey = blockResult.getOrThrow()

        val blockedList = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeBlockedNumbers(uid).first { list ->
                list.any { it.normalizedNumber == normalizedKey }
            }
        }
        assertTrue(blockedList.any { it.normalizedNumber == normalizedKey })
    }

    @Test
    fun submitSpamReport_andScreeningLog_updateDirectoryAndIsolateCrossUser() = runBlocking {
        val runId = UUID.randomUUID().toString().take(8)
        val aliceUid = signInTestUser("alice2.$runId@test.com")
        val aliceRepo = CallShieldRepository(db = firestore, auth = auth, localDb = null)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceRepo.ensureUserProfile("Alice")
        }

        val logId = UUID.randomUUID().toString()
        val logResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceRepo.recordScreeningLog(
                rawNumber = "+1 888-555-0199",
                callerName = "Fake Bank Alert",
                eventType = "blocked_sms",
                category = "scam",
                messagePreview = "Your account is suspended, verify immediately",
                riskScore = 95,
                stirVerification = "failed",
                docId = logId,
            )
        }
        assertTrue("recordScreeningLog failed: ${logResult.exceptionOrNull()}", logResult.isSuccess)

        val reportNumber = "+1 877-555-${(1000..9999).random()}"
        val reportResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceRepo.submitCallerReport(
                rawNumber = reportNumber,
                callerName = "Warranty Scam",
                category = "robocall",
                reason = "Claimed car warranty expired and asked for card info",
                isSpam = true,
                source = "call",
                alsoBlock = true,
            )
        }
        assertTrue("submitCallerReport failed: ${reportResult.exceptionOrNull()}", reportResult.isSuccess)
        assertEquals("Claimed car warranty expired and asked for card info", reportResult.getOrThrow().lastReportReason)

        val myReports = withTimeout(FLOW_TIMEOUT_MS) {
            aliceRepo.observeSpamReports(aliceUid).first { list ->
                list.any { it.reason.contains("car warranty") }
            }
        }
        assertTrue(myReports.isNotEmpty())

        val bobUid = signInTestUser("bob.$runId@test.com")
        val bobRepo = CallShieldRepository(db = firestore, auth = auth, localDb = null)
        val lookupResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            bobRepo.lookupCaller(reportNumber)
        }
        assertTrue("lookupCaller failed: ${lookupResult.exceptionOrNull()}", lookupResult.isSuccess)
        assertNotNull(lookupResult.getOrThrow())

        var crossUserException: Exception? = null
        try {
            withTimeout(FLOW_TIMEOUT_MS) {
                bobRepo.observeSpamReports(aliceUid).first()
            }
        } catch (e: Exception) {
            crossUserException = e
        }
        val firestoreEx = crossUserException?.unwrapFirestoreException()
        assertNotNull("Expected PERMISSION_DENIED for cross-user report access, got $crossUserException", firestoreEx)
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, firestoreEx?.code)
        assertTrue(bobUid != aliceUid)
    }

    @Test
    fun observeBlockedNumbers_unauthenticatedCaller_failsWithPermissionDenied() = runBlocking {
        auth.signOut()
        val repo = CallShieldRepository(db = firestore, auth = auth, localDb = null)

        var unauthException: Exception? = null
        try {
            withTimeout(FLOW_TIMEOUT_MS) {
                repo.observeBlockedNumbers("alice_uid").first()
            }
        } catch (e: Exception) {
            unauthException = e
        }
        val firestoreEx = unauthException?.unwrapFirestoreException()
        assertNotNull("Expected PERMISSION_DENIED for unauthenticated caller, got $unauthException", firestoreEx)
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, firestoreEx?.code)
    }

    private companion object {
        const val ALICE_EMAIL = "alice.callshield@test.com"
        const val BOB_EMAIL = "bob.callshield@test.com"
        const val DEFAULT_TIMEOUT_MS = 5000L
        const val FLOW_TIMEOUT_MS = 3000L
    }
}
