package com.example.data.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.example.data.model.AppLanguage
import java.util.concurrent.atomic.AtomicLong

enum class SpeechErrorCategory {
    PERMISSION_DENIED,
    MIC_UNAVAILABLE,
    AUDIO_ERROR,
    NO_SPEECH,
    NETWORK_ERROR,
    LANGUAGE_UNSUPPORTED,
    SERVICE_UNAVAILABLE,
    SERVICE_BUSY,
    CLIENT_ERROR,
    SERVER_ERROR,
    UNKNOWN
}

data class SpeechRecognitionError(
    val code: Int,
    val category: SpeechErrorCategory,
    val message: String,
    val canFallbackToAudioRecord: Boolean
)

class SpeechRecognizerHelper(private val context: Context) {
    companion object {
        private const val TAG = "SpeechRecognizerHelper"

        // Explicit constants for API 31+ / 33+ error codes (safe on minSdk 24)
        private const val ERROR_TOO_MANY_REQUESTS = 10
        private const val ERROR_SERVER_DISCONNECTED = 11
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
        private const val ERROR_CANNOT_CHECK_SUPPORT = 14

        fun mapError(error: Int, language: AppLanguage): SpeechRecognitionError {
            return when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.PERMISSION_DENIED,
                    message = "Microphone permission denied. Please grant audio access.",
                    canFallbackToAudioRecord = false
                )
                SpeechRecognizer.ERROR_AUDIO -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.AUDIO_ERROR,
                    message = "Audio recording error from speech service. Check microphone availability.",
                    canFallbackToAudioRecord = true
                )
                SpeechRecognizer.ERROR_NO_MATCH -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.NO_SPEECH,
                    message = "No speech matched in ${language.displayName}.",
                    canFallbackToAudioRecord = true
                )
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.NO_SPEECH,
                    message = "No speech detected within the listening window.",
                    canFallbackToAudioRecord = true
                )
                SpeechRecognizer.ERROR_NETWORK -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.NETWORK_ERROR,
                    message = "Network error during speech recognition.",
                    canFallbackToAudioRecord = false
                )
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.NETWORK_ERROR,
                    message = "Speech recognition network timed out.",
                    canFallbackToAudioRecord = false
                )
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.SERVICE_BUSY,
                    message = "Speech recognition service is busy.",
                    canFallbackToAudioRecord = true
                )
                SpeechRecognizer.ERROR_SERVER, ERROR_SERVER_DISCONNECTED -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.SERVER_ERROR,
                    message = "Speech recognition server error.",
                    canFallbackToAudioRecord = true
                )
                ERROR_TOO_MANY_REQUESTS -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.SERVICE_BUSY,
                    message = "Speech recognition service is temporarily throttled.",
                    canFallbackToAudioRecord = true
                )
                ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.LANGUAGE_UNSUPPORTED,
                    message = "${language.displayName} (${language.speechCode}) is not supported by the device's speech service.",
                    canFallbackToAudioRecord = true
                )
                ERROR_CANNOT_CHECK_SUPPORT -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.LANGUAGE_UNSUPPORTED,
                    message = "Unable to verify ${language.displayName} support in the speech service.",
                    canFallbackToAudioRecord = true
                )
                SpeechRecognizer.ERROR_CLIENT -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.CLIENT_ERROR,
                    message = "Speech recognizer client error.",
                    canFallbackToAudioRecord = true
                )
                else -> SpeechRecognitionError(
                    code = error,
                    category = SpeechErrorCategory.UNKNOWN,
                    message = "Speech recognition error (code $error).",
                    canFallbackToAudioRecord = true
                )
            }
        }
        /**
         * Rejects empty, punctuation-only, or pure-symbol noise results.
         */
        fun isUsableTranscript(raw: String?): Boolean {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return false
            // Must contain at least one letter or digit in Latin, Devanagari, or Kannada scripts
            return trimmed.any { ch ->
                ch.isLetterOrDigit() || ch.code in 0x0900..0x097F || ch.code in 0x0C80..0x0CFF
            }
        }

        /**
         * Collapses accidental duplicate consecutive phrases returned by some OEM recognizers
         * (e.g., "open camera open camera open camera" -> "open camera", or
         * "set a reminder set a reminder for 5 pm" -> "set a reminder for 5 pm")
         * while preserving genuine single-word emphasis.
         */
        fun deduplicateTranscript(raw: String): String {
            var normalized = raw
                .replace(Regex("[\\u200B-\\u200D\\uFEFF]"), "")
                .replace(Regex("\\s+"), " ")
                .replace(Regex("\\s+([,.?!।])"), "$1")
                .trim()
            if (normalized.isEmpty()) return normalized

            var words = normalized.split(" ").toMutableList()

            // 1. Collapse exact k-way full-phrase repeats (k >= 2, phrase length >= 2 distinct words)
            var reducedFull = true
            while (reducedFull && words.size >= 4) {
                reducedFull = false
                for (phraseLen in 2..(words.size / 2)) {
                    if (words.size % phraseLen != 0) continue
                    val first = words.take(phraseLen)
                    val distinctCount = first.map { it.trimEnd(',', '.', '?', '!', '।').lowercase() }.distinct().size
                    if (distinctCount < 2) continue // Preserve genuine single-word repeats like "ha ha ha ha" or "no no no no"
                    var allMatch = true
                    var offset = phraseLen
                    while (offset < words.size) {
                        for (j in 0 until phraseLen) {
                            val a = first[j].trimEnd(',', '.', '?', '!', '।')
                            val b = words[offset + j].trimEnd(',', '.', '?', '!', '।')
                            if (!a.equals(b, ignoreCase = true)) {
                                allMatch = false
                                break
                            }
                        }
                        if (!allMatch) break
                        offset += phraseLen
                    }
                    if (allMatch) {
                        words = first.toMutableList()
                        reducedFull = true
                        break
                    }
                }
            }

            // 2. Collapse adjacent duplicated multi-word n-grams (2..6 words, >= 2 distinct words)
            var changed = true
            while (changed) {
                changed = false
                val maxN = (words.size / 2).coerceAtMost(6)
                outer@ for (n in maxN downTo 2) {
                    var i = 0
                    while (i + 2 * n <= words.size) {
                        val segmentDistinct = (0 until n)
                            .map { words[i + it].trimEnd(',', '.', '?', '!', '।').lowercase() }
                            .distinct().size
                        if (segmentDistinct < 2) {
                            i++
                            continue
                        }
                        var match = true
                        for (k in 0 until n) {
                            val a = words[i + k].trimEnd(',', '.', '?', '!', '।')
                            val b = words[i + n + k].trimEnd(',', '.', '?', '!', '।')
                            if (!a.equals(b, ignoreCase = true)) {
                                match = false
                                break
                            }
                        }
                        if (match) {
                            repeat(n) { words.removeAt(i + n) }
                            changed = true
                            break@outer
                        }
                        i++
                    }
                }
            }

            normalized = words.joinToString(" ").trim()
            return normalized
        }

        /**
         * Merges an incremental partial transcript with the previous partial using
         * suffix-prefix word overlap so brief pauses never duplicate OR delete valid spoken words.
         */
        fun mergePartialTranscript(previous: String, next: String): String {
            val prevClean = deduplicateTranscript(previous)
            val nextClean = deduplicateTranscript(next)
            if (prevClean.isBlank()) return nextClean
            if (nextClean.isBlank()) return prevClean

            val prevLower = prevClean.lowercase()
            val nextLower = nextClean.lowercase()
            if (nextLower == prevLower || nextLower.startsWith(prevLower)) return nextClean
            // If next is a strict prefix/substring of previous (e.g., partial briefly dropped tail words), preserve previous
            if (prevLower.contains(nextLower)) return prevClean

            val prevWords = prevClean.split(" ")
            val nextWords = nextClean.split(" ")

            // Check suffix-prefix word overlap (e.g. "check weather in delhi" + "in delhi tomorrow")
            val maxOverlap = minOf(prevWords.size, nextWords.size, 8)
            for (overlap in maxOverlap downTo 1) {
                var allMatch = true
                for (k in 0 until overlap) {
                    val pw = prevWords[prevWords.size - overlap + k].trimEnd(',', '.', '?', '!', '।')
                    val nw = nextWords[k].trimEnd(',', '.', '?', '!', '।')
                    if (!pw.equals(nw, ignoreCase = true)) {
                        allMatch = false
                        break
                    }
                }
                if (allMatch) {
                    val combined = prevWords + nextWords.drop(overlap)
                    return deduplicateTranscript(combined.joinToString(" "))
                }
            }

            // If next starts with the same opening word and is a genuine fuller/equal revision (e.g. spelling fix), prefer next
            if (nextWords.first().trimEnd(',', '.', '?', '!', '।')
                    .equals(prevWords.first().trimEnd(',', '.', '?', '!', '।'), ignoreCase = true)
            ) {
                return if (nextWords.size >= prevWords.size) nextClean else prevClean
            }

            // Detect continuation phrase after a pause (e.g. "open youtube and search" + "for kotlin tutorials")
            val continuationStarters = setOf(
                "and", "or", "for", "to", "in", "on", "at", "with", "about", "of", "from", "by", "that", "then",
                "और", "के", "को", "में", "पर", "से", "ಮತ್ತು", "ಗೆ", "ನಲ್ಲಿ"
            )
            val nextFirst = nextWords.first().trimEnd(',', '.', '?', '!', '।').lowercase()
            if (nextFirst in continuationStarters || prevClean.length > nextClean.length + 6) {
                return deduplicateTranscript("$prevClean $nextClean")
            }

            return nextClean
        }

        /**
         * Selects the highest-quality transcript across recognition candidates and confidence scores,
         * preserving longer usable partial transcripts if final results arrive truncated.
         */
        fun selectBestCandidate(
            candidates: List<String>?,
            confidences: FloatArray?,
            fallbackPartial: String
        ): String? {
            val cleanPartial = deduplicateTranscript(fallbackPartial).takeIf { isUsableTranscript(it) }.orEmpty()
            val scored = candidates.orEmpty().mapIndexedNotNull { idx, text ->
                val cleaned = deduplicateTranscript(text)
                if (!isUsableTranscript(cleaned)) return@mapIndexedNotNull null
                val conf = confidences?.getOrNull(idx)?.takeIf { it >= 0f } ?: (0.5f - (idx * 0.05f))
                Triple(cleaned, conf, idx)
            }

            if (scored.isEmpty()) {
                return cleanPartial.ifBlank { null }
            }

            val top = scored.maxWithOrNull(
                compareBy<Triple<String, Float, Int>> { (_, conf, _) ->
                    // Favor confidence strongly; break close ties by completeness (word count)
                    (conf * 100f).toInt() / 5
                }.thenBy { (text, _, _) ->
                    text.split(" ").size
                }.thenByDescending { (_, _, idx) -> -idx }
            )?.first ?: scored.first().first

            // If final result is dramatically shorter than a clean partial (e.g., cut off mid-pause), keep partial
            if (cleanPartial.isNotBlank() &&
                top.length < (cleanPartial.length * 0.65f) &&
                cleanPartial.lowercase().contains(top.lowercase())
            ) {
                return cleanPartial
            }
            return top
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    @Volatile
    private var isCurrentlyListening = false
    private var lastPartialTranscript = ""
    private var currentLanguage: AppLanguage = AppLanguage.ENGLISH
    private val sessionCounter = AtomicLong(0L)
    @Volatile
    private var activeSessionId = 0L

    var onPartialResultListener: ((String) -> Unit)? = null
    var onFinalResultListener: ((String) -> Unit)? = null
    var onErrorListener: ((SpeechRecognitionError, String?) -> Unit)? = null
    var onRmsChangedListener: ((Float) -> Unit)? = null
    var onEndOfSpeechListener: (() -> Unit)? = null
    var onReadyForSpeechListener: (() -> Unit)? = null
    var onCallbackStatusListener: ((String) -> Unit)? = null

    val isRecognitionAvailable: Boolean
        get() = try {
            SpeechRecognizer.isRecognitionAvailable(context) ||
                (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
        } catch (_: Exception) {
            false
        }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    fun startListening(
        language: AppLanguage,
        autoLanguageSwitch: Boolean = false,
        preferOffline: Boolean = false
    ): Long {
        val sessionId = sessionCounter.incrementAndGet()
        activeSessionId = sessionId
        currentLanguage = language

        runOnMain {
            if (activeSessionId != sessionId) return@runOnMain
            val hadExistingRecognizer = speechRecognizer != null
            cleanupRecognizerInternal()
            lastPartialTranscript = ""

            val standardAvailable = try {
                SpeechRecognizer.isRecognitionAvailable(context)
            } catch (_: Exception) {
                false
            }
            val onDeviceAvailable = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                try {
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                } catch (_: Exception) {
                    false
                }

            if (!standardAvailable && !onDeviceAvailable) {
                Log.w(TAG, "No SpeechRecognizer service available on this device")
                onCallbackStatusListener?.invoke("Unavailable")
                onErrorListener?.invoke(
                    SpeechRecognitionError(
                        code = -1,
                        category = SpeechErrorCategory.SERVICE_UNAVAILABLE,
                        message = "Speech recognition service is not available on this device.",
                        canFallbackToAudioRecord = true
                    ),
                    null
                )
                return@runOnMain
            }

            val startBlock = {
                if (activeSessionId == sessionId) {
                    try {
                        val useOnDevice = (preferOffline && onDeviceAvailable) || (!standardAvailable && onDeviceAvailable)
                        speechRecognizer = if (useOnDevice && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                        } else {
                            SpeechRecognizer.createSpeechRecognizer(context)
                        }.apply {
                            setRecognitionListener(createListener(sessionId, language))
                        }

                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.speechCode)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.speechCode)
                            // Pass ArrayList<String> (documented Android type) for multilingual / accent support
                            if (autoLanguageSwitch) {
                                putStringArrayListExtra(
                                    "android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES",
                                    arrayListOf("en-IN", "en-US", "hi-IN", "kn-IN")
                                )
                            } else if (language == AppLanguage.ENGLISH) {
                                putStringArrayListExtra(
                                    "android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES",
                                    arrayListOf("en-IN", "en-US")
                                )
                            }
                            if (preferOffline) {
                                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                            }
                            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2600L)
                            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                        }

                        isCurrentlyListening = true
                        onCallbackStatusListener?.invoke(
                            if (useOnDevice) "Starting On-Device (${language.speechCode})" else "Starting (${language.speechCode})"
                        )
                        speechRecognizer?.startListening(intent)
                        Log.d(TAG, "Session #$sessionId started (${language.speechCode}, onDevice=$useOnDevice, autoSwitch=$autoLanguageSwitch)")
                    } catch (e: Exception) {
                        Log.e(TAG, "Error starting speech recognition", e)
                        isCurrentlyListening = false
                        activeSessionId = -1L
                        onCallbackStatusListener?.invoke("Start Failed")
                        onErrorListener?.invoke(
                            SpeechRecognitionError(
                                code = SpeechRecognizer.ERROR_CLIENT,
                                category = SpeechErrorCategory.CLIENT_ERROR,
                                message = "Failed to start speech recognizer: ${e.localizedMessage ?: "unknown error"}",
                                canFallbackToAudioRecord = true
                            ),
                            null
                        )
                    }
                }
            }

            // Allow Android recognition binder a brief teardown window before re-binding on rapid taps
            if (hadExistingRecognizer) {
                mainHandler.postDelayed(startBlock, 120L)
            } else {
                startBlock()
            }
        }
        return sessionId
    }

    fun stopListening() {
        runOnMain {
            if (isCurrentlyListening) {
                isCurrentlyListening = false
                try {
                    onCallbackStatusListener?.invoke("Stopping (awaiting final)")
                    speechRecognizer?.stopListening()
                } catch (e: Exception) {
                    Log.e(TAG, "Error stopping speech recognizer", e)
                    cleanupRecognizerInternal()
                }
            }
        }
    }

    fun cancelListening() {
        activeSessionId = -1L
        lastPartialTranscript = ""
        runOnMain {
            try {
                speechRecognizer?.cancel()
            } catch (e: Exception) {
                Log.e(TAG, "Error cancelling speech recognizer", e)
            }
            cleanupRecognizerInternal()
            onCallbackStatusListener?.invoke("Cancelled")
        }
    }

    fun release() {
        cancelListening()
        mainHandler.removeCallbacksAndMessages(null)
        onPartialResultListener = null
        onFinalResultListener = null
        onErrorListener = null
        onRmsChangedListener = null
        onEndOfSpeechListener = null
        onReadyForSpeechListener = null
        onCallbackStatusListener = null
    }

    private fun cleanupRecognizerInternal() {
        isCurrentlyListening = false
        try {
            speechRecognizer?.destroy()
        } catch (e: Exception) {
            Log.e(TAG, "Error destroying speech recognizer", e)
        }
        speechRecognizer = null
        onRmsChangedListener?.invoke(0.0f)
    }

    private fun pickBestTranscript(results: Bundle?, fallbackPartial: String): String? {
        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val confidences = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
        return selectBestCandidate(matches, confidences, fallbackPartial)
    }

    private fun createListener(sessionId: Long, language: AppLanguage): RecognitionListener {
        return object : RecognitionListener {
            private fun isActive(): Boolean = activeSessionId == sessionId

            override fun onReadyForSpeech(params: Bundle?) {
                if (!isActive()) return
                Log.d(TAG, "Session #$sessionId ready for speech")
                onCallbackStatusListener?.invoke("onReadyForSpeech")
                onReadyForSpeechListener?.invoke()
            }

            override fun onBeginningOfSpeech() {
                if (!isActive()) return
                Log.d(TAG, "Session #$sessionId beginning of speech")
                onCallbackStatusListener?.invoke("onBeginningOfSpeech")
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!isActive()) return
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1.0f)
                onRmsChangedListener?.invoke(normalized)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (!isActive()) return
                Log.d(TAG, "Session #$sessionId end of speech")
                onCallbackStatusListener?.invoke("onEndOfSpeech")
                onEndOfSpeechListener?.invoke()
                onRmsChangedListener?.invoke(0.0f)
            }

            override fun onError(error: Int) {
                if (!isActive()) return
                isCurrentlyListening = false

                val mapped = mapError(error, language)
                Log.w(TAG, "Session #$sessionId error=${mapped.code} category=${mapped.category}: ${mapped.message}")

                val fallbackTranscript = lastPartialTranscript.trim()
                    .takeIf { isUsableTranscript(it) }
                    ?.let { deduplicateTranscript(it) }
                activeSessionId = -1L
                onCallbackStatusListener?.invoke("onError(${mapped.category})")
                cleanupRecognizerInternal()

                // Preserve usable partial transcript ONLY if it actually captured words
                if (!fallbackTranscript.isNullOrBlank() && mapped.category != SpeechErrorCategory.PERMISSION_DENIED) {
                    onFinalResultListener?.invoke(fallbackTranscript)
                } else {
                    onErrorListener?.invoke(mapped, fallbackTranscript)
                }
            }

            override fun onResults(results: Bundle?) {
                if (!isActive()) return
                isCurrentlyListening = false
                val finalText = pickBestTranscript(results, lastPartialTranscript.trim())

                activeSessionId = -1L
                onCallbackStatusListener?.invoke(if (!finalText.isNullOrBlank()) "onResults(OK)" else "onResults(Empty)")
                cleanupRecognizerInternal()

                if (!finalText.isNullOrBlank()) {
                    Log.d(TAG, "Session #$sessionId final result (${finalText.length} chars)")
                    onFinalResultListener?.invoke(finalText)
                } else {
                    onErrorListener?.invoke(
                        SpeechRecognitionError(
                            code = SpeechRecognizer.ERROR_NO_MATCH,
                            category = SpeechErrorCategory.NO_SPEECH,
                            message = "No speech detected in ${language.displayName}.",
                            canFallbackToAudioRecord = true
                        ),
                        null
                    )
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isActive()) return
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partialText = matches?.firstOrNull { isUsableTranscript(it) }
                    ?.let { deduplicateTranscript(it) }
                if (!partialText.isNullOrBlank()) {
                    val merged = mergePartialTranscript(lastPartialTranscript, partialText)
                    lastPartialTranscript = merged
                    onCallbackStatusListener?.invoke("onPartialResults")
                    onPartialResultListener?.invoke(merged)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }
}
