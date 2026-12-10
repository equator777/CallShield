package com.example.ui.screens

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.PhoneCallback
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhonelinkLock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.local.LocalCallRecordingEntity
import com.example.data.model.ScreeningLog
import com.example.domain.CallScreeningVerdict
import com.example.domain.SpamAnalyzer
import com.example.service.CallRecorderManager
import com.example.service.ContactLookupHelper
import com.example.service.DeviceCallLogReader
import com.example.ui.CallLogFilter
import com.example.ui.UiState
import com.example.ui.components.CallStatusPill
import com.example.ui.components.ReportPrefill
import com.example.ui.components.StirStatusBadge
import com.example.ui.components.formatTimestamp
import kotlin.math.abs

@Composable
fun CallsLogScreen(
    logsState: UiState<List<ScreeningLog>>,
    recordings: List<LocalCallRecordingEntity>,
    playingRecordingId: String?,
    autoRecordCalls: Boolean,
    selectedFilter: CallLogFilter,
    lastCallVerdict: CallScreeningVerdict?,
    onSelectFilter: (CallLogFilter) -> Unit,
    onScreenTestCall: (number: String, stirStatus: Int, isOutgoing: Boolean) -> Unit,
    onCallNumber: (String) -> Unit,
    onRefreshDeviceCalls: () -> Unit,
    onTogglePlayRecording: (LocalCallRecordingEntity) -> Unit,
    onDeleteRecording: (LocalCallRecordingEntity) -> Unit,
    onReportSpam: (ReportPrefill) -> Unit,
    onIdentifyCaller: (number: String, callerName: String) -> Unit,
    onBlockNumber: (number: String, label: String, reason: String) -> Unit,
    onDeleteLog: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isDialerRoleHeld by remember { mutableStateOf(hasDefaultDialerRole(context)) }
    var isCallScreeningHeld by remember { mutableStateOf(hasCallScreeningRoleHeld(context)) }
    var hasCallLogPermission by remember { mutableStateOf(DeviceCallLogReader.hasCallLogPermission(context)) }
    var hasContactsPermission by remember { mutableStateOf(ContactLookupHelper.hasContactsPermission(context)) }
    var hasRecordAudioPermission by remember { mutableStateOf(CallRecorderManager.hasRecordAudioPermission(context)) }

    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        isDialerRoleHeld = hasDefaultDialerRole(context)
        isCallScreeningHeld = hasCallScreeningRoleHeld(context)
        hasCallLogPermission = DeviceCallLogReader.hasCallLogPermission(context)
        hasContactsPermission = ContactLookupHelper.hasContactsPermission(context)
        hasRecordAudioPermission = CallRecorderManager.hasRecordAudioPermission(context)
        onRefreshDeviceCalls()
    }

    val callPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        hasCallLogPermission = DeviceCallLogReader.hasCallLogPermission(context)
        hasContactsPermission = ContactLookupHelper.hasContactsPermission(context)
        hasRecordAudioPermission = CallRecorderManager.hasRecordAudioPermission(context)
        onRefreshDeviceCalls()
    }

    val recordAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasRecordAudioPermission = granted
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isDialerRoleHeld = hasDefaultDialerRole(context)
                isCallScreeningHeld = hasCallScreeningRoleHeld(context)
                hasCallLogPermission = DeviceCallLogReader.hasCallLogPermission(context)
                hasContactsPermission = ContactLookupHelper.hasContactsPermission(context)
                hasRecordAudioPermission = CallRecorderManager.hasRecordAudioPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var showScreenTester by remember { mutableStateOf(false) }
    var testNumber by remember { mutableStateOf("") }
    var testStirStatus by remember { mutableIntStateOf(SpamAnalyzer.STIR_NOT_VERIFIED) }
    var testIsOutgoing by remember { mutableStateOf(false) }
    var identifyTargetNumber by remember { mutableStateOf<String?>(null) }
    var identifyNameInput by remember { mutableStateOf("") }
    var expandedGroupKeys by remember { mutableStateOf(setOf<String>()) }

    identifyTargetNumber?.let { targetNumber ->
        AlertDialog(
            onDismissRequest = { identifyTargetNumber = null },
            title = { Text("Save Caller Name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Identify $targetNumber so future incoming and outgoing calls display this name.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = identifyNameInput,
                        onValueChange = { identifyNameInput = it.take(100) },
                        label = { Text("Caller or business name") },
                        placeholder = { Text("e.g. City Clinic") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val safeName = identifyNameInput.trim().ifBlank { "Verified Contact" }
                        onIdentifyCaller(targetNumber, safeName)
                        identifyTargetNumber = null
                        identifyNameInput = ""
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { identifyTargetNumber = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    val allCallLogs = remember(logsState) {
        val all = (logsState as? UiState.Success)?.data.orEmpty()
        all.filter {
            it.eventType in setOf(
                "identified_call",
                "blocked_call",
                "allowed_call",
                "outgoing_identified",
                "outgoing_unknown",
                "outgoing_spam",
            )
        }
    }

    val recordingByLogId = remember(allCallLogs, recordings) {
        buildMap<String, LocalCallRecordingEntity> {
            for (log in allCallLogs) {
                val logTime = log.createdAt?.toDate()?.time ?: 0L
                val logNumber = log.displayNumber.ifBlank { log.normalizedNumber }
                val directMatch = recordings.firstOrNull { it.id == log.id }
                val match = directMatch ?: recordings
                    .filter { rec ->
                        val recNumber = rec.displayNumber.ifBlank { rec.normalizedNumber }
                        SpamAnalyzer.phoneKeysMatch(logNumber, recNumber) &&
                            abs(logTime - rec.startedAtMillis) <= 300_000L
                    }
                    .minByOrNull { rec -> abs(logTime - rec.startedAtMillis) }
                if (match != null) {
                    put(log.id, match)
                }
            }
        }
    }

    val filteredCalls = remember(allCallLogs, selectedFilter, recordingByLogId) {
        when (selectedFilter) {
            CallLogFilter.ALL -> allCallLogs
            CallLogFilter.IDENTIFIED -> allCallLogs.filter {
                it.eventType == "identified_call" || it.eventType == "outgoing_identified"
            }
            CallLogFilter.UNKNOWN -> allCallLogs.filter {
                it.eventType == "allowed_call" || it.eventType == "outgoing_unknown"
            }
            CallLogFilter.SPAM -> allCallLogs.filter {
                it.eventType == "blocked_call" || it.eventType == "outgoing_spam" || it.riskScore >= 70
            }
            CallLogFilter.RECORDED -> allCallLogs.filter { it.id in recordingByLogId }
        }
    }

    val groupedCalls = remember(filteredCalls, recordingByLogId) {
        groupCallsByNumber(filteredCalls, recordingByLogId)
    }

    val identifiedCount = remember(allCallLogs) {
        allCallLogs.count { it.eventType == "identified_call" || it.eventType == "outgoing_identified" }
    }
    val unknownCount = remember(allCallLogs) {
        allCallLogs.count { it.eventType == "allowed_call" || it.eventType == "outgoing_unknown" }
    }
    val spamCount = remember(allCallLogs) {
        allCallLogs.count { it.eventType == "blocked_call" || it.eventType == "outgoing_spam" || it.riskScore >= 70 }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Call Log",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "Live Caller ID, history & spam screening",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = { showScreenTester = !showScreenTester },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_call_screener_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.PhoneCallback,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (showScreenTester) "Hide" else "Screen Call")
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CallMetricChip(
                    label = "Identified",
                    value = identifiedCount.toString(),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f),
                )
                CallMetricChip(
                    label = "Unknown",
                    value = unknownCount.toString(),
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f),
                )
                CallMetricChip(
                    label = "Spam",
                    value = spamCount.toString(),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (!isDialerRoleHeld) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PhonelinkLock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                text = "Set CallShield as Default Phone App",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Text(
                            text = "Make CallShield your Default Phone app to use the built-in dialer, live in-call Caller ID screen, and full incoming & outgoing call history.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Button(
                            onClick = {
                                val launched = launchDefaultDialerRequest(context, roleLauncher)
                                if (!launched) {
                                    try {
                                        context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                                    } catch (_: Exception) {
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("enable_default_dialer_banner_button"),
                        ) {
                            Text("Set as Default Phone App")
                        }
                    }
                }
            }
        }

        if (!hasCallLogPermission || !hasContactsPermission) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = "Allow Phone Call History Access",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        Text(
                            text = "Grant Call Log & Contacts access so all your outgoing, incoming, and missed calls appear here with caller names.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Button(
                            onClick = {
                                callPermissionsLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_CALL_LOG,
                                        Manifest.permission.READ_CONTACTS,
                                        Manifest.permission.CALL_PHONE,
                                        Manifest.permission.READ_PHONE_STATE,
                                        Manifest.permission.RECORD_AUDIO,
                                    )
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("grant_call_log_banner_button"),
                        ) {
                            Text("Allow Call History, Contacts & Mic")
                        }
                    }
                }
            }
        } else if (autoRecordCalls && !hasRecordAudioPermission) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Mic,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Text(
                                text = "Allow Microphone for Auto Call Recording",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        Text(
                            text = "Auto-record is ON for incoming and outgoing calls. Grant Microphone permission so calls can be recorded (you can turn auto-record off anytime in Shield).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Button(
                            onClick = { recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("grant_record_audio_banner_button"),
                        ) {
                            Text("Allow Microphone Recording")
                        }
                    }
                }
            }
        }

        item {
            AnimatedVisibility(visible = showScreenTester) {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Real-Time Incoming Call Screener",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Test how CallShield evaluates an incoming number against your blocklist, prefixes, unknown-caller rule, and community spam directory.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = testNumber,
                            onValueChange = { testNumber = it },
                            label = { Text("Incoming caller number") },
                            placeholder = { Text("+1 800-555-0199") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("screen_call_number_input"),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = !testIsOutgoing,
                                onClick = { testIsOutgoing = false },
                                label = { Text("Incoming") },
                            )
                            FilterChip(
                                selected = testIsOutgoing,
                                onClick = { testIsOutgoing = true },
                                label = { Text("Outgoing") },
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = testStirStatus == SpamAnalyzer.STIR_VERIFIED,
                                onClick = { testStirStatus = SpamAnalyzer.STIR_VERIFIED },
                                label = { Text("STIR Verified") },
                            )
                            FilterChip(
                                selected = testStirStatus == SpamAnalyzer.STIR_NOT_VERIFIED,
                                onClick = { testStirStatus = SpamAnalyzer.STIR_NOT_VERIFIED },
                                label = { Text("Unverified") },
                            )
                            FilterChip(
                                selected = testStirStatus == SpamAnalyzer.STIR_FAILED,
                                onClick = { testStirStatus = SpamAnalyzer.STIR_FAILED },
                                label = { Text("Spoof Failed") },
                            )
                        }
                        Button(
                            onClick = { onScreenTestCall(testNumber, testStirStatus, testIsOutgoing) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("run_call_screen_button"),
                        ) {
                            Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Evaluate & Log Call")
                        }

                        if (lastCallVerdict != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (lastCallVerdict.shouldBlock) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = if (lastCallVerdict.shouldBlock) {
                                                "BLOCKED: ${lastCallVerdict.callerName}"
                                            } else {
                                                "ALLOWED: ${lastCallVerdict.callerName}"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = "Risk ${lastCallVerdict.riskScore}/100",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                    Text(
                                        text = lastCallVerdict.reasons.joinToString(" • "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CallLogFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { onSelectFilter(filter) },
                        label = { Text(filter.label) },
                        modifier = Modifier.testTag("call_filter_${filter.name.lowercase()}"),
                    )
                }
            }
        }

        when (logsState) {
            is UiState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            is UiState.Error -> {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Text(
                            text = logsState.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
            is UiState.Success -> {
                if (groupedCalls.isEmpty()) {
                    item {
                        EmptyCallsPlaceholder(
                            isReady = isDialerRoleHeld && hasCallLogPermission,
                            onOpenTester = { showScreenTester = true },
                        )
                    }
                } else {
                    items(groupedCalls, key = { it.groupKey }) { group ->
                        val isExpanded = group.groupKey in expandedGroupKeys
                        GroupedCallLogCard(
                            group = group,
                            isExpanded = isExpanded,
                            recordingByLogId = recordingByLogId,
                            playingRecordingId = playingRecordingId,
                            onToggleExpand = {
                                expandedGroupKeys = if (isExpanded) {
                                    expandedGroupKeys - group.groupKey
                                } else {
                                    expandedGroupKeys + group.groupKey
                                }
                            },
                            onTogglePlayRecording = onTogglePlayRecording,
                            onDeleteRecording = onDeleteRecording,
                            onCall = { onCallNumber(group.displayNumber) },
                            onIdentify = {
                                identifyNameInput = ""
                                identifyTargetNumber = group.displayNumber
                            },
                            onReportSpam = {
                                onReportSpam(
                                    ReportPrefill(
                                        number = group.displayNumber,
                                        callerName = if (group.callerName == "Unknown Caller") "" else group.callerName,
                                        source = "call",
                                    )
                                )
                            },
                            onBlock = {
                                onBlockNumber(
                                    group.displayNumber,
                                    group.callerName,
                                    "Blocked from Call Log",
                                )
                            },
                            onDeleteLog = onDeleteLog,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CallMetricChip(
    label: String,
    value: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = containerColor.copy(alpha = 0.55f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.25f)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = contentColor,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private data class CallLogGroup(
    val groupKey: String,
    val displayNumber: String,
    val normalizedNumber: String,
    val callerName: String,
    val calls: List<ScreeningLog>,
    val incomingCount: Int,
    val outgoingCount: Int,
    val blockedCount: Int,
    val recordingCount: Int,
    val latestCall: ScreeningLog,
    val isSpam: Boolean,
    val isIdentified: Boolean,
)

private fun callGroupKey(log: ScreeningLog): String {
    val raw = log.displayNumber.ifBlank { log.normalizedNumber }.trim()
    val digits = raw.filter { it.isDigit() }
    return when {
        digits.length >= 10 -> "num_${digits.takeLast(10)}"
        digits.length >= 4 -> "short_$digits"
        else -> "raw_${raw.lowercase().ifBlank { "unknown" }}"
    }
}

private fun groupCallsByNumber(
    logs: List<ScreeningLog>,
    recordingByLogId: Map<String, LocalCallRecordingEntity>,
): List<CallLogGroup> {
    if (logs.isEmpty()) return emptyList()
    return logs
        .groupBy { callGroupKey(it) }
        .map { (key, entries) ->
            val sorted = entries.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
            val latest = sorted.first()
            val bestName = sorted.firstOrNull { entry ->
                val n = entry.callerName.trim()
                n.isNotBlank() &&
                    !n.equals("Unknown Caller", ignoreCase = true) &&
                    !n.equals("Unknown", ignoreCase = true) &&
                    !n.equals("Private Number", ignoreCase = true)
            }?.callerName ?: latest.callerName

            val bestDisplayNumber = sorted.firstOrNull {
                it.displayNumber.isNotBlank() &&
                    it.displayNumber != "Unknown" &&
                    it.displayNumber != "Private Number"
            }?.displayNumber ?: latest.displayNumber

            val incomingCount = sorted.count { !it.eventType.startsWith("outgoing_") }
            val outgoingCount = sorted.count { it.eventType.startsWith("outgoing_") }
            val blockedCount = sorted.count { it.eventType == "blocked_call" }
            val recordingCount = sorted.count { it.id in recordingByLogId }
            val isSpam = sorted.any {
                it.eventType == "blocked_call" || it.eventType == "outgoing_spam" || it.riskScore >= 70
            }
            val isIdentified = !isSpam && sorted.any {
                it.eventType == "identified_call" || it.eventType == "outgoing_identified"
            }

            CallLogGroup(
                groupKey = key,
                displayNumber = bestDisplayNumber,
                normalizedNumber = latest.normalizedNumber,
                callerName = bestName,
                calls = sorted,
                incomingCount = incomingCount,
                outgoingCount = outgoingCount,
                blockedCount = blockedCount,
                recordingCount = recordingCount,
                latestCall = latest,
                isSpam = isSpam,
                isIdentified = isIdentified,
            )
        }
        .sortedByDescending { it.latestCall.createdAt?.toDate()?.time ?: 0L }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupedCallLogCard(
    group: CallLogGroup,
    isExpanded: Boolean,
    recordingByLogId: Map<String, LocalCallRecordingEntity>,
    playingRecordingId: String?,
    onToggleExpand: () -> Unit,
    onTogglePlayRecording: (LocalCallRecordingEntity) -> Unit,
    onDeleteRecording: (LocalCallRecordingEntity) -> Unit,
    onCall: () -> Unit,
    onIdentify: () -> Unit,
    onReportSpam: () -> Unit,
    onBlock: () -> Unit,
    onDeleteLog: (String) -> Unit,
) {
    val latest = group.latestCall
    val latestIsOutgoing = latest.eventType.startsWith("outgoing_")
    val formattedNumber = remember(group.displayNumber) {
        SpamAnalyzer.formatDisplayNumber(group.displayNumber)
    }
    val canDial = group.displayNumber != "Private Number" && group.displayNumber != "Unknown"

    val avatarBg = when {
        group.isSpam -> MaterialTheme.colorScheme.errorContainer
        group.isIdentified -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.tertiaryContainer
    }
    val avatarTint = when {
        group.isSpam -> MaterialTheme.colorScheme.error
        group.isIdentified -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.tertiary
    }
    val avatarIcon = when {
        group.isSpam -> Icons.Filled.GppBad
        group.isIdentified -> Icons.Filled.VerifiedUser
        latestIsOutgoing -> Icons.AutoMirrored.Filled.CallMade
        else -> Icons.AutoMirrored.Filled.CallReceived
    }

    Card(
        onClick = onToggleExpand,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                group.isSpam -> MaterialTheme.colorScheme.error.copy(alpha = 0.3f)
                isExpanded -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isExpanded) 3.dp else 1.5.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("call_log_card_${group.groupKey}"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Compact collapsed header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = avatarBg,
                    border = BorderStroke(1.dp, avatarTint.copy(alpha = 0.25f)),
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = avatarIcon,
                            contentDescription = null,
                            tint = avatarTint,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = group.callerName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (group.calls.size > 1) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = "${group.calls.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }

                    Text(
                        text = "$formattedNumber • ${formatTimestamp(latest.createdAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    // Compact incoming / outgoing / recording summary row
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (group.incomingCount > 0) {
                            DirectionCountBadge(
                                icon = Icons.AutoMirrored.Filled.CallReceived,
                                text = if (group.calls.size == 1) "Incoming" else "${group.incomingCount} In",
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        if (group.outgoingCount > 0) {
                            DirectionCountBadge(
                                icon = Icons.AutoMirrored.Filled.CallMade,
                                text = if (group.calls.size == 1) "Outgoing" else "${group.outgoingCount} Out",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (group.blockedCount > 0) {
                            DirectionCountBadge(
                                icon = Icons.Filled.GppBad,
                                text = "${group.blockedCount} Blocked",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (group.recordingCount > 0) {
                            DirectionCountBadge(
                                icon = Icons.Filled.GraphicEq,
                                text = "${group.recordingCount} Rec",
                                tint = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("expand_call_group_${group.groupKey}"),
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse call history" else "Expand call history",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (canDial) {
                    IconButton(
                        onClick = onCall,
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f),
                            modifier = Modifier.size(38.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Call,
                                    contentDescription = "Call $formattedNumber",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Expanded chronological breakdown of incoming & outgoing calls for this number
            AnimatedVisibility(visible = isExpanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CallStatusPill(
                            eventType = latest.eventType,
                            riskScore = latest.riskScore.toInt(),
                        )
                        StirStatusBadge(stirVerification = latest.stirVerification)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (group.calls.size == 1) {
                                "Call Details"
                            } else {
                                "All Calls (${group.calls.size})"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Newest first",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            group.calls.forEachIndexed { index, callEntry ->
                                val recording = recordingByLogId[callEntry.id]
                                ExpandedCallEntryRow(
                                    call = callEntry,
                                    recording = recording,
                                    isPlaying = recording != null && playingRecordingId == recording.id,
                                    onTogglePlay = { recording?.let(onTogglePlayRecording) },
                                    onDeleteRecording = { recording?.let(onDeleteRecording) },
                                    onDelete = { onDeleteLog(callEntry.id) },
                                )
                                if (index < group.calls.lastIndex) {
                                    HorizontalDivider(
                                        thickness = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!group.isIdentified && !group.isSpam) {
                            TextButton(
                                onClick = onIdentify,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Badge,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Save Name", maxLines = 1, softWrap = false)
                            }
                        }
                        TextButton(
                            onClick = onReportSpam,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("report_call_${group.normalizedNumber}"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Flag,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Spam", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                        }
                        TextButton(
                            onClick = onBlock,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Block,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Block", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectionCountBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    tint: androidx.compose.ui.graphics.Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ExpandedCallEntryRow(
    call: ScreeningLog,
    recording: LocalCallRecordingEntity?,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onDeleteRecording: () -> Unit,
    onDelete: () -> Unit,
) {
    val isOutgoing = call.eventType.startsWith("outgoing_")
    val isBlocked = call.eventType == "blocked_call"
    val isOutgoingSpam = call.eventType == "outgoing_spam"
    val isSystemLog = call.id.startsWith("sys_")

    val directionIcon = when {
        isBlocked -> Icons.Filled.GppBad
        isOutgoing -> Icons.AutoMirrored.Filled.CallMade
        else -> Icons.AutoMirrored.Filled.CallReceived
    }
    val directionTint = when {
        isBlocked || isOutgoingSpam -> MaterialTheme.colorScheme.error
        isOutgoing -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.secondary
    }
    val directionLabel = when {
        isBlocked -> "Incoming • Blocked Spam"
        isOutgoingSpam -> "Outgoing • Spam Warning"
        isOutgoing -> "Outgoing Call"
        else -> "Incoming Call"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = directionTint.copy(alpha = 0.14f),
                modifier = Modifier.size(32.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = directionIcon,
                        contentDescription = directionLabel,
                        tint = directionTint,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = directionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = directionTint,
                    )
                    if (call.riskScore >= 70) {
                        Text(
                            text = "• Risk ${call.riskScore}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                Text(
                    text = formatTimestamp(call.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!isSystemLog) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Delete call entry",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        val previewText = call.messagePreview.trim()
        if (previewText.isNotEmpty() && previewText != "Outgoing call monitored") {
            Text(
                text = previewText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 42.dp),
            )
        }

        if (recording != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 34.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(
                        onClick = onTogglePlay,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("play_recording_${recording.id}"),
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Stop playback" else "Play call recording",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isPlaying) "Playing Recording..." else "Call Recording",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = formatRecordingMeta(recording.durationMillis, recording.fileSizeBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onDeleteRecording,
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Delete recording",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyCallsPlaceholder(
    isReady: Boolean,
    onOpenTester: () -> Unit,
) {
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_shield_1794667595797),
                contentDescription = "No screened calls yet",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(20.dp)),
            )
            Text(
                text = "No Calls Yet",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (isReady) {
                    "CallShield is your Default Phone app with Call Log access enabled. Place a call using the Dialpad button below or receive a call to see it here."
                } else {
                    "Set CallShield as your Default Phone app and allow Call History access above to display all incoming and outgoing calls."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onOpenTester,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text("Screen a Number Now")
            }
        }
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

private fun launchDefaultDialerRequest(
    context: Context,
    launcher: androidx.activity.result.ActivityResultLauncher<Intent>,
): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roleManager = context.getSystemService(RoleManager::class.java)
        if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
            return try {
                launcher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER))
                true
            } catch (_: Exception) {
                false
            }
        }
    }
    @Suppress("DEPRECATION")
    val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
        putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, context.packageName)
    }
    return try {
        launcher.launch(intent)
        true
    } catch (_: Exception) {
        false
    }
}

private fun hasCallScreeningRoleHeld(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
    return roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
}

private fun formatRecordingMeta(durationMillis: Long, sizeBytes: Long): String {
    val totalSec = (durationMillis / 1000L).coerceAtLeast(1L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val durationText = "%d:%02d".format(mins, secs)
    val kb = (sizeBytes / 1024L).coerceAtLeast(1L)
    val sizeText = if (kb >= 1024L) "${"%.1f".format(kb / 1024.0)} MB" else "$kb KB"
    val folderLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Audio/Calls" else "M4A audio"
    return "$durationText • $sizeText • $folderLabel"
}
