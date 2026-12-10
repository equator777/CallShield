package com.example.service

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.data.local.CallShieldDatabase
import com.example.data.local.LocalCallRecordingEntity
import com.example.domain.SpamAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RecordingStartResult(
    val started: Boolean,
    val startedAtMillis: Long = 0L,
    val permissionRequired: Boolean = false,
    val error: String? = null,
)

private data class ActiveRecordingSession(
    val callId: String,
    val file: File,
    val audioSource: Int,
    val rawNumber: String,
    var normalizedNumber: String,
    var displayNumber: String,
    var callerName: String,
    val isOutgoing: Boolean,
    val startedAtMillis: Long,
    @Volatile var peakAmplitude: Int = 0,
    @Volatile var wasSilencedByOs: Boolean = false,
)

object CallRecorderManager {

    private const val PREFS_NAME = "callshield_recording_prefs"
    private const val KEY_AUTO_RECORD = "auto_record_calls"

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var recorder: MediaRecorder? = null
    private var activeSession: ActiveRecordingSession? = null
    private var amplitudeMonitorJob: Job? = null
    private var recordingAudioManager: AudioManager? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null

    private var player: MediaPlayer? = null
    private var playbackAudioManager: AudioManager? = null
    private var playbackFocusRequest: AudioFocusRequest? = null

    private val _autoRecordEnabled = MutableStateFlow(true)
    val autoRecordEnabled: StateFlow<Boolean> = _autoRecordEnabled.asStateFlow()

    private val _playingRecordingId = MutableStateFlow<String?>(null)
    val playingRecordingId: StateFlow<String?> = _playingRecordingId.asStateFlow()

    private val _recordingNotice = MutableStateFlow<String?>(null)
    val recordingNotice: StateFlow<String?> = _recordingNotice.asStateFlow()

    fun clearRecordingNotice() {
        _recordingNotice.value = null
    }

    fun initPrefs(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _autoRecordEnabled.value = prefs.getBoolean(KEY_AUTO_RECORD, true)
    }

    fun isAutoRecordEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_AUTO_RECORD, true)
        _autoRecordEnabled.value = enabled
        return enabled
    }

    fun setAutoRecordEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTO_RECORD, enabled).apply()
        _autoRecordEnabled.value = enabled
    }

    fun hasRecordAudioPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    @Synchronized
    fun startRecording(
        context: Context,
        callId: String,
        rawNumber: String,
        displayNumber: String,
        callerName: String,
        isOutgoing: Boolean,
        isCallActive: Boolean = false,
    ): RecordingStartResult {
        val appContext = context.applicationContext
        if (!hasRecordAudioPermission(appContext)) {
            return RecordingStartResult(
                started = false,
                permissionRequired = true,
                error = "Allow Microphone permission to record calls",
            )
        }

        val current = activeSession
        if (current != null) {
            if (current.callId == callId) {
                return RecordingStartResult(started = true, startedAtMillis = current.startedAtMillis)
            }
            stopRecordingLocked(appContext, saveToDb = true)
        }

        val dir = File(appContext.filesDir, "call_recordings")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val startedAt = System.currentTimeMillis()
        val safeTag = callId.replace(Regex("[^a-zA-Z0-9]"), "").take(10).ifEmpty { "call" }
        val outputFile = File(dir, "rec_${startedAt}_$safeTag.m4a")

        val sourcesToTry = if (isCallActive) {
            listOf(
                MediaRecorder.AudioSource.VOICE_CALL,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.UNPROCESSED,
            )
        } else {
            listOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.UNPROCESSED,
            )
        }

        var lastError: String? = null
        for (source in sourcesToTry) {
            val candidate = createMediaRecorder(appContext)
            try {
                candidate.setAudioSource(source)
                candidate.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                candidate.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                candidate.setAudioChannels(1)
                candidate.setAudioSamplingRate(44100)
                candidate.setAudioEncodingBitRate(96000)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        candidate.setPrivacySensitive(false)
                    } catch (_: Exception) {
                    }
                }
                candidate.setOutputFile(outputFile.absolutePath)
                candidate.prepare()
                candidate.start()

                recorder = candidate
                val session = ActiveRecordingSession(
                    callId = callId,
                    file = outputFile,
                    audioSource = source,
                    rawNumber = rawNumber,
                    normalizedNumber = SpamAnalyzer.normalizePhoneKey(rawNumber),
                    displayNumber = displayNumber,
                    callerName = callerName,
                    isOutgoing = isOutgoing,
                    startedAtMillis = startedAt,
                )
                activeSession = session
                registerSilenceMonitorLocked(appContext, session)
                startAmplitudeMonitorLocked(callId)
                return RecordingStartResult(started = true, startedAtMillis = startedAt)
            } catch (e: Exception) {
                lastError = e.localizedMessage ?: "Audio capture unavailable"
                try {
                    candidate.reset()
                    candidate.release()
                } catch (_: Exception) {
                }
            }
        }

        if (outputFile.exists()) {
            outputFile.delete()
        }
        return RecordingStartResult(started = false, error = lastError ?: "Call recording unavailable on this device")
    }

    @Synchronized
    fun onCallActivated(context: Context, callId: String): RecordingStartResult? {
        val session = activeSession ?: return null
        if (session.callId != callId) return null
        // When a call enters STATE_ACTIVE (MODE_IN_CALL), retry with active-call sources
        // (including VOICE_CALL on OEM ROMs that permit it) if pre-call audio was silent/silenced.
        if (session.audioSource == MediaRecorder.AudioSource.VOICE_CALL && !session.wasSilencedByOs) {
            return null
        }
        if (session.peakAmplitude > 0 && !session.wasSilencedByOs) {
            return null
        }
        val appContext = context.applicationContext
        val rawNumber = session.rawNumber
        val displayNumber = session.displayNumber
        val callerName = session.callerName
        val isOutgoing = session.isOutgoing
        stopRecordingLocked(appContext, saveToDb = false)
        return startRecording(
            context = appContext,
            callId = callId,
            rawNumber = rawNumber,
            displayNumber = displayNumber,
            callerName = callerName,
            isOutgoing = isOutgoing,
            isCallActive = true,
        )
    }

    @Synchronized
    fun updateActiveRecordingMeta(
        callId: String,
        rawNumber: String,
        displayNumber: String,
        callerName: String,
    ) {
        val current = activeSession
        if (current != null && current.callId == callId) {
            current.normalizedNumber = SpamAnalyzer.normalizePhoneKey(rawNumber)
            current.displayNumber = displayNumber
            current.callerName = callerName
        }
    }

    @Synchronized
    fun isRecordingCall(callId: String): Boolean {
        return activeSession?.callId == callId && recorder != null
    }

    @Synchronized
    fun stopRecording(context: Context, callId: String? = null, saveToDb: Boolean = true) {
        val current = activeSession ?: return
        if (callId != null && current.callId != callId) return
        stopRecordingLocked(context.applicationContext, saveToDb)
    }

    private fun startAmplitudeMonitorLocked(callId: String) {
        amplitudeMonitorJob?.cancel()
        amplitudeMonitorJob = ioScope.launch {
            while (isActive) {
                delay(350L)
                sampleMaxAmplitudeLocked(callId)
            }
        }
    }

    @Synchronized
    private fun sampleMaxAmplitudeLocked(callId: String) {
        val session = activeSession ?: return
        if (session.callId != callId) return
        val rec = recorder ?: return
        try {
            val amp = rec.maxAmplitude
            if (amp > session.peakAmplitude) {
                session.peakAmplitude = amp
            }
        } catch (_: Exception) {
        }
    }

    private fun registerSilenceMonitorLocked(appContext: Context, session: ActiveRecordingSession) {
        unregisterSilenceMonitorLocked()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val am = appContext.getSystemService(AudioManager::class.java) ?: return
        recordingAudioManager = am
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<android.media.AudioRecordingConfiguration>) {
                val active = activeSession ?: return
                if (active.callId != session.callId) return
                val ownSilenced = configs.any { cfg ->
                    cfg.clientAudioSource == active.audioSource && cfg.isClientSilenced
                }
                if (ownSilenced) {
                    active.wasSilencedByOs = true
                }
            }
        }
        recordingCallback = callback
        try {
            am.registerAudioRecordingCallback(callback, mainHandler)
            val alreadySilenced = am.activeRecordingConfigurations.any { cfg ->
                cfg.clientAudioSource == session.audioSource && cfg.isClientSilenced
            }
            if (alreadySilenced) {
                session.wasSilencedByOs = true
            }
        } catch (_: Exception) {
        }
    }

    private fun unregisterSilenceMonitorLocked() {
        val am = recordingAudioManager
        val cb = recordingCallback
        recordingAudioManager = null
        recordingCallback = null
        if (am != null && cb != null) {
            try {
                am.unregisterAudioRecordingCallback(cb)
            } catch (_: Exception) {
            }
        }
    }

    private fun stopRecordingLocked(appContext: Context, saveToDb: Boolean) {
        amplitudeMonitorJob?.cancel()
        amplitudeMonitorJob = null
        unregisterSilenceMonitorLocked()

        val session = activeSession
        activeSession = null
        val rec = recorder
        recorder = null

        if (rec != null && session != null) {
            try {
                val amp = rec.maxAmplitude
                if (amp > session.peakAmplitude) {
                    session.peakAmplitude = amp
                }
            } catch (_: Exception) {
            }
        }

        var stopSucceeded = false
        if (rec != null) {
            try {
                rec.stop()
                stopSucceeded = true
            } catch (_: RuntimeException) {
                // Occurs if stopped immediately before any audio frames were captured.
                stopSucceeded = false
            } finally {
                try {
                    rec.reset()
                } catch (_: Exception) {
                }
                try {
                    rec.release()
                } catch (_: Exception) {
                }
            }
        }

        if (session == null) return
        val file = session.file
        if (!saveToDb || !stopSucceeded || !file.exists() || file.length() < 512L) {
            if (file.exists()) {
                file.delete()
            }
            return
        }

        val durationMillis = (System.currentTimeMillis() - session.startedAtMillis).coerceAtLeast(1000L)
        val isBlankSilentCapture = session.peakAmplitude == 0 && (session.wasSilencedByOs || durationMillis >= 1500L)
        if (isBlankSilentCapture) {
            if (file.exists()) {
                file.delete()
            }
            _recordingNotice.value =
                "Android OS silenced call audio during this call. Only pre-installed system Phone apps can record active phone calls on Android 10+."
            return
        }

        val entity = LocalCallRecordingEntity(
            id = session.callId,
            filePath = file.absolutePath,
            normalizedNumber = session.normalizedNumber,
            displayNumber = session.displayNumber,
            callerName = session.callerName,
            isOutgoing = session.isOutgoing,
            startedAtMillis = session.startedAtMillis,
            durationMillis = durationMillis,
            fileSizeBytes = file.length(),
        )
        ioScope.launch {
            try {
                CallShieldDatabase.getInstance(appContext).callRecordingDao().insert(entity)
                exportToMediaStoreCallsFolder(appContext, file, entity)
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    fun togglePlayback(
        context: Context,
        recording: LocalCallRecordingEntity,
        onInfo: (String) -> Unit = {},
        onError: (String) -> Unit = {},
    ) {
        if (_playingRecordingId.value == recording.id) {
            stopPlayback()
            return
        }
        stopPlayback()
        val isContentUri = recording.filePath.startsWith("content://")
        val file = if (!isContentUri) File(recording.filePath) else null
        if (file != null) {
            if (!file.exists()) {
                onError("Recording file was removed.")
                return
            }
            if (!file.canRead() || file.length() < 512L) {
                onError("Recording file is empty or unreadable.")
                return
            }
        }

        val appContext = context.applicationContext
        val am = appContext.getSystemService(AudioManager::class.java)
        val mediaAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        if (am != null) {
            playbackAudioManager = am
            if (CallManager.activeCall.value == null && am.mode != AudioManager.MODE_NORMAL) {
                try {
                    am.mode = AudioManager.MODE_NORMAL
                } catch (_: Exception) {
                }
            }
            requestAudioFocus(am, mediaAttributes)
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                mainHandler.post {
                    onInfo("Media volume is 0. Turn up volume to hear playback.")
                }
            }
        }

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(mediaAttributes)
                if (isContentUri) {
                    appContext.contentResolver.openAssetFileDescriptor(Uri.parse(recording.filePath), "r")?.use { afd ->
                        if (afd.declaredLength >= 0) {
                            setDataSource(afd.fileDescriptor, afd.startOffset, afd.declaredLength)
                        } else {
                            setDataSource(afd.fileDescriptor)
                        }
                    } ?: throw IllegalStateException("Recording URI could not be opened.")
                } else {
                    FileInputStream(file!!).use { fis ->
                        setDataSource(fis.fd)
                    }
                }
                setVolume(1.0f, 1.0f)
                setOnCompletionListener {
                    stopPlayback()
                }
                setOnErrorListener { _, what, extra ->
                    stopPlayback()
                    mainHandler.post {
                        onError("Unable to play call recording (error $what/$extra).")
                    }
                    true
                }
                prepare()
                start()
            }
            player = mp
            _playingRecordingId.value = recording.id
        } catch (e: Exception) {
            stopPlayback()
            onError(e.localizedMessage ?: "Unable to play recording.")
        }
    }

    private fun exportToMediaStoreCallsFolder(
        appContext: Context,
        sourceFile: File,
        entity: LocalCallRecordingEntity,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (!sourceFile.exists() || sourceFile.length() < 512L) return

        val resolver = appContext.contentResolver
        val rawLabel = entity.callerName
            .takeIf { it.isNotBlank() && !it.equals("Unknown Caller", ignoreCase = true) }
            ?: entity.displayNumber
        val safeLabel = rawLabel
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(36)
            .ifEmpty { "Unknown" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(entity.startedAtMillis))
        val fileName = "Call_${safeLabel}_$stamp.m4a"
        val relativePath = "${Environment.DIRECTORY_MUSIC}/Calls"

        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.TITLE, "Call - $rawLabel ($stamp)")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Audio.Media.DATE_ADDED, entity.startedAtMillis / 1000L)
            put(MediaStore.Audio.Media.DATE_MODIFIED, entity.startedAtMillis / 1000L)
            put(MediaStore.Audio.Media.DURATION, entity.durationMillis)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }

        val itemUri = try {
            resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: Exception) {
            null
        } ?: return

        try {
            val out = resolver.openOutputStream(itemUri)
            if (out == null) {
                resolver.delete(itemUri, null, null)
                return
            }
            out.use { output ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(output)
                }
            }
            val publishValues = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(itemUri, publishValues, null, null)
        } catch (_: Exception) {
            try {
                resolver.delete(itemUri, null, null)
            } catch (_: Exception) {
            }
        }
    }

    private fun requestAudioFocus(am: AudioManager, attrs: AudioAttributes) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener { change ->
                        if (change == AudioManager.AUDIOFOCUS_LOSS ||
                            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                        ) {
                            stopPlayback()
                        }
                    }
                    .build()
                playbackFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun stopPlayback() {
        val mp = player
        player = null
        _playingRecordingId.value = null
        if (mp != null) {
            try {
                if (mp.isPlaying) {
                    mp.stop()
                }
            } catch (_: Exception) {
            }
            try {
                mp.release()
            } catch (_: Exception) {
            }
        }
        val am = playbackAudioManager
        val focusReq = playbackFocusRequest
        playbackAudioManager = null
        playbackFocusRequest = null
        if (am != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusReq != null) {
                    am.abandonAudioFocusRequest(focusReq)
                } else {
                    @Suppress("DEPRECATION")
                    am.abandonAudioFocus(null)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun deleteRecording(context: Context, recording: LocalCallRecordingEntity) {
        if (_playingRecordingId.value == recording.id) {
            stopPlayback()
        }
        ioScope.launch {
            try {
                val file = File(recording.filePath)
                if (file.exists()) {
                    file.delete()
                }
                CallShieldDatabase.getInstance(context.applicationContext)
                    .callRecordingDao()
                    .deleteById(recording.id)
            } catch (_: Exception) {
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createMediaRecorder(context: Context): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            MediaRecorder()
        }
    }
}
