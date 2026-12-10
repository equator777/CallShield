package com.example.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

class AiVoiceSpeaker(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _isSynthesizing = MutableStateFlow(false)
    val isSynthesizing: StateFlow<Boolean> = _isSynthesizing.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private var tts: TextToSpeech? = null
    private var activeJob: Job? = null
    @Volatile private var activeAudioTrack: AudioTrack? = null
    @Volatile private var activeMediaPlayer: MediaPlayer? = null

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("en", "IN")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        _isSpeaking.value = false
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _isSpeaking.value = false
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        _isSpeaking.value = false
                    }
                })
                _isReady.value = true
            }
        }
    }

    fun speak(
        text: String,
        gender: AiVoiceGender,
        persona: AiAssistantPersona,
        language: AiVoiceLanguage = AiVoiceLanguage.ENGLISH,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        stop()
        activeJob = scope.launch {
            _isSynthesizing.value = true
            val neuralAudio = try {
                AiCallAssistantEngine.synthesizeSpeech(
                    text = clean,
                    gender = gender,
                    persona = persona,
                    language = language,
                )
            } catch (e: CancellationException) {
                _isSynthesizing.value = false
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Gemini neural TTS unavailable, falling back to device TTS: ${e.localizedMessage}")
                null
            } finally {
                _isSynthesizing.value = false
            }

            if (!isActive) return@launch

            if (neuralAudio != null && neuralAudio.bytes.isNotEmpty()) {
                val played = runCatching { playNeuralAudio(neuralAudio) }.getOrDefault(false)
                if (played) return@launch
            }

            if (isActive) {
                withContext(Dispatchers.Main) {
                    speakWithDeviceTts(clean, gender, persona, language)
                }
            }
        }
    }

    private suspend fun playNeuralAudio(audio: SynthesizedAudio): Boolean {
        val mime = audio.mimeType.lowercase(Locale.US)
        return if (mime.contains("l16") || mime.contains("pcm")) {
            playRawPcm(audio.bytes, parseSampleRate(mime))
        } else {
            playEncodedAudio(audio.bytes, mime)
        }
    }

    private fun parseSampleRate(mimeType: String): Int {
        val match = Regex("rate=(\\d+)").find(mimeType)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8_000, 48_000) ?: 24_000
    }

    private suspend fun playRawPcm(pcmBytes: ByteArray, sampleRate: Int): Boolean =
        withContext(Dispatchers.IO) {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val bufferSize = maxOf(minBuf, 4096)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            activeAudioTrack = track
            try {
                _isSpeaking.value = true
                track.play()
                var offset = 0
                val chunkSize = 4096
                while (offset < pcmBytes.size && isActive) {
                    val toWrite = minOf(chunkSize, pcmBytes.size - offset)
                    val written = track.write(pcmBytes, offset, toWrite)
                    if (written <= 0) break
                    offset += written
                }
                if (isActive) {
                    runCatching { track.stop() }
                }
                true
            } catch (e: CancellationException) {
                runCatching { track.pause(); track.flush(); track.stop() }
                throw e
            } finally {
                _isSpeaking.value = false
                if (activeAudioTrack === track) {
                    activeAudioTrack = null
                }
                runCatching { track.release() }
            }
        }

    private suspend fun playEncodedAudio(bytes: ByteArray, mimeType: String): Boolean {
        val ext = when {
            mimeType.contains("wav") -> "wav"
            mimeType.contains("ogg") -> "ogg"
            else -> "mp3"
        }
        val tempFile = File(appContext.cacheDir, "ai_tts_${UUID.randomUUID()}.$ext")
        return try {
            tempFile.writeBytes(bytes)
            suspendCancellableCoroutine { cont ->
                val player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(tempFile.absolutePath)
                    setOnCompletionListener {
                        _isSpeaking.value = false
                        if (cont.isActive) cont.resume(true)
                    }
                    setOnErrorListener { _, _, _ ->
                        _isSpeaking.value = false
                        if (cont.isActive) cont.resume(false)
                        true
                    }
                }
                activeMediaPlayer = player
                cont.invokeOnCancellation {
                    runCatching {
                        if (player.isPlaying) player.stop()
                        player.release()
                    }
                    if (activeMediaPlayer === player) activeMediaPlayer = null
                    _isSpeaking.value = false
                }
                player.prepare()
                _isSpeaking.value = true
                player.start()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Encoded audio playback failed", e)
            false
        } finally {
            activeMediaPlayer?.let { p ->
                runCatching { p.release() }
                activeMediaPlayer = null
            }
            _isSpeaking.value = false
            runCatching { tempFile.delete() }
        }
    }

    private fun speakWithDeviceTts(
        text: String,
        gender: AiVoiceGender,
        persona: AiAssistantPersona,
        language: AiVoiceLanguage,
    ) {
        val engine = tts ?: return
        if (!_isReady.value) return

        val (chosenVoice, matchedGender) = pickMatchingVoice(engine, gender, language)
        if (chosenVoice != null) {
            runCatching { engine.voice = chosenVoice }
        } else {
            val targetLocale = when (language) {
                AiVoiceLanguage.HINDI -> Locale("hi", "IN")
                AiVoiceLanguage.MARATHI -> Locale("mr", "IN")
                AiVoiceLanguage.ENGLISH -> Locale("en", "IN")
            }
            val result = runCatching { engine.setLanguage(targetLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                runCatching { engine.language = Locale.US }
            }
        }

        // If device has a real male voice pack, use natural baritone pitch;
        // if device only has a female voice for Hindi/Marathi, shift pitch deeper so it sounds unmistakably masculine.
        val basePitch = when {
            gender == AiVoiceGender.MALE && matchedGender -> 0.84f
            gender == AiVoiceGender.MALE -> 0.58f
            matchedGender -> 1.06f
            else -> 1.18f
        }
        val personaPitchOffset = when (persona) {
            AiAssistantPersona.CALM -> 0.0f
            AiAssistantPersona.ROGUE -> 0.04f
            AiAssistantPersona.ROWDY -> -0.05f
        }
        val speechRate = when (persona) {
            AiAssistantPersona.CALM -> 0.95f
            AiAssistantPersona.ROGUE -> 1.06f
            AiAssistantPersona.ROWDY -> 1.14f
        }

        engine.setPitch((basePitch + personaPitchOffset).coerceIn(0.50f, 1.45f))
        engine.setSpeechRate(speechRate)

        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, UUID.randomUUID().toString())
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        activeAudioTrack?.let { track ->
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
            activeAudioTrack = null
        }
        activeMediaPlayer?.let { player ->
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
            activeMediaPlayer = null
        }
        runCatching { tts?.stop() }
        _isSynthesizing.value = false
        _isSpeaking.value = false
    }

    fun shutdown() {
        stop()
        scope.cancel()
        runCatching { tts?.shutdown() }
        tts = null
        _isReady.value = false
    }

    private fun pickMatchingVoice(
        engine: TextToSpeech,
        gender: AiVoiceGender,
        language: AiVoiceLanguage,
    ): Pair<Voice?, Boolean> {
        val voices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        if (voices.isEmpty()) return null to false

        val langVoices = voices.filter { voice ->
            voice.locale?.language.equals(language.isoCode, ignoreCase = true)
        }
        val offlinePreferred = langVoices.filter { !it.isNetworkConnectionRequired }.ifEmpty { langVoices }
        if (offlinePreferred.isEmpty()) return null to false

        // Accurate Google Speech Services male/female voice identifiers for en-US, en-IN, en-GB, hi-IN, mr-IN
        val maleVoiceTokens = listOf(
            "male", "-m-", "_m_",
            "x-iom", "x-iol", "x-tpd", "x-gbd", "x-rjs",
            "x-end", "x-ene", "x-enc",
            "x-hid", "x-hif",
            "x-mrb", "x-mrc",
            "male_1", "male_2",
        )
        val femaleVoiceTokens = listOf(
            "female", "-f-", "_f_",
            "x-sfg", "x-iob", "x-iog", "x-tpc", "x-tpf", "x-sfb", "x-gba", "x-gbb",
            "x-ahp", "x-ena", "x-enb",
            "x-hia", "x-hic", "x-hie",
            "x-mra",
            "female_1", "female_2",
        )

        val matched = offlinePreferred.firstOrNull { voice ->
            val name = voice.name.lowercase(Locale.US)
            val features = voice.features?.joinToString(" ")?.lowercase(Locale.US).orEmpty()
            val combined = "$name $features"
            if (gender == AiVoiceGender.MALE) {
                val isExplicitlyFemale = combined.contains("female") || femaleVoiceTokens.any { name.contains(it) }
                val isMale = (combined.contains("male") && !combined.contains("female")) ||
                    maleVoiceTokens.any { name.contains(it) }
                isMale && !isExplicitlyFemale
            } else {
                combined.contains("female") || femaleVoiceTokens.any { name.contains(it) }
            }
        }
        if (matched != null) return matched to true

        // Prefer Indian English / Hindi / Marathi regional locale if available
        val regionFallback = offlinePreferred.firstOrNull {
            it.locale?.country.equals("IN", ignoreCase = true)
        } ?: offlinePreferred.firstOrNull()
        return regionFallback to false
    }

    private companion object {
        const val TAG = "AiVoiceSpeaker"
    }
}
