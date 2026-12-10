package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.LocalAiCallSessionEntity
import com.example.data.model.UserProfile
import com.example.service.AiAssistantPersona
import com.example.service.AiCallAssistantEngine
import com.example.service.AiCallTurn
import com.example.service.AiVoiceGender
import com.example.service.AiVoiceLanguage
import com.example.service.AiVoiceSpeaker
import com.example.ui.UiState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAssistantScreen(
    profileState: UiState<UserProfile?>,
    aiSessions: List<LocalAiCallSessionEntity>,
    onUpdateAiSettings: (
        enabled: Boolean,
        voiceGender: String,
        persona: String,
        language: String,
        autoAnswerUnknown: Boolean,
        autoAnswerSpam: Boolean,
    ) -> Unit,
    onSaveAiSession: (
        callerName: String,
        callerNumber: String,
        voiceGender: String,
        persona: String,
        summary: String,
        transcript: String,
        outcome: String,
    ) -> Unit,
    onDeleteAiSession: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile = (profileState as? UiState.Success)?.data
    val ownerName = profile?.displayName?.ifBlank { "the owner" } ?: "the owner"

    val isEnabled = profile?.aiAssistantEnabled ?: false
    val selectedGender = AiVoiceGender.fromId(profile?.aiVoiceGender)
    val selectedPersona = AiAssistantPersona.fromId(profile?.aiPersona)
    val selectedLanguage = AiVoiceLanguage.fromId(profile?.aiLanguage)
    val autoAnswerUnknown = profile?.aiAutoAnswerUnknown ?: false
    val autoAnswerSpam = profile?.aiAutoAnswerSpam ?: true

    val speaker = remember(context) { AiVoiceSpeaker(context) }
    val isSynthesizing by speaker.isSynthesizing.collectAsStateWithLifecycle()
    val isSpeaking by speaker.isSpeaking.collectAsStateWithLifecycle()

    DisposableEffect(speaker) {
        onDispose { speaker.shutdown() }
    }

    var isTestingVoice by remember { mutableStateOf(false) }
    var voicePreviewText by remember { mutableStateOf<String?>(null) }
    var aiError by remember { mutableStateOf<String?>(null) }

    var callerNameInput by remember { mutableStateOf("") }
    var callerNumberInput by remember { mutableStateOf("+91 98200 12345") }
    var callerReplyInput by remember { mutableStateOf("") }
    var isSessionActive by remember { mutableStateOf(false) }
    var isAiThinking by remember { mutableStateOf(false) }
    var streamingLine by remember { mutableStateOf("") }
    val turns = remember { mutableStateListOf<AiCallTurn>() }

    fun pushSettings(
        enabled: Boolean = isEnabled,
        gender: AiVoiceGender = selectedGender,
        persona: AiAssistantPersona = selectedPersona,
        language: AiVoiceLanguage = selectedLanguage,
        unknown: Boolean = autoAnswerUnknown,
        spam: Boolean = autoAnswerSpam,
    ) {
        onUpdateAiSettings(enabled, gender.id, persona.id, language.id, unknown, spam)
    }

    fun sendCallerSpeech(spoken: String) {
        val clean = spoken.trim()
        if (clean.isEmpty() || isAiThinking) return
        callerReplyInput = ""
        aiError = null
        turns.add(AiCallTurn(isAssistant = false, text = clean))
        isAiThinking = true
        streamingLine = ""
        scope.launch {
            try {
                val reply = AiCallAssistantEngine.generateCallerReply(
                    ownerName = ownerName,
                    callerName = callerNameInput.ifBlank { "Unknown Caller" },
                    callerNumber = callerNumberInput,
                    isSuspectedSpam = callerNumberInput.contains("800") || callerNumberInput.contains("140"),
                    gender = selectedGender,
                    persona = selectedPersona,
                    language = selectedLanguage,
                    history = turns.toList(),
                    latestCallerMessage = clean,
                    onPartial = { partial -> streamingLine = partial },
                )
                streamingLine = ""
                turns.add(AiCallTurn(isAssistant = true, text = reply))
                speaker.speak(reply, selectedGender, selectedPersona, selectedLanguage)
            } catch (e: Exception) {
                streamingLine = ""
                aiError = e.localizedMessage ?: "AI Assistant could not respond. Check connection and try again."
            } finally {
                isAiThinking = false
            }
        }
    }

    val voiceInputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val heard = matches?.firstOrNull()?.trim().orEmpty()
            if (heard.isNotEmpty()) {
                sendCallerSpeech(heard)
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = "AI Call Assistant",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "AI Call Assistant",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${selectedGender.assistantName} (${selectedGender.label}) • ${selectedPersona.label} • ${selectedLanguage.nativeLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Switch(
                            checked = isEnabled,
                            onCheckedChange = { pushSettings(enabled = it) },
                            modifier = Modifier.testTag("ai_master_enable_switch"),
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Offer AI on Unknown Callers", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Highlight Let AI Answer when unknown numbers ring.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = autoAnswerUnknown,
                            onCheckedChange = { pushSettings(unknown = it) },
                            modifier = Modifier.testTag("ai_auto_unknown_switch"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Handle Suspected Spam Calls", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Let your AI agent grill telemarketers and scam callers for you.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = autoAnswerSpam,
                            onCheckedChange = { pushSettings(spam = it) },
                            modifier = Modifier.testTag("ai_auto_spam_switch"),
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
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Voice Selection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AiVoiceGender.entries.forEach { gender ->
                            val active = selectedGender == gender
                            Surface(
                                onClick = { pushSettings(gender = gender) },
                                shape = RoundedCornerShape(16.dp),
                                color = if (active) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                },
                                border = BorderStroke(
                                    width = if (active) 2.dp else 1.dp,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("ai_voice_${gender.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = if (gender == AiVoiceGender.MALE) Icons.Filled.Person else Icons.Filled.Face,
                                        contentDescription = null,
                                        tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Column {
                                        Text(
                                            text = gender.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = gender.assistantName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text("Voice Language", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AiVoiceLanguage.entries.forEach { lang ->
                            val active = selectedLanguage == lang
                            Surface(
                                onClick = { pushSettings(language = lang) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (active) {
                                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                },
                                border = BorderStroke(
                                    width = if (active) 2.dp else 1.dp,
                                    color = if (active) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("ai_language_${lang.id}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = lang.nativeLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (active) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (lang.nativeLabel != lang.label) {
                                        Text(
                                            text = lang.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text("Personality Style", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AiAssistantPersona.entries.forEach { persona ->
                            val active = selectedPersona == persona
                            Surface(
                                onClick = { pushSettings(persona = persona) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (active) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                },
                                border = BorderStroke(
                                    width = if (active) 2.dp else 1.dp,
                                    color = if (active) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_persona_${persona.id}"),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = persona.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = persona.tagline,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (active) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = MaterialTheme.colorScheme.secondary,
                                        ) {
                                            Text(
                                                text = "Active",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondary,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                aiError = null
                                isTestingVoice = true
                                voicePreviewText = ""
                                scope.launch {
                                    try {
                                        val sample = AiCallAssistantEngine.generateVoiceSample(
                                            ownerName = ownerName,
                                            gender = selectedGender,
                                            persona = selectedPersona,
                                            language = selectedLanguage,
                                            onPartial = { voicePreviewText = it },
                                        )
                                        voicePreviewText = sample
                                        speaker.speak(sample, selectedGender, selectedPersona, selectedLanguage)
                                    } catch (e: Exception) {
                                        aiError = e.localizedMessage ?: "Could not generate voice preview."
                                    } finally {
                                        isTestingVoice = false
                                    }
                                }
                            },
                            enabled = !isTestingVoice && !isSynthesizing,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("ai_test_voice_button"),
                        ) {
                            if (isTestingVoice || isSynthesizing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(if (isSynthesizing) "Preparing voice..." else "Generating...")
                            } else {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Test ${selectedGender.label} • ${selectedLanguage.nativeLabel}")
                            }
                        }
                        if (isSpeaking || isSynthesizing) {
                            OutlinedButton(
                                onClick = { speaker.stop() },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.height(48.dp),
                            ) {
                                Icon(Icons.Filled.StopCircle, contentDescription = "Stop speaking")
                            }
                        }
                    }

                    if (!voicePreviewText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "\"$voicePreviewText\"",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
            }
        }

        if (aiError != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = aiError ?: "",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.PhoneInTalk, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Live AI Call Screening",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = "Test how ${selectedGender.assistantName} (${selectedPersona.label}) talks to a caller in real time—or tap Let AI Answer directly on any live incoming call.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (!isSessionActive) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = callerNameInput,
                                onValueChange = { callerNameInput = it.take(50) },
                                label = { Text("Caller Name") },
                                placeholder = { Text("Unknown") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = callerNumberInput,
                                onValueChange = { callerNumberInput = it.take(24) },
                                label = { Text("Number") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Button(
                            onClick = {
                                aiError = null
                                turns.clear()
                                isSessionActive = true
                                isAiThinking = true
                                streamingLine = ""
                                scope.launch {
                                    try {
                                        val greeting = AiCallAssistantEngine.generateCallGreeting(
                                            ownerName = ownerName,
                                            callerName = callerNameInput.ifBlank { "Unknown Caller" },
                                            callerNumber = callerNumberInput,
                                            isSuspectedSpam = callerNumberInput.contains("800") || callerNumberInput.contains("140"),
                                            gender = selectedGender,
                                            persona = selectedPersona,
                                            language = selectedLanguage,
                                            onPartial = { streamingLine = it },
                                        )
                                        streamingLine = ""
                                        turns.add(AiCallTurn(isAssistant = true, text = greeting))
                                        speaker.speak(greeting, selectedGender, selectedPersona, selectedLanguage)
                                    } catch (e: Exception) {
                                        streamingLine = ""
                                        aiError = e.localizedMessage ?: "Failed to start AI screening."
                                    } finally {
                                        isAiThinking = false
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("ai_start_screening_button"),
                        ) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Start AI Call Screening")
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            turns.forEach { turn ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (turn.isAssistant) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(
                                            text = if (turn.isAssistant) {
                                                "${selectedGender.assistantName} (${selectedPersona.label} AI)"
                                            } else {
                                                callerNameInput.ifBlank { "Caller" }
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(text = turn.text, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }

                            if (streamingLine.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = streamingLine,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            } else if (isAiThinking) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(
                                        text = "${selectedGender.assistantName} is responding...",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val quickPhrases = when (selectedLanguage) {
                                AiVoiceLanguage.HINDI -> listOf(
                                    "बाहर डिलीवरी लेकर आया हूँ",
                                    "आपके लिए स्पेशल लोन ऑफर है",
                                    "डॉक्टर के क्लिनिक से बोल रहा हूँ",
                                )
                                AiVoiceLanguage.MARATHI -> listOf(
                                    "बाहेर डिलिव्हरी घेऊन आलो आहे",
                                    "तुमच्यासाठी खास लोन ऑफर आहे",
                                    "डॉक्टरांच्या क्लिनिकमधून बोलतोय",
                                )
                                AiVoiceLanguage.ENGLISH -> listOf(
                                    "I have a delivery outside",
                                    "Special loan offer for you",
                                    "Calling from your doctor's office",
                                )
                            }
                            quickPhrases.forEach { sample ->
                                AssistChip(
                                    onClick = { sendCallerSpeech(sample) },
                                    label = { Text(sample, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = callerReplyInput,
                                onValueChange = { callerReplyInput = it },
                                placeholder = { Text("Type or speak as caller...") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("ai_caller_reply_input"),
                            )
                            FilledIconButton(
                                onClick = {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(
                                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                                        )
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, selectedLanguage.bcp47Tag)
                                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak caller message (${selectedLanguage.label})...")
                                    }
                                    runCatching { voiceInputLauncher.launch(intent) }
                                        .onFailure { aiError = "Voice input unavailable on this device." }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Icon(Icons.Filled.Mic, contentDescription = "Speak caller response")
                            }
                            FilledIconButton(
                                onClick = { sendCallerSpeech(callerReplyInput) },
                                enabled = callerReplyInput.isNotBlank() && !isAiThinking,
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send response")
                            }
                        }

                        Button(
                            onClick = {
                                speaker.stop()
                                val snapshot = turns.toList()
                                isSessionActive = false
                                if (snapshot.isNotEmpty()) {
                                    scope.launch {
                                        val summary = runCatching {
                                            AiCallAssistantEngine.generateCallSummary(
                                                callerName = callerNameInput.ifBlank { "Unknown Caller" },
                                                callerNumber = callerNumberInput,
                                                persona = selectedPersona,
                                                language = selectedLanguage,
                                                history = snapshot,
                                            )
                                        }.getOrElse {
                                            "Screened by ${selectedGender.assistantName} (${selectedPersona.label}, ${selectedLanguage.label}) across ${snapshot.size} turns."
                                        }
                                        val transcriptText = snapshot.joinToString("\n") { turn ->
                                            val label = if (turn.isAssistant) selectedGender.assistantName else "Caller"
                                            "$label: ${turn.text}"
                                        }
                                        onSaveAiSession(
                                            callerNameInput.ifBlank { "Unknown Caller" },
                                            callerNumberInput,
                                            selectedGender.id,
                                            selectedPersona.id,
                                            summary,
                                            transcriptText,
                                            "Screened (${selectedPersona.label})",
                                        )
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("ai_end_and_save_button"),
                        ) {
                            Icon(Icons.Filled.CallEnd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("End Call & Save AI Summary")
                        }
                    }
                }
            }
        }

        if (aiSessions.isNotEmpty()) {
            item {
                Text(
                    text = "AI-Handled Call Summaries",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            items(aiSessions, key = { it.id }) { session ->
                var expanded by remember(session.id) { mutableStateOf(false) }
                Card(
                    onClick = { expanded = !expanded },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = session.callerName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "${session.callerNumber} • ${session.voiceGender.replaceFirstChar { it.uppercase() }} / ${session.persona.replaceFirstChar { it.uppercase() }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            IconButton(
                                onClick = { onDeleteAiSession(session.id) },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = "Delete summary",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        Text(
                            text = session.summary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = formatSessionTime(session.createdAtMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (expanded && session.transcript.isNotBlank()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            Text(
                                text = session.transcript,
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

private fun formatSessionTime(millis: Long): String {
    val fmt = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
    return fmt.format(Date(millis))
}
