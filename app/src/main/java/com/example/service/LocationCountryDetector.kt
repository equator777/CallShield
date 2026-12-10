package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

data class CountryOption(
    val iso: String,
    val name: String,
    val dialCode: String,
    val flag: String,
)

data class DetectedCountry(
    val country: CountryOption,
    val sourceLabel: String,
    val usedLocation: Boolean,
    val cityState: String = "",
)

private data class GeocodedPlace(
    val countryIso: String,
    val cityState: String,
)

object LocationCountryDetector {

    val countries: List<CountryOption> = listOf(
        CountryOption("IN", "India", "+91", "\uD83C\uDDEE\uD83C\uDDF3"),
        CountryOption("US", "United States", "+1", "\uD83C\uDDFA\uD83C\uDDF8"),
        CountryOption("CA", "Canada", "+1", "\uD83C\uDDE8\uD83C\uDDE6"),
        CountryOption("GB", "United Kingdom", "+44", "\uD83C\uDDEC\uD83C\uDDE7"),
        CountryOption("AU", "Australia", "+61", "\uD83C\uDDE6\uD83C\uDDFA"),
        CountryOption("AE", "United Arab Emirates", "+971", "\uD83C\uDDE6\uD83C\uDDEA"),
        CountryOption("SA", "Saudi Arabia", "+966", "\uD83C\uDDF8\uD83C\uDDE6"),
        CountryOption("SG", "Singapore", "+65", "\uD83C\uDDF8\uD83C\uDDEC"),
        CountryOption("DE", "Germany", "+49", "\uD83C\uDDE9\uD83C\uDDEA"),
        CountryOption("FR", "France", "+33", "\uD83C\uDDEB\uD83C\uDDF7"),
        CountryOption("PK", "Pakistan", "+92", "\uD83C\uDDF5\uD83C\uDDF0"),
        CountryOption("BD", "Bangladesh", "+880", "\uD83C\uDDE7\uD83C\uDDE9"),
        CountryOption("NP", "Nepal", "+977", "\uD83C\uDDF3\uD83C\uDDF5"),
        CountryOption("LK", "Sri Lanka", "+94", "\uD83C\uDDF1\uD83C\uDDF0"),
        CountryOption("PH", "Philippines", "+63", "\uD83C\uDDF5\uD83C\uDDED"),
        CountryOption("ID", "Indonesia", "+62", "\uD83C\uDDEE\uD83C\uDDE9"),
        CountryOption("MY", "Malaysia", "+60", "\uD83C\uDDF2\uD83C\uDDFE"),
        CountryOption("NG", "Nigeria", "+234", "\uD83C\uDDF3\uD83C\uDDEC"),
        CountryOption("ZA", "South Africa", "+27", "\uD83C\uDDFF\uD83C\uDDE6"),
        CountryOption("BR", "Brazil", "+55", "\uD83C\uDDE7\uD83C\uDDF7"),
        CountryOption("MX", "Mexico", "+52", "\uD83C\uDDF2\uD83C\uDDFD"),
        CountryOption("JP", "Japan", "+81", "\uD83C\uDDEF\uD83C\uDDF5"),
        CountryOption("KR", "South Korea", "+82", "\uD83C\uDDF0\uD83C\uDDF7"),
        CountryOption("IT", "Italy", "+39", "\uD83C\uDDEE\uD83C\uDDF9"),
        CountryOption("ES", "Spain", "+34", "\uD83C\uDDEA\uD83C\uDDF8"),
        CountryOption("NL", "Netherlands", "+31", "\uD83C\uDDF3\uD83C\uDDF1"),
        CountryOption("CH", "Switzerland", "+41", "\uD83C\uDDE8\uD83C\uDDED"),
        CountryOption("SE", "Sweden", "+46", "\uD83C\uDDF8\uD83C\uDDEA"),
        CountryOption("NO", "Norway", "+47", "\uD83C\uDDF3\uD83C\uDDF4"),
        CountryOption("PL", "Poland", "+48", "\uD83C\uDDF5\uD83C\uDDF1"),
        CountryOption("TR", "Turkey", "+90", "\uD83C\uDDF9\uD83C\uDDF7"),
        CountryOption("EG", "Egypt", "+20", "\uD83C\uDDEA\uD83C\uDDEC"),
        CountryOption("KE", "Kenya", "+254", "\uD83C\uDDF0\uD83C\uDDEA"),
        CountryOption("TH", "Thailand", "+66", "\uD83C\uDDF9\uD83C\uDDED"),
        CountryOption("VN", "Vietnam", "+84", "\uD83C\uDDFB\uD83C\uDDF3"),
        CountryOption("NZ", "New Zealand", "+64", "\uD83C\uDDF3\uD83C\uDDFF"),
        CountryOption("IE", "Ireland", "+353", "\uD83C\uDDEE\uD83C\uDDEA"),
        CountryOption("PT", "Portugal", "+351", "\uD83C\uDDF5\uD83C\uDDF9"),
        CountryOption("IL", "Israel", "+972", "\uD83C\uDDEE\uD83C\uDDF1"),
        CountryOption("QA", "Qatar", "+974", "\uD83C\uDDF6\uD83C\uDDE6"),
        CountryOption("KW", "Kuwait", "+965", "\uD83C\uDDF0\uD83C\uDDFC"),
        CountryOption("OM", "Oman", "+968", "\uD83C\uDDF4\uD83C\uDDF2"),
        CountryOption("CN", "China", "+86", "\uD83C\uDDE8\uD83C\uDDF3"),
        CountryOption("HK", "Hong Kong", "+852", "\uD83C\uDDED\uD83C\uDDF0"),
        CountryOption("TW", "Taiwan", "+886", "\uD83C\uDDF9\uD83C\uDDFC"),
    )

    private val byIso: Map<String, CountryOption> = countries.associateBy { it.iso.uppercase(Locale.US) }

    fun findByIso(iso: String?): CountryOption? {
        val clean = iso?.trim()?.uppercase(Locale.US).orEmpty()
        if (clean == "UK") return byIso["GB"]
        return byIso[clean]
    }

    fun findByDialCode(dialCode: String?): CountryOption? {
        val clean = dialCode?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val normalized = if (clean.startsWith("+")) clean else "+$clean"
        return countries.firstOrNull { it.dialCode == normalized }
    }

    fun hasCoarseLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun detectCountry(
        context: Context,
        preferLocation: Boolean = false,
    ): DetectedCountry {
        val locationResult = if (hasCoarseLocationPermission(context)) {
            detectFromCoarseLocation(context)
        } else {
            null
        }

        if (preferLocation && locationResult != null) {
            return DetectedCountry(
                country = locationResult.first,
                sourceLabel = "Location",
                usedLocation = true,
                cityState = locationResult.second,
            )
        }

        detectFromTelephony(context)?.let { (country, source) ->
            return DetectedCountry(
                country = country,
                sourceLabel = source,
                usedLocation = false,
                cityState = locationResult?.second.orEmpty(),
            )
        }

        if (locationResult != null) {
            return DetectedCountry(
                country = locationResult.first,
                sourceLabel = "Location",
                usedLocation = true,
                cityState = locationResult.second,
            )
        }

        val localeCountry = findByIso(Locale.getDefault().country) ?: countries.first()
        return DetectedCountry(
            country = localeCountry,
            sourceLabel = "Device Region",
            usedLocation = false,
            cityState = "",
        )
    }

    private fun detectFromTelephony(context: Context): Pair<CountryOption, String>? {
        return try {
            val tm = context.getSystemService(TelephonyManager::class.java) ?: return null
            val networkIso = tm.networkCountryIso?.trim()?.takeIf { it.length == 2 }
            if (networkIso != null) {
                findByIso(networkIso)?.let { return it to "Mobile Network" }
            }
            val simIso = tm.simCountryIso?.trim()?.takeIf { it.length == 2 }
            if (simIso != null) {
                findByIso(simIso)?.let { return it to "SIM Card" }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun detectFromCoarseLocation(context: Context): Pair<CountryOption, String>? {
        if (!hasCoarseLocationPermission(context)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null

        val lastKnown: Location? = withContext(Dispatchers.IO) {
            listOf(
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
                LocationManager.GPS_PROVIDER,
            ).mapNotNull { provider ->
                try {
                    if (lm.isProviderEnabled(provider)) lm.getLastKnownLocation(provider) else null
                } catch (_: Exception) {
                    null
                }
            }.maxByOrNull { it.time }
        }

        val location = lastKnown ?: requestSingleCoarseFix(context, lm) ?: return null
        val place = reverseGeocodePlace(context, location.latitude, location.longitude) ?: return null
        val country = findByIso(place.countryIso) ?: return null
        return country to place.cityState
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleCoarseFix(
        context: Context,
        lm: LocationManager,
    ): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val provider = when {
            runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
                LocationManager.NETWORK_PROVIDER
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false) ->
                LocationManager.FUSED_PROVIDER
            else -> return null
        }
        return withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                try {
                    lm.getCurrentLocation(
                        provider,
                        signal,
                        ContextCompat.getMainExecutor(context),
                    ) { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private suspend fun reverseGeocodePlace(
        context: Context,
        latitude: Double,
        longitude: Double,
    ): GeocodedPlace? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.US)
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            withTimeoutOrNull(2500L) {
                suspendCancellableCoroutine { cont ->
                    try {
                        geocoder.getFromLocation(latitude, longitude, 1) { addresses ->
                            if (cont.isActive) cont.resume(addresses.firstOrNull())
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        } else {
            withContext(Dispatchers.IO) {
                try {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
                } catch (_: Exception) {
                    null
                }
            }
        } ?: return null

        val iso = address.countryCode?.trim()?.uppercase(Locale.US).orEmpty()
        if (iso.isEmpty()) return null
        val city = address.locality?.trim()?.takeIf { it.isNotEmpty() }
            ?: address.subAdminArea?.trim()?.takeIf { it.isNotEmpty() }
            .orEmpty()
        val state = address.adminArea?.trim().orEmpty()
        val cityState = listOf(city, state).filter { it.isNotEmpty() }.distinct().joinToString(", ")
        return GeocodedPlace(countryIso = iso, cityState = cityState)
    }
}
