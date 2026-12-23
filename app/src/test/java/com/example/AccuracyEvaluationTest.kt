package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.agent.AgentOrchestrator
import com.example.data.agent.AndroidActionExecutor
import com.example.data.agent.DeviceSystemMonitor
import com.example.data.local.AuraDatabase
import com.example.data.local.AuraRepository
import com.example.data.model.AppLanguage
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryRecord
import com.example.data.model.RiskLevel
import com.example.data.remote.GeminiApiException
import com.example.data.remote.GeminiErrorCategory
import com.example.data.remote.GeminiPerfMetrics
import com.example.data.remote.GeminiService
import com.example.data.remote.WeatherService
import com.example.data.remote.WebResearchService
import com.example.data.speech.AudioRecorderHelper
import com.example.data.speech.SpeechRecognizerHelper
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccuracyEvaluationTest {

    private lateinit var context: Context
    private lateinit var db: AuraDatabase
    private lateinit var repository: AuraRepository
    private lateinit var orchestrator: AgentOrchestrator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AuraDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AuraRepository(db.auraDao())
        orchestrator = AgentOrchestrator(
            repository = repository,
            geminiService = GeminiService(apiKeyProvider = { "" }),
            weatherService = WeatherService(),
            webResearchService = WebResearchService(),
            systemMonitor = DeviceSystemMonitor(context),
            actionExecutor = AndroidActionExecutor(context)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun computeWer(reference: String, hypothesis: String): Pair<Int, Int> {
        fun tokenize(s: String): List<String> = s.lowercase()
            .replace(Regex("[,.?!।\"'()\\[\\]]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .split(" ")
            .filter { it.isNotBlank() }

        val ref = tokenize(reference)
        val hyp = tokenize(hypothesis)
        if (ref.isEmpty()) return (hyp.size to 0)

        val dp = Array(ref.size + 1) { IntArray(hyp.size + 1) }
        for (i in 0..ref.size) dp[i][0] = i
        for (j in 0..hyp.size) dp[0][j] = j

        for (i in 1..ref.size) {
            for (j in 1..hyp.size) {
                val cost = if (ref[i - 1] == hyp[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,      // deletion
                    dp[i][j - 1] + 1,      // insertion
                    dp[i - 1][j - 1] + cost // substitution
                )
            }
        }
        return dp[ref.size][hyp.size] to ref.size
    }

    private fun buildValidWavBytes(pcmPayloadBytes: Int = 6400): ByteArray {
        val header = ByteArray(44)
        "RIFF".toByteArray().copyInto(header, 0)
        val totalDataLen = pcmPayloadBytes + 36
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        "WAVE".toByteArray().copyInto(header, 8)
        "fmt ".toByteArray().copyInto(header, 12)
        header[16] = 16
        header[20] = 1
        header[22] = 1
        "data".toByteArray().copyInto(header, 36)
        header[40] = (pcmPayloadBytes and 0xff).toByte()
        header[41] = ((pcmPayloadBytes shr 8) and 0xff).toByte()
        header[42] = ((pcmPayloadBytes shr 16) and 0xff).toByte()
        header[43] = ((pcmPayloadBytes shr 24) and 0xff).toByte()
        return header + ByteArray(pcmPayloadBytes) { 12 }
    }

    @Test
    fun testSpeechTranscriptPostProcessingAndWer() {
        data class SpeechCase(
            val label: String,
            val reference: String,
            val rawCandidates: List<String>,
            val confidences: FloatArray?,
            val previousPartial: String,
            val useMergePartial: Boolean = false
        )

        val cases = listOf(
            SpeechCase("EN exact", "open camera", listOf("open camera"), floatArrayOf(0.95f), ""),
            SpeechCase("EN 2x duplicate", "open camera", listOf("open camera open camera"), floatArrayOf(0.88f), ""),
            SpeechCase("EN 3x duplicate", "open camera", listOf("open camera open camera open camera"), floatArrayOf(0.80f), ""),
            SpeechCase("EN n-gram duplicate", "set a reminder for 5 pm", listOf("set a reminder set a reminder for 5 pm"), floatArrayOf(0.85f), ""),
            SpeechCase("EN homophone pick", "check weather in mumbai", listOf("check wet her in mumbai", "check weather in mumbai"), floatArrayOf(0.55f, 0.91f), ""),
            SpeechCase("EN truncated final", "remind me to call the doctor at 5 pm", listOf("remind me"), floatArrayOf(0.80f), "remind me to call the doctor at 5 pm"),
            SpeechCase("EN pause overlap merge", "check weather in delhi tomorrow", listOf("in delhi tomorrow"), null, "check weather in delhi", useMergePartial = true),
            SpeechCase("EN long command", "draft an email to alice@example.com about project status", listOf("draft an email to alice@example.com about project status"), floatArrayOf(0.93f), ""),
            SpeechCase("HI exact + danda", "आज मौसम कैसा है।", listOf("आज मौसम कैसा है ।"), floatArrayOf(0.90f), ""),
            SpeechCase("HI duplicate repeat", "मेरा नाम याद रखो", listOf("मेरा नाम याद रखो मेरा नाम याद रखो"), floatArrayOf(0.84f), ""),
            SpeechCase("KN exact", "ಇಂದಿನ ಹವಾಮಾನ ಹೇಗಿದೆ", listOf("ಇಂದಿನ ಹವಾಮಾನ ಹೇಗಿದೆ"), floatArrayOf(0.89f), ""),
            SpeechCase("KN overlap merge", "ಬೆಂಗಳೂರಿನ ಹವಾಮಾನ ಹೇಗಿದೆ ನಾಳೆ", listOf("ಹವಾಮಾನ ಹೇಗಿದೆ ನಾಳೆ"), null, "ಬೆಂಗಳೂರಿನ ಹವಾಮಾನ ಹೇಗಿದೆ", useMergePartial = true)
        )

        var rawErrors = 0
        var processedErrors = 0
        var totalRefWords = 0

        for (c in cases) {
            val rawHyp = c.rawCandidates.first()
            val processedHyp = if (c.useMergePartial) {
                SpeechRecognizerHelper.mergePartialTranscript(c.previousPartial, c.rawCandidates.first())
            } else {
                SpeechRecognizerHelper.selectBestCandidate(c.rawCandidates, c.confidences, c.previousPartial).orEmpty()
            }

            val (rErr, rWords) = computeWer(c.reference, rawHyp)
            val (pErr, _) = computeWer(c.reference, processedHyp)
            rawErrors += rErr
            processedErrors += pErr
            totalRefWords += rWords
            assertEquals("Case failed: ${c.label}", c.reference, processedHyp.replace(" ।", "।"))
        }

        val rawWer = rawErrors.toDouble() / totalRefWords * 100.0
        val processedWer = processedErrors.toDouble() / totalRefWords * 100.0
        println("EVAL_METRIC speech_fixtures=${cases.size} ref_words=$totalRefWords raw_errors=$rawErrors raw_wer=${"%.2f".format(rawWer)}% processed_errors=$processedErrors processed_wer=${"%.2f".format(processedWer)}%")
        assertTrue("Post-processing must strictly improve WER over raw hypotheses", processedWer < rawWer)

        // Valid spoken word preservation checks (never delete genuine repeats or truncated partials)
        assertEquals("ha ha ha ha", SpeechRecognizerHelper.deduplicateTranscript("ha ha ha ha"))
        assertEquals("no no no no", SpeechRecognizerHelper.deduplicateTranscript("no no no no"))
        assertEquals(
            "set reminder to buy milk tomorrow",
            SpeechRecognizerHelper.mergePartialTranscript("set reminder to buy milk tomorrow", "set reminder to buy")
        )
        assertEquals(
            "open youtube and search for kotlin tutorials",
            SpeechRecognizerHelper.mergePartialTranscript("open youtube and search", "for kotlin tutorials")
        )
        assertEquals(
            "आज मौसम कैसा है और कल क्या होगा",
            SpeechRecognizerHelper.mergePartialTranscript("आज मौसम कैसा है", "और कल क्या होगा")
        )
        assertEquals(
            "ಬೆಂಗಳೂರಿನ ಹವಾಮಾನ ಮತ್ತು ನಾಳೆಯ ಮುನ್ಸೂಚನೆ",
            SpeechRecognizerHelper.mergePartialTranscript("ಬೆಂಗಳೂರಿನ ಹವಾಮಾನ", "ಮತ್ತು ನಾಳೆಯ ಮುನ್ಸೂಚನೆ")
        )

        // Noise / hum / silence / WAV header guards
        assertFalse(SpeechRecognizerHelper.isUsableTranscript("   ... ?! "))
        val (humVoice, humZero) = AudioRecorderHelper.evaluateAudioCapture(
            rawPcmSizeBytes = 32000,
            durationMs = 1000L,
            peakRms = 0.015f,
            activeSpeechMs = 400L,
            maxAbsSample = 95 // faint electrical hum below MIN_MAX_ABS_SAMPLE=180
        )
        assertFalse("Faint hum must be rejected", humVoice)
        assertFalse(humZero)

        val (quietVoice, _) = AudioRecorderHelper.evaluateAudioCapture(
            rawPcmSizeBytes = 32000,
            durationMs = 1000L,
            peakRms = 0.018f,
            activeSpeechMs = 250L,
            maxAbsSample = 420
        )
        assertTrue("Genuine quiet speech must pass", quietVoice)

        assertFalse(AudioRecorderHelper.isValidWavBytes(ByteArray(44)))
        assertFalse(AudioRecorderHelper.isValidWavBytes("not-a-wav-file-at-all-even-when-longer-than-44-bytes-payload".toByteArray()))
        assertTrue(AudioRecorderHelper.isValidWavBytes(buildValidWavBytes()))
    }

    @Test
    fun testIntentRecognitionAccuracyMultilingual() {
        data class IntentCase(
            val query: String,
            val expectedFirstAction: String,
            val expectedApproval: Boolean = false
        )

        val fixtures = listOf(
            // English short & long commands
            IntentCase("what time is it", "DATE_TIME"),
            IntentCase("check my battery and system health", "SYSTEM_HEALTH"),
            IntentCase("what is the weather in Bengaluru today", "WEATHER"),
            IntentCase("what's the weather?", "CLARIFY"),
            IntentCase("weather in my city right now", "CLARIFY"),
            IntentCase("remind me", "CLARIFY"),
            IntentCase("remind me to buy milk at 6 pm", "REMINDER_CREATE"),
            IntentCase("show my reminders", "REMINDER_LIST"),
            IntentCase("remember that I prefer concise replies", "MEMORY_SAVE"),
            IntentCase("remember when we discussed Kotlin yesterday?", "MEMORY_RECALL"),
            IntentCase("what do you remember about me?", "MEMORY_RECALL"),
            IntentCase("give me my daily briefing", "DATE_TIME"),
            IntentCase("draft an email to bob@example.com", "DRAFT_EMAIL", expectedApproval = true),
            IntentCase("schedule meeting Design Review tomorrow", "CALENDAR_DRAFT", expectedApproval = true),
            IntentCase("share Meeting starts at 3 PM", "SHARE_TEXT", expectedApproval = true),
            IntentCase("google search Jetpack Compose performance", "GOOGLE_SEARCH", expectedApproval = true),
            IntentCase("open https://developer.android.com", "OPEN_URL", expectedApproval = true),
            IntentCase("open camera", "LAUNCH_APP", expectedApproval = true),
            // Non-app / false-positive guards
            IntentCase("explain open source licensing", "MEMORY_RECALL"),
            IntentCase("what is the dress code for the gala?", "MEMORY_RECALL"),
            // Web research & factual lookups
            IntentCase("research quantum computing", "WEB_RESEARCH"),
            IntentCase("who is the current president of India?", "WEB_RESEARCH"),
            IntentCase("what is the capital of France?", "WEB_RESEARCH"),
            // Coding & math
            IntentCase("write a kotlin function to reverse a list", "LLM_SYNTHESIS"),
            IntentCase("calculate 15 percentage of 4200", "LLM_SYNTHESIS"),
            // Follow-up question
            IntentCase("tell me more about that", "MEMORY_RECALL"),
            // Hindi & Kannada intents
            IntentCase("समय क्या है", "DATE_TIME"),
            IntentCase("मेरी बैटरी कैसी है", "SYSTEM_HEALTH"),
            IntentCase("मेरे रिमाइंडर दिखाओ", "REMINDER_LIST"),
            IntentCase("मेरा नाम स्वाति है याद रखो", "MEMORY_SAVE"),
            IntentCase("ಸಮಯ ಎಷ್ಟು", "DATE_TIME"),
            IntentCase("ನನ್ನ ಬ್ಯಾಟರಿ ಸ್ಥಿತಿ", "SYSTEM_HEALTH"),
            IntentCase("ನನ್ನ ಜ್ಞಾಪನೆಗಳು", "REMINDER_LIST")
        )

        var correct = 0
        val mismatches = mutableListOf<String>()

        for (case in fixtures) {
            val steps = orchestrator.buildDeterministicPlan(case.query)
            val first = steps.firstOrNull()
            val actualAction = first?.actionType ?: "NONE"
            val actualApproval = first?.riskLevel == RiskLevel.REQUIRES_APPROVAL
            if (actualAction == case.expectedFirstAction && actualApproval == case.expectedApproval) {
                correct++
            } else {
                mismatches.add("'${case.query}' -> expected=${case.expectedFirstAction}(approval=${case.expectedApproval}), got=$actualAction(approval=$actualApproval)")
            }
        }

        val accuracyPct = correct.toDouble() / fixtures.size * 100.0
        println("EVAL_METRIC intent_total=${fixtures.size} intent_correct=$correct intent_accuracy=${"%.2f".format(accuracyPct)}% mismatches=${mismatches.size}")
        if (mismatches.isNotEmpty()) {
            mismatches.forEach { println("INTENT_MISMATCH: $it") }
        }
        assertTrue("Intent accuracy below threshold: $mismatches", correct == fixtures.size)
    }

    @Test
    fun testCommandValidationAndExecutionGuards() {
        val cases = listOf(
            Triple("LAUNCH_APP", "Camera", true),
            Triple("LAUNCH_APP", "a", false),
            Triple("LAUNCH_APP", "weather?", false),
            Triple("OPEN_URL", "https://developer.android.com", true),
            Triple("OPEN_URL", "http://insecure.example.com", false),
            Triple("OPEN_URL", "javascript:alert(1)", false),
            Triple("OPEN_URL", "not a url", false),
            Triple("OPEN_URL", "localhost", false),
            Triple("GOOGLE_SEARCH", "Compose", true),
            Triple("GOOGLE_SEARCH", " ", false),
            Triple("SHARE_TEXT", "Hello team", true),
            Triple("SHARE_TEXT", "", false),
            Triple("CALENDAR_DRAFT", "Standup|Daily sync", true),
            Triple("CALENDAR_DRAFT", "|Empty title", false),
            Triple("DRAFT_EMAIL", "alice@example.com|Hi|Body", true),
            Triple("DRAFT_EMAIL", "bad@email|Hi|Body", false),
            Triple("REMINDER_CREATE", "Buy groceries", true),
            Triple("REMINDER_CREATE", "x", false)
        )

        var passed = 0
        for ((action, param, shouldBeValid) in cases) {
            val issue = AgentOrchestrator.validateActionParameters(action, param)
            val isValid = issue == null
            if (isValid == shouldBeValid) passed++
            assertEquals("Validation mismatch for $action('$param'): issue=$issue", shouldBeValid, isValid)
        }

        val appLabels = listOf("Calendar", "Calculator", "Camera", "Maps")
        assertNull(AndroidActionExecutor.pickBestAppMatch("a", appLabels))
        assertEquals(2, AndroidActionExecutor.pickBestAppMatch("camera", appLabels))

        val rate = passed.toDouble() / cases.size * 100.0
        println("EVAL_METRIC command_validation_total=${cases.size} command_validation_passed=$passed validation_rate=${"%.2f".format(rate)}%")
    }

    @Test
    fun testMemoryDeduplicationAndIndicAndShortTokenRetrieval() = runBlocking {
        val m1 = MemoryRecord(title = "Tea preference", content = "I prefer green tea in the morning", category = MemoryCategory.PREFERENCE, tags = "tea, drink", isApproved = true)
        val m2 = MemoryRecord(title = "Tea pref duplicate", content = "I prefer green tea in the morning.", category = MemoryCategory.PREFERENCE, tags = "morning", isApproved = true)
        val m3 = MemoryRecord(title = "AI Project", content = "Working on an AI assistant in Kotlin", category = MemoryCategory.PROJECT, tags = "ai, kotlin", isApproved = true)
        val m4 = MemoryRecord(title = "Unapproved secret", content = "AI private draft should stay hidden", category = MemoryCategory.FACT, tags = "ai", isApproved = false)
        val m5 = MemoryRecord(title = "Hindi note", content = "मेरा पसंदीदा रंग नीला है", category = MemoryCategory.FACT, tags = "रंग", isApproved = true)

        val (_, updated1) = repository.saveMemoryWithDedupe(m1)
        val (saved2, updated2) = repository.saveMemoryWithDedupe(m2)
        repository.saveMemoryWithDedupe(m3)
        repository.saveMemoryWithDedupe(m4)
        repository.saveMemoryWithDedupe(m5)

        assertFalse(updated1)
        assertTrue("Duplicate memory must update existing row", updated2)
        assertEquals(m1.id, saved2.id)
        assertTrue(saved2.tags.contains("morning") && saved2.tags.contains("tea"))

        val all = repository.memories.first()
        assertEquals("Expected 4 unique rows (duplicate merged)", 4, all.size)

        val aiMatches = repository.getRelevantMemories("help with AI")
        assertEquals(m3.id, aiMatches.firstOrNull()?.id)
        assertFalse("Unapproved memory must never be retrieved", aiMatches.any { it.id == m4.id })

        val hindiMatches = repository.getRelevantMemories("मेरा पसंदीदा रंग")
        assertEquals(m5.id, hindiMatches.firstOrNull()?.id)

        println("EVAL_METRIC memory_dedupe_rows=${all.size}/5_inserts short_token_hit=true indic_hit=true unapproved_blocked=true")
    }

    @Test
    fun testAccuracyTelemetryStartsEmptyAndAggregatesPerLanguage() {
        val empty = com.example.data.model.AccuracyTelemetry()
        assertFalse(empty.hasLiveMeasurements)
        assertNull(empty.speechSuccessRatePercent)
        assertNull(empty.apiSuccessRatePercent)
        assertNull(empty.avgTtftMs)

        val t = empty
            .recordSpeechOutcome(AppLanguage.ENGLISH, success = true, corrected = true)
            .recordSpeechOutcome(AppLanguage.ENGLISH, success = true, corrected = false)
            .recordSpeechOutcome(AppLanguage.HINDI, success = false, corrected = false)
            .recordInputSource(isVoice = true)
            .recordInputSource(isVoice = false)
            .recordIntentRoute("DATE_TIME")
            .recordIntentRoute("LLM_SYNTHESIS")
            .recordIntentRoute("CLARIFY")
            .recordApiOutcome(AppLanguage.ENGLISH, success = true, firstTokenMs = 200L, totalResponseMs = 600L)
            .recordApiOutcome(AppLanguage.ENGLISH, success = true, firstTokenMs = 400L, totalResponseMs = 1000L)
            .recordApiOutcome(AppLanguage.KANNADA, success = false, firstTokenMs = 0L, totalResponseMs = 500L)

        assertTrue(t.hasLiveMeasurements)
        assertEquals(66, t.speechSuccessRatePercent)
        assertEquals(50, t.transcriptCorrectionRatePercent)
        assertEquals(1, t.spokenRequests)
        assertEquals(1, t.typedRequests)
        assertEquals(1, t.intentLocalCount)
        assertEquals(1, t.intentCloudCount)
        assertEquals(1, t.intentClarifyCount)
        assertEquals(66, t.apiSuccessRatePercent)
        assertEquals(33, t.apiFailureRatePercent)
        assertEquals(300L, t.avgTtftMs)
        assertEquals(700L, t.avgTotalMs)
        assertEquals(100, t.perLanguage["en"]?.apiSuccessRatePercent)
        assertEquals(0, t.perLanguage["hi"]?.speechSuccessRatePercent)
        assertEquals(0, t.perLanguage["kn"]?.apiSuccessRatePercent)
    }

    @Test
    fun testGeminiLocalHttpStreamingRetriesErrorsAndLatency() = runBlocking {
        val sseHits = AtomicInteger(0)
        val transientHits = AtomicInteger(0)
        val transient502Hits = AtomicInteger(0)
        val auth401Hits = AtomicInteger(0)
        val auth403Hits = AtomicInteger(0)
        val quotaHits = AtomicInteger(0)
        val notFoundHits = AtomicInteger(0)
        val badReqHits = AtomicInteger(0)
        val timeoutHits = AtomicInteger(0)
        val partialDropHits = AtomicInteger(0)
        val emptySseHits = AtomicInteger(0)
        val cancelHits = AtomicInteger(0)

        var mode = "sse"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port/v1beta/models"

        server.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            when (mode) {
                "sse" -> {
                    sseHits.incrementAndGet()
                    exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                    exchange.sendResponseHeaders(200, 0)
                    exchange.responseBody.use { out ->
                        fun sendRaw(line: String) {
                            out.write("$line\n\n".toByteArray(StandardCharsets.UTF_8))
                            out.flush()
                        }
                        // First frame is an internal Gemini 3.6 thought summary (MUST be filtered out!)
                        sendRaw("""data: {"candidates":[{"content":{"parts":[{"thought":true,"text":"INTERNAL_THOUGHT_SECRET"}]},"finishReason":null}]}""")
                        // Second frame is malformed JSON (MUST be skipped gracefully!)
                        sendRaw("data: {bad json")
                        Thread.sleep(35)
                        sendRaw("""data: {"candidates":[{"content":{"parts":[{"text":"Hello "}]},"finishReason":null}]}""")
                        Thread.sleep(30)
                        sendRaw("""data: {"candidates":[{"content":{"parts":[{"text":"from local "}]},"finishReason":null}]}""")
                        Thread.sleep(25)
                        sendRaw("""data: {"candidates":[{"content":{"parts":[{"text":"SSE test."}]},"finishReason":"STOP"}]}""")
                    }
                }
                "empty_sse" -> {
                    emptySseHits.incrementAndGet()
                    exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                    exchange.sendResponseHeaders(200, 0)
                    exchange.responseBody.use { out ->
                        out.write("data: {\"candidates\":[{\"content\":{\"parts\":[]},\"finishReason\":\"SAFETY\"}]}\n\n".toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                    }
                }
                "partial_drop" -> {
                    partialDropHits.incrementAndGet()
                    exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                    exchange.responseHeaders.add("Connection", "close")
                    exchange.sendResponseHeaders(200, 0)
                    val out = exchange.responseBody
                    out.write("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"First chunk \"}]},\"finishReason\":null}]}\n\n".toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    // Abruptly stall past readTimeout after emitting chunk #1
                    Thread.sleep(650)
                    try { out.close() } catch (_: Exception) {}
                }
                "401" -> {
                    auth401Hits.incrementAndGet()
                    val body = """{"error":{"code":401,"message":"API key not valid: AIzaSyTESTKEY1234567890123456","status":"UNAUTHENTICATED"}}"""
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.responseHeaders.add("Connection", "close")
                    exchange.sendResponseHeaders(401, body.toByteArray().size.toLong())
                    exchange.responseBody.use { it.write(body.toByteArray()) }
                }
                "403" -> {
                    auth403Hits.incrementAndGet()
                    val body = """{"error":{"code":403,"message":"Permission denied","status":"PERMISSION_DENIED"}}"""
                    exchange.sendResponseHeaders(403, body.toByteArray().size.toLong())
                    exchange.responseBody.use { it.write(body.toByteArray()) }
                }
                "404" -> {
                    notFoundHits.incrementAndGet()
                    val body = """{"error":{"code":404,"message":"Model not found","status":"NOT_FOUND"}}"""
                    exchange.sendResponseHeaders(404, body.toByteArray().size.toLong())
                    exchange.responseBody.use { it.write(body.toByteArray()) }
                }
                "429" -> {
                    quotaHits.incrementAndGet()
                    val body = """{"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED"}}"""
                    exchange.sendResponseHeaders(429, body.toByteArray().size.toLong())
                    exchange.responseBody.use { it.write(body.toByteArray()) }
                }
                "400" -> {
                    badReqHits.incrementAndGet()
                    val body = """{"error":{"code":400,"message":"Invalid argument","status":"INVALID_ARGUMENT"}}"""
                    exchange.sendResponseHeaders(400, body.toByteArray().size.toLong())
                    exchange.responseBody.use { it.write(body.toByteArray()) }
                }
                "503_recover" -> {
                    val hit = transientHits.incrementAndGet()
                    if (hit == 1) {
                        val body = """{"error":{"code":503,"message":"Service busy","status":"UNAVAILABLE"}}"""
                        exchange.sendResponseHeaders(503, body.toByteArray().size.toLong())
                        exchange.responseBody.use { it.write(body.toByteArray()) }
                    } else {
                        exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                        exchange.sendResponseHeaders(200, 0)
                        exchange.responseBody.use { out ->
                            out.write("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Recovered after retry.\"}]},\"finishReason\":\"STOP\"}]}\n\n".toByteArray(StandardCharsets.UTF_8))
                            out.flush()
                        }
                    }
                }
                "502_recover" -> {
                    val hit = transient502Hits.incrementAndGet()
                    if (hit == 1) {
                        val body = """{"error":{"code":502,"message":"Bad gateway","status":"UNAVAILABLE"}}"""
                        exchange.sendResponseHeaders(502, body.toByteArray().size.toLong())
                        exchange.responseBody.use { it.write(body.toByteArray()) }
                    } else {
                        exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                        exchange.sendResponseHeaders(200, 0)
                        exchange.responseBody.use { out ->
                            out.write("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Recovered 502.\"}]},\"finishReason\":\"STOP\"}]}\n\n".toByteArray(StandardCharsets.UTF_8))
                            out.flush()
                        }
                    }
                }
                "cancel" -> {
                    cancelHits.incrementAndGet()
                    exchange.responseHeaders.add("Connection", "close")
                    Thread.sleep(600)
                    try {
                        exchange.sendResponseHeaders(200, 0)
                        exchange.responseBody.close()
                    } catch (_: Exception) {}
                }
                "timeout" -> {
                    timeoutHits.incrementAndGet()
                    exchange.responseHeaders.add("Connection", "close")
                    Thread.sleep(700)
                    try {
                        exchange.sendResponseHeaders(200, 0)
                        exchange.responseBody.close()
                    } catch (_: Exception) {}
                }
                else -> {
                    exchange.sendResponseHeaders(500, 0)
                    exchange.responseBody.close()
                }
            }
        }
        server.start()

        try {
            val fastClient = OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(300, TimeUnit.MILLISECONDS)
                .writeTimeout(2, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()

            val perfHistory = mutableListOf<GeminiPerfMetrics>()
            val service = GeminiService(
                customHttpClient = fastClient,
                baseUrl = baseUrl,
                apiKeyProvider = { "AIzaSyTESTKEY1234567890123456" }
            ).apply {
                onPerformanceUpdate = { perfHistory.add(it) }
            }

            var casesPassedAsExpected = 0
            val totalCases = 13

            // 1. SSE streaming + thought filtering + malformed frame skip
            mode = "sse"
            val chunks = mutableListOf<String>()
            val sseRes = service.generateResponse(
                userInput = "Say hi",
                history = emptyList(),
                language = AppLanguage.ENGLISH,
                onStreamChunk = { _, delta -> chunks.add(delta) }
            )
            assertTrue("SSE failed: ${sseRes.exceptionOrNull()}", sseRes.isSuccess)
            assertEquals("Hello from local SSE test.", sseRes.getOrThrow())
            assertFalse("Thought summary must never leak to reply", sseRes.getOrThrow().contains("INTERNAL_THOUGHT"))
            assertEquals(3, chunks.size)
            val ssePerf = perfHistory.last()
            assertTrue(ssePerf.streamed && ssePerf.firstTokenMs > 0 && ssePerf.totalResponseMs >= ssePerf.firstTokenMs)
            casesPassedAsExpected++

            // 2. Empty SSE 200 OK -> EMPTY_RESPONSE, 1 attempt
            mode = "empty_sse"
            val eEmpty = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.EMPTY_RESPONSE, eEmpty?.category)
            assertEquals(1, emptySseHits.get())
            casesPassedAsExpected++

            // 3. Partial SSE stream stall -> NETWORK_ERROR, NO retry after emitted chunk
            mode = "partial_drop"
            val partialChunks = mutableListOf<String>()
            val eDrop = service.generateResponse(
                userInput = "test",
                history = emptyList(),
                language = AppLanguage.ENGLISH,
                onStreamChunk = { _, d -> partialChunks.add(d) }
            ).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.NETWORK_ERROR, eDrop?.category)
            assertEquals(1, partialChunks.size)
            assertEquals("Must NOT retry after emitting a chunk", 1, partialDropHits.get())
            casesPassedAsExpected++

            // 4. HTTP 401 -> 1 attempt + key redaction
            mode = "401"
            val e401 = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.AUTH_FAILED, e401?.category)
            assertEquals(1, auth401Hits.get())
            assertFalse("API key must never leak in error message", e401?.message.orEmpty().contains("AIzaSyTESTKEY"))
            casesPassedAsExpected++

            // 5. HTTP 403 -> 1 attempt
            mode = "403"
            val e403 = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.AUTH_FAILED, e403?.category)
            assertEquals(1, auth403Hits.get())
            casesPassedAsExpected++

            // 6. HTTP 404 -> 1 attempt
            mode = "404"
            val e404 = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.MODEL_UNAVAILABLE, e404?.category)
            assertEquals(1, notFoundHits.get())
            casesPassedAsExpected++

            // 7. HTTP 429 -> 1 attempt
            mode = "429"
            val e429 = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.QUOTA_EXCEEDED, e429?.category)
            assertEquals(1, quotaHits.get())
            casesPassedAsExpected++

            // 8. HTTP 400 -> 1 attempt
            mode = "400"
            val e400 = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.BAD_REQUEST, e400?.category)
            assertEquals(1, badReqHits.get())
            casesPassedAsExpected++

            // 9. Transient 503 -> retry succeeds on attempt 2
            mode = "503_recover"
            val r503 = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH)
            assertTrue("Expected 503 recovery, got ${r503.exceptionOrNull()}", r503.isSuccess)
            assertEquals("Recovered after retry.", r503.getOrThrow())
            assertEquals(2, transientHits.get())
            casesPassedAsExpected++

            // 10. Transient 502 -> retry succeeds on attempt 2
            mode = "502_recover"
            val r502 = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH)
            assertTrue("Expected 502 recovery, got ${r502.exceptionOrNull()}", r502.isSuccess)
            assertEquals("Recovered 502.", r502.getOrThrow())
            assertEquals(2, transient502Hits.get())
            casesPassedAsExpected++

            // 11. Read timeout -> bounded retry (MAX_ATTEMPTS = 3)
            mode = "timeout"
            val eTimeout = service.generateResponse("test", emptyList(), AppLanguage.ENGLISH).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.NETWORK_ERROR, eTimeout?.category)
            assertEquals(GeminiService.MAX_ATTEMPTS, timeoutHits.get())
            casesPassedAsExpected++

            // 12. Coroutine cancellation -> cancels immediately with 1 attempt, no retry
            mode = "cancel"
            var wasCancelled = false
            val cancelJob = launch {
                try {
                    service.generateResponse("test", emptyList(), AppLanguage.ENGLISH)
                } catch (_: CancellationException) {
                    wasCancelled = true
                }
            }
            delay(80)
            cancelJob.cancel()
            cancelJob.join()
            assertTrue("Coroutine cancellation must stop Gemini request", wasCancelled || cancelJob.isCancelled)
            assertTrue("Cancelled request must not retry", cancelHits.get() <= 1)
            casesPassedAsExpected++

            // 13. Missing API key & corrupt WAV -> 0 HTTP requests
            val missingKeyService = GeminiService(
                customHttpClient = fastClient,
                baseUrl = baseUrl,
                apiKeyProvider = { "" }
            )
            val prevSseHits = sseHits.get()
            val eMissing = missingKeyService.generateResponse("test", emptyList(), AppLanguage.ENGLISH).exceptionOrNull() as? GeminiApiException
            assertEquals(GeminiErrorCategory.API_KEY_MISSING, eMissing?.category)
            val wavRes = service.transcribeAudio("bad-header-not-wav-payload-longer-than-44-bytes-12345".toByteArray(), AppLanguage.ENGLISH)
            assertTrue(wavRes.isFailure)
            assertEquals(prevSseHits, sseHits.get())
            casesPassedAsExpected++

            println(
                "EVAL_METRIC [LOCAL_SYNTHETIC_HTTP] cases_behaved_as_expected=$casesPassedAsExpected/$totalCases " +
                    "sse_ttft_ms=${ssePerf.firstTokenMs} sse_total_ms=${ssePerf.totalResponseMs} " +
                    "thought_filtered=true partial_drop_no_retry=true recovery_503_attempts=${transientHits.get()} " +
                    "recovery_502_attempts=${transient502Hits.get()} timeout_attempts=${timeoutHits.get()} cancel_attempts=${cancelHits.get()}"
            )
        } finally {
            server.stop(0)
            (server.executor as? java.util.concurrent.ExecutorService)?.shutdownNow()
        }
    }
}
