package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.agent.AgentCollaborationContext
import com.example.data.agent.AgentOrchestrator
import com.example.data.agent.AgentResult
import com.example.data.agent.AndroidActionExecutor
import com.example.data.agent.DeviceSystemMonitor
import com.example.data.agent.EpistemicStatus
import com.example.data.agent.MemoryAgent
import com.example.data.agent.PlanningAgent
import com.example.data.agent.ReplanEvent
import com.example.data.agent.ToolRegistry
import com.example.data.agent.VerificationAgent
import com.example.data.local.AuraDatabase
import com.example.data.local.AuraRepository
import com.example.data.model.AgentRole
import com.example.data.model.AttachmentPayload
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryRecord
import com.example.data.model.RiskLevel
import com.example.data.model.StepStatus
import com.example.data.model.TaskPlan
import com.example.data.model.TaskStatus
import com.example.data.model.TaskStep
import com.example.data.model.VoiceSettings
import com.example.data.remote.GeminiService
import com.example.data.remote.WeatherService
import com.example.data.remote.WebResearchService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3AgentIntelligenceTest {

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

    @Test
    fun decisionMaking_distinguishesQuestionsFromActionsAndMinimizesAgents() {
        val questionCases = listOf(
            "Should I send an email to Bob?",
            "How do I open YouTube?",
            "What is the best way to schedule a meeting?",
            "Can you explain how to set reminders?"
        )
        var questionsCorrect = 0
        for (q in questionCases) {
            val plan = PlanningAgent.buildPlan(q)
            val isSafeAdvisory = plan.size == 1 && plan.first().actionType == "LLM_SYNTHESIS" && plan.first().riskLevel == RiskLevel.SAFE
            if (isSafeAdvisory) questionsCorrect++
            assertTrue("Expected advisory LLM answer without approval prompt for '$q', got $plan", isSafeAdvisory)
        }

        val actionCases = listOf(
            "Draft an email to bob@example.com about status" to "DRAFT_EMAIL",
            "Open YouTube" to "LAUNCH_APP",
            "Schedule meeting Architecture Sync" to "CALENDAR_DRAFT",
            "Remind me to submit tax receipt" to "REMINDER_CREATE"
        )
        var actionsCorrect = 0
        for ((cmd, expectedAction) in actionCases) {
            val plan = PlanningAgent.buildPlan(cmd)
            if (plan.first().actionType == expectedAction) actionsCorrect++
            assertEquals("Unexpected action for '$cmd'", expectedAction, plan.first().actionType)
        }

        // Bare ambiguous commands trigger CLARIFY instead of guessing
        val clarifyCases = listOf("Remind me", "Draft an email", "Compare", "Check weather")
        var clarifyCorrect = 0
        for (c in clarifyCases) {
            val plan = PlanningAgent.buildPlan(c)
            if (plan.first().actionType == "CLARIFY") clarifyCorrect++
            assertEquals("Expected CLARIFY for ambiguous '$c'", "CLARIFY", plan.first().actionType)
        }

        // Standalone document summary skips unnecessary Memory recall; personalized doc includes it
        val doc = AttachmentPayload("report.txt", "text/plain", isImage = false, textContent = "Q4 revenue summary")
        assertEquals(1, PlanningAgent.buildPlan("Summarize this document", doc).size)
        assertEquals(2, PlanningAgent.buildPlan("Summarize this document for my project goals", doc).size)

        // Standalone code helper skips Memory recall
        assertEquals(1, PlanningAgent.buildPlan("Fix this Kotlin coroutine bug").size)

        println("EVAL_METRIC phase3_questions=$questionsCorrect/${questionCases.size} phase3_actions=$actionsCorrect/${actionCases.size} phase3_clarify=$clarifyCorrect/${clarifyCases.size}")
    }

    @Test
    fun complexWorkflows_compareSourcesCreatesParallelResearchDag() {
        val comparePlan = PlanningAgent.buildPlan("Compare Kotlin vs Java and produce a report")
        assertEquals(3, comparePlan.size)
        assertEquals("WEB_RESEARCH", comparePlan[0].actionType)
        assertEquals("WEB_RESEARCH", comparePlan[1].actionType)
        assertEquals("Kotlin", comparePlan[0].parameter)
        assertEquals("Java", comparePlan[1].parameter)
        assertEquals("LLM_SYNTHESIS", comparePlan[2].actionType)
        assertEquals(listOf(0, 1), comparePlan[2].dependsOn)

        // Research comparison routes to DEEP thinking level
        assertEquals(
            GeminiService.THINKING_LEVEL_DEEP,
            GeminiService.selectThinkingLevel(AgentRole.RESEARCH, "Compare Kotlin vs Java and produce a report")
        )
        println("EVAL_METRIC phase3_compare_dag=PASS")
    }

    @Test
    fun toolRegistry_ranksMultilingualObjectivesAndReportsDisabledToolsHonestly() {
        val queries = listOf(
            "check battery and storage health" to "SYSTEM_HEALTH",
            "बैटरी और स्टोरेज दिखाओ" to "SYSTEM_HEALTH",
            "ಸಮಯ ಎಷ್ಟು" to "DATE_TIME",
            "weather forecast for Bengaluru" to "WEATHER",
            "research quantum computing sources" to "WEB_RESEARCH",
            "remind me to call mom" to "REMINDER_CREATE",
            "draft an email to manager" to "DRAFT_EMAIL"
        )
        var top1Hits = 0
        for ((q, expectedTool) in queries) {
            val ranked = ToolRegistry.rankToolsForObjective(q, limit = 3)
            assertTrue("Expected candidates for '$q'", ranked.isNotEmpty())
            if (ranked.first().definition.actionType == expectedTool) top1Hits++
            assertEquals("Top-1 tool mismatch for '$q': got ${ranked.map { it.definition.actionType }}", expectedTool, ranked.first().definition.actionType)
        }

        val disabledWeather = ToolRegistry.rankToolsForObjective("weather forecast", pluginOverrides = mapOf("weather_open_meteo" to false))
        val topWeather = disabledWeather.first { it.definition.actionType == "WEATHER" }
        assertFalse("Disabled weather tool must report isAvailable=false", topWeather.isAvailable)
        assertNotNull(topWeather.unavailableReason)

        // Post-execution tool output verification catches disguised errors and empty payloads
        assertNotNull(ToolRegistry.verifyToolOutput("WEATHER", "City located somewhere"))
        assertNull(ToolRegistry.verifyToolOutput("WEATHER", "Bengaluru: 24°C, Clear sky, humidity 55%"))
        assertNotNull(ToolRegistry.verifyToolOutput("SYSTEM_HEALTH", "Unable to read metrics"))
        assertNull(ToolRegistry.verifyToolOutput("SYSTEM_HEALTH", "RAM 4.2/8 GB, Battery 78%, Online"))
        println("EVAL_METRIC phase3_tool_ranking_top1=$top1Hits/${queries.size}")
    }

    @Test
    fun dynamicReplanning_recoversWeatherFailureBoundedAndRefusesSensitiveAutoReplan() {
        val failedWeather = TaskStep(
            index = 0,
            title = "Fetch live weather for Pune",
            agent = AgentRole.RESEARCH,
            actionType = "WEATHER",
            parameter = "Pune",
            status = StepStatus.FAILED
        )
        val replan = PlanningAgent.replanAfterFailure(
            failedStep = failedWeather,
            errorMessage = "Open-Meteo HTTP 503",
            nextIndex = 2,
            online = true,
            replansSoFar = 0,
            existingActions = emptySet()
        )
        assertNotNull("Online weather failure should replan to WEB_RESEARCH", replan)
        assertEquals("WEB_RESEARCH", replan!!.first.actionType)
        assertEquals("WEATHER", replan.second.originalActionType)

        // Offline refuses network replan honestly
        assertNull(PlanningAgent.replanAfterFailure(failedWeather, "Offline", 2, online = false, replansSoFar = 0, existingActions = emptySet()))

        // Budget exhausted prevents endless loops
        assertNull(PlanningAgent.replanAfterFailure(failedWeather, "Timeout", 2, online = true, replansSoFar = PlanningAgent.MAX_REPLANS, existingActions = emptySet()))

        // Sensitive REQUIRES_APPROVAL step never auto-replans
        val failedEmail = TaskStep(
            index = 0, title = "Email", agent = AgentRole.COMMUNICATION, actionType = "DRAFT_EMAIL",
            parameter = "a@b.com|Hi|Test", riskLevel = RiskLevel.REQUIRES_APPROVAL, status = StepStatus.FAILED
        )
        assertNull(PlanningAgent.replanAfterFailure(failedEmail, "No mail app", 1, online = true, replansSoFar = 0, existingActions = emptySet()))

        // Duplicate prevention blocks identical fallback twice
        assertNull(
            PlanningAgent.replanAfterFailure(
                failedWeather, "Error", 2, online = true, replansSoFar = 0,
                existingActions = setOf("WEB_RESEARCH|pune weather")
            )
        )

        // Verification recognizes recovered weather failure cleanly
        val report = VerificationAgent.verify(
            steps = listOf(failedWeather, replan.first.copy(status = StepStatus.COMPLETED, resultSummary = "Pune weather reference")),
            replyText = "Found web reference for Pune weather.",
            results = listOf(AgentResult(AgentRole.RESEARCH, "WEB_RESEARCH", true, "Pune weather reference summary text.")),
            replans = listOf(ReplanEvent(failedWeather.title, "WEATHER", "WEB_RESEARCH", "HTTP 503"))
        )
        assertTrue("Recovered replan should verify cleanly", report.isVerified)
        assertEquals(1, report.replans.size)
        println("EVAL_METRIC phase3_replan_guards=5/5")
    }

    @Test
    fun interruptedWorkflow_resumeSkipsCompletedStepsAndPreventsDuplicates() = runBlocking {
        val interruptedPlan = TaskPlan(
            goal = "Daily briefing with saved reminder",
            status = TaskStatus.CANCELLED,
            steps = listOf(
                TaskStep(
                    index = 0,
                    title = "Save reminder once",
                    agent = AgentRole.PERSONAL_ASSISTANT,
                    actionType = "REMINDER_CREATE",
                    parameter = "Buy milk|6 PM",
                    status = StepStatus.COMPLETED,
                    resultSummary = "Reminder saved: 'Buy milk' for 6 PM."
                ),
                TaskStep(
                    index = 1,
                    title = "Check date & clock",
                    agent = AgentRole.PERSONAL_ASSISTANT,
                    actionType = "DATE_TIME",
                    status = StepStatus.PENDING
                ),
                TaskStep(
                    index = 2,
                    title = "Duplicate reminder guard",
                    agent = AgentRole.PERSONAL_ASSISTANT,
                    actionType = "REMINDER_CREATE",
                    parameter = "Buy milk|6 PM",
                    status = StepStatus.PENDING
                )
            )
        )
        repository.saveTask(interruptedPlan)

        val outcome = orchestrator.resumePlan(
            plan = interruptedPlan,
            history = emptyList(),
            settings = VoiceSettings(),
            pluginOverrides = emptyMap()
        )
        assertEquals(TaskStatus.COMPLETED, outcome.plan.status)
        assertEquals(StepStatus.COMPLETED, outcome.plan.steps[0].status)
        assertEquals(StepStatus.COMPLETED, outcome.plan.steps[1].status)
        assertEquals(StepStatus.SKIPPED, outcome.plan.steps[2].status)
        assertEquals(0, repository.reminders.first().size) // Step 0 was NOT re-executed; step 2 was deduped!
        assertNotNull(outcome.verificationReport)
        assertTrue(outcome.verificationReport!!.agentLatencies.isNotEmpty())
        println("EVAL_METRIC phase3_resume_dedupe=PASS latency_records=${outcome.verificationReport!!.agentLatencies.size}")
    }

    @Test
    fun memoryIntelligence_rejectsGuessesFlagsOutdatedAndRanksByRecencySourceAndLanguage() = runBlocking {
        val memAgent = MemoryAgent(repository)
        val guesses = listOf(
            "maybe I prefer green tea",
            "I think maybe I live in Goa",
            "शायद मुझे कॉफी पसंद है",
            "ಬಹುಶಃ ನನಗೆ ಚಹಾ ಇಷ್ಟ"
        )
        var guessesRejected = 0
        for (g in guesses) {
            val res = memAgent.saveFact(g, g)
            if (res.epistemicStatus == EpistemicStatus.UNCERTAIN && res.data["action"] == "SKIPPED_UNCERTAIN") {
                guessesRejected++
            }
        }
        assertEquals("Guesses must not be saved as confirmed memories", guesses.size, guessesRejected)
        assertEquals(0, repository.memories.first().size)

        // Recency, outdated penalty, source trust, and language affinity ranking
        val now = 1_800_000_000_000L
        val oldEphemeral = MemoryRecord(
            id = "old_eph", title = "Meeting notes", content = "Currently reviewing Kotlin build today",
            category = MemoryCategory.NOTE, updatedAt = now - (14L * 24 * 3600_000L), confidence = 0.9f, source = "USER", languageCode = "en"
        )
        val freshTrusted = MemoryRecord(
            id = "fresh_user", title = "Kotlin build", content = "Kotlin build prefers Gradle KTS",
            category = MemoryCategory.FACT, updatedAt = now - 3600_000L, confidence = 0.95f, source = "USER", languageCode = "en"
        )
        val inferredLow = MemoryRecord(
            id = "inferred", title = "Kotlin build", content = "Kotlin build might use Groovy",
            category = MemoryCategory.FACT, updatedAt = now - 3600_000L, confidence = 0.4f, source = "INFERRED", languageCode = "en"
        )
        assertTrue(AuraRepository.isMemoryOutdated(oldEphemeral, now))
        assertFalse(AuraRepository.isMemoryOutdated(freshTrusted, now))

        val ranked = AuraRepository.rankRelevantMemories("Kotlin build", listOf(oldEphemeral, inferredLow, freshTrusted), limit = 3, nowMs = now)
        assertEquals("fresh_user", ranked.first().id)

        // Hindi & Kannada retrieval works cleanly
        val hiMem = MemoryRecord(id = "hi_1", title = "चाय पसंद", content = "मुझे अदरक चाय पसंद है", languageCode = "hi", updatedAt = now)
        val knMem = MemoryRecord(id = "kn_1", title = "ಬೆಂಗಳೂರು", content = "ನಾನು ಬೆಂಗಳೂರಿನಲ್ಲಿ ಇರುತ್ತೇನೆ", languageCode = "kn", updatedAt = now)
        assertEquals("hi_1", AuraRepository.rankRelevantMemories("अदरक चाय", listOf(hiMem, knMem), nowMs = now).first().id)
        assertEquals("kn_1", AuraRepository.rankRelevantMemories("ಬೆಂಗಳೂರಿನಲ್ಲಿ", listOf(hiMem, knMem), nowMs = now).first().id)

        println("EVAL_METRIC phase3_guesses_rejected=$guessesRejected/${guesses.size} phase3_outdated_detection=PASS")
    }

    @Test
    fun agentCollaboration_detectsConflictsFormatsPromptBlockAndGatesFactualChecks() {
        val weatherA = AgentResult(AgentRole.RESEARCH, "WEATHER", true, "City A: 18°C, Rain", sources = listOf("https://open-meteo.com"))
        val researchB = AgentResult(AgentRole.RESEARCH, "WEB_RESEARCH", true, "City A report cites 31°C average.", sources = listOf("https://en.wikipedia.org"))
        val memoryNote = AgentResult(AgentRole.MEMORY, "MEMORY_RECALL", true, "Prefers metric units", epistemicStatus = EpistemicStatus.USER_STATED)
        val failedStep = AgentResult(AgentRole.SYSTEM_MONITORING, "SYSTEM_HEALTH", false, "", errorMessage = "Disabled")
        val assumedNote = AgentResult(AgentRole.PERSONAL_ASSISTANT, "LLM_SYNTHESIS", true, "Estimated arrival time", epistemicStatus = EpistemicStatus.INFERRED_ASSUMPTION)

        val conflicts = VerificationAgent.detectInterAgentConflicts(listOf(weatherA, researchB))
        assertEquals(1, conflicts.size)
        assertTrue(conflicts.first().contains("18.0°C") || conflicts.first().contains("18°C"))

        val block = AgentCollaborationContext(
            results = listOf(weatherA, researchB, memoryNote, failedStep, assumedNote),
            conflicts = conflicts
        ).toPromptBlock()
        assertTrue(block.contains("[VERIFIED TOOL FACTS]"))
        assertTrue(block.contains("[USER MEMORY]"))
        assertTrue(block.contains("[UNCERTAIN / ASSUMED"))
        assertTrue(block.contains("[FAILED / UNAVAILABLE"))
        assertTrue(block.contains("[CONFLICTS DETECTED]"))

        // Factual verification gate triggers only when online & uncited
        assertNotNull(VerificationAgent.needsFactualVerification("What is the population of Tokyo?", emptyList(), online = true))
        assertNull(VerificationAgent.needsFactualVerification("What is the population of Tokyo?", emptyList(), online = false))
        assertNull(VerificationAgent.needsFactualVerification("What is the population of Tokyo?", listOf(researchB), online = true))
        assertNull(VerificationAgent.needsFactualVerification("Write a Kotlin helper function", emptyList(), online = true))

        println("EVAL_METRIC phase3_collaboration_conflicts=1 factual_gate=PASS")
    }
}
