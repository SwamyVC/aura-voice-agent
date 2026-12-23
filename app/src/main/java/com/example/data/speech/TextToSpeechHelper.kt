package com.example.data.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.model.AppLanguage
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Buffers streamed text deltas and emits complete spoken sentences immediately
 * (English '.', '?', '!', Hindi danda '।', Kannada/newline breaks) so TTS can begin
 * while Gemini is still generating the rest of the reply.
 */
class SentenceStreamBuffer(private val minSentenceChars: Int = 18) {
    private val buffer = StringBuilder()

    fun append(delta: String): List<String> {
        if (delta.isEmpty()) return emptyList()
        buffer.append(delta)
        val emitted = mutableListOf<String>()
        while (true) {
            val splitIdx = findSentenceEnd(buffer)
            if (splitIdx == -1) break
            val sentence = buffer.substring(0, splitIdx + 1).trim()
            buffer.delete(0, splitIdx + 1)
            if (sentence.isNotBlank()) {
                emitted.add(sentence)
            }
        }
        return emitted
    }

    fun flush(): String? {
        val remainder = buffer.toString().trim()
        buffer.clear()
        return remainder.takeIf { it.isNotBlank() }
    }

    fun reset() {
        buffer.clear()
    }

    private fun findSentenceEnd(sb: CharSequence): Int {
        for (i in 0 until sb.length) {
            val ch = sb[i]
            val isTerminator = ch == '.' || ch == '?' || ch == '!' || ch == '।' || ch == '\n'
            if (!isTerminator) continue
            // Avoid splitting decimal numbers like "3.5" or abbreviations mid-stream without trailing space
            if (ch == '.') {
                val nextIsSpace = i + 1 < sb.length && sb[i + 1].isWhitespace()
                val prevIsDigit = i > 0 && sb[i - 1].isDigit()
                if (!nextIsSpace || prevIsDigit) continue
            }
            if (i + 1 >= minSentenceChars || ch == '\n' || ch == '?' || ch == '!' || ch == '।') {
                return i
            }
        }
        return -1
    }
}

class TextToSpeechHelper(
    private val context: Context,
    private val onInitComplete: ((Boolean) -> Unit)? = null
) : TextToSpeech.OnInitListener {

    companion object {
        private const val TAG = "TextToSpeechHelper"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    @Volatile
    var isInitialized = false
        private set

    var onSpeakingStarted: (() -> Unit)? = null
    var onSpeakingFinished: (() -> Unit)? = null
    var onSpeakingError: ((String) -> Unit)? = null
    var onLanguageWarning: ((String) -> Unit)? = null

    @Volatile
    private var currentUtteranceId: String? = null
    @Volatile
    private var lastQueuedKey: String? = null
    @Volatile
    private var lastQueuedAtMs: Long = 0L
    @Volatile
    private var streamSequenceActive = false
    private val pendingChunks = AtomicInteger(0)
    @Volatile
    private var speakingNotifiedForBatch = false

    init {
        try {
            tts = TextToSpeech(context, this)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TextToSpeech", e)
            onInitComplete?.invoke(false)
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isInitialized = true
            setupUtteranceListener()
            Log.d(TAG, "TTS successfully initialized")
            runOnMain { onInitComplete?.invoke(true) }
        } else {
            isInitialized = false
            Log.e(TAG, "TTS initialization failed with code: $status")
            runOnMain { onInitComplete?.invoke(false) }
        }
    }

    private fun setupUtteranceListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == null) return
                if (streamSequenceActive || utteranceId == currentUtteranceId) {
                    if (!speakingNotifiedForBatch) {
                        speakingNotifiedForBatch = true
                        runOnMain { onSpeakingStarted?.invoke() }
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == null) return
                val remaining = pendingChunks.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0 && (utteranceId == currentUtteranceId || streamSequenceActive)) {
                    currentUtteranceId = null
                    streamSequenceActive = false
                    speakingNotifiedForBatch = false
                    runOnMain { onSpeakingFinished?.invoke() }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == null) return
                if (streamSequenceActive || utteranceId == currentUtteranceId) {
                    currentUtteranceId = null
                    streamSequenceActive = false
                    pendingChunks.set(0)
                    speakingNotifiedForBatch = false
                    runOnMain { onSpeakingError?.invoke("Text-to-speech playback failed.") }
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == null) return
                if (streamSequenceActive || utteranceId == currentUtteranceId) {
                    currentUtteranceId = null
                    streamSequenceActive = false
                    pendingChunks.set(0)
                    speakingNotifiedForBatch = false
                    val err = "Text-to-speech playback failed (code $errorCode)."
                    Log.w(TAG, err)
                    runOnMain { onSpeakingError?.invoke(err) }
                }
            }
        })
    }

    private fun selectBestVoice(engine: TextToSpeech, target: AppLanguage) {
        try {
            val voices = engine.voices ?: return
            val targetLang = target.locale.language
            val targetCountry = target.locale.country
            val best = voices
                .filter { it.locale?.language.equals(targetLang, ignoreCase = true) }
                .sortedWith(
                    compareByDescending<android.speech.tts.Voice> {
                        it.locale?.country.equals(targetCountry, ignoreCase = true)
                    }.thenByDescending {
                        it.quality
                    }.thenByDescending {
                        !it.isNetworkConnectionRequired
                    }
                )
                .firstOrNull()
            if (best != null) {
                engine.voice = best
            }
        } catch (e: Exception) {
            Log.w(TAG, "Voice selection skipped: ${e.message}")
        }
    }

    private fun configureEngineForText(engine: TextToSpeech, cleaned: String, language: AppLanguage, rate: Float, pitch: Float): Boolean {
        engine.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
        engine.setPitch(pitch.coerceIn(0.5f, 2.0f))
        val targetLocale = AppLanguage.detectFromText(cleaned, fallback = language)
        val result = engine.setLanguage(targetLocale.locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            val warn = "${targetLocale.displayName} (${targetLocale.speechCode}) TTS voice data is not installed on this device."
            Log.w(TAG, warn)
            runOnMain { onLanguageWarning?.invoke(warn) }
            if (targetLocale != AppLanguage.ENGLISH) {
                runOnMain {
                    onSpeakingError?.invoke("$warn Install the ${targetLocale.displayName} voice pack in Android Settings -> Text-to-speech.")
                }
                return false
            }
            engine.setLanguage(java.util.Locale.US)
        } else {
            selectBestVoice(engine, targetLocale)
        }
        return true
    }

    /**
     * Queues a streamed sentence so playback starts as soon as the first sentence arrives.
     * Returns true if queued successfully.
     */
    fun speakChunk(
        text: String,
        language: AppLanguage,
        rate: Float = 1.0f,
        pitch: Float = 1.0f,
        flushFirst: Boolean = false
    ): Boolean {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return false
        val engine = tts ?: return false
        if (!isInitialized) return false

        return try {
            if (flushFirst) {
                stop()
                streamSequenceActive = true
                speakingNotifiedForBatch = false
                pendingChunks.set(0)
            }
            if (!configureEngineForText(engine, cleaned, language, rate, pitch)) {
                return false
            }
            val utteranceId = UUID.randomUUID().toString()
            currentUtteranceId = utteranceId
            pendingChunks.incrementAndGet()
            val queueMode = if (flushFirst) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val status = engine.speak(cleaned, queueMode, null, utteranceId)
            if (status == TextToSpeech.ERROR) {
                pendingChunks.decrementAndGet().coerceAtLeast(0)
                false
            } else {
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in speakChunk()", e)
            false
        }
    }

    fun speak(
        text: String,
        language: AppLanguage,
        rate: Float = 1.0f,
        pitch: Float = 1.0f,
        dedupeKey: String? = null
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        if (!isInitialized || tts == null) {
            Log.w(TAG, "Cannot speak: TTS is not initialized")
            runOnMain { onSpeakingError?.invoke("Text-to-speech engine is unavailable.") }
            return
        }

        // Prevent accidental double-speaking of the exact same response back-to-back
        val now = System.currentTimeMillis()
        val effectiveKey = dedupeKey ?: "${language.code}:${cleaned.hashCode()}"
        if (currentUtteranceId != null && effectiveKey == lastQueuedKey && (now - lastQueuedAtMs) < 2500L) {
            Log.d(TAG, "Ignoring duplicate TTS request for same utterance")
            return
        }

        val engine = tts ?: return
        try {
            stop()
            streamSequenceActive = false
            speakingNotifiedForBatch = false
            pendingChunks.set(0)

            if (!configureEngineForText(engine, cleaned, language, rate, pitch)) return

            val utteranceId = UUID.randomUUID().toString()
            currentUtteranceId = utteranceId
            lastQueuedKey = effectiveKey
            lastQueuedAtMs = now
            pendingChunks.set(1)

            val status = engine.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (status == TextToSpeech.ERROR) {
                currentUtteranceId = null
                pendingChunks.set(0)
                runOnMain { onSpeakingError?.invoke("Text-to-speech failed to queue audio.") }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in speak()", e)
            runOnMain { onSpeakingError?.invoke("Text-to-speech failed: ${e.localizedMessage}") }
        }
    }

    fun stop() {
        try {
            currentUtteranceId = null
            streamSequenceActive = false
            speakingNotifiedForBatch = false
            pendingChunks.set(0)
            tts?.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping TTS", e)
        }
    }

    fun shutdown() {
        onSpeakingStarted = null
        onSpeakingFinished = null
        onSpeakingError = null
        onLanguageWarning = null
        try {
            stop()
            tts?.shutdown()
            tts = null
            isInitialized = false
        } catch (e: Exception) {
            Log.e(TAG, "Error shutting down TTS", e)
        }
    }
}
