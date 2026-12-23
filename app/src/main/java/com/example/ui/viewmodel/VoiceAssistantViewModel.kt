package com.example.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.agent.AgentOrchestrator
import com.example.data.agent.AndroidActionExecutor
import com.example.data.agent.DeviceSystemMonitor
import com.example.data.agent.PluginRegistry
import com.example.data.agent.SystemTelemetry
import com.example.data.local.AuraDatabase
import com.example.data.local.AuraRepository
import com.example.data.model.AgentRole
import com.example.data.model.AppLanguage
import com.example.data.model.AttachmentPayload
import com.example.data.model.AuditLogEntry
import com.example.data.model.ChatMessage
import com.example.data.model.IntelligenceMode
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryRecord
import com.example.data.model.PendingApproval
import com.example.data.model.PluginInfo
import com.example.data.model.ReminderItem
import com.example.data.model.TaskPlan
import com.example.data.model.ThemeMode
import com.example.data.model.VoiceDiagnostics
import com.example.data.model.VoicePersonality
import com.example.data.model.VoiceSettings
import com.example.data.model.VoiceState
import com.example.data.remote.GeminiApiException
import com.example.data.remote.GeminiErrorCategory
import com.example.data.remote.GeminiService
import com.example.data.remote.WeatherService
import com.example.data.remote.WebResearchService
import com.example.data.speech.AudioRecorderHelper
import com.example.data.speech.SentenceStreamBuffer
import com.example.data.speech.SpeechErrorCategory
import com.example.data.speech.SpeechRecognitionError
import com.example.data.speech.SpeechRecognizerHelper
import com.example.data.speech.TextToSpeechHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VoiceAssistantViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "VoiceAssistantVM"
        private const val MAX_ATTACHMENT_BYTES = 1_500_000L
    }

    private val database = AuraDatabase.getInstance(application)
    private val repository = AuraRepository(database.auraDao())
    private val geminiService = GeminiService()
    private val weatherService = WeatherService()
    private val webResearchService = WebResearchService()
    private val systemMonitor = DeviceSystemMonitor(application)
    private val actionExecutor = AndroidActionExecutor(application)
    private val orchestrator = AgentOrchestrator(
        repository = repository,
        geminiService = geminiService,
        weatherService = weatherService,
        webResearchService = webResearchService,
        systemMonitor = systemMonitor,
        actionExecutor = actionExecutor
    )

    private val speechRecognizer = SpeechRecognizerHelper(application)
    private val audioRecorder = AudioRecorderHelper(application)
    private var ttsHelper: TextToSpeechHelper? = null

    // --- Core Voice & Orchestration State ---
    private val _voiceState = MutableStateFlow(VoiceState.IDLE)
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    private val _audioAmplitude = MutableStateFlow(0f)
    val audioAmplitude: StateFlow<Float> = _audioAmplitude.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _activeAgent = MutableStateFlow<AgentRole?>(null)
    val activeAgent: StateFlow<AgentRole?> = _activeAgent.asStateFlow()

    private val _activeTaskPlan = MutableStateFlow<TaskPlan?>(null)
    val activeTaskPlan: StateFlow<TaskPlan?> = _activeTaskPlan.asStateFlow()

    private val _pendingApproval = MutableStateFlow<PendingApproval?>(null)
    val pendingApproval: StateFlow<PendingApproval?> = _pendingApproval.asStateFlow()

    private val _pendingAttachment = MutableStateFlow<AttachmentPayload?>(null)
    val pendingAttachment: StateFlow<AttachmentPayload?> = _pendingAttachment.asStateFlow()

    private val _telemetry = MutableStateFlow(systemMonitor.snapshot())
    val telemetry: StateFlow<SystemTelemetry> = _telemetry.asStateFlow()

    private val _settings = MutableStateFlow(VoiceSettings())
    val settings: StateFlow<VoiceSettings> = _settings.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _hasMicPermission = MutableStateFlow(false)
    val hasMicPermission: StateFlow<Boolean> = _hasMicPermission.asStateFlow()

    private val _isPermissionError = MutableStateFlow(false)
    val isPermissionError: StateFlow<Boolean> = _isPermissionError.asStateFlow()

    private val _isFallbackRecording = MutableStateFlow(false)
    val isFallbackRecording: StateFlow<Boolean> = _isFallbackRecording.asStateFlow()

    private val isMicrophoneHardwareAvailable: Boolean = try {
        application.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
    } catch (_: Exception) {
        true
    }

    private val _diagnostics = MutableStateFlow(
        VoiceDiagnostics(
            isMicAvailable = isMicrophoneHardwareAvailable,
            isSpeechRecognizerAvailable = speechRecognizer.isRecognitionAvailable,
            selectedLanguage = "${_settings.value.language.displayName} (${_settings.value.language.speechCode})"
        )
    )
    val diagnostics: StateFlow<VoiceDiagnostics> = _diagnostics.asStateFlow()

    // --- Persisted Room Streams + Live Streaming Overlay ---
    private val _streamingMessage = MutableStateFlow<ChatMessage?>(null)
    val streamingMessage: StateFlow<ChatMessage?> = _streamingMessage.asStateFlow()

    val messages: StateFlow<List<ChatMessage>> = combine(repository.messages, _streamingMessage) { persisted, streaming ->
        if (streaming != null && persisted.none { it.id == streaming.id }) {
            persisted + streaming
        } else {
            persisted
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memories: StateFlow<List<MemoryRecord>> = repository.memories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reminders: StateFlow<List<ReminderItem>> = repository.reminders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val taskHistory: StateFlow<List<TaskPlan>> = repository.tasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val auditLogs: StateFlow<List<AuditLogEntry>> = repository.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val pluginOverridesFlow = repository.pluginStates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val plugins: StateFlow<List<PluginInfo>> = combine(pluginOverridesFlow, _telemetry) { overrides, _ ->
        PluginRegistry.resolvePlugins(overrides)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PluginRegistry.defaultPlugins)

    val isGeminiConfigured: Boolean
        get() = geminiService.isApiKeyConfigured

    private var activeTaskJob: Job? = null
    private var activeTranscriptionJob: Job? = null
    private var continuousModeJob: Job? = null
    private var lastAttemptedQuery: String? = null
    private var lastFailureWasVoice: Boolean = false
    private var lastSubmittedText: String? = null
    private var lastSubmittedAtMs: Long = 0L
    private var stopListeningTimeoutJob: Job? = null
    private var readyWatchdogJob: Job? = null
    private var audioFallbackVadJob: Job? = null
    @Volatile
    private var recognizedTextDelivered = false
    @Volatile
    private var speechServiceReady = false
    @Volatile
    private var isRecordingFallbackActive = false
    @Volatile
    private var hasAttemptedAudioFallback = false
    private var lastFallbackPeak = 0f
    private var lastFallbackNoiseFloor = 0.025f
    private var lastFallbackVoiceSeenAt = 0L
    private var fallbackStartedAtMs = 0L
    private var speechSessionStartedAtMs = 0L
    private var activeVoiceSessionToken = 0L
    private var activeRequestLanguage: AppLanguage = AppLanguage.ENGLISH

    init {
        initGeminiDiagnostics()
        initTts()
        setupAudioRecorder()
        setupSpeechRecognizer()
        bootstrapPersistedState()
        addDiagnosticLog("Aura Autonomous Core initialized (Hybrid Multi-Agent Engine)")
    }

    private fun initGeminiDiagnostics() {
        geminiService.onDiagnosticUpdate = { reqStatus, respStatus, errCategory ->
            _diagnostics.value = _diagnostics.value.copy(
                geminiRequestStatus = reqStatus,
                geminiResponseStatus = respStatus,
                apiErrorCategory = errCategory.name
            )
        }
        geminiService.onPerformanceUpdate = { perf ->
            val currentDiag = _diagnostics.value
            val isSuccess = perf.httpStatus in 200..299 && perf.failureReason.isBlank()
            val shouldCountOutcome = isSuccess || perf.attemptCount >= GeminiService.MAX_ATTEMPTS ||
                perf.httpStatus in setOf(400, 401, 403, 404, 429) ||
                perf.failureReason.startsWith("Offline") ||
                perf.failureReason.startsWith("API key missing") ||
                perf.failureReason.contains("Stream ")
            val updatedAccuracy = if (shouldCountOutcome) {
                currentDiag.accuracy.recordApiOutcome(
                    language = activeRequestLanguage,
                    success = isSuccess,
                    firstTokenMs = perf.firstTokenMs,
                    totalResponseMs = perf.totalResponseMs
                )
            } else {
                currentDiag.accuracy
            }
            _diagnostics.value = currentDiag.copy(
                geminiRequestSendMs = perf.requestSendMs,
                geminiFirstTokenMs = perf.firstTokenMs,
                geminiTotalResponseMs = perf.totalResponseMs,
                lastHttpStatus = perf.httpStatus,
                lastFailureReason = perf.failureReason,
                accuracy = updatedAccuracy
            )
            val statusPart = perf.httpStatus?.let { "HTTP $it" } ?: "No HTTP status"
            val ttftPart = if (perf.firstTokenMs > 0) ", ttft=${perf.firstTokenMs}ms" else ""
            val errPart = if (perf.failureReason.isNotBlank()) ", reason=${perf.failureReason.take(80)}" else ""
            addDiagnosticLog("Gemini perf ($statusPart): send=${perf.requestSendMs}ms$ttftPart, total=${perf.totalResponseMs}ms, attempts=${perf.attemptCount}$errPart")
        }
    }

    private fun bootstrapPersistedState() {
        viewModelScope.launch {
            repository.settings.first()?.let { saved ->
                _settings.value = saved
                _diagnostics.value = _diagnostics.value.copy(
                    selectedLanguage = "${saved.language.displayName} (${saved.language.speechCode})"
                )
            }
            val existingMsgs = repository.messages.first()
            if (existingMsgs.isEmpty()) {
                seedWelcomeMessage()
            }
            val existingTasks = repository.tasks.first()
            if (existingTasks.isNotEmpty() && _activeTaskPlan.value == null) {
                _activeTaskPlan.value = existingTasks.first()
            }
        }
        // Keep settings synced with Room after initial load
        viewModelScope.launch {
            repository.settings.collect { saved ->
                if (saved != null) {
                    _settings.value = saved
                    _diagnostics.value = _diagnostics.value.copy(
                        selectedLanguage = "${saved.language.displayName} (${saved.language.speechCode})"
                    )
                }
            }
        }
    }

    private fun addDiagnosticLog(message: String) {
        val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val entry = "[$timeStr] $message"
        Log.d(TAG, entry)
        val currentLogs = _diagnostics.value.recentLogs.takeLast(18)
        _diagnostics.value = _diagnostics.value.copy(
            recentLogs = currentLogs + entry,
            currentStep = message
        )
    }

    private fun initTts() {
        ttsHelper = TextToSpeechHelper(getApplication()) { initialized ->
            _diagnostics.value = _diagnostics.value.copy(
                ttsStatus = if (initialized) "Ready" else "Unavailable"
            )
            addDiagnosticLog("TTS Engine initialized: $initialized")
        }.apply {
            onSpeakingStarted = {
                _voiceState.value = VoiceState.SPEAKING
                _diagnostics.value = _diagnostics.value.copy(ttsStatus = "Speaking")
                addDiagnosticLog("TTS speech output started")
            }
            onSpeakingFinished = {
                _diagnostics.value = _diagnostics.value.copy(ttsStatus = "Ready")
                if (_pendingApproval.value == null) {
                    _voiceState.value = VoiceState.IDLE
                } else {
                    _voiceState.value = VoiceState.AWAITING_APPROVAL
                }
                addDiagnosticLog("TTS speech output completed")
                handleSpeechFinished()
            }
            onLanguageWarning = { warning ->
                _diagnostics.value = _diagnostics.value.copy(ttsStatus = "Language Missing")
                addDiagnosticLog("TTS warning: $warning")
            }
            onSpeakingError = { err ->
                _voiceState.value = VoiceState.IDLE
                _diagnostics.value = _diagnostics.value.copy(ttsStatus = "Error")
                _errorMessage.value = err
                addDiagnosticLog("TTS speech output error: $err")
            }
        }
    }

    private fun setupAudioRecorder() {
        audioRecorder.onRmsChanged = { amp ->
            if (isRecordingFallbackActive) {
                val now = System.currentTimeMillis()
                val elapsed = now - fallbackStartedAtMs
                // Estimate ambient noise floor during the first 450ms so noisy rooms don't lock VAD open
                if (elapsed < 450L) {
                    lastFallbackNoiseFloor = (lastFallbackNoiseFloor * 0.7f + amp * 0.3f).coerceIn(0.01f, 0.25f)
                } else {
                    val dynamicSpeechThreshold = (lastFallbackNoiseFloor * 2.2f).coerceIn(0.045f, 0.35f)
                    if (amp >= dynamicSpeechThreshold) {
                        lastFallbackVoiceSeenAt = now
                    }
                }
                if (amp > lastFallbackPeak) lastFallbackPeak = amp
            }
            if (_voiceState.value == VoiceState.LISTENING && amp > _audioAmplitude.value * 0.8f) {
                _audioAmplitude.value = amp
            }
        }
        audioRecorder.onError = { err ->
            _diagnostics.value = _diagnostics.value.copy(recordingStatus = "Error")
            addDiagnosticLog("AudioRecorder error: $err")
        }
    }

    private fun setupSpeechRecognizer() {
        speechRecognizer.onCallbackStatusListener = { status ->
            _diagnostics.value = _diagnostics.value.copy(callbackStatus = status)
        }
        speechRecognizer.onReadyForSpeechListener = {
            speechServiceReady = true
            readyWatchdogJob?.cancel()
            _diagnostics.value = _diagnostics.value.copy(recordingStatus = "Listening (SpeechRecognizer)")
            addDiagnosticLog("SpeechRecognizer ready for speech")
        }
        speechRecognizer.onPartialResultListener = { partial ->
            speechServiceReady = true
            readyWatchdogJob?.cancel()
            _liveTranscript.value = partial
        }
        speechRecognizer.onRmsChangedListener = { amp ->
            if (_voiceState.value == VoiceState.LISTENING && amp > _audioAmplitude.value * 0.8f) {
                _audioAmplitude.value = amp
            }
        }
        speechRecognizer.onEndOfSpeechListener = {
            readyWatchdogJob?.cancel()
            addDiagnosticLog("SpeechRecognizer end of speech detected")
            _audioAmplitude.value = 0f
            _diagnostics.value = _diagnostics.value.copy(recordingStatus = "Finalizing transcript...")
            if (_voiceState.value == VoiceState.LISTENING) {
                _voiceState.value = VoiceState.TRANSCRIBING
            }
            // Guarantee a safety timeout after onEndOfSpeech so UI never hangs in TRANSCRIBING if onResults never fires
            startFinalResultTimeout()
        }
        speechRecognizer.onFinalResultListener = { finalQuery ->
            if (!recognizedTextDelivered) {
                recognizedTextDelivered = true
                readyWatchdogJob?.cancel()
                stopListeningTimeoutJob?.cancel()
                _audioAmplitude.value = 0f
                if (isRecordingFallbackActive) {
                    audioRecorder.cancelRecording()
                    isRecordingFallbackActive = false
                    _isFallbackRecording.value = false
                }
                val recognitionMs = if (speechSessionStartedAtMs > 0L) {
                    (System.currentTimeMillis() - speechSessionStartedAtMs).coerceAtLeast(0L)
                } else 0L
                addDiagnosticLog("Speech recognized in ${recognitionMs}ms (${finalQuery.length} chars)")
                _diagnostics.value = _diagnostics.value.copy(
                    lastEngineUsed = "Android SpeechRecognizer",
                    recordingStatus = "Completed",
                    lastRecognizedTranscript = finalQuery,
                    speechRecognitionMs = recognitionMs
                )
                _liveTranscript.value = finalQuery
                handleRecognizedSpeech(finalQuery)
            }
        }
        speechRecognizer.onErrorListener = { error, fallbackText ->
            readyWatchdogJob?.cancel()
            stopListeningTimeoutJob?.cancel()
            addDiagnosticLog("SpeechRecognizer error [${error.category}]: ${error.message}")
            if (!recognizedTextDelivered) {
                handleSpeechRecognizerFailure(error, fallbackText)
            }
        }
    }

    private fun startFinalResultTimeout() {
        stopListeningTimeoutJob?.cancel()
        val token = activeVoiceSessionToken
        stopListeningTimeoutJob = viewModelScope.launch {
            delay(3200)
            if (token == activeVoiceSessionToken && !recognizedTextDelivered &&
                (_voiceState.value == VoiceState.LISTENING || _voiceState.value == VoiceState.TRANSCRIBING)
            ) {
                val partial = _liveTranscript.value.trim()
                speechRecognizer.cancelListening()
                if (SpeechRecognizerHelper.isUsableTranscript(partial)) {
                    recognizedTextDelivered = true
                    addDiagnosticLog("Final result timed out; using partial transcript")
                    _diagnostics.value = _diagnostics.value.copy(
                        lastEngineUsed = "Partial Speech Transcript",
                        recordingStatus = "Completed",
                        lastRecognizedTranscript = partial
                    )
                    handleRecognizedSpeech(partial)
                } else {
                    lastSubmittedText = null
                    handleSpeechRecognizerFailure(
                        SpeechRecognitionError(
                            code = android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                            category = SpeechErrorCategory.NO_SPEECH,
                            message = "Speech recognition did not return a result in time.",
                            canFallbackToAudioRecord = true
                        ),
                        null
                    )
                }
            }
        }
    }

    private fun handleRecognizedSpeech(rawTranscript: String) {
        val transcript = SpeechRecognizerHelper.deduplicateTranscript(rawTranscript)
        val wasCorrected = transcript != rawTranscript.trim()
        val currentSettings = _settings.value
        val detectedLang = if (currentSettings.autoLanguageSwitch) {
            AppLanguage.detectFromText(transcript, fallback = currentSettings.language)
        } else {
            currentSettings.language
        }
        activeRequestLanguage = detectedLang

        if (!SpeechRecognizerHelper.isUsableTranscript(transcript)) {
            addDiagnosticLog("Ignored empty/noise transcript")
            lastFailureWasVoice = true
            _diagnostics.value = _diagnostics.value.copy(
                accuracy = _diagnostics.value.accuracy.recordSpeechOutcome(detectedLang, success = false)
            )
            _voiceState.value = VoiceState.ERROR
            _errorMessage.value = "Could not hear clear words. Please speak closer to the microphone and retry."
            return
        }

        // Prevent duplicate processing from rapid recognizer callbacks
        val now = System.currentTimeMillis()
        if (transcript.equals(lastSubmittedText, ignoreCase = true) && (now - lastSubmittedAtMs) < 1200L) {
            addDiagnosticLog("Ignored duplicate transcript callback")
            return
        }

        _diagnostics.value = _diagnostics.value.copy(
            accuracy = _diagnostics.value.accuracy.recordSpeechOutcome(
                language = detectedLang,
                success = true,
                corrected = wasCorrected
            )
        )

        if (currentSettings.wakePhraseEnabled) {
            val lower = transcript.lowercase()
            val wake = currentSettings.wakePhrase.lowercase().trim()
            if (wake.isNotBlank() && !lower.contains(wake) && !currentSettings.continuousConversation) {
                addDiagnosticLog("Wake phrase '$wake' not detected; ignoring ambient audio")
                _voiceState.value = VoiceState.IDLE
                return
            }
            val stripped = if (wake.isNotBlank()) {
                transcript.replace(Regex("(?i)${Regex.escape(wake)}[,\\s]*"), "").trim()
            } else transcript
            if (stripped.isBlank() || !SpeechRecognizerHelper.isUsableTranscript(stripped)) {
                // User only said wake word -> acknowledge and listen!
                _voiceState.value = VoiceState.IDLE
                startListening()
                return
            }
            lastSubmittedText = stripped
            lastSubmittedAtMs = now
            processUserQuery(stripped, detectedLanguage = detectedLang, isVoiceInput = true)
        } else {
            lastSubmittedText = transcript
            lastSubmittedAtMs = now
            processUserQuery(transcript, detectedLanguage = detectedLang, isVoiceInput = true)
        }
    }

    private fun handleSpeechRecognizerFailure(error: SpeechRecognitionError, partialFallback: String?) {
        if (!partialFallback.isNullOrBlank() && error.category != SpeechErrorCategory.PERMISSION_DENIED) {
            recognizedTextDelivered = true
            _diagnostics.value = _diagnostics.value.copy(
                lastEngineUsed = "Partial Speech Transcript",
                recordingStatus = "Completed",
                lastRecognizedTranscript = partialFallback
            )
            handleRecognizedSpeech(partialFallback)
            return
        }

        // If already in AudioRecord fallback mode, finalize and transcribe recorded WAV
        if (isRecordingFallbackActive) {
            finalizeAudioRecordFallback(error.message)
            return
        }

        // If SpeechRecognizer failed with a recoverable error and we have not yet tried AudioRecord -> Gemini,
        // start a clean sequential AudioRecord capture AFTER SpeechRecognizer is destroyed (zero dual-mic conflict).
        val canTryGeminiFallback = error.canFallbackToAudioRecord &&
            !hasAttemptedAudioFallback &&
            isMicrophoneHardwareAvailable &&
            checkLiveMicPermission() &&
            geminiService.isApiKeyConfigured &&
            systemMonitor.isOnline()

        if (canTryGeminiFallback) {
            hasAttemptedAudioFallback = true
            addDiagnosticLog("Starting sequential AudioRecord -> Gemini fallback (${error.category})")
            startAudioRecordFallback(autoStopWithVad = true)
            return
        }

        // Distinct, accurate user-facing errors per category
        lastSubmittedText = null
        lastFailureWasVoice = true
        _isPermissionError.value = error.category == SpeechErrorCategory.PERMISSION_DENIED
        _voiceState.value = VoiceState.ERROR
        _diagnostics.value = _diagnostics.value.copy(
            recordingStatus = "Failed (${error.category})",
            accuracy = _diagnostics.value.accuracy.recordSpeechOutcome(_settings.value.language, success = false)
        )
        _errorMessage.value = when (error.category) {
            SpeechErrorCategory.PERMISSION_DENIED ->
                "Microphone permission denied. Grant microphone access in Android Settings to use voice input."
            SpeechErrorCategory.MIC_UNAVAILABLE ->
                "Microphone unavailable on this device. Use text input below."
            SpeechErrorCategory.SERVICE_UNAVAILABLE ->
                if (!geminiService.isApiKeyConfigured) {
                    "Speech recognition unavailable on this device. Add GEMINI_API_KEY in Secrets for audio fallback, or type below."
                } else {
                    "Speech recognition service unavailable. Tap Retry or type below."
                }
            SpeechErrorCategory.NETWORK_ERROR ->
                "Internet unavailable for speech recognition. Check connection or switch to Offline First."
            SpeechErrorCategory.LANGUAGE_UNSUPPORTED ->
                "${error.message} ${if (!geminiService.isApiKeyConfigured) "Add GEMINI_API_KEY for cloud transcription." else "Try Retry or check language pack."}"
            SpeechErrorCategory.AUDIO_ERROR ->
                "Audio recording failed. Close other apps using the microphone, verify mic privacy is enabled, and retry."
            SpeechErrorCategory.NO_SPEECH ->
                "No speech detected. Speak clearly closer to the mic and tap Retry."
            else -> "${error.message} Tap Retry or type below."
        }
    }

    private fun startAudioRecordFallback(autoStopWithVad: Boolean) {
        audioFallbackVadJob?.cancel()
        readyWatchdogJob?.cancel()
        lastFallbackPeak = 0f
        lastFallbackNoiseFloor = 0.018f
        fallbackStartedAtMs = System.currentTimeMillis()
        lastFallbackVoiceSeenAt = fallbackStartedAtMs
        val started = audioRecorder.startRecording()
        isRecordingFallbackActive = started
        _isFallbackRecording.value = started
        if (!started) {
            lastSubmittedText = null
            _voiceState.value = VoiceState.ERROR
            _diagnostics.value = _diagnostics.value.copy(recordingStatus = "AudioRecord Failed")
            val errDetail = if (audioRecorder.isSystemMicMuted) {
                "Device microphone is muted. Unmute it and tap Retry."
            } else {
                "Audio recording failed. Check microphone permission, privacy toggle, or other apps using the mic."
            }
            _errorMessage.value = errDetail
            return
        }
        _voiceState.value = VoiceState.LISTENING
        _diagnostics.value = _diagnostics.value.copy(
            recordingStatus = "Recording WAV (Fallback)",
            callbackStatus = "AudioRecord active"
        )
        if (autoStopWithVad) {
            val token = activeVoiceSessionToken
            val startedAt = fallbackStartedAtMs
            audioFallbackVadJob = viewModelScope.launch {
                while (token == activeVoiceSessionToken && isRecordingFallbackActive) {
                    delay(200)
                    val elapsed = System.currentTimeMillis() - startedAt
                    val silenceMs = System.currentTimeMillis() - lastFallbackVoiceSeenAt
                    val speechThreshold = (lastFallbackNoiseFloor * 2.0f).coerceIn(0.014f, 0.25f)
                    val gotSpeechThenSilence = elapsed > 1800 && lastFallbackPeak >= speechThreshold && silenceMs > 1800
                    val noSpeechTimeout = elapsed > 5000 && lastFallbackPeak < speechThreshold
                    val maxDurationReached = elapsed >= 12000
                    if (gotSpeechThenSilence || noSpeechTimeout || maxDurationReached) {
                        finalizeAudioRecordFallback("Audio capture complete")
                        break
                    }
                }
            }
        }
    }

    private fun finalizeAudioRecordFallback(reason: String) {
        audioFallbackVadJob?.cancel()
        if (!isRecordingFallbackActive) return
        isRecordingFallbackActive = false
        _isFallbackRecording.value = false
        val recording = audioRecorder.stopRecording()
        _audioAmplitude.value = 0f

        if (recording == null || recording.wavBytes.size <= 1024 || recording.durationMs < 300) {
            lastSubmittedText = null
            _diagnostics.value = _diagnostics.value.copy(
                recordingStatus = "Empty Buffer",
                lastRecordingDurationMs = recording?.durationMs ?: 0L,
                lastAudioSizeBytes = recording?.wavBytes?.size ?: 0,
                lastPeakAmplitude = recording?.peakAmplitude ?: 0f
            )
            _voiceState.value = VoiceState.ERROR
            _errorMessage.value = "Recording was empty or too short. Hold/speak clearly and try again."
            return
        }

        if (recording.isAllZeroSilence) {
            lastSubmittedText = null
            _diagnostics.value = _diagnostics.value.copy(
                recordingStatus = "Digital Silence (All Zeros)",
                lastRecordingDurationMs = recording.durationMs,
                lastAudioSizeBytes = recording.wavBytes.size,
                lastPeakAmplitude = 0f
            )
            _voiceState.value = VoiceState.ERROR
            _errorMessage.value = "Microphone returned silent audio (zeros). Check Android microphone privacy toggle, hardware mute, or emulator mic input."
            return
        }

        if (!recording.hasAudibleVoice) {
            lastSubmittedText = null
            _diagnostics.value = _diagnostics.value.copy(
                recordingStatus = "Too Quiet / No Voice",
                lastRecordingDurationMs = recording.durationMs,
                lastAudioSizeBytes = recording.wavBytes.size,
                lastPeakAmplitude = recording.peakAmplitude
            )
            _voiceState.value = VoiceState.ERROR
            _errorMessage.value = "No clear speech detected (audio too quiet). Speak closer to the mic and retry."
            return
        }

        _diagnostics.value = _diagnostics.value.copy(
            recordingStatus = "Captured WAV (${recording.audioSourceName})",
            lastRecordingDurationMs = recording.durationMs,
            lastAudioSizeBytes = recording.wavBytes.size,
            lastPeakAmplitude = recording.peakAmplitude
        )

        if (!geminiService.isApiKeyConfigured) {
            lastSubmittedText = null
            _voiceState.value = VoiceState.ERROR
            _diagnostics.value = _diagnostics.value.copy(apiErrorCategory = GeminiErrorCategory.API_KEY_MISSING.name)
            _errorMessage.value = "Gemini authentication failed: GEMINI_API_KEY is not configured in Secrets."
            return
        }
        if (!systemMonitor.isOnline()) {
            lastSubmittedText = null
            _voiceState.value = VoiceState.ERROR
            _diagnostics.value = _diagnostics.value.copy(apiErrorCategory = GeminiErrorCategory.NETWORK_ERROR.name)
            _errorMessage.value = "Internet unavailable for Gemini audio transcription."
            return
        }

        addDiagnosticLog("Uploading ${recording.wavBytes.size} bytes WAV (${recording.durationMs}ms, ${recording.audioSourceName}) to Gemini")
        _voiceState.value = VoiceState.TRANSCRIBING
        val token = activeVoiceSessionToken

        activeTranscriptionJob?.cancel()
        activeTranscriptionJob = viewModelScope.launch {
            val transcribeResult = geminiService.transcribeAudio(
                recording.wavBytes,
                _settings.value.language,
                autoLanguageSwitch = _settings.value.autoLanguageSwitch
            )
            if (token != activeVoiceSessionToken) return@launch

            if (transcribeResult.isSuccess) {
                val transcript = transcribeResult.getOrNull()?.trim().orEmpty()
                if (SpeechRecognizerHelper.isUsableTranscript(transcript)) {
                    recognizedTextDelivered = true
                    _liveTranscript.value = transcript
                    val recognitionMs = if (speechSessionStartedAtMs > 0L) {
                        (System.currentTimeMillis() - speechSessionStartedAtMs).coerceAtLeast(0L)
                    } else 0L
                    _diagnostics.value = _diagnostics.value.copy(
                        lastEngineUsed = "Gemini Audio Transcriber",
                        lastRecognizedTranscript = transcript,
                        recordingStatus = "Transcribed",
                        speechRecognitionMs = recognitionMs
                    )
                    addDiagnosticLog("Audio transcribed in ${recognitionMs}ms (${transcript.length} chars)")
                    handleRecognizedSpeech(transcript)
                    return@launch
                }
            }
            lastSubmittedText = null
            lastFailureWasVoice = true
            val ex = transcribeResult.exceptionOrNull()
            val errMsg = when (ex) {
                is GeminiApiException -> ex.message ?: "Transcription failed."
                else -> "Transcription failed: ${ex?.localizedMessage ?: reason}"
            }
            addDiagnosticLog("Gemini transcription failed: $errMsg")
            _diagnostics.value = _diagnostics.value.copy(
                accuracy = _diagnostics.value.accuracy.recordSpeechOutcome(_settings.value.language, success = false)
            )
            _voiceState.value = VoiceState.ERROR
            _errorMessage.value = errMsg
        }
    }

    private suspend fun seedWelcomeMessage() {
        val welcome = ChatMessage(
            text = "Aura Voice AI is online. Tap the orb to speak in English, Hindi, or Kannada, or type below. Diagnostics are available from the top bar.",
            isUser = false,
            language = _settings.value.language,
            agentRole = AgentRole.PERSONAL_ASSISTANT
        )
        repository.saveMessage(welcome)
    }

    private fun checkLiveMicPermission(): Boolean {
        val granted = ContextCompat.checkSelfPermission(
            getApplication(),
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        _hasMicPermission.value = granted
        _diagnostics.value = _diagnostics.value.copy(hasMicPermission = granted)
        return granted
    }

    fun setMicPermission(granted: Boolean) {
        _hasMicPermission.value = granted
        if (granted) _isPermissionError.value = false
        _diagnostics.value = _diagnostics.value.copy(hasMicPermission = granted)
        addDiagnosticLog("Microphone permission: $granted")
    }

    fun onMicPermissionRequestStarting() {
        _voiceState.value = VoiceState.REQUESTING_PERMISSION
        _errorMessage.value = null
        addDiagnosticLog("Requesting RECORD_AUDIO runtime permission")
    }

    fun onMicPermissionDenied(permanentlyDenied: Boolean) {
        _hasMicPermission.value = false
        _isPermissionError.value = true
        _voiceState.value = VoiceState.ERROR
        _diagnostics.value = _diagnostics.value.copy(
            hasMicPermission = false,
            recordingStatus = "Permission Denied"
        )
        _errorMessage.value = if (permanentlyDenied) {
            "Microphone permission is blocked. Open App Settings → Permissions → Microphone to enable voice input."
        } else {
            "Microphone permission is required for voice input. Tap Grant Mic and choose Allow."
        }
        addDiagnosticLog("RECORD_AUDIO permission denied (permanently=$permanentlyDenied)")
    }

    fun toggleListening() {
        when (_voiceState.value) {
            VoiceState.IDLE, VoiceState.ERROR, VoiceState.AWAITING_APPROVAL -> startListening()
            VoiceState.LISTENING -> stopListening()
            VoiceState.SPEAKING -> stopSpeaking()
            VoiceState.PROCESSING, VoiceState.TRANSCRIBING, VoiceState.PLANNING, VoiceState.REQUESTING_PERMISSION -> cancelProcessing()
        }
    }

    fun startListening() {
        if (!isMicrophoneHardwareAvailable) {
            _isPermissionError.value = false
            _voiceState.value = VoiceState.ERROR
            _diagnostics.value = _diagnostics.value.copy(recordingStatus = "Mic Unavailable")
            _errorMessage.value = "Microphone hardware is unavailable on this device. Use text input below."
            return
        }
        if (!checkLiveMicPermission()) {
            onMicPermissionDenied(permanentlyDenied = false)
            return
        }
        if (audioRecorder.isSystemMicMuted) {
            _isPermissionError.value = false
            _voiceState.value = VoiceState.ERROR
            _diagnostics.value = _diagnostics.value.copy(recordingStatus = "Mic Muted")
            _errorMessage.value = "Device microphone is muted. Unmute your microphone and try again."
            return
        }

        stopSpeaking()
        activeTaskJob?.cancel()
        activeTranscriptionJob?.cancel()
        geminiService.cancelInFlightCalls()
        stopListeningTimeoutJob?.cancel()
        readyWatchdogJob?.cancel()
        audioFallbackVadJob?.cancel()
        continuousModeJob?.cancel()
        activeVoiceSessionToken++
        recognizedTextDelivered = false
        speechServiceReady = false
        hasAttemptedAudioFallback = false
        lastSubmittedText = null
        speechSessionStartedAtMs = System.currentTimeMillis()
        _streamingMessage.value = null
        _isPermissionError.value = false
        _errorMessage.value = null
        _liveTranscript.value = ""
        _audioAmplitude.value = 0f
        _voiceState.value = VoiceState.LISTENING

        val lang = _settings.value.language
        _diagnostics.value = _diagnostics.value.copy(
            selectedLanguage = "${lang.displayName} (${lang.speechCode})",
            isSpeechRecognizerAvailable = speechRecognizer.isRecognitionAvailable,
            recordingStatus = "Initializing..."
        )
        addDiagnosticLog("Voice session #$activeVoiceSessionToken started (${lang.displayName})")

        // Prefer SpeechRecognizer first; AudioRecord runs sequentially ONLY if unavailable or after SpeechRecognizer fails/hangs.
        if (speechRecognizer.isRecognitionAvailable) {
            isRecordingFallbackActive = false
            _isFallbackRecording.value = false
            val preferOffline = _settings.value.intelligenceMode == IntelligenceMode.OFFLINE_FIRST
            val sessionToken = activeVoiceSessionToken
            speechRecognizer.startListening(lang, _settings.value.autoLanguageSwitch, preferOffline)
            // Watchdog: if SpeechRecognizer never calls onReadyForSpeech/onError within 3.5s, fall back cleanly
            readyWatchdogJob = viewModelScope.launch {
                delay(3500)
                if (sessionToken == activeVoiceSessionToken && !speechServiceReady && !recognizedTextDelivered &&
                    _voiceState.value == VoiceState.LISTENING && !isRecordingFallbackActive
                ) {
                    addDiagnosticLog("SpeechRecognizer did not become ready in 3.5s; triggering fallback")
                    speechRecognizer.cancelListening()
                    handleSpeechRecognizerFailure(
                        SpeechRecognitionError(
                            code = android.speech.SpeechRecognizer.ERROR_CLIENT,
                            category = SpeechErrorCategory.SERVICE_UNAVAILABLE,
                            message = "Android speech service did not respond.",
                            canFallbackToAudioRecord = true
                        ),
                        null
                    )
                }
            }
        } else {
            hasAttemptedAudioFallback = true
            startAudioRecordFallback(autoStopWithVad = false)
        }
    }

    fun stopListening() {
        addDiagnosticLog("Stopping listening session #$activeVoiceSessionToken")
        readyWatchdogJob?.cancel()
        if (isRecordingFallbackActive) {
            finalizeAudioRecordFallback("Recording stopped by user")
        } else {
            _voiceState.value = VoiceState.TRANSCRIBING
            speechRecognizer.stopListening()
            startFinalResultTimeout()
        }
    }

    fun onAppBackgrounded() {
        if (_voiceState.value == VoiceState.LISTENING || _voiceState.value == VoiceState.TRANSCRIBING) {
            cancelListening()
        }
    }

    fun cancelListening() {
        activeVoiceSessionToken++
        activeTranscriptionJob?.cancel()
        readyWatchdogJob?.cancel()
        stopListeningTimeoutJob?.cancel()
        audioFallbackVadJob?.cancel()
        geminiService.cancelInFlightCalls()
        lastSubmittedText = null
        addDiagnosticLog("Voice session cancelled")
        speechRecognizer.cancelListening()
        if (isRecordingFallbackActive) {
            audioRecorder.cancelRecording()
            isRecordingFallbackActive = false
            _isFallbackRecording.value = false
        }
        _diagnostics.value = _diagnostics.value.copy(recordingStatus = "Cancelled")
        _voiceState.value = VoiceState.IDLE
        _liveTranscript.value = ""
        _audioAmplitude.value = 0f
    }

    fun stopSpeaking() {
        ttsHelper?.stop()
        if (_voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = if (_pendingApproval.value != null) VoiceState.AWAITING_APPROVAL else VoiceState.IDLE
            addDiagnosticLog("Speech playback interrupted")
        }
    }

    fun cancelProcessing() {
        activeTaskJob?.cancel()
        activeTranscriptionJob?.cancel()
        geminiService.cancelInFlightCalls()
        activeVoiceSessionToken++
        readyWatchdogJob?.cancel()
        stopListeningTimeoutJob?.cancel()
        lastSubmittedText = null
        _streamingMessage.value = null
        _activeAgent.value = null
        _liveTranscript.value = ""
        _voiceState.value = VoiceState.IDLE
        addDiagnosticLog("Active task processing cancelled")
    }

    fun retryLastAction() {
        _errorMessage.value = null
        lastSubmittedText = null
        if (!lastFailureWasVoice && !lastAttemptedQuery.isNullOrBlank() && !_isPermissionError.value) {
            processUserQuery(lastAttemptedQuery!!)
        } else {
            startListening()
        }
    }

    fun replayMessage(message: ChatMessage) {
        if (message.text.isNotBlank()) {
            stopSpeaking()
            cancelListening()
            val speakLang = AppLanguage.detectFromText(message.text, fallback = message.language)
            ttsHelper?.speak(
                text = geminiService.sanitizeForSpeech(message.text),
                language = speakLang,
                rate = _settings.value.speechRate,
                pitch = _settings.value.speechPitch,
                dedupeKey = "replay_${message.id}_${System.currentTimeMillis() / 1000}"
            )
        }
    }

    fun submitTextQuery(query: String) {
        val cleaned = query.trim()
        if (cleaned.isBlank() && _pendingAttachment.value == null) return
        when (_voiceState.value) {
            VoiceState.SPEAKING -> stopSpeaking()
            VoiceState.LISTENING -> cancelListening()
            VoiceState.TRANSCRIBING, VoiceState.PLANNING, VoiceState.PROCESSING -> return
            else -> Unit
        }
        val now = System.currentTimeMillis()
        if (cleaned.isNotBlank() && cleaned.equals(lastSubmittedText, ignoreCase = true) && (now - lastSubmittedAtMs) < 900L && _pendingAttachment.value == null) {
            return
        }
        lastSubmittedText = cleaned
        lastSubmittedAtMs = now
        lastFailureWasVoice = false
        _diagnostics.value = _diagnostics.value.copy(
            lastEngineUsed = "Text / Workflow Input",
            lastRecognizedTranscript = cleaned
        )
        processUserQuery(cleaned.ifBlank { "Please analyze the attached file." })
    }

    fun attachImageUri(uri: Uri) {
        viewModelScope.launch {
            val payload = loadAttachment(uri, forceImage = true)
            if (payload != null) {
                _pendingAttachment.value = payload
                addDiagnosticLog("Attached image: ${payload.name} (${payload.sizeBytes / 1024} KB)")
            } else {
                _errorMessage.value = "Could not load selected image."
            }
        }
    }

    fun attachDocumentUri(uri: Uri) {
        viewModelScope.launch {
            val payload = loadAttachment(uri, forceImage = false)
            if (payload != null) {
                _pendingAttachment.value = payload
                addDiagnosticLog("Attached document: ${payload.name} (${payload.sizeBytes / 1024} KB)")
            } else {
                _errorMessage.value = "Could not read selected document. Try TXT, CSV, JSON, MD, or code files."
            }
        }
    }

    fun clearPendingAttachment() {
        _pendingAttachment.value = null
    }

    private suspend fun loadAttachment(uri: Uri, forceImage: Boolean): AttachmentPayload? = withContext(Dispatchers.IO) {
        try {
            val resolver = getApplication<Application>().contentResolver
            val mimeType = resolver.getType(uri) ?: if (forceImage) "image/jpeg" else "text/plain"
            var displayName = if (forceImage) "image.jpg" else "document.txt"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) displayName = cursor.getString(idx) ?: displayName
                }
            }

            if (forceImage || mimeType.startsWith("image/")) {
                val inputStream = resolver.openInputStream(uri) ?: return@withContext null
                val original = inputStream.use { BitmapFactory.decodeStream(it) } ?: return@withContext null
                val maxDim = 1024
                val scale = minOf(1f, maxDim.toFloat() / maxOf(original.width, original.height).toFloat())
                val resized = if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        original,
                        (original.width * scale).toInt().coerceAtLeast(1),
                        (original.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                } else original
                val out = ByteArrayOutputStream()
                resized.compress(Bitmap.CompressFormat.JPEG, 82, out)
                val bytes = out.toByteArray()
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                AttachmentPayload(
                    name = displayName,
                    mimeType = "image/jpeg",
                    isImage = true,
                    base64Data = b64,
                    sizeBytes = bytes.size.toLong()
                )
            } else {
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
                if (bytes.size > MAX_ATTACHMENT_BYTES) {
                    val truncated = String(bytes, 0, MAX_ATTACHMENT_BYTES.toInt(), Charsets.UTF_8)
                    AttachmentPayload(displayName, mimeType, false, textContent = truncated, sizeBytes = bytes.size.toLong())
                } else {
                    AttachmentPayload(displayName, mimeType, false, textContent = String(bytes, Charsets.UTF_8), sizeBytes = bytes.size.toLong())
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed loading attachment", e)
            null
        }
    }

    private fun processUserQuery(
        query: String,
        detectedLanguage: AppLanguage? = null,
        isVoiceInput: Boolean = false
    ) {
        lastAttemptedQuery = query
        lastFailureWasVoice = isVoiceInput
        val currentSettings = _settings.value
        val effectiveUserLang = detectedLanguage ?: if (currentSettings.autoLanguageSwitch) {
            AppLanguage.detectFromText(query, fallback = currentSettings.language)
        } else {
            currentSettings.language
        }
        activeRequestLanguage = effectiveUserLang
        _diagnostics.value = _diagnostics.value.copy(
            accuracy = _diagnostics.value.accuracy.recordInputSource(isVoice = isVoiceInput)
        )
        val attachment = _pendingAttachment.value
        _pendingAttachment.value = null
        _errorMessage.value = null
        _voiceState.value = VoiceState.PLANNING

        activeTaskJob?.cancel()
        _streamingMessage.value = null
        activeTaskJob = viewModelScope.launch {
            // Read prior history BEFORE persisting the current turn so Gemini never receives it twice
            val priorHistory = repository.messages.first()
            val userMessage = ChatMessage(
                text = query,
                isUser = true,
                language = effectiveUserLang,
                attachmentLabel = attachment?.name
            )
            repository.saveMessage(userMessage)

            val streamMsgId = java.util.UUID.randomUUID().toString()
            val sentenceBuffer = SentenceStreamBuffer()
            var queuedAnyTtsChunk = false
            var streamHasStartedSpeaking = false
            val streamLock = Any()

            try {
                val outcome = orchestrator.executeQuery(
                    query = query,
                    history = priorHistory,
                    settings = currentSettings.copy(language = effectiveUserLang),
                    pluginOverrides = pluginOverridesFlow.value,
                    attachment = attachment,
                    onPlanUpdated = { updatedPlan ->
                        _activeTaskPlan.value = updatedPlan
                        val running = updatedPlan.steps.firstOrNull { it.status == com.example.data.model.StepStatus.RUNNING }
                        if (running != null) {
                            _activeAgent.value = running.agent
                            _voiceState.value = VoiceState.PROCESSING
                        }
                    },
                    onStreamChunk = { accumulatedText, deltaText, agent ->
                        if (accumulatedText.isNotBlank()) {
                            val liveLang = if (currentSettings.autoLanguageSwitch) {
                                AppLanguage.detectFromText(accumulatedText, fallback = effectiveUserLang)
                            } else {
                                effectiveUserLang
                            }
                            _streamingMessage.value = ChatMessage(
                                id = streamMsgId,
                                text = accumulatedText,
                                isUser = false,
                                language = liveLang,
                                agentRole = agent
                            )
                            _activeAgent.value = agent
                            if (_voiceState.value == VoiceState.PLANNING) {
                                _voiceState.value = VoiceState.PROCESSING
                            }
                        }

                        if (currentSettings.autoSpeak && deltaText.isNotEmpty()) {
                            val readySentences = synchronized(streamLock) {
                                sentenceBuffer.append(deltaText)
                            }
                            for (rawSentence in readySentences) {
                                val cleanSentence = geminiService.sanitizeForSpeech(rawSentence)
                                if (cleanSentence.isNotBlank()) {
                                    val speakLang = AppLanguage.detectFromText(cleanSentence, fallback = effectiveUserLang)
                                    val flush = !queuedAnyTtsChunk
                                    val ok = ttsHelper?.speakChunk(
                                        text = cleanSentence,
                                        language = speakLang,
                                        rate = currentSettings.speechRate,
                                        pitch = currentSettings.speechPitch,
                                        flushFirst = flush
                                    ) == true
                                    if (ok) {
                                        queuedAnyTtsChunk = true
                                        if (!streamHasStartedSpeaking) {
                                            streamHasStartedSpeaking = true
                                            _voiceState.value = VoiceState.SPEAKING
                                        }
                                    }
                                }
                            }
                        }
                    }
                )

                // Save complete response to Room before clearing the streaming overlay so UI never flickers
                _activeTaskPlan.value = outcome.plan
                _activeAgent.value = outcome.primaryAgent
                _pendingApproval.value = outcome.pendingApproval
                _diagnostics.value = _diagnostics.value.copy(
                    accuracy = _diagnostics.value.accuracy.recordIntentRoute(outcome.plan.steps.firstOrNull()?.actionType)
                )
                refreshTelemetry()

                val replyLang = if (currentSettings.autoLanguageSwitch) {
                    AppLanguage.detectFromText(outcome.replyText, fallback = effectiveUserLang)
                } else {
                    effectiveUserLang
                }

                val botMessage = ChatMessage(
                    id = streamMsgId,
                    text = outcome.replyText,
                    isUser = false,
                    language = replyLang,
                    isError = outcome.errorOccurred,
                    toolType = outcome.toolType,
                    agentRole = outcome.primaryAgent,
                    sources = outcome.sources,
                    taskId = outcome.plan.id
                )
                repository.saveMessage(botMessage)
                _streamingMessage.value = null

                val speakText = geminiService.sanitizeForSpeech(outcome.replyText)
                if (outcome.pendingApproval != null) {
                    _voiceState.value = VoiceState.AWAITING_APPROVAL
                    if (currentSettings.autoSpeak && speakText.isNotBlank()) {
                        ttsHelper?.speak(
                            text = speakText,
                            language = replyLang,
                            rate = currentSettings.speechRate,
                            pitch = currentSettings.speechPitch,
                            dedupeKey = botMessage.id
                        )
                    }
                } else if (outcome.errorOccurred) {
                    if (queuedAnyTtsChunk) ttsHelper?.stop()
                    _errorMessage.value = outcome.replyText
                    _voiceState.value = VoiceState.ERROR
                } else if (currentSettings.autoSpeak && speakText.isNotBlank()) {
                    if (queuedAnyTtsChunk) {
                        val remainder = synchronized(streamLock) { sentenceBuffer.flush() }
                        val cleanRemainder = remainder?.let { geminiService.sanitizeForSpeech(it) }.orEmpty()
                        if (cleanRemainder.isNotBlank()) {
                            val remLang = AppLanguage.detectFromText(cleanRemainder, fallback = replyLang)
                            ttsHelper?.speakChunk(
                                text = cleanRemainder,
                                language = remLang,
                                rate = currentSettings.speechRate,
                                pitch = currentSettings.speechPitch,
                                flushFirst = false
                            )
                        }
                        if (_voiceState.value != VoiceState.ERROR) {
                            _voiceState.value = VoiceState.SPEAKING
                        }
                    } else {
                        ttsHelper?.speak(
                            text = speakText,
                            language = replyLang,
                            rate = currentSettings.speechRate,
                            pitch = currentSettings.speechPitch,
                            dedupeKey = botMessage.id
                        )
                        if (_voiceState.value != VoiceState.ERROR) {
                            _voiceState.value = VoiceState.SPEAKING
                        }
                    }
                } else {
                    _voiceState.value = VoiceState.IDLE
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _streamingMessage.value = null
                throw e
            } catch (e: Exception) {
                _streamingMessage.value = null
                Log.e(TAG, "Orchestration error: ${GeminiService.sanitizeErrorMessage(e.message)}")
                _errorMessage.value = GeminiService.sanitizeErrorMessage(e.localizedMessage ?: "Unexpected execution error.")
                _voiceState.value = VoiceState.ERROR
            }
        }
    }

    fun resolvePendingApproval(approved: Boolean) {
        val approval = _pendingApproval.value ?: return
        val plan = _activeTaskPlan.value ?: return
        _pendingApproval.value = null
        _voiceState.value = VoiceState.PROCESSING

        activeTaskJob = viewModelScope.launch {
            val outcome = orchestrator.resolveApproval(
                plan = plan,
                stepId = approval.stepId,
                approved = approved,
                history = repository.messages.first(),
                settings = _settings.value,
                pluginOverrides = pluginOverridesFlow.value,
                onPlanUpdated = { _activeTaskPlan.value = it }
            )
            val replyLang = AppLanguage.detectFromText(outcome.replyText, fallback = _settings.value.language)
            val botMsg = ChatMessage(
                text = outcome.replyText,
                isUser = false,
                language = replyLang,
                isError = outcome.errorOccurred,
                toolType = outcome.toolType,
                agentRole = outcome.primaryAgent,
                taskId = outcome.plan.id
            )
            repository.saveMessage(botMsg)
            if (_settings.value.autoSpeak && !outcome.errorOccurred) {
                ttsHelper?.speak(
                    text = geminiService.sanitizeForSpeech(outcome.replyText),
                    language = replyLang,
                    rate = _settings.value.speechRate,
                    pitch = _settings.value.speechPitch,
                    dedupeKey = botMsg.id
                )
            } else {
                _voiceState.value = if (outcome.errorOccurred) VoiceState.ERROR else VoiceState.IDLE
            }
        }
    }

    private fun handleSpeechFinished() {
        if (_settings.value.continuousConversation && _pendingApproval.value == null) {
            continuousModeJob?.cancel()
            continuousModeJob = viewModelScope.launch {
                delay(700)
                if (_voiceState.value == VoiceState.IDLE) {
                    addDiagnosticLog("Continuous mode restarting listener")
                    startListening()
                }
            }
        }
    }

    // --- Settings Persistence ---
    private fun persistSettings(transform: (VoiceSettings) -> VoiceSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        viewModelScope.launch { repository.saveSettings(updated) }
    }

    fun updateLanguage(language: AppLanguage) {
        persistSettings { it.copy(language = language) }
        _diagnostics.value = _diagnostics.value.copy(
            selectedLanguage = "${language.displayName} (${language.speechCode})"
        )
        addDiagnosticLog("Language changed to ${language.displayName} (${language.speechCode})")
        stopSpeaking()
    }

    fun updatePersonality(personality: VoicePersonality) {
        persistSettings {
            it.copy(
                personality = personality,
                speechRate = personality.defaultRate,
                speechPitch = personality.defaultPitch
            )
        }
        addDiagnosticLog("Voice personality: ${personality.displayName}")
    }

    fun updateSpeechRate(rate: Float) = persistSettings { it.copy(speechRate = rate) }
    fun updateSpeechPitch(pitch: Float) = persistSettings { it.copy(speechPitch = pitch) }
    fun toggleContinuousConversation() = persistSettings { it.copy(continuousConversation = !it.continuousConversation) }
    fun toggleAutoSpeak() = persistSettings { it.copy(autoSpeak = !it.autoSpeak) }
    fun toggleAutoLanguageSwitch() = persistSettings { it.copy(autoLanguageSwitch = !it.autoLanguageSwitch) }
    fun toggleWakePhrase() = persistSettings { it.copy(wakePhraseEnabled = !it.wakePhraseEnabled) }
    fun updateIntelligenceMode(mode: IntelligenceMode) = persistSettings { it.copy(intelligenceMode = mode) }
    fun updateThemeMode(mode: ThemeMode) = persistSettings { it.copy(themeMode = mode) }

    // --- Memory & Reminders CRUD ---
    fun addOrUpdateMemory(title: String, content: String, category: MemoryCategory, tags: String, id: String? = null) {
        if (title.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            val existing = if (id != null) memories.value.firstOrNull { it.id == id } else null
            val record = MemoryRecord(
                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                title = title.trim(),
                content = content.trim(),
                category = category,
                tags = tags.trim(),
                isApproved = existing?.isApproved ?: true,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
            repository.saveMemory(record)
            repository.recordAudit("Memory Agent", "UPSERT_MEMORY", "OK", record.title)
        }
    }

    fun toggleMemoryApproved(memory: MemoryRecord) {
        viewModelScope.launch {
            repository.saveMemory(memory.copy(isApproved = !memory.isApproved, updatedAt = System.currentTimeMillis()))
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            repository.deleteMemory(id)
            repository.recordAudit("Memory Agent", "DELETE_MEMORY", "OK", "Removed memory record")
        }
    }

    fun toggleReminderDone(reminderId: String) {
        viewModelScope.launch {
            reminders.value.firstOrNull { it.id == reminderId }?.let { item ->
                repository.saveReminder(item.copy(isDone = !item.isDone))
            }
        }
    }

    fun deleteReminder(reminderId: String) {
        viewModelScope.launch {
            repository.deleteReminder(reminderId)
        }
    }

    fun addManualReminder(title: String, timeDesc: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            repository.saveReminder(
                ReminderItem(
                    title = title.trim(),
                    timeDescription = if (timeDesc.isNotBlank()) timeDesc.trim() else "Upcoming"
                )
            )
            repository.recordAudit("Personal Assistant", "ADD_REMINDER", "OK", title.trim())
        }
    }

    // --- Plugins, Telemetry, Audit & Actions ---
    fun togglePlugin(pluginId: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.setPluginEnabled(pluginId, enabled)
            repository.recordAudit("Security", "TOGGLE_PLUGIN", "OK", "$pluginId -> $enabled")
        }
    }

    fun refreshTelemetry() {
        _telemetry.value = systemMonitor.snapshot()
    }

    fun openSystemSettings(section: String) {
        val res = actionExecutor.openSystemSettings(section)
        if (res.isFailure) {
            _errorMessage.value = res.exceptionOrNull()?.localizedMessage
        }
    }

    fun clearAuditLogs() {
        viewModelScope.launch { repository.clearAuditLogs() }
    }

    fun clearTaskHistory() {
        viewModelScope.launch {
            repository.clearTasks()
            _activeTaskPlan.value = null
        }
    }

    fun clearConversation() {
        stopSpeaking()
        cancelListening()
        activeTaskJob?.cancel()
        _pendingApproval.value = null
        _pendingAttachment.value = null
        _errorMessage.value = null
        _voiceState.value = VoiceState.IDLE
        viewModelScope.launch {
            repository.clearMessages()
            seedWelcomeMessage()
        }
        addDiagnosticLog("Conversation cleared")
    }

    fun dismissError() {
        _errorMessage.value = null
        if (_voiceState.value == VoiceState.ERROR) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    override fun onCleared() {
        super.onCleared()
        activeTaskJob?.cancel()
        activeTranscriptionJob?.cancel()
        continuousModeJob?.cancel()
        stopListeningTimeoutJob?.cancel()
        readyWatchdogJob?.cancel()
        audioFallbackVadJob?.cancel()
        geminiService.cancelInFlightCalls()
        geminiService.onDiagnosticUpdate = null
        geminiService.onPerformanceUpdate = null
        _streamingMessage.value = null
        speechRecognizer.release()
        audioRecorder.onRmsChanged = null
        audioRecorder.onError = null
        audioRecorder.cancelRecording()
        ttsHelper?.shutdown()
        ttsHelper = null
    }
}
