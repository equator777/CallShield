package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.local.CallShieldDatabase
import com.example.data.repository.CallShieldRepository
import com.example.service.CallManager
import com.example.service.CallRecorderManager
import com.example.service.ContactLookupHelper
import com.example.service.DeviceCallLogReader
import com.example.service.ScreeningNotificationHelper
import com.example.service.configureAppCheck
import com.example.ui.CallShieldViewModel
import com.example.ui.UiState
import com.example.ui.auth.PhoneAuthScreen
import com.example.ui.components.DialpadSheet
import com.example.ui.components.ReportPrefill
import com.example.ui.components.ReportSpamSheet
import com.example.ui.screens.AiAssistantScreen
import com.example.ui.screens.BlocklistScreen
import com.example.ui.screens.CallsLogScreen
import com.example.ui.screens.EditProfileScreen
import com.example.ui.screens.LookupAndReportsScreen
import com.example.ui.screens.PermissionsOnboardingScreen
import com.example.ui.screens.ShieldSettingsScreen
import com.example.ui.screens.SpamHistoryScreen
import com.example.ui.theme.CallShieldTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val incomingDialRequest = MutableStateFlow<Pair<Long, String>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        ScreeningNotificationHelper.ensureChannels(this)
        CallRecorderManager.initPrefs(this)
        handleDialIntent(intent)
        setContent {
            CallShieldTheme {
                val dialRequest by incomingDialRequest.collectAsStateWithLifecycle()
                AppNavigation(
                    dialRequest = dialRequest,
                    onConsumeDialRequest = { incomingDialRequest.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDialIntent(intent)
    }

    private fun handleDialIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action == Intent.ACTION_DIAL || (action == Intent.ACTION_VIEW && intent.data?.scheme == "tel")) {
            val number = intent.data?.schemeSpecificPart?.trim().orEmpty()
            incomingDialRequest.value = System.currentTimeMillis() to number
        }
    }
}

private enum class ShieldTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    CALLS("Calls", Icons.Filled.Call, Icons.Outlined.Call),
    AI("AI", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome),
    LOOKUP("Lookup", Icons.Filled.Search, Icons.Outlined.Search),
    BLOCKLIST("Blocklist", Icons.Filled.Block, Icons.Outlined.Block),
    SHIELD("Shield", Icons.Filled.Shield, Icons.Outlined.Shield),
}

@Composable
fun AppNavigation(
    dialRequest: Pair<Long, String>? = null,
    onConsumeDialRequest: () -> Unit = {},
) {
    val context = LocalContext.current
    val repository = remember(context) { CallShieldRepository(context.applicationContext) }
    val activeUserId by repository.observeActiveUserId().collectAsStateWithLifecycle()
    val userId = activeUserId

    if (userId == null) {
        PhoneAuthScreen(
            repository = repository,
            onAuthSuccess = {},
        )
    } else {
        key(userId) {
            CallShieldShell(
                currentUserId = userId,
                repository = repository,
                dialRequest = dialRequest,
                onConsumeDialRequest = onConsumeDialRequest,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CallShieldShell(
    currentUserId: String,
    repository: CallShieldRepository,
    dialRequest: Pair<Long, String>? = null,
    onConsumeDialRequest: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val viewModel: CallShieldViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val localDb = CallShieldDatabase.getInstance(app)
                CallShieldViewModel(
                    repository = repository,
                    localDb = localDb,
                    currentUserId = currentUserId,
                    contactLookup = { number ->
                        ContactLookupHelper.lookupDeviceContactName(app, number)
                    },
                    callLogNameLookup = { number ->
                        ContactLookupHelper.lookupCallLogCachedName(app, number)
                    },
                    hasContactsPermission = {
                        ContactLookupHelper.hasContactsPermission(app)
                    },
                    readDeviceCallLogs = {
                        DeviceCallLogReader.readRecentCalls(app, currentUserId, localDb)
                    },
                )
            }
        },
    )

    val profileState by viewModel.userProfile.collectAsStateWithLifecycle()
    val aiSessions by viewModel.aiCallSessions.collectAsStateWithLifecycle()
    val logsState by viewModel.screeningLogs.collectAsStateWithLifecycle()
    val recordings by viewModel.callRecordings.collectAsStateWithLifecycle()
    val playingRecordingId by viewModel.playingRecordingId.collectAsStateWithLifecycle()
    val autoRecordCalls by viewModel.autoRecordCalls.collectAsStateWithLifecycle()
    val blockedState by viewModel.blockedNumbers.collectAsStateWithLifecycle()
    val reportsState by viewModel.spamReports.collectAsStateWithLifecycle()
    val lookupState by viewModel.lookupState.collectAsStateWithLifecycle()
    val callFilter by viewModel.callFilter.collectAsStateWithLifecycle()
    val spamFilter by viewModel.spamFilter.collectAsStateWithLifecycle()
    val lastCallVerdict by viewModel.lastCallVerdict.collectAsStateWithLifecycle()
    val lastMessageVerdict by viewModel.lastMessageVerdict.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()

    var isEditingProfile by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableStateOf(ShieldTab.CALLS) }
    var lookupSubTab by rememberSaveable { mutableIntStateOf(0) }
    var reportSheetPrefill by remember { mutableStateOf<ReportPrefill?>(null) }
    var showDialpad by remember { mutableStateOf(false) }
    var dialpadInitialNumber by remember { mutableStateOf("") }
    var pendingCallNumber by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    val callPhoneLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val numberToCall = pendingCallNumber
        pendingCallNumber = null
        if (granted && !numberToCall.isNullOrBlank()) {
            CallManager.placeOutgoingCall(context, numberToCall).onFailure { err ->
                scope.launch { snackbarHostState.showSnackbar(err.localizedMessage ?: "Unable to place call.") }
            }
        }
    }

    val placeCall: (String) -> Unit = { number ->
        val clean = number.trim()
        if (clean.isNotEmpty()) {
            val hasCallPhone = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CALL_PHONE,
            ) == PackageManager.PERMISSION_GRANTED
            if (hasCallPhone) {
                CallManager.placeOutgoingCall(context, clean).onFailure { err ->
                    scope.launch { snackbarHostState.showSnackbar(err.localizedMessage ?: "Unable to place call.") }
                }
            } else {
                pendingCallNumber = clean
                callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
            }
        }
    }

    LaunchedEffect(dialRequest) {
        val req = dialRequest ?: return@LaunchedEffect
        dialpadInitialNumber = req.second
        selectedTab = ShieldTab.CALLS
        showDialpad = true
        onConsumeDialRequest()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.syncPendingLogs()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            CallRecorderManager.stopPlayback()
        }
    }

    LaunchedEffect(actionMessage) {
        val msg = actionMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearActionMessage()
    }

    if (showDialpad) {
        DialpadSheet(
            initialNumber = dialpadInitialNumber,
            onResolvePreview = viewModel::resolveDialerPreview,
            onPlaceCall = { number ->
                showDialpad = false
                placeCall(number)
            },
            onDismiss = { showDialpad = false },
        )
    }

    reportSheetPrefill?.let { prefill ->
        ReportSpamSheet(
            prefill = prefill,
            onDismiss = { reportSheetPrefill = null },
            onSubmit = { number, callerName, category, reason, alsoBlock ->
                viewModel.submitCallerReport(
                    rawNumber = number,
                    callerName = callerName,
                    category = category,
                    reason = reason,
                    isSpam = true,
                    source = prefill.source,
                    alsoBlock = alsoBlock,
                )
                reportSheetPrefill = null
            },
        )
    }

    val loadedProfile = (profileState as? UiState.Success)?.data
    if (profileState is UiState.Loading) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
        return
    }

    if (loadedProfile != null && !loadedProfile.onboardingCompleted) {
        PermissionsOnboardingScreen(
            userName = loadedProfile.displayName,
            onPermissionsUpdated = { viewModel.refreshDeviceCallLogs() },
            onContinue = { viewModel.markPermissionsCompleted() },
        )
        return
    }

    if (isEditingProfile && loadedProfile != null) {
        EditProfileScreen(
            initialName = loadedProfile.displayName,
            initialPhone = loadedProfile.phoneNumber,
            initialCountryIso = loadedProfile.countryIso,
            initialCountryCode = loadedProfile.countryCode,
            initialCityState = loadedProfile.cityState,
            onCancel = { isEditingProfile = false },
            onSaveProfile = { fullName, countryCode, countryIso, localPhoneNumber, cityState, newPasscode, onDone ->
                viewModel.updateUserProfile(
                    fullName = fullName,
                    countryCode = countryCode,
                    countryIso = countryIso,
                    localPhoneNumber = localPhoneNumber,
                    cityState = cityState,
                    newPasscode = newPasscode,
                ) { result ->
                    if (result.isSuccess) {
                        isEditingProfile = false
                    }
                    onDone(result)
                }
            },
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpandedWidth = maxWidth >= 840.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            floatingActionButton = {
                if (selectedTab == ShieldTab.CALLS) {
                    FloatingActionButton(
                        onClick = {
                            dialpadInitialNumber = ""
                            showDialpad = true
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("open_dialpad_fab"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Dialpad,
                            contentDescription = "Open Dialpad",
                        )
                    }
                }
            },
            bottomBar = {
                if (!isExpandedWidth) {
                    NavigationBar {
                        ShieldTab.entries.forEach { tab ->
                            val selected = selectedTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (isExpandedWidth) {
                    NavigationRail(modifier = Modifier.fillMaxHeight()) {
                        ShieldTab.entries.forEach { tab ->
                            val selected = selectedTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxSize(),
                    ) {
                        when (selectedTab) {
                            ShieldTab.CALLS -> CallsLogScreen(
                                logsState = logsState,
                                recordings = recordings,
                                playingRecordingId = playingRecordingId,
                                autoRecordCalls = autoRecordCalls,
                                selectedFilter = callFilter,
                                lastCallVerdict = lastCallVerdict,
                                onSelectFilter = viewModel::setCallFilter,
                                onScreenTestCall = viewModel::screenIncomingCall,
                                onCallNumber = placeCall,
                                onRefreshDeviceCalls = viewModel::refreshDeviceCallLogs,
                                onTogglePlayRecording = { rec -> viewModel.togglePlayRecording(context, rec) },
                                onDeleteRecording = { rec -> viewModel.deleteRecording(context, rec) },
                                onReportSpam = { reportSheetPrefill = it },
                                onIdentifyCaller = { number, name ->
                                    viewModel.submitCallerReport(
                                        rawNumber = number,
                                        callerName = name,
                                        category = "verified",
                                        reason = "Identified from Call Log",
                                        isSpam = false,
                                        source = "call",
                                        alsoBlock = false,
                                    )
                                },
                                onBlockNumber = { number, label, reason ->
                                    viewModel.blockNumber(number, label, reason)
                                },
                                onDeleteLog = viewModel::deleteScreeningLog,
                            )

                            ShieldTab.AI -> AiAssistantScreen(
                                profileState = profileState,
                                aiSessions = aiSessions,
                                onUpdateAiSettings = viewModel::updateAiAssistantSettings,
                                onSaveAiSession = viewModel::saveAiCallSession,
                                onDeleteAiSession = viewModel::deleteAiCallSession,
                            )

                            ShieldTab.LOOKUP -> Column(modifier = Modifier.fillMaxSize()) {
                                SingleChoiceSegmentedButtonRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                ) {
                                    SegmentedButton(
                                        selected = lookupSubTab == 0,
                                        onClick = { lookupSubTab = 0 },
                                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                        modifier = Modifier.testTag("lookup_segment_directory"),
                                    ) {
                                        Text("Caller Lookup")
                                    }
                                    SegmentedButton(
                                        selected = lookupSubTab == 1,
                                        onClick = { lookupSubTab = 1 },
                                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                        modifier = Modifier.testTag("lookup_segment_spam_sms"),
                                    ) {
                                        Text("Spam & SMS Guard")
                                    }
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    if (lookupSubTab == 0) {
                                        LookupAndReportsScreen(
                                            lookupState = lookupState,
                                            reportsState = reportsState,
                                            onLookup = viewModel::lookupNumber,
                                            onOpenReportSheet = { reportSheetPrefill = it },
                                            onMarkSafe = { number, name ->
                                                viewModel.submitCallerReport(
                                                    rawNumber = number,
                                                    callerName = name,
                                                    category = "verified",
                                                    reason = "Verified safe by user",
                                                    isSpam = false,
                                                    source = "manual",
                                                    alsoBlock = false,
                                                )
                                            },
                                            onBlockNumber = { number, label, reason ->
                                                viewModel.blockNumber(number, label, reason)
                                            },
                                            onUnblockNumber = viewModel::unblockNumber,
                                            onDeleteReport = viewModel::deleteSpamReport,
                                        )
                                    } else {
                                        SpamHistoryScreen(
                                            logsState = logsState,
                                            selectedFilter = spamFilter,
                                            lastMessageVerdict = lastMessageVerdict,
                                            onSelectFilter = viewModel::setSpamFilter,
                                            onScanMessage = viewModel::scanMessage,
                                            onReportSpam = { reportSheetPrefill = it },
                                            onBlockSender = { number, label, reason ->
                                                viewModel.blockNumber(number, label, reason)
                                            },
                                            onDeleteLog = viewModel::deleteScreeningLog,
                                        )
                                    }
                                }
                            }

                            ShieldTab.BLOCKLIST -> BlocklistScreen(
                                blockedState = blockedState,
                                profileState = profileState,
                                onAddBlockedNumber = { number, label, reason ->
                                    viewModel.blockNumber(number, label, reason)
                                },
                                onUnblockNumber = viewModel::unblockNumber,
                                onAddPrefix = viewModel::addBlockedPrefix,
                                onRemovePrefix = viewModel::removeBlockedPrefix,
                            )

                            ShieldTab.SHIELD -> ShieldSettingsScreen(
                                profileState = profileState,
                                autoRecordCalls = autoRecordCalls,
                                onToggleAutoRecordCalls = { enabled ->
                                    viewModel.setAutoRecordCalls(context, enabled)
                                },
                                onUpdateSettings = viewModel::updateProtectionSettings,
                                onAddPrefix = viewModel::addBlockedPrefix,
                                onRemovePrefix = viewModel::removeBlockedPrefix,
                                onEditProfile = { isEditingProfile = true },
                                onOpenAiAssistant = { selectedTab = ShieldTab.AI },
                                onSignOut = { viewModel.logout() },
                            )
                        }
                    }
                }
            }
        }
    }
}
