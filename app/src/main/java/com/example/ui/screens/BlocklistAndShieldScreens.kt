package com.example.ui.screens

import android.Manifest
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhonelinkLock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.model.BlockedNumber
import com.example.data.model.UserProfile
import com.example.service.AiAssistantPersona
import com.example.service.AiVoiceGender
import com.example.service.AiVoiceLanguage
import com.example.service.CallShieldNotificationListener
import com.example.service.ContactLookupHelper
import com.example.service.DeviceCallLogReader
import com.example.ui.UiState
import com.example.ui.components.formatTimestamp
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlocklistScreen(
    blockedState: UiState<List<BlockedNumber>>,
    profileState: UiState<UserProfile?>,
    onAddBlockedNumber: (number: String, label: String, reason: String) -> Unit,
    onUnblockNumber: (normalizedNumber: String) -> Unit,
    onAddPrefix: (String) -> Unit,
    onRemovePrefix: (String) -> Unit,
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var newPrefixInput by remember { mutableStateOf("") }
    val profile = (profileState as? UiState.Success)?.data
    val prefixes = profile?.blockedPrefixes.orEmpty()

    if (showAddDialog) {
        AddBlockedNumberDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { number, label, reason ->
                onAddBlockedNumber(number, label, reason)
                showAddDialog = false
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Personal Blocklist",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "Blocked numbers and custom prefix rules",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = { showAddDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("add_block_number_button"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Block")
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Blocked Prefixes",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Automatically reject calls and messages starting with specific area codes or short-code prefixes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newPrefixInput,
                            onValueChange = { newPrefixInput = it },
                            label = { Text("Prefix (e.g. 1800, 140)") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("blocklist_prefix_input"),
                        )
                        Button(
                            onClick = {
                                if (newPrefixInput.isNotBlank()) {
                                    onAddPrefix(newPrefixInput)
                                    newPrefixInput = ""
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("blocklist_add_prefix_button"),
                        ) {
                            Text("Add")
                        }
                    }

                    if (prefixes.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            prefixes.forEach { prefix ->
                                InputChip(
                                    selected = true,
                                    onClick = { onRemovePrefix(prefix) },
                                    label = {
                                        Text(
                                            text = "$prefix*",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Remove prefix $prefix",
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    modifier = Modifier.testTag("prefix_chip_$prefix"),
                                )
                            }
                        }
                    }
                }
            }
        }

        when (blockedState) {
            is UiState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            is UiState.Error -> {
                item {
                    Text(
                        text = blockedState.message,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            is UiState.Success -> {
                if (blockedState.data.isEmpty()) {
                    item {
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.img_empty_shield_1794667595797),
                                    contentDescription = "No blocked numbers yet",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(88.dp)
                                        .clip(RoundedCornerShape(18.dp)),
                                )
                                Text(
                                    text = "No Numbers Blocked",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = "Tap Block above or block directly from Call Log and Lookup.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    items(blockedState.data, key = { it.normalizedNumber }) { entry ->
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Block,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.label,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = entry.displayNumber,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = "${entry.reason} • ${formatTimestamp(entry.updatedAt)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onUnblockNumber(entry.normalizedNumber) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = "Unblock ${entry.displayNumber}",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddBlockedNumberDialog(
    onDismiss: () -> Unit,
    onConfirm: (number: String, label: String, reason: String) -> Unit,
) {
    var number by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Block Phone Number") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = number,
                    onValueChange = { number = it },
                    label = { Text("Number or sender ID") },
                    placeholder = { Text("+1 800-555-0123") },
                    singleLine = true,
                    modifier = Modifier.testTag("dialog_block_number_input"),
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label (optional)") },
                    placeholder = { Text("e.g. Spam Telemarketer") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Reason (optional)") },
                    placeholder = { Text("e.g. Repeated robocalls") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (number.trim().length >= 3) {
                        onConfirm(
                            number.trim(),
                            label.trim().ifBlank { "Blocked Caller" },
                            reason.trim().ifBlank { "Manual Block" },
                        )
                    }
                },
                modifier = Modifier.testTag("confirm_block_number_button"),
            ) {
                Text("Block Number")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShieldSettingsScreen(
    profileState: UiState<UserProfile?>,
    autoRecordCalls: Boolean,
    onToggleAutoRecordCalls: (Boolean) -> Unit,
    onUpdateSettings: (
        autoBlockCalls: Boolean,
        autoBlockMessages: Boolean,
        blockAllUnknown: Boolean,
        prefixes: List<String>,
        threshold: Int,
    ) -> Unit,
    onAddPrefix: (String) -> Unit,
    onRemovePrefix: (String) -> Unit,
    onEditProfile: () -> Unit,
    onOpenAiAssistant: () -> Unit = {},
    onSignOut: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val profile = (profileState as? UiState.Success)?.data

    var isDialerRoleHeld by remember { mutableStateOf(hasDefaultDialerRole(context)) }
    var hasCallLogAccess by remember { mutableStateOf(DeviceCallLogReader.hasCallLogPermission(context)) }
    var isCallScreeningHeld by remember { mutableStateOf(hasCallScreeningRole(context)) }
    var isNotificationListenerEnabled by remember { mutableStateOf(hasNotificationListenerAccess(context)) }
    var hasPostNotifications by remember { mutableStateOf(hasPostNotificationPermission(context)) }
    var hasContactsAccess by remember { mutableStateOf(ContactLookupHelper.hasContactsPermission(context)) }
    var hasRecordAudioAccess by remember { mutableStateOf(com.example.service.CallRecorderManager.hasRecordAudioPermission(context)) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isDialerRoleHeld = hasDefaultDialerRole(context)
                hasCallLogAccess = DeviceCallLogReader.hasCallLogPermission(context)
                isCallScreeningHeld = hasCallScreeningRole(context)
                isNotificationListenerEnabled = hasNotificationListenerAccess(context)
                hasPostNotifications = hasPostNotificationPermission(context)
                hasContactsAccess = ContactLookupHelper.hasContactsPermission(context)
                hasRecordAudioAccess = com.example.service.CallRecorderManager.hasRecordAudioPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        isDialerRoleHeld = hasDefaultDialerRole(context)
        isCallScreeningHeld = hasCallScreeningRole(context)
    }

    val callLogPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        hasCallLogAccess = DeviceCallLogReader.hasCallLogPermission(context)
        hasContactsAccess = ContactLookupHelper.hasContactsPermission(context)
        hasRecordAudioAccess = com.example.service.CallRecorderManager.hasRecordAudioPermission(context)
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPostNotifications = granted
    }

    val contactsPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasContactsAccess = granted
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasRecordAudioAccess = granted
    }

    var prefixInput by remember { mutableStateOf("") }
    var sliderValue by remember(profile?.spamThreshold) {
        mutableFloatStateOf((profile?.spamThreshold ?: 70L).toFloat())
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_protection_banner_1794667594462),
                        contentDescription = "Protection center banner",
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
                    ) {
                        Text(
                            text = "Protection & Spam Filters",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "${profile?.callsScreenedCount ?: 0} screened • ${profile?.spamBlockedCount ?: 0} threats blocked",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Registered Account",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.VerifiedUser,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "Passcode Protected",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = profile?.displayName?.ifBlank { "Shield Member" } ?: "Shield Member",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val registeredPhone = profile?.phoneNumber.orEmpty()
                        if (registeredPhone.isNotBlank()) {
                            Text(
                                text = "Phone / WhatsApp: $registeredPhone",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        val cityStateText = profile?.cityState.orEmpty()
                        val countryInfo = listOfNotNull(
                            cityStateText.takeIf { it.isNotBlank() },
                            profile?.countryCode?.takeIf { it.isNotBlank() }?.let { "Country $it" },
                        ).joinToString(" • ")
                        if (countryInfo.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.LocationOn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = countryInfo,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    val aiGender = AiVoiceGender.fromId(profile?.aiVoiceGender)
                    val aiPersona = AiAssistantPersona.fromId(profile?.aiPersona)
                    val aiLanguage = AiVoiceLanguage.fromId(profile?.aiLanguage)
                    val aiEnabled = profile?.aiAssistantEnabled == true
                    Surface(
                        onClick = onOpenAiAssistant,
                        shape = RoundedCornerShape(14.dp),
                        color = if (aiEnabled) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shield_ai_summary_badge"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = if (aiEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "AI Call Assistant",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (aiEnabled) {
                                        "Active: ${aiGender.assistantName} (${aiGender.label}) • ${aiPersona.label} • ${aiLanguage.nativeLabel}"
                                    } else {
                                        "Off • Tap to pick Male/Female voice, language & style"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onEditProfile,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("edit_profile_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Edit Profile")
                        }
                        OutlinedButton(
                            onClick = onSignOut,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("sign_out_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Logout,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Log Out")
                        }
                    }
                }
            }
        }

        item {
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
                    Text(
                        text = "System Screening Integrations",
                        style = MaterialTheme.typography.titleMedium,
                    )

                    IntegrationStatusRow(
                        icon = Icons.Filled.Call,
                        title = "Default Phone & Dialer App",
                        subtitle = if (isDialerRoleHeld) {
                            "Active as Default Phone App with live In-Call UI & Dialpad"
                        } else {
                            "Set CallShield as Default Phone App for full incoming & outgoing calls"
                        },
                        isActive = isDialerRoleHeld,
                        actionLabel = "Enable",
                        onAction = {
                            val launched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val roleManager = context.getSystemService(RoleManager::class.java)
                                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                                    try {
                                        roleLauncher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER))
                                        true
                                    } catch (_: Exception) {
                                        false
                                    }
                                } else {
                                    false
                                }
                            } else {
                                false
                            }
                            if (!launched) {
                                try {
                                    @Suppress("DEPRECATION")
                                    roleLauncher.launch(
                                        Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                                            putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, context.packageName)
                                        }
                                    )
                                } catch (_: Exception) {
                                    try {
                                        context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                                    } catch (_: Exception) {
                                    }
                                }
                            }
                        },
                    )

                    IntegrationStatusRow(
                        icon = Icons.Filled.History,
                        title = "Device Call History & Calling",
                        subtitle = if (hasCallLogAccess) {
                            "Syncing phone incoming, outgoing, and missed call history"
                        } else {
                            "Allow Call Log & Phone access to display all device call history"
                        },
                        isActive = hasCallLogAccess,
                        actionLabel = "Allow",
                        onAction = {
                            callLogPermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_CALL_LOG,
                                    Manifest.permission.CALL_PHONE,
                                    Manifest.permission.READ_PHONE_STATE,
                                )
                            )
                        },
                    )

                    IntegrationStatusRow(
                        icon = Icons.Filled.PhonelinkLock,
                        title = "Caller ID & Call Screening",
                        subtitle = if (isCallScreeningHeld) {
                            "Active as Default Caller ID & Spam App"
                        } else {
                            "Set CallShield as default to screen live incoming calls"
                        },
                        isActive = isCallScreeningHeld,
                        actionLabel = "Enable",
                        onAction = {
                            val launched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val roleManager = context.getSystemService(RoleManager::class.java)
                                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                                    try {
                                        roleLauncher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
                                        true
                                    } catch (_: Exception) {
                                        false
                                    }
                                } else {
                                    false
                                }
                            } else {
                                false
                            }
                            if (!launched) {
                                try {
                                    context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                                } catch (_: Exception) {
                                }
                            }
                        },
                    )

                    IntegrationStatusRow(
                        icon = Icons.Filled.Security,
                        title = "Real-Time SMS Spam Guard",
                        subtitle = if (isNotificationListenerEnabled) {
                            "Intercepting spam message notifications in real time"
                        } else {
                            "Grant Notification Access to auto-suppress spam SMS"
                        },
                        isActive = isNotificationListenerEnabled,
                        actionLabel = "Settings",
                        onAction = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        IntegrationStatusRow(
                            icon = Icons.Filled.NotificationsActive,
                            title = "Caller ID Popup Alerts",
                            subtitle = if (hasPostNotifications) {
                                "Heads-up caller ID notifications enabled"
                            } else {
                                "Allow notifications for live incoming & outgoing caller alerts"
                            },
                            isActive = hasPostNotifications,
                            actionLabel = "Allow",
                            onAction = {
                                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            },
                        )
                    }

                    IntegrationStatusRow(
                        icon = Icons.Filled.Contacts,
                        title = "Contacts Caller ID",
                        subtitle = if (hasContactsAccess) {
                            "Saved contact names are displayed during screening"
                        } else {
                            "Optional: display saved contact names & protect them from unknown-caller blocks"
                        },
                        isActive = hasContactsAccess,
                        actionLabel = "Allow",
                        onAction = {
                            contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS)
                        },
                    )

                    IntegrationStatusRow(
                        icon = Icons.Filled.Mic,
                        title = "Microphone Call Recording",
                        subtitle = if (hasRecordAudioAccess) {
                            "Microphone access granted for recording incoming & outgoing calls"
                        } else {
                            "Allow Microphone access so CallShield can record incoming & outgoing calls"
                        },
                        isActive = hasRecordAudioAccess,
                        actionLabel = "Allow",
                        onAction = {
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                    )
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Call Recording",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    FilterSwitchRow(
                        title = "Auto-Record All Calls",
                        subtitle = "Start recording automatically as soon as incoming or outgoing calls start. Turn off if you do not want calls recorded (you can also stop recording during any call).",
                        checked = autoRecordCalls,
                        onCheckedChange = { checked ->
                            if (checked && !hasRecordAudioAccess) {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                            onToggleAutoRecordCalls(checked)
                        },
                        testTag = "switch_auto_record_calls",
                    )
                }
            }
        }

        if (profile != null) {
            item {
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
                        Text(
                            text = "Advanced Spam Filtering",
                            style = MaterialTheme.typography.titleMedium,
                        )

                        FilterSwitchRow(
                            title = "Block All Unknown Callers",
                            subtitle = "Automatically reject any caller not verified in your contacts or community safe list.",
                            checked = profile.blockAllUnknownCallers,
                            onCheckedChange = { checked ->
                                onUpdateSettings(
                                    profile.autoBlockSpamCalls,
                                    profile.autoBlockSpamMessages,
                                    checked,
                                    profile.blockedPrefixes,
                                    profile.spamThreshold.toInt(),
                                )
                            },
                            testTag = "switch_block_unknown",
                        )

                        FilterSwitchRow(
                            title = "Auto-Block Spam Calls",
                            subtitle = "Silently reject incoming calls exceeding your risk threshold.",
                            checked = profile.autoBlockSpamCalls,
                            onCheckedChange = { checked ->
                                onUpdateSettings(
                                    checked,
                                    profile.autoBlockSpamMessages,
                                    profile.blockAllUnknownCallers,
                                    profile.blockedPrefixes,
                                    profile.spamThreshold.toInt(),
                                )
                            },
                            testTag = "switch_auto_block_calls",
                        )

                        FilterSwitchRow(
                            title = "Auto-Block Spam Messages",
                            subtitle = "Suppress SMS phishing links and high-risk scam notifications.",
                            checked = profile.autoBlockSpamMessages,
                            onCheckedChange = { checked ->
                                onUpdateSettings(
                                    profile.autoBlockSpamCalls,
                                    checked,
                                    profile.blockAllUnknownCallers,
                                    profile.blockedPrefixes,
                                    profile.spamThreshold.toInt(),
                                )
                            },
                            testTag = "switch_auto_block_sms",
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Spam Risk Threshold",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "${sliderValue.roundToInt()}/100",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = sliderValue,
                                onValueChange = { sliderValue = it },
                                onValueChangeFinished = {
                                    onUpdateSettings(
                                        profile.autoBlockSpamCalls,
                                        profile.autoBlockSpamMessages,
                                        profile.blockAllUnknownCallers,
                                        profile.blockedPrefixes,
                                        sliderValue.roundToInt(),
                                    )
                                },
                                valueRange = 30f..95f,
                            )
                            Text(
                                text = "Lower = stricter blocking; higher = only high-confidence threats.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Prefix Blocking Rules",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Block calls and texts starting with specific area codes, international prefixes, or telemarketing short-codes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = prefixInput,
                                onValueChange = { prefixInput = it },
                                label = { Text("Add prefix (e.g. 1800)") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("shield_prefix_input"),
                            )
                            Button(
                                onClick = {
                                    if (prefixInput.isNotBlank()) {
                                        onAddPrefix(prefixInput)
                                        prefixInput = ""
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(52.dp)
                                    .testTag("shield_add_prefix_button"),
                            ) {
                                Text("Add")
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("1800", "1888", "1900", "140").forEach { preset ->
                                if (preset !in profile.blockedPrefixes) {
                                    OutlinedButton(
                                        onClick = { onAddPrefix(preset) },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Text("+ $preset*")
                                    }
                                }
                            }
                        }

                        if (profile.blockedPrefixes.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                profile.blockedPrefixes.forEach { prefix ->
                                    InputChip(
                                        selected = true,
                                        onClick = { onRemovePrefix(prefix) },
                                        label = { Text("$prefix*", style = MaterialTheme.typography.labelMedium) },
                                        trailingIcon = {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Remove prefix $prefix",
                                                modifier = Modifier.size(16.dp),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IntegrationStatusRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    isActive: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = (if (isActive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary).copy(alpha = 0.12f),
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isActive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isActive) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Active",
                    tint = MaterialTheme.colorScheme.secondary,
                )
            } else {
                OutlinedButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Text(actionLabel)
                }
            }
        }
        HorizontalDivider(
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        )
    }
}

@Composable
private fun FilterSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

private fun hasDefaultDialerRole(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roleManager = context.getSystemService(RoleManager::class.java)
        if (roleManager != null) return roleManager.isRoleHeld(RoleManager.ROLE_DIALER)
    }
    val telecom = context.getSystemService(TelecomManager::class.java)
    return telecom?.defaultDialerPackage == context.packageName
}

private fun hasCallScreeningRole(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
    return roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
}

private fun hasNotificationListenerAccess(context: Context): Boolean {
    val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
    val expected = ComponentName(context, CallShieldNotificationListener::class.java).flattenToString()
    return flat.split(":").any { it.equals(expected, ignoreCase = true) }
}

private fun hasPostNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}
