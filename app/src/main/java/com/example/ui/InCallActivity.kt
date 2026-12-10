package com.example.ui

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.telecom.Call
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.CallShieldDatabase
import com.example.data.repository.CallShieldRepository
import com.example.service.ActiveCallUiState
import com.example.service.AiAssistantPersona
import com.example.service.AiCallAssistantEngine
import com.example.service.AiCallTurn
import com.example.service.AiVoiceGender
import com.example.service.AiVoiceLanguage
import com.example.service.AiVoiceSpeaker
import com.example.service.CallManager
import com.example.service.CallRecorderManager
import com.example.service.configureAppCheck
import com.example.ui.theme.CallShieldTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class InCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        configureShowWhenLocked()
        setContent {
            CallShieldTheme(darkTheme = true) {
                val activeCall by CallManager.activeCall.collectAsStateWithLifecycle()

                LaunchedEffect(activeCall) {
                    if (activeCall == null) {
                        finish()
                    }
                }

                activeCall?.let { call ->
                    InCallScreen(call = call)
                }
            }
        }
    }

    private fun configureShowWhenLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val keyguardManager = getSystemService(KeyguardManager::class.java)
            keyguardManager?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }
}

private val sessionSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InCallScreen(call: ActiveCallUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showKeypad by remember { mutableStateOf(false) }
    var elapsedSec by remember(call.callId, call.state, call.connectTimeMillis) { mutableLongStateOf(0L) }
    var recElapsedSec by remember(call.callId, call.isRecording, call.recordingStartedAtMillis) { mutableLongStateOf(0L) }

    // AI Assistant state
    var ownerName by remember { mutableStateOf("the owner") }
    var aiVoiceGender by remember { mutableStateOf(AiVoiceGender.FEMALE) }
    var aiPersona by remember { mutableStateOf(AiAssistantPersona.CALM) }
    var aiLanguage by remember { mutableStateOf(AiVoiceLanguage.ENGLISH) }
    var aiTakeoverActive by remember(call.callId) { mutableStateOf(false) }
    var aiGenerating by remember(call.callId) { mutableStateOf(false) }
    var aiStreamingText by remember(call.callId) { mutableStateOf("") }
    var aiError by remember(call.callId) { mutableStateOf<String?>(null) }
    var callerInput by remember(call.callId) { mutableStateOf("") }
    var sessionSaved by remember(call.callId) { mutableStateOf(false) }
    val aiTurns = remember(call.callId) { mutableStateListOf<AiCallTurn>() }

    val speaker = remember(context) { AiVoiceSpeaker(context) }
    val isSynthesizing by speaker.isSynthesizing.collectAsStateWithLifecycle()
    val isSpeaking by speaker.isSpeaking.collectAsStateWithLifecycle()

    DisposableEffect(speaker) {
        onDispose { speaker.shutdown() }
    }

    LaunchedEffect(Unit) {
        val repo = CallShieldRepository(context.applicationContext)
        val uid = repo.getActiveUserId()
        if (uid != null) {
            val user = CallShieldDatabase.getInstance(context.applicationContext).userDao().getById(uid)
            if (user != null) {
                ownerName = user.fullName.ifBlank { "the owner" }
                aiVoiceGender = AiVoiceGender.fromId(user.aiVoiceGender)
                aiPersona = AiAssistantPersona.fromId(user.aiPersona)
                aiLanguage = AiVoiceLanguage.fromId(user.aiLanguage)
            }
        }
    }

    fun persistAiSummaryIfNeeded(outcome: String) {
        if (sessionSaved || aiTurns.isEmpty()) return
        sessionSaved = true
        val turnsSnapshot = aiTurns.toList()
        val callerNameSnap = call.callerName
        val callerNumberSnap = call.displayNumber
        val genderSnap = aiVoiceGender
        val personaSnap = aiPersona
        val languageSnap = aiLanguage
        val appContext = context.applicationContext
        sessionSaveScope.launch {
            val transcript = turnsSnapshot.joinToString("\n") { t ->
                val who = if (t.isAssistant) "${genderSnap.assistantName} (AI)" else "Caller"
                "$who: ${t.text}"
            }
            val summary = runCatching {
                AiCallAssistantEngine.generateCallSummary(
                    callerName = callerNameSnap,
                    callerNumber = callerNumberSnap,
                    persona = personaSnap,
                    language = languageSnap,
                    history = turnsSnapshot,
                )
            }.getOrElse {
                turnsSnapshot.lastOrNull()?.text ?: "AI screened the call."
            }
            CallShieldRepository(appContext).saveAiCallSession(
                callerName = callerNameSnap,
                callerNumber = callerNumberSnap,
                voiceGender = genderSnap.id,
                persona = personaSnap.id,
                summary = summary,
                transcript = transcript,
                outcome = outcome,
            )
        }
    }

    fun startAiGreeting() {
        if (aiGenerating) return
        aiError = null
        aiGenerating = true
        aiStreamingText = ""
        val genderNow = aiVoiceGender
        val personaNow = aiPersona
        val languageNow = aiLanguage
        scope.launch {
            runCatching {
                AiCallAssistantEngine.generateCallGreeting(
                    ownerName = ownerName,
                    callerName = call.callerName,
                    callerNumber = call.displayNumber,
                    isSuspectedSpam = call.isSpamWarning,
                    gender = genderNow,
                    persona = personaNow,
                    language = languageNow,
                    onPartial = { partial -> aiStreamingText = partial },
                )
            }.onSuccess { reply ->
                aiStreamingText = ""
                aiTurns.add(AiCallTurn(isAssistant = true, text = reply))
                speaker.speak(reply, genderNow, personaNow, languageNow)
            }.onFailure { err ->
                aiStreamingText = ""
                aiError = err.localizedMessage ?: "AI could not respond right now."
            }
            aiGenerating = false
        }
    }

    fun sendCallerTurn(message: String) {
        val clean = message.trim()
        if (clean.isEmpty() || aiGenerating) return
        callerInput = ""
        aiError = null
        aiTurns.add(AiCallTurn(isAssistant = false, text = clean))
        aiGenerating = true
        aiStreamingText = ""
        val genderNow = aiVoiceGender
        val personaNow = aiPersona
        val languageNow = aiLanguage
        scope.launch {
            runCatching {
                AiCallAssistantEngine.generateCallerReply(
                    ownerName = ownerName,
                    callerName = call.callerName,
                    callerNumber = call.displayNumber,
                    isSuspectedSpam = call.isSpamWarning,
                    gender = genderNow,
                    persona = personaNow,
                    language = languageNow,
                    history = aiTurns.dropLast(1),
                    latestCallerMessage = clean,
                    onPartial = { partial -> aiStreamingText = partial },
                )
            }.onSuccess { reply ->
                aiStreamingText = ""
                aiTurns.add(AiCallTurn(isAssistant = true, text = reply))
                speaker.speak(reply, genderNow, personaNow, languageNow)
            }.onFailure { err ->
                aiStreamingText = ""
                aiError = err.localizedMessage ?: "AI could not reply right now."
            }
            aiGenerating = false
        }
    }

    val voiceInputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                sendCallerTurn(spoken)
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && !CallRecorderManager.isRecordingCall(call.callId)) {
            CallManager.toggleRecording(context)
        }
    }

    LaunchedEffect(call.state) {
        if (call.state == Call.STATE_DISCONNECTED || call.state == Call.STATE_DISCONNECTING) {
            speaker.stop()
            persistAiSummaryIfNeeded("AI Handled Call")
        }
    }

    LaunchedEffect(call.callId, call.state, call.connectTimeMillis) {
        if (call.state == Call.STATE_ACTIVE && call.connectTimeMillis > 0L) {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - call.connectTimeMillis) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        }
    }

    LaunchedEffect(call.callId, call.state, call.isRecording, call.recordingError) {
        if (!call.isRecording && call.recordingError != null) {
            CallManager.retryAutoRecordingIfNeeded(context)
        }
    }

    LaunchedEffect(call.callId, call.isRecording, call.recordingStartedAtMillis) {
        if (call.isRecording && call.recordingStartedAtMillis > 0L) {
            while (true) {
                recElapsedSec = ((System.currentTimeMillis() - call.recordingStartedAtMillis) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        } else {
            recElapsedSec = 0L
        }
    }

    val statusLabel = when {
        aiTakeoverActive && call.state == Call.STATE_ACTIVE ->
            "AI ${aiVoiceGender.assistantName} (${aiPersona.label} • ${aiLanguage.nativeLabel}) • ${formatCallTimer(elapsedSec)}"
        call.state == Call.STATE_RINGING -> "Incoming Call"
        call.state == Call.STATE_DIALING || call.state == Call.STATE_CONNECTING -> "Dialing..."
        call.state == Call.STATE_HOLDING -> "On Hold"
        call.state == Call.STATE_DISCONNECTED || call.state == Call.STATE_DISCONNECTING -> "Call Ended"
        call.state == Call.STATE_ACTIVE -> formatCallTimer(elapsedSec)
        else -> if (call.isOutgoing) "Calling..." else "Incoming Call"
    }

    val bgBrush = when {
        aiTakeoverActive -> Brush.verticalGradient(
            colors = listOf(Color(0xFF1F1642), Color(0xFF121528), Color(0xFF0A0D16))
        )
        call.isSpamWarning -> Brush.verticalGradient(
            colors = listOf(Color(0xFF431217), Color(0xFF1A1014), Color(0xFF0E1117))
        )
        else -> Brush.verticalGradient(
            colors = listOf(Color(0xFF0E2942), Color(0xFF101926), Color(0xFF0A0E14))
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top caller header (compact when AI Takeover card is open)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (aiTakeoverActive) 6.dp else 10.dp),
                modifier = Modifier.padding(top = if (aiTakeoverActive) 6.dp else 20.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = when {
                        aiTakeoverActive -> Color(0xFFA855F7).copy(alpha = 0.24f)
                        call.isSpamWarning -> Color(0xFFEF4444).copy(alpha = 0.22f)
                        else -> Color(0xFF38BDF8).copy(alpha = 0.16f)
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = when {
                                aiTakeoverActive -> Icons.Filled.AutoAwesome
                                call.isSpamWarning -> Icons.Filled.Warning
                                else -> Icons.Filled.Shield
                            },
                            contentDescription = null,
                            tint = when {
                                aiTakeoverActive -> Color(0xFFE9D5FF)
                                call.isSpamWarning -> Color(0xFFFCA5A5)
                                else -> Color(0xFF7DD3FC)
                            },
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (aiTakeoverActive) "AI Assistant Answering" else call.callerSource,
                            style = MaterialTheme.typography.labelMedium,
                            color = when {
                                aiTakeoverActive -> Color(0xFFF3E8FF)
                                call.isSpamWarning -> Color(0xFFFCA5A5)
                                else -> Color(0xFFBAE6FD)
                            },
                        )
                    }
                }

                if (!aiTakeoverActive) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = CircleShape,
                        color = if (call.isSpamWarning) {
                            Color(0xFF991B1B)
                        } else {
                            Color(0xFF1D4ED8).copy(alpha = 0.45f)
                        },
                        modifier = Modifier.size(84.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (call.isSpamWarning) Icons.Filled.Warning else Icons.Filled.Person,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(42.dp),
                            )
                        }
                    }
                }

                Text(
                    text = call.callerName,
                    style = if (aiTakeoverActive) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = com.example.domain.SpamAnalyzer.formatDisplayNumber(call.displayNumber),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color(0xFFCBD5E1),
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (aiTakeoverActive) Color(0xFFD8B4FE) else Color(0xFF93C5FD),
                )

                if (call.isRecording) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xFFDC2626).copy(alpha = 0.24f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FiberManualRecord,
                                contentDescription = "Recording active",
                                tint = Color(0xFFF87171),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "REC • ${formatCallTimer(recElapsedSec)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFFEE2E2),
                            )
                        }
                    }
                } else if (call.recordingPermissionNeeded && !aiTakeoverActive) {
                    TextButton(
                        onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Text(
                            text = "Tap to allow Mic for Call Recording",
                            color = Color(0xFFFDE68A),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            // Live AI Takeover panel during active call
            AnimatedVisibility(visible = aiTakeoverActive && call.state != Call.STATE_RINGING) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF1E1B3A).copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, Color(0xFFA855F7).copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = Color(0xFFD8B4FE),
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "${aiVoiceGender.assistantName} • ${aiPersona.label} • ${aiLanguage.nativeLabel}" +
                                        when {
                                            aiGenerating -> " (Thinking...)"
                                            isSynthesizing -> " (Preparing voice...)"
                                            isSpeaking -> " (Speaking)"
                                            else -> ""
                                        },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = {
                                    speaker.stop()
                                    aiTakeoverActive = false
                                    persistAiSummaryIfNeeded("User Took Over")
                                },
                                modifier = Modifier.testTag("incall_ai_take_over_button"),
                            ) {
                                Text("Take Over", color = Color(0xFF7DD3FC), fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // Quick live Voice, Persona & Language switch chips
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AiVoiceGender.entries.forEach { g ->
                                FilterChip(
                                    selected = aiVoiceGender == g,
                                    onClick = { aiVoiceGender = g },
                                    label = { Text(g.label, style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF7C3AED),
                                        selectedLabelColor = Color.White,
                                        labelColor = Color(0xFFCBD5E1),
                                    ),
                                )
                            }
                            AiAssistantPersona.entries.forEach { p ->
                                FilterChip(
                                    selected = aiPersona == p,
                                    onClick = { aiPersona = p },
                                    label = { Text(p.label, style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF2563EB),
                                        selectedLabelColor = Color.White,
                                        labelColor = Color(0xFFCBD5E1),
                                    ),
                                )
                            }
                            AiVoiceLanguage.entries.forEach { lang ->
                                FilterChip(
                                    selected = aiLanguage == lang,
                                    onClick = { aiLanguage = lang },
                                    label = { Text(lang.nativeLabel, style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF0D9488),
                                        selectedLabelColor = Color.White,
                                        labelColor = Color(0xFFCBD5E1),
                                    ),
                                    modifier = Modifier.testTag("incall_ai_lang_${lang.id}"),
                                )
                            }
                        }

                        // Live transcript
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp, max = 148.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            aiTurns.forEach { turn ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (turn.isAssistant) {
                                        Color(0xFF6D28D9).copy(alpha = 0.35f)
                                    } else {
                                        Color.White.copy(alpha = 0.1f)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "${if (turn.isAssistant) aiVoiceGender.assistantName else "Caller"}: ${turn.text}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    )
                                }
                            }
                            if (aiStreamingText.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF6D28D9).copy(alpha = 0.25f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "${aiVoiceGender.assistantName}: $aiStreamingText",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFE9D5FF),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    )
                                }
                            } else if (aiGenerating) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(4.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = Color(0xFFD8B4FE),
                                    )
                                    Text(
                                        text = "Generating spoken response...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFE9D5FF),
                                    )
                                }
                            }
                            if (!aiError.isNullOrBlank()) {
                                Text(
                                    text = aiError.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFCA5A5),
                                )
                            }
                        }

                        // Caller speech capture or quick text relay
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilledIconButton(
                                onClick = {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(
                                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                                        )
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, aiLanguage.bcp47Tag)
                                        putExtra(
                                            RecognizerIntent.EXTRA_PROMPT,
                                            "Listening to caller (${aiLanguage.label})...",
                                        )
                                    }
                                    runCatching { voiceInputLauncher.launch(intent) }.onFailure {
                                        aiError = "Voice input unavailable; type what the caller says."
                                    }
                                },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = Color(0xFF7C3AED),
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("incall_ai_mic_button"),
                            ) {
                                Icon(Icons.Filled.Mic, contentDescription = "Capture caller speech")
                            }
                            OutlinedTextField(
                                value = callerInput,
                                onValueChange = { callerInput = it },
                                placeholder = { Text("What did caller say?", color = Color(0xFF94A3B8)) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedBorderColor = Color(0xFFA855F7),
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.28f),
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("incall_ai_caller_input"),
                            )
                            FilledIconButton(
                                onClick = { sendCallerTurn(callerInput) },
                                enabled = callerInput.isNotBlank() && !aiGenerating,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = Color(0xFF2563EB),
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("incall_ai_send_button"),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Reply with AI")
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showKeypad && !aiTakeoverActive && call.state != Call.STATE_RINGING) {
                InCallDtmfPad(
                    onPressDigit = { digit ->
                        CallManager.playDtmf(digit)
                    },
                    onRelease = { CallManager.stopDtmf() },
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) {
                if (call.state == Call.STATE_RINGING) {
                    // Prominent "Let AI Answer" button for incoming calls
                    Button(
                        onClick = {
                            aiTakeoverActive = true
                            showKeypad = false
                            CallManager.answer()
                            CallManager.setSpeakerEnabled(true)
                            startAiGreeting()
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF7C3AED),
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("incall_let_ai_answer_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Let AI Answer (${aiVoiceGender.assistantName} • ${aiPersona.label} • ${aiLanguage.nativeLabel})",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    TextButton(
                        onClick = {
                            if (!call.isRecording && !CallRecorderManager.hasRecordAudioPermission(context)) {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                CallManager.toggleRecording(context)
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("incall_ringing_record_toggle"),
                    ) {
                        Icon(
                            imageVector = if (call.isRecording) Icons.Filled.StopCircle else Icons.Filled.FiberManualRecord,
                            contentDescription = null,
                            tint = if (call.isRecording) Color(0xFFFCA5A5) else Color(0xFF94A3B8),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = if (call.isRecording) "Recording ON • Stop Recording" else "Recording OFF • Start Recording",
                            color = Color(0xFFE2E8F0),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            FilledIconButton(
                                onClick = { CallManager.reject() },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = Color(0xFFDC2626),
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .size(72.dp)
                                    .testTag("incall_decline_button"),
                            ) {
                                Icon(Icons.Filled.CallEnd, contentDescription = "Decline call", modifier = Modifier.size(32.dp))
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Decline", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            FilledIconButton(
                                onClick = { CallManager.answer() },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = Color(0xFF16A34A),
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .size(72.dp)
                                    .testTag("incall_answer_button"),
                            ) {
                                Icon(Icons.Filled.Call, contentDescription = "Answer call", modifier = Modifier.size(32.dp))
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Answer", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CallControlTile(
                            icon = if (call.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                            label = if (call.isMuted) "Unmute" else "Mute",
                            active = call.isMuted,
                            onClick = { CallManager.toggleMute() },
                            modifier = Modifier.weight(1f),
                        )
                        CallControlTile(
                            icon = Icons.Filled.AutoAwesome,
                            label = "AI Agent",
                            active = aiTakeoverActive,
                            onClick = {
                                if (aiTakeoverActive) {
                                    speaker.stop()
                                    aiTakeoverActive = false
                                    persistAiSummaryIfNeeded("User Took Over")
                                } else {
                                    aiTakeoverActive = true
                                    showKeypad = false
                                    CallManager.setSpeakerEnabled(true)
                                    if (aiTurns.isEmpty()) {
                                        startAiGreeting()
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("incall_ai_agent_toggle"),
                        )
                        CallControlTile(
                            icon = Icons.AutoMirrored.Filled.VolumeUp,
                            label = "Speaker",
                            active = call.isSpeakerOn,
                            onClick = { CallManager.toggleSpeaker() },
                            modifier = Modifier.weight(1f),
                        )
                        CallControlTile(
                            icon = Icons.Filled.Dialpad,
                            label = "Keypad",
                            active = showKeypad,
                            onClick = {
                                showKeypad = !showKeypad
                                if (showKeypad) aiTakeoverActive = false
                            },
                            modifier = Modifier.weight(1f),
                        )
                        CallControlTile(
                            icon = if (call.isRecording) Icons.Filled.StopCircle else Icons.Filled.FiberManualRecord,
                            label = if (call.isRecording) "Stop Rec" else "Record",
                            active = call.isRecording,
                            onClick = {
                                if (!call.isRecording && !CallRecorderManager.hasRecordAudioPermission(context)) {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else {
                                    CallManager.toggleRecording(context)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (call.canHold && !aiTakeoverActive) {
                            CallControlTile(
                                icon = if (call.state == Call.STATE_HOLDING) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                label = if (call.state == Call.STATE_HOLDING) "Resume" else "Hold",
                                active = call.state == Call.STATE_HOLDING,
                                onClick = { CallManager.toggleHold() },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    FilledIconButton(
                        onClick = {
                            speaker.stop()
                            persistAiSummaryIfNeeded("AI Handled Call")
                            CallManager.disconnect()
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color(0xFFDC2626),
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .size(72.dp)
                            .testTag("incall_end_button"),
                    ) {
                        Icon(Icons.Filled.CallEnd, contentDescription = "End call", modifier = Modifier.size(32.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun CallControlTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FilledIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (active) Color.White else Color.White.copy(alpha = 0.14f),
                contentColor = if (active) Color(0xFF0F172A) else Color.White,
            ),
            modifier = Modifier.size(52.dp),
        ) {
            Icon(icon, contentDescription = label)
        }
        Text(
            text = label,
            color = Color(0xFFE2E8F0),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InCallDtmfPad(
    onPressDigit: (Char) -> Unit,
    onRelease: () -> Unit,
) {
    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9'),
        listOf('*', '0', '#'),
    )
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.White.copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    row.forEach { digit ->
                        TextButton(
                            onClick = {
                                onPressDigit(digit)
                                onRelease()
                            },
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Text(
                                text = digit.toString(),
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatCallTimer(totalSeconds: Long): String {
    val mins = totalSeconds / 60L
    val secs = totalSeconds % 60L
    return "%02d:%02d".format(mins, secs)
}
