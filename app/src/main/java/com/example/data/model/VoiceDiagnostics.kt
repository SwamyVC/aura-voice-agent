package com.example.data.model

data class LanguageAccuracyStats(
    val languageCode: String,
    val displayName: String,
    val voiceAttempts: Int = 0,
    val voiceSuccesses: Int = 0,
    val apiCalls: Int = 0,
    val apiSuccesses: Int = 0,
    val totalTtftMs: Long = 0L,
    val ttftSamples: Int = 0,
    val totalResponseMs: Long = 0L,
    val responseSamples: Int = 0
) {
    val speechSuccessRatePercent: Int?
        get() = if (voiceAttempts > 0) (voiceSuccesses * 100) / voiceAttempts else null

    val apiSuccessRatePercent: Int?
        get() = if (apiCalls > 0) (apiSuccesses * 100) / apiCalls else null

    val avgTtftMs: Long?
        get() = if (ttftSamples > 0) totalTtftMs / ttftSamples else null

    val avgTotalMs: Long?
        get() = if (responseSamples > 0) totalResponseMs / responseSamples else null
}

/**
 * Rolling telemetry collected exclusively from real runtime interactions on this device.
 * Never seeded with synthetic/mock test figures.
 */
data class AccuracyTelemetry(
    val dataOriginLabel: String = "Live Device Session",
    val voiceAttempts: Int = 0,
    val voiceSuccesses: Int = 0,
    val transcriptCorrections: Int = 0,
    val typedRequests: Int = 0,
    val spokenRequests: Int = 0,
    val intentLocalCount: Int = 0,
    val intentCloudCount: Int = 0,
    val intentClarifyCount: Int = 0,
    val apiCalls: Int = 0,
    val apiSuccesses: Int = 0,
    val apiFailures: Int = 0,
    val totalTtftMs: Long = 0L,
    val ttftSamples: Int = 0,
    val totalResponseMs: Long = 0L,
    val responseSamples: Int = 0,
    val perLanguage: Map<String, LanguageAccuracyStats> = emptyMap()
) {
    val hasLiveMeasurements: Boolean
        get() = voiceAttempts > 0 || apiCalls > 0 || typedRequests > 0 || spokenRequests > 0

    val speechSuccessRatePercent: Int?
        get() = if (voiceAttempts > 0) (voiceSuccesses * 100) / voiceAttempts else null

    val transcriptCorrectionRatePercent: Int?
        get() = if (voiceSuccesses > 0) (transcriptCorrections * 100) / voiceSuccesses else null

    val apiSuccessRatePercent: Int?
        get() = if (apiCalls > 0) (apiSuccesses * 100) / apiCalls else null

    val apiFailureRatePercent: Int?
        get() = if (apiCalls > 0) (apiFailures * 100) / apiCalls else null

    val avgTtftMs: Long?
        get() = if (ttftSamples > 0) totalTtftMs / ttftSamples else null

    val avgTotalMs: Long?
        get() = if (responseSamples > 0) totalResponseMs / responseSamples else null

    val totalIntents: Int
        get() = intentLocalCount + intentCloudCount + intentClarifyCount

    fun recordSpeechOutcome(language: AppLanguage, success: Boolean, corrected: Boolean = false): AccuracyTelemetry {
        val currentLang = perLanguage[language.code] ?: LanguageAccuracyStats(language.code, language.displayName)
        val updatedLang = currentLang.copy(
            voiceAttempts = currentLang.voiceAttempts + 1,
            voiceSuccesses = currentLang.voiceSuccesses + if (success) 1 else 0
        )
        return copy(
            voiceAttempts = voiceAttempts + 1,
            voiceSuccesses = voiceSuccesses + if (success) 1 else 0,
            transcriptCorrections = transcriptCorrections + if (success && corrected) 1 else 0,
            perLanguage = perLanguage + (language.code to updatedLang)
        )
    }

    fun recordInputSource(isVoice: Boolean): AccuracyTelemetry = copy(
        spokenRequests = spokenRequests + if (isVoice) 1 else 0,
        typedRequests = typedRequests + if (!isVoice) 1 else 0
    )

    fun recordIntentRoute(actionType: String?): AccuracyTelemetry = when (actionType) {
        "CLARIFY" -> copy(intentClarifyCount = intentClarifyCount + 1)
        "LLM_SYNTHESIS", "WEB_RESEARCH", "WEATHER" -> copy(intentCloudCount = intentCloudCount + 1)
        null -> this
        else -> copy(intentLocalCount = intentLocalCount + 1)
    }

    fun recordApiOutcome(
        language: AppLanguage,
        success: Boolean,
        firstTokenMs: Long,
        totalResponseMs: Long
    ): AccuracyTelemetry {
        val currentLang = perLanguage[language.code] ?: LanguageAccuracyStats(language.code, language.displayName)
        val addTtft = success && firstTokenMs > 0L
        val addTotal = totalResponseMs > 0L
        val updatedLang = currentLang.copy(
            apiCalls = currentLang.apiCalls + 1,
            apiSuccesses = currentLang.apiSuccesses + if (success) 1 else 0,
            totalTtftMs = currentLang.totalTtftMs + if (addTtft) firstTokenMs else 0L,
            ttftSamples = currentLang.ttftSamples + if (addTtft) 1 else 0,
            totalResponseMs = currentLang.totalResponseMs + if (addTotal) totalResponseMs else 0L,
            responseSamples = currentLang.responseSamples + if (addTotal) 1 else 0
        )
        return copy(
            apiCalls = apiCalls + 1,
            apiSuccesses = apiSuccesses + if (success) 1 else 0,
            apiFailures = apiFailures + if (!success) 1 else 0,
            totalTtftMs = this.totalTtftMs + if (addTtft) firstTokenMs else 0L,
            ttftSamples = ttftSamples + if (addTtft) 1 else 0,
            totalResponseMs = this.totalResponseMs + if (addTotal) totalResponseMs else 0L,
            responseSamples = responseSamples + if (addTotal) 1 else 0,
            perLanguage = perLanguage + (language.code to updatedLang)
        )
    }
}

data class VoiceDiagnostics(
    val hasMicPermission: Boolean = false,
    val isMicAvailable: Boolean = true,
    val isSpeechRecognizerAvailable: Boolean = false,
    val selectedLanguage: String = "English (en-US)",
    val recordingStatus: String = "Idle",
    val activeEngine: String = "Hybrid (SpeechRecognizer -> AudioRecord + Gemini)",
    val lastEngineUsed: String = "None",
    val callbackStatus: String = "Idle",
    val lastRecordingDurationMs: Long = 0L,
    val lastAudioSizeBytes: Int = 0,
    val lastPeakAmplitude: Float = 0f,
    val lastRecognizedTranscript: String = "",
    val geminiRequestStatus: String = "Idle",
    val geminiResponseStatus: String = "None",
    val apiErrorCategory: String = "NONE",
    val lastHttpStatus: Int? = null,
    val lastFailureReason: String = "",
    val speechRecognitionMs: Long = 0L,
    val geminiRequestSendMs: Long = 0L,
    val geminiFirstTokenMs: Long = 0L,
    val geminiTotalResponseMs: Long = 0L,
    val ttsStatus: String = "Initializing",
    val currentStep: String = "Ready",
    val accuracy: AccuracyTelemetry = AccuracyTelemetry(),
    val recentLogs: List<String> = emptyList()
)
