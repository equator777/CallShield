package com.example.ui.auth

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.repository.CallShieldRepository
import com.example.service.DetectedCountry
import com.example.service.LocationCountryDetector
import com.example.ui.screens.CountryPickerBottomSheet
import kotlinx.coroutines.launch

private enum class AuthMode(val label: String) {
    REGISTER("Register"),
    LOGIN("Log In"),
}

@Composable
fun PhoneAuthScreen(
    repository: CallShieldRepository,
    onAuthSuccess: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by rememberSaveable { mutableStateOf(AuthMode.REGISTER) }
    var fullName by rememberSaveable { mutableStateOf("") }
    var phoneInput by rememberSaveable { mutableStateOf("") }
    var passcode by rememberSaveable { mutableStateOf("") }
    var confirmPasscode by rememberSaveable { mutableStateOf("") }
    var cityState by rememberSaveable { mutableStateOf("") }
    var showPasscode by remember { mutableStateOf(false) }

    var detectedCountry by remember { mutableStateOf<DetectedCountry?>(null) }
    var selectedCountry by remember { mutableStateOf(LocationCountryDetector.countries.first()) }
    var userManuallyPickedCountry by rememberSaveable { mutableStateOf(false) }
    var isDetectingCountry by remember { mutableStateOf(false) }
    var showCountryPicker by remember { mutableStateOf(false) }

    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun triggerCountryDetection(preferLocation: Boolean, forceApply: Boolean = false) {
        scope.launch {
            isDetectingCountry = true
            val result = LocationCountryDetector.detectCountry(context, preferLocation = preferLocation)
            detectedCountry = result
            if (forceApply || !userManuallyPickedCountry) {
                selectedCountry = result.country
            }
            if (result.cityState.isNotBlank() && cityState.isBlank()) {
                cityState = result.cityState
            }
            isDetectingCountry = false
        }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        triggerCountryDetection(preferLocation = granted, forceApply = true)
    }

    LaunchedEffect(Unit) {
        triggerCountryDetection(
            preferLocation = LocationCountryDetector.hasCoarseLocationPermission(context),
            forceApply = !userManuallyPickedCountry,
        )
    }

    if (showCountryPicker) {
        CountryPickerBottomSheet(
            selected = selectedCountry,
            onSelect = { option ->
                selectedCountry = option
                userManuallyPickedCountry = true
                showCountryPicker = false
            },
            onDismiss = { showCountryPicker = false },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surface,
                        MaterialTheme.colorScheme.background,
                    )
                )
            )
            .safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = "CallShield logo",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Column {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "NO EMAIL REQUIRED • PHONE & AI SHIELD",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(144.dp),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_protection_banner_1794667594462),
                        contentDescription = "CallShield real-time protection banner",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.auth_headline),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Register with phone/WhatsApp + passcode. Let AI take your calls.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth(),
            ) {
                AuthMode.entries.forEachIndexed { index, item ->
                    SegmentedButton(
                        selected = mode == item,
                        onClick = {
                            mode = item
                            errorMessage = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = AuthMode.entries.size,
                        ),
                        modifier = Modifier.testTag("auth_mode_${item.name.lowercase()}"),
                    ) {
                        Text(item.label, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.MyLocation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isDetectingCountry) {
                                "Detecting country & dial code..."
                            } else {
                                "${selectedCountry.flag} ${selectedCountry.name} (${selectedCountry.dialCode})"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isDetectingCountry) {
                                "Checking SIM, mobile network, and approximate location"
                            } else if (detectedCountry != null) {
                                "Auto-detected via ${detectedCountry!!.sourceLabel}"
                            } else {
                                "Tap Detect to auto-fill country & city from location"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isDetectingCountry) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        TextButton(
                            onClick = {
                                if (LocationCountryDetector.hasCoarseLocationPermission(context)) {
                                    triggerCountryDetection(preferLocation = true, forceApply = true)
                                } else {
                                    locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("auth_detect_country_button"),
                        ) {
                            Text("Detect", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (mode == AuthMode.REGISTER) {
                        OutlinedTextField(
                            value = fullName,
                            onValueChange = {
                                fullName = it.take(80)
                                errorMessage = null
                            },
                            label = { Text("Full Name") },
                            placeholder = { Text("Enter your full name") },
                            leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_full_name_input"),
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Phone / WhatsApp Number",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                onClick = { showCountryPicker = true },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .height(56.dp)
                                    .testTag("auth_country_code_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(text = selectedCountry.flag, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = selectedCountry.dialCode,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Icon(
                                        imageVector = Icons.Filled.KeyboardArrowDown,
                                        contentDescription = "Choose country code",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = phoneInput,
                                onValueChange = { raw ->
                                    phoneInput = raw.filter { it.isDigit() || it == ' ' || it == '-' }.take(18)
                                    errorMessage = null
                                },
                                placeholder = { Text("98765 43210") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auth_phone_input"),
                            )
                        }
                    }

                    OutlinedTextField(
                        value = passcode,
                        onValueChange = {
                            passcode = it.take(16)
                            errorMessage = null
                        },
                        label = { Text(if (mode == AuthMode.REGISTER) "Create Passcode (4–16 chars)" else "Passcode") },
                        placeholder = { Text("Enter passcode") },
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        trailingIcon = {
                            IconButton(
                                onClick = { showPasscode = !showPasscode },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Icon(
                                    imageVector = if (showPasscode) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showPasscode) "Hide passcode" else "Show passcode",
                                )
                            }
                        },
                        visualTransformation = if (showPasscode) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_passcode_input"),
                    )

                    if (mode == AuthMode.REGISTER) {
                        OutlinedTextField(
                            value = confirmPasscode,
                            onValueChange = {
                                confirmPasscode = it.take(16)
                                errorMessage = null
                            },
                            label = { Text("Confirm Passcode") },
                            placeholder = { Text("Re-enter passcode") },
                            leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                            visualTransformation = if (showPasscode) VisualTransformation.None else PasswordVisualTransformation(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_confirm_passcode_input"),
                        )

                        OutlinedTextField(
                            value = cityState,
                            onValueChange = {
                                cityState = it.take(100)
                                errorMessage = null
                            },
                            label = { Text("City / State") },
                            placeholder = { Text("e.g. Mumbai, Maharashtra") },
                            leadingIcon = { Icon(Icons.Filled.LocationCity, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_city_state_input"),
                        )
                    }
                }
            }

            if (errorMessage != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = errorMessage ?: "",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            Button(
                onClick = {
                    errorMessage = null
                    if (mode == AuthMode.REGISTER) {
                        val trimmedName = fullName.trim()
                        val digits = phoneInput.filter { it.isDigit() }
                        val trimmedPass = passcode.trim()
                        val trimmedConfirm = confirmPasscode.trim()
                        val trimmedCity = cityState.trim()
                        when {
                            trimmedName.length < 2 -> errorMessage = "Please enter your full name."
                            digits.length !in 6..15 -> errorMessage = "Enter a valid phone or WhatsApp number (6–15 digits)."
                            trimmedPass.length !in 4..16 -> errorMessage = "Passcode must be 4 to 16 characters."
                            trimmedPass != trimmedConfirm -> errorMessage = "Passcodes do not match."
                            trimmedCity.length < 2 -> errorMessage = "Please enter your city and state."
                            else -> {
                                isSubmitting = true
                                scope.launch {
                                    val result = repository.registerUser(
                                        fullName = trimmedName,
                                        countryCode = selectedCountry.dialCode,
                                        countryIso = selectedCountry.iso,
                                        localPhoneNumber = digits,
                                        passcode = trimmedPass,
                                        cityState = trimmedCity,
                                    )
                                    isSubmitting = false
                                    result.onSuccess {
                                        onAuthSuccess()
                                    }.onFailure { err ->
                                        errorMessage = err.localizedMessage ?: "Registration failed."
                                    }
                                }
                            }
                        }
                    } else {
                        val digits = phoneInput.filter { it.isDigit() }
                        val trimmedPass = passcode.trim()
                        when {
                            digits.length !in 6..15 -> errorMessage = "Enter your registered phone or WhatsApp number."
                            trimmedPass.length < 4 -> errorMessage = "Enter your passcode."
                            else -> {
                                isSubmitting = true
                                scope.launch {
                                    val result = repository.loginUser(
                                        countryCode = selectedCountry.dialCode,
                                        localPhoneNumber = digits,
                                        passcode = trimmedPass,
                                    )
                                    isSubmitting = false
                                    result.onSuccess {
                                        onAuthSuccess()
                                    }.onFailure { err ->
                                        errorMessage = err.localizedMessage ?: "Login failed."
                                    }
                                }
                            }
                        }
                    }
                },
                enabled = !isSubmitting,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("auth_submit_button"),
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (mode == AuthMode.REGISTER) "Creating account..." else "Logging in...",
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Text(
                        text = if (mode == AuthMode.REGISTER) "Create Account & Continue" else "Log In to CallShield",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }

            TextButton(
                onClick = {
                    mode = if (mode == AuthMode.REGISTER) AuthMode.LOGIN else AuthMode.REGISTER
                    errorMessage = null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("auth_switch_mode_button"),
            ) {
                Text(
                    text = if (mode == AuthMode.REGISTER) {
                        "Already registered? Log in with phone & passcode"
                    } else {
                        "New user? Register with phone & passcode"
                    },
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
