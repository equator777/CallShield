package com.example.service

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

enum class AiVoiceGender(
    val id: String,
    val label: String,
    val assistantName: String,
) {
    MALE("male", "Male", "Arjun"),
    FEMALE("female", "Female", "Maya");

    companion object {
        fun fromId(id: String?): AiVoiceGender =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: FEMALE
    }
}

enum class AiAssistantPersona(
    val id: String,
    val label: String,
    val tagline: String,
    val stylePrompt: String,
    val ttsToneCue: String,
) {
    CALM(
        id = "calm",
        label = "Calm",
        tagline = "Polite, composed, reassuring receptionist",
        stylePrompt = "Speak in a calm, polite, warm, reassuring tone. Ask clearly who is calling and why, and promise to pass along the message accurately.",
        ttsToneCue = "calm, warm, polite, composed",
    ),
    ROGUE(
        id = "rogue",
        label = "Rogue",
        tagline = "Witty, street-smart, sharp-tongued screener",
        stylePrompt = "Speak in a clever, street-smart, lightly sarcastic, mischievous rogue tone. Grill unknown callers with sharp wit, spot sales pitches immediately, and demand to know what they really want—while staying PG-13 and never using profanity or threats.",
        ttsToneCue = "witty, street-smart, confident, slightly sarcastic",
    ),
    ROWDY(
        id = "rowdy",
        label = "Rowdy",
        tagline = "Bold, loud-energy, tough no-nonsense bouncer",
        stylePrompt = "Speak with bold, punchy, street-tough rowdy bouncer energy—short, assertive, zero-patience for time-wasters or scammers. Tell callers to get straight to the point fast, while staying safe, non-abusive, and PG-13.",
        ttsToneCue = "bold, tough, punchy, assertive high-energy",
    );

    companion object {
        fun fromId(id: String?): AiAssistantPersona =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CALM
    }
}

enum class AiVoiceLanguage(
    val id: String,
    val label: String,
    val nativeLabel: String,
    val bcp47Tag: String,
    val isoCode: String,
    val promptInstruction: String,
) {
    ENGLISH(
        id = "english",
        label = "English",
        nativeLabel = "English",
        bcp47Tag = "en-IN",
        isoCode = "en",
        promptInstruction = "Respond strictly in natural, conversational English.",
    ),
    HINDI(
        id = "hindi",
        label = "Hindi",
        nativeLabel = "हिन्दी",
        bcp47Tag = "hi-IN",
        isoCode = "hi",
        promptInstruction = "Respond strictly in natural, everyday spoken Hindi written in Devanagari script (हिन्दी). Do NOT write in English.",
    ),
    MARATHI(
        id = "marathi",
        label = "Marathi",
        nativeLabel = "मराठी",
        bcp47Tag = "mr-IN",
        isoCode = "mr",
        promptInstruction = "Respond strictly in natural, everyday spoken Marathi written in Devanagari script (मराठी). Do NOT write in English or Hindi.",
    );

    companion object {
        fun fromId(id: String?): AiVoiceLanguage =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ENGLISH
    }
}

data class AiCallTurn(
    val isAssistant: Boolean,
    val text: String,
    val timestampMillis: Long = System.currentTimeMillis(),
)

data class SynthesizedAudio(
    val bytes: ByteArray,
    val mimeType: String,
)

object AiCallAssistantEngine {
    private const val TAG = "AiCallAssistant"
    private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
    private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
    private const val TTS_MODEL_NAME = "gemini-3.1-flash-tts-preview"
    private const val PRIMARY_TIMEOUT_MS = 25_000L
    private const val FALLBACK_TIMEOUT_MS = 35_000L
    private const val TTS_TIMEOUT_MS = 18_000L

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = PRIMARY_MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.75f
                maxOutputTokens = 260
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            },
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = FALLBACK_MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.75f
                maxOutputTokens = 260
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            },
        )
    }

    fun geminiVoiceName(gender: AiVoiceGender, persona: AiAssistantPersona): String =
        when (gender) {
            AiVoiceGender.MALE -> when (persona) {
                AiAssistantPersona.CALM -> "Charon"
                AiAssistantPersona.ROGUE -> "Puck"
                AiAssistantPersona.ROWDY -> "Fenrir"
            }
            AiVoiceGender.FEMALE -> when (persona) {
                AiAssistantPersona.CALM -> "Aoede"
                AiAssistantPersona.ROGUE -> "Zephyr"
                AiAssistantPersona.ROWDY -> "Kore"
            }
        }

    @OptIn(PublicPreviewAPI::class)
    suspend fun synthesizeSpeech(
        text: String,
        gender: AiVoiceGender,
        persona: AiAssistantPersona,
        language: AiVoiceLanguage,
    ): SynthesizedAudio {
        val clean = cleanSpokenText(text)
        require(clean.isNotEmpty()) { "Nothing to speak." }
        val voiceName = geminiVoiceName(gender, persona)
        val ttsModel = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = TTS_MODEL_NAME,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(
                    voice = Voice(voiceName),
                    languageCode = language.bcp47Tag,
                )
            },
        )
        val prompt = "Speak the following ${language.label} phone dialogue in a ${persona.ttsToneCue} ${gender.label.lowercase()} voice, reading only the dialogue naturally:\n$clean"
        return withTimeout(TTS_TIMEOUT_MS) {
            val response = ttsModel.generateContent(prompt)
            val audioParts = response.candidates
                .firstOrNull()
                ?.content
                ?.parts
                ?.filterIsInstance<InlineDataPart>()
                .orEmpty()
                .filter { it.inlineData.isNotEmpty() }

            if (audioParts.isEmpty()) {
                throw IllegalStateException("TTS model returned no audio data.")
            }
            val mimeType = audioParts.first().mimeType
            val combined = if (audioParts.size == 1) {
                audioParts.first().inlineData
            } else {
                val total = audioParts.sumOf { it.inlineData.size }
                ByteArray(total).also { out ->
                    var offset = 0
                    for (part in audioParts) {
                        System.arraycopy(part.inlineData, 0, out, offset, part.inlineData.size)
                        offset += part.inlineData.size
                    }
                }
            }
            SynthesizedAudio(bytes = combined, mimeType = mimeType)
        }
    }

    suspend fun generateVoiceSample(
        ownerName: String,
        gender: AiVoiceGender,
        persona: AiAssistantPersona,
        language: AiVoiceLanguage = AiVoiceLanguage.ENGLISH,
        onPartial: (String) -> Unit = {},
    ): String {
        val safeOwner = ownerName.trim().ifBlank { "the owner" }
        val grammarGender = if (gender == AiVoiceGender.MALE) {
            "Use strictly masculine self-reference verb forms (male speaker)."
        } else {
            "Use strictly feminine self-reference verb forms (female speaker)."
        }
        val prompt = buildString {
            appendLine("You are ${gender.assistantName}, a ${gender.label} AI phone assistant answering a live incoming call on behalf of $safeOwner.")
            appendLine("Language: ${language.label} (${language.nativeLabel}) — ${language.promptInstruction}")
            appendLine("Speaker gender: ${gender.label}. $grammarGender")
            appendLine("Personality: ${persona.label} — ${persona.stylePrompt}")
            appendLine("Generate a short 1-to-2 sentence spoken greeting answering an incoming call right now.")
            appendLine("Rules: Speak directly to the caller as natural spoken dialogue only. No quotation marks, no stage directions, no emojis, under 35 words.")
        }
        return streamWithFailover(prompt, onPartial)
    }

    suspend fun generateCallGreeting(
        ownerName: String,
        callerName: String,
        callerNumber: String,
        isSuspectedSpam: Boolean,
        gender: AiVoiceGender,
        persona: AiAssistantPersona,
        language: AiVoiceLanguage = AiVoiceLanguage.ENGLISH,
        onPartial: (String) -> Unit = {},
    ): String {
        val safeOwner = ownerName.trim().ifBlank { "my boss" }
        val callerLabel = callerName.trim().ifBlank { callerNumber.ifBlank { "an unknown caller" } }
        val spamNote = if (isSuspectedSpam) {
            "Warning: This number is flagged as suspected spam/telemarketing. Be extra guarded and do not share personal details."
        } else {
            "Caller is currently ringing in. Screen them and ask their name and purpose."
        }
        val grammarGender = if (gender == AiVoiceGender.MALE) {
            "Use strictly masculine self-reference verb forms (male speaker)."
        } else {
            "Use strictly feminine self-reference verb forms (female speaker)."
        }
        val prompt = buildString {
            appendLine("You are ${gender.assistantName}, a ${gender.label} AI phone call assistant answering a live call for $safeOwner.")
            appendLine("Language: ${language.label} (${language.nativeLabel}) — ${language.promptInstruction}")
            appendLine("Speaker gender: ${gender.label}. $grammarGender")
            appendLine("Personality: ${persona.label} — ${persona.stylePrompt}")
            appendLine("Incoming caller info: $callerLabel ($callerNumber). $spamNote")
            appendLine("Respond with your opening 1-to-2 sentence spoken line to pick up the call.")
            appendLine("Rules: Plain spoken words only. No emojis, no asterisks, no quotation marks, under 35 words.")
        }
        return streamWithFailover(prompt, onPartial)
    }

    suspend fun generateCallerReply(
        ownerName: String,
        callerName: String,
        callerNumber: String,
        isSuspectedSpam: Boolean,
        gender: AiVoiceGender,
        persona: AiAssistantPersona,
        language: AiVoiceLanguage = AiVoiceLanguage.ENGLISH,
        history: List<AiCallTurn>,
        latestCallerMessage: String,
        onPartial: (String) -> Unit = {},
    ): String {
        val safeOwner = ownerName.trim().ifBlank { "the user" }
        val transcript = history.takeLast(8).joinToString("\n") { turn ->
            val role = if (turn.isAssistant) "${gender.assistantName} (AI)" else "Caller"
            "$role: ${turn.text}"
        }
        val grammarGender = if (gender == AiVoiceGender.MALE) {
            "Use strictly masculine self-reference verb forms (male speaker)."
        } else {
            "Use strictly feminine self-reference verb forms (female speaker)."
        }
        val prompt = buildString {
            appendLine("You are ${gender.assistantName}, a ${gender.label} AI phone assistant currently handling a live call for $safeOwner.")
            appendLine("Language: ${language.label} (${language.nativeLabel}) — ${language.promptInstruction}")
            appendLine("Speaker gender: ${gender.label}. $grammarGender")
            appendLine("Personality: ${persona.label} — ${persona.stylePrompt}")
            appendLine("Caller info: ${callerName.ifBlank { "Unknown" }} (${callerNumber.ifBlank { "Hidden" }}), suspectedSpam=$isSuspectedSpam.")
            appendLine("Never reveal $safeOwner's private info, OTPs, bank info, or address.")
            if (transcript.isNotBlank()) {
                appendLine("Conversation so far:")
                appendLine(transcript)
            }
            appendLine("Caller just said: $latestCallerMessage")
            appendLine("Reply naturally in 1 to 2 spoken sentences in ${language.label} using your ${persona.label} voice. Either ask a quick follow-up question, take a message for $safeOwner, or politely/firmly end the call if it is spam.")
            appendLine("Rules: Plain spoken dialogue only. No stage directions, no markdown, no emojis, under 40 words.")
        }
        return streamWithFailover(prompt, onPartial)
    }

    suspend fun generateCallSummary(
        callerName: String,
        callerNumber: String,
        persona: AiAssistantPersona,
        language: AiVoiceLanguage = AiVoiceLanguage.ENGLISH,
        history: List<AiCallTurn>,
    ): String {
        val transcript = history.joinToString("\n") { turn ->
            val role = if (turn.isAssistant) "AI (${persona.label})" else "Caller"
            "$role: ${turn.text}"
        }
        val prompt = buildString {
            appendLine("Summarize this screened phone call in 1-2 short, clear sentences for the phone owner.")
            appendLine("Language: ${language.label} (${language.nativeLabel}) — ${language.promptInstruction}")
            appendLine("Include who called, what they wanted, and whether it looks safe or spam.")
            appendLine("Caller: ${callerName.ifBlank { "Unknown" }} ($callerNumber)")
            appendLine("Transcript:\n$transcript")
            appendLine("Rules: Plain text only, no bullet points, no markdown, max 45 words.")
        }
        return streamWithFailover(prompt)
    }

    private suspend fun streamWithFailover(
        prompt: String,
        onPartial: (String) -> Unit = {},
    ): String {
        return try {
            withTimeout(PRIMARY_TIMEOUT_MS) {
                collectStream(primaryModel, prompt, onPartial)
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                Log.w(TAG, "Primary model timed out; failing over to $FALLBACK_MODEL_NAME")
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    collectStream(fallbackModel, prompt, onPartial)
                }
            } else {
                throw e
            }
        } catch (e: Exception) {
            if (isTransientFailoverError(e)) {
                Log.w(TAG, "Primary model transient error (${e.javaClass.simpleName}); failing over to $FALLBACK_MODEL_NAME")
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    collectStream(fallbackModel, prompt, onPartial)
                }
            } else {
                throw e
            }
        }
    }

    private suspend fun collectStream(
        model: GenerativeModel,
        prompt: String,
        onPartial: (String) -> Unit,
    ): String {
        val builder = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
            val piece = chunk.text
            if (!piece.isNullOrEmpty()) {
                builder.append(piece)
                onPartial(cleanSpokenText(builder.toString()))
            }
        }
        val finalClean = cleanSpokenText(builder.toString())
        if (finalClean.isBlank()) {
            throw IllegalStateException("AI Assistant returned an empty response. Please try again.")
        }
        return finalClean
    }

    private fun cleanSpokenText(raw: String): String =
        raw.replace("**", "")
            .replace("*", "")
            .replace("\"", "")
            .replace("\n", " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun isTransientFailoverError(error: Throwable): Boolean {
        if (error is RequestTimeoutException || error is QuotaExceededException) return true
        if (error is ServerException) {
            val msg = error.message.orEmpty()
            if (msg.contains("429") || msg.contains("503") || msg.contains("504") ||
                msg.contains("overloaded", ignoreCase = true) ||
                msg.contains("unavailable", ignoreCase = true)
            ) {
                return true
            }
        }
        val message = error.message.orEmpty()
        return message.contains("503") || message.contains("504") || message.contains("429") ||
            message.contains("UNAVAILABLE", ignoreCase = true)
    }
}
