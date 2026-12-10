package com.example.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.domain.SpamAnalyzer
import java.util.Locale

object ContactLookupHelper {

    private val IGNORE_NAMES = setOf("unknown", "unknown caller", "private number", "suspected spam")

    private val COUNTRY_DIAL_CODES = mapOf(
        "US" to "1", "CA" to "1",
        "IN" to "91",
        "GB" to "44", "UK" to "44",
        "AU" to "61",
        "AE" to "971",
        "SA" to "966",
        "SG" to "65",
        "DE" to "49",
        "FR" to "33",
        "PK" to "92",
        "BD" to "880",
        "NP" to "977",
        "LK" to "94",
        "PH" to "63",
        "ID" to "62",
        "MY" to "60",
        "NG" to "234",
        "ZA" to "27",
        "BR" to "55",
        "MX" to "52",
        "JP" to "81",
        "KR" to "82",
    )

    fun deviceCountryCallingCode(context: Context): String? {
        return try {
            val tm = context.getSystemService(TelephonyManager::class.java)
            val iso = tm?.networkCountryIso?.takeIf { it.isNotBlank() }
                ?: tm?.simCountryIso?.takeIf { it.isNotBlank() }
                ?: Locale.getDefault().country
            COUNTRY_DIAL_CODES[iso.uppercase(Locale.US)]
        } catch (_: Exception) {
            null
        }
    }

    fun hasContactsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun lookupDeviceContactName(context: Context, rawNumber: String): String? {
        if (!hasContactsPermission(context)) return null
        val cleaned = rawNumber.trim()
            .removePrefix("tel:")
            .substringBefore(";")
            .substringBefore("@")
            .trim()
        if (cleaned.length < 3) return null

        // Strategy 1: PhoneLookup with the raw cleaned string
        queryPhoneLookup(context, cleaned)?.let { return it }

        // Strategy 2: PhoneLookup with trailing 10 digits (handles +91 / +1 / 0-trunk mismatches)
        val last10 = SpamAnalyzer.last10Digits(cleaned)
        if (last10.length == 10 && last10 != cleaned) {
            queryPhoneLookup(context, last10)?.let { return it }
        }

        // Strategy 3: Direct Phone table match by normalized/last-7 suffix and strict last10 check
        val digits = cleaned.filter { it.isDigit() }
        if (digits.length >= 7) {
            val tail = digits.takeLast(7)
            val tail4 = digits.takeLast(4)
            return try {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                    ),
                    "${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER} LIKE ?",
                    arrayOf("%$tail4%", "%$tail%"),
                    null,
                )?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    val normIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER)
                    while (cursor.moveToNext()) {
                        val candidateNum = (if (normIdx >= 0) cursor.getString(normIdx) else null)
                            ?.takeIf { it.isNotBlank() }
                            ?: (if (numIdx >= 0) cursor.getString(numIdx) else null).orEmpty()
                        if (SpamAnalyzer.phoneKeysMatch(cleaned, candidateNum)) {
                            val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim() else null
                            if (!name.isNullOrBlank() && name.lowercase() !in IGNORE_NAMES) {
                                return@use name
                            }
                        }
                    }
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    fun lookupCallLogCachedName(context: Context, rawNumber: String): String? {
        val hasCallLog = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCallLog) return null

        val cleaned = rawNumber.trim()
            .removePrefix("tel:")
            .substringBefore(";")
            .substringBefore("@")
            .trim()
        val digits = cleaned.filter { it.isDigit() }
        if (digits.length < 4) return null
        val tail = digits.takeLast(7)

        return try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME),
                "${CallLog.Calls.CACHED_NAME} IS NOT NULL AND ${CallLog.Calls.CACHED_NAME} != '' AND ${CallLog.Calls.NUMBER} LIKE ?",
                arrayOf("%$tail%"),
                "${CallLog.Calls.DATE} DESC",
            )?.use { cursor ->
                val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                var checked = 0
                while (cursor.moveToNext() && checked < 40) {
                    checked++
                    val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                    val cached = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim() else null
                    if (!cached.isNullOrBlank() &&
                        cached.lowercase() !in IGNORE_NAMES &&
                        SpamAnalyzer.phoneKeysMatch(cleaned, num)
                    ) {
                        return@use cached
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryPhoneLookup(context: Context, lookupQuery: String): String? {
        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(lookupQuery),
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                if (idx < 0) return@use null
                while (cursor.moveToNext()) {
                    val candidate = cursor.getString(idx)?.trim()
                    if (!candidate.isNullOrEmpty() && candidate.lowercase() !in IGNORE_NAMES) {
                        return@use candidate
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
