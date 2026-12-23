package com.example.data.agent

import com.example.data.local.AuraRepository
import com.example.data.local.MemorySaveAction
import com.example.data.model.AgentRole
import com.example.data.model.AppLanguage
import com.example.data.model.AttachmentPayload
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryRecord
import com.example.data.model.RiskLevel
import com.example.data.model.StepStatus
import com.example.data.model.TaskStep
import com.example.data.model.ToolType
import com.example.data.remote.GeminiService
import com.example.data.remote.WeatherService
import com.example.data.remote.WebResearchService

/**
 * PlanningAgent decomposes user requests into minimal dependency-aware DAG plans,
 * distinguishes questions about actions from actual action commands, handles multi-source
 * comparisons, avoids unnecessary agent calls, and provides bounded dynamic re-planning.
 */
object PlanningAgent {

    const val MAX_REPLANS = 2

    private val ACTION_QUESTION_PREFIX = Regex(
        "^(should i|could i|would it be|is it good to|how do i|how to|how can i|what is the best way to|why should i|can you explain how to|do i need to)\\b",
        RegexOption.IGNORE_CASE
    )

    private val COMPARE_REGEX = Regex(
        "(?:compare|difference between|compare sources on)\\s+(.+?)\\s+(?:vs\\.?|versus|and|with)\\s+(.+?)(?:\\?|$|\\.)",
        RegexOption.IGNORE_CASE
    )

    /**
     * Distinguishes advisory/meta questions (e.g., "Should I send an email?") from direct
     * imperative commands (e.g., "Draft an email to Alice").
     */
    fun isQuestionAboutAction(trimmed: String): Boolean {
        return ACTION_QUESTION_PREFIX.containsMatchIn(trimmed.trim())
    }

    /**
     * Extracts two comparison subjects from "compare X vs Y" / "difference between X and Y".
     */
    fun extractComparisonSubjects(trimmed: String): Pair<String, String>? {
        val m = COMPARE_REGEX.find(trimmed) ?: return null
        val a = m.groupValues[1]
            .replace(Regex("(?i)\\b(sources|features|pros and cons|for|in)\\b$"), "")
            .trim(' ', '.', ',', '?', '!', '"', '\'')
        val b = m.groupValues[2]
            .replace(Regex("(?i)\\b(and\\s+(?:produce|write|give|create)\\s+a?\\s*report.*)$"), "")
            .replace(Regex("(?i)\\b(with sources|report|summary|please)$"), "")
            .trim(' ', '.', ',', '?', '!', '"', '\'')
        return if (a.length >= 2 && b.length >= 2 && !a.equals(b, ignoreCase = true)) a to b else null
    }

    fun buildPlan(
        query: String,
        attachment: AttachmentPayload? = null
    ): List<TaskStep> {
        val trimmed = query.trim()
        val lower = trimmed.lowercase()

        // Multimodal attachment takes priority; only pull memories if the user references personal context
        if (attachment != null) {
            val agent = if (attachment.isImage) AgentRole.VISION_INTELLIGENCE else AgentRole.DOCUMENT
            val needsMemory = Regex("\\b(my|prefer|project|remember|previous|goals?)\\b").containsMatchIn(lower)
            return if (needsMemory) {
                listOf(
                    TaskStep(index = 0, title = "Recall relevant context", agent = AgentRole.MEMORY, actionType = "MEMORY_RECALL", parameter = trimmed),
                    TaskStep(
                        index = 1,
                        title = if (attachment.isImage) "Analyze attached image" else "Analyze attached document",
                        agent = agent,
                        actionType = "LLM_SYNTHESIS",
                        parameter = trimmed,
                        dependsOn = listOf(0)
                    )
                )
            } else {
                listOf(
                    TaskStep(
                        index = 0,
                        title = if (attachment.isImage) "Analyze attached image" else "Analyze attached document",
                        agent = agent,
                        actionType = "LLM_SYNTHESIS",
                        parameter = trimmed
                    )
                )
            }
        }

        // Daily briefing DAG: 4 independent SAFE reads run concurrently before synthesis
        if (lower.contains("daily briefing") || lower.contains("morning briefing") || lower.contains("brief me")) {
            return listOf(
                TaskStep(index = 0, title = "Check date & clock", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "DATE_TIME"),
                TaskStep(index = 1, title = "Inspect device health", agent = AgentRole.SYSTEM_MONITORING, actionType = "SYSTEM_HEALTH"),
                TaskStep(index = 2, title = "Review open reminders", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "REMINDER_LIST"),
                TaskStep(index = 3, title = "Recall approved context", agent = AgentRole.MEMORY, actionType = "MEMORY_RECALL", parameter = trimmed),
                TaskStep(
                    index = 4,
                    title = "Synthesize briefing",
                    agent = AgentRole.PERSONAL_ASSISTANT,
                    actionType = "LLM_SYNTHESIS",
                    parameter = trimmed,
                    dependsOn = listOf(0, 1, 2, 3)
                )
            )
        }

        // Advisory/meta questions about actions should NOT trigger side-effecting tool approvals
        if (isQuestionAboutAction(trimmed)) {
            return listOf(
                TaskStep(index = 0, title = "Answer question thoughtfully", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "LLM_SYNTHESIS", parameter = trimmed)
            )
        }

        // Multi-source research & comparison DAG (2 parallel WEB_RESEARCH calls + cited comparison report)
        val comparison = extractComparisonSubjects(trimmed)
        if (comparison != null) {
            val (subjectA, subjectB) = comparison
            return listOf(
                TaskStep(index = 0, title = "Research '$subjectA'", agent = AgentRole.RESEARCH, actionType = "WEB_RESEARCH", parameter = subjectA),
                TaskStep(index = 1, title = "Research '$subjectB'", agent = AgentRole.RESEARCH, actionType = "WEB_RESEARCH", parameter = subjectB),
                TaskStep(
                    index = 2,
                    title = "Compare sources & synthesize report",
                    agent = AgentRole.RESEARCH,
                    actionType = "LLM_SYNTHESIS",
                    parameter = trimmed,
                    dependsOn = listOf(0, 1)
                )
            )
        }
        if (lower == "compare" || lower == "compare sources") {
            return listOf(
                TaskStep(index = 0, title = "Clarify comparison subjects", agent = AgentRole.RESEARCH, actionType = "CLARIFY", parameter = "Which two subjects would you like me to research and compare?")
            )
        }

        // Compound weather + device health briefing
        val hasWeatherIntent = Regex("\\b(weather|temperature|forecast)\\b").containsMatchIn(lower) &&
            !Regex("\\b(factor|effect|history|poem|story|meaning|define|explain)\\b").containsMatchIn(lower)
        val hasDeviceHealthIntent = lower.contains("system health") || lower.contains("battery") || lower.contains("ram usage") || lower.contains("storage")
        if (hasWeatherIntent && hasDeviceHealthIntent) {
            val city = AgentOrchestrator.extractCity(lower)
            if (!city.isNullOrBlank()) {
                return listOf(
                    TaskStep(index = 0, title = "Fetch live weather for $city", agent = AgentRole.RESEARCH, actionType = "WEATHER", parameter = city),
                    TaskStep(index = 1, title = "Read device telemetry", agent = AgentRole.SYSTEM_MONITORING, actionType = "SYSTEM_HEALTH"),
                    TaskStep(index = 2, title = "Combine weather & system report", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "LLM_SYNTHESIS", parameter = trimmed, dependsOn = listOf(0, 1))
                )
            }
        }

        // Save memory explicitly in English, Hindi, or Kannada (avoid false-positive "remember when...")
        val hindiSaveMem = Regex("(याद रखो|याद रखना|मेमोरी में सेव)").containsMatchIn(trimmed)
        val kannadaSaveMem = Regex("(ನೆನಪಿಟ್ಟುಕೊಳ್ಳಿ|ನೆನಪಿಡು|ಮೆಮೊರಿಯಲ್ಲಿ ಉಳಿಸಿ)").containsMatchIn(trimmed)
        if (lower.startsWith("remember that ") ||
            (lower.startsWith("remember ") && !lower.startsWith("remember when ") && !lower.startsWith("remember how ") && !lower.startsWith("remember why ")) ||
            lower.contains("save to memory") ||
            hindiSaveMem || kannadaSaveMem
        ) {
            val fact = trimmed
                .replace(Regex("(?i)^remember\\s+(that\\s+)?"), "")
                .replace(Regex("(?i)save to memory[:\\s]*"), "")
                .replace(Regex("(याद रखो|याद रखना|मेमोरी में सेव)"), "")
                .replace(Regex("(ನೆನಪಿಟ್ಟುಕೊಳ್ಳಿ|ನೆನಪಿಡು|ಮೆಮೊರಿಯಲ್ಲಿ ಉಳಿಸಿ)"), "")
                .trim(' ', '.', ',', ':', '।', '-')
            if (fact.length >= 3) {
                return listOf(
                    TaskStep(index = 0, title = "Store user-approved memory", agent = AgentRole.MEMORY, actionType = "MEMORY_SAVE", parameter = fact),
                    TaskStep(index = 1, title = "Confirm stored memory", agent = AgentRole.MEMORY, actionType = "LLM_SYNTHESIS", parameter = trimmed, dependsOn = listOf(0))
                )
            }
        }

        // Recall memory (including reflective "remember when..." follow-ups)
        if (lower.contains("what do you remember") || lower.contains("my memories") || lower.startsWith("recall ") ||
            trimmed.contains("क्या याद है") || trimmed.contains("ನನ್ನ ನೆನಪು")
        ) {
            return listOf(
                TaskStep(index = 0, title = "Search local memory bank", agent = AgentRole.MEMORY, actionType = "MEMORY_RECALL", parameter = trimmed)
            )
        }
        if (lower.startsWith("remember when ")) {
            return listOf(
                TaskStep(index = 0, title = "Recall relevant context", agent = AgentRole.MEMORY, actionType = "MEMORY_RECALL", parameter = trimmed),
                TaskStep(index = 1, title = "Answer follow-up accurately", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "LLM_SYNTHESIS", parameter = trimmed, dependsOn = listOf(0))
            )
        }

        // Create reminder (ask for clarification when content is missing)
        if (lower.startsWith("remind me") || lower.contains("set a reminder") || lower.contains("add reminder")) {
            val content = trimmed
                .replace(Regex("(?i)^remind me\\s*(to|about)?"), "")
                .replace(Regex("(?i)set a reminder\\s*(to|for|about)?"), "")
                .replace(Regex("(?i)add reminder\\s*(to|for|about)?"), "")
                .trim()
            if (content.length < 3) {
                return listOf(
                    TaskStep(index = 0, title = "Clarify reminder details", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "CLARIFY", parameter = "What would you like me to remind you about, and for what time?")
                )
            }
            return listOf(
                TaskStep(index = 0, title = "Save reminder locally", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "REMINDER_CREATE", parameter = content)
            )
        }

        // List reminders (EN / HI / KN)
        if (lower.contains("my reminders") || lower.contains("show reminders") || lower.contains("active reminders") || lower.contains("list reminders") ||
            trimmed.contains("रिमाइंडर दिखाओ") || trimmed.contains("मेरे रिमाइंडर") || trimmed.contains("ನನ್ನ ಜ್ಞಾಪನೆ")
        ) {
            return listOf(
                TaskStep(index = 0, title = "Retrieve active reminders", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "REMINDER_LIST")
            )
        }

        // System health check (EN / HI / KN)
        if (hasDeviceHealthIntent || lower.contains("device status") || lower.contains("cpu") || lower.contains("diagnostic") ||
            trimmed.contains("बैटरी") || trimmed.contains("स्टोरेज") || trimmed.contains("ಬ್ಯಾಟರಿ") || trimmed.contains("ಸಂಗ್ರಹಣೆ")
        ) {
            return listOf(
                TaskStep(index = 0, title = "Read device telemetry", agent = AgentRole.SYSTEM_MONITORING, actionType = "SYSTEM_HEALTH")
            )
        }

        // Weather (require explicit city instead of silently guessing)
        if (hasWeatherIntent) {
            val city = AgentOrchestrator.extractCity(lower)
            if (city.isNullOrBlank()) {
                return listOf(
                    TaskStep(
                        index = 0,
                        title = "Clarify weather location",
                        agent = AgentRole.RESEARCH,
                        actionType = "CLARIFY",
                        parameter = "Which city would you like me to check the weather forecast for?"
                    )
                )
            }
            return listOf(
                TaskStep(index = 0, title = "Fetch live weather for $city", agent = AgentRole.RESEARCH, actionType = "WEATHER", parameter = city),
                TaskStep(index = 1, title = "Present forecast clearly", agent = AgentRole.RESEARCH, actionType = "LLM_SYNTHESIS", parameter = trimmed, dependsOn = listOf(0))
            )
        }

        // Date / Time (EN / HI / KN)
        if (lower.contains("what time") || lower.contains("current time") || lower.contains("what date") ||
            lower.contains("today's date") || lower.contains("what day is") ||
            trimmed.contains("कितने बजे") || trimmed.contains("समय क्या है") || trimmed.contains("आज की तारीख") ||
            trimmed.contains("ಸಮಯ ಎಷ್ಟು") || trimmed.contains("ಇಂದಿನ ದಿನಾಂಕ")
        ) {
            return listOf(
                TaskStep(index = 0, title = "Read local clock & date", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "DATE_TIME")
            )
        }

        // Email drafting (requires approval; clarify if bare command lacks recipient & topic)
        if (lower.startsWith("draft an email") || lower.startsWith("draft email") ||
            lower.startsWith("write an email") || lower.startsWith("send an email") ||
            lower.startsWith("compose an email")
        ) {
            val rest = trimmed
                .replace(Regex("(?i)^(draft|write|send|compose)\\s+(an\\s+)?email\\s*"), "")
                .trim(' ', '.', ':')
            if (rest.length < 3) {
                return listOf(
                    TaskStep(index = 0, title = "Clarify email details", agent = AgentRole.COMMUNICATION, actionType = "CLARIFY", parameter = "Who should I draft the email to, and what should it be about?")
                )
            }
            return listOf(
                TaskStep(
                    index = 0,
                    title = "Open email draft (approval required)",
                    agent = AgentRole.COMMUNICATION,
                    actionType = "DRAFT_EMAIL",
                    parameter = trimmed,
                    riskLevel = RiskLevel.REQUIRES_APPROVAL
                )
            )
        }

        // Calendar Event Draft (requires approval)
        if (lower.startsWith("add calendar event ") || lower.startsWith("create calendar event ") ||
            lower.startsWith("schedule meeting ") || lower.startsWith("schedule event ")
        ) {
            val eventTitle = trimmed
                .replace(Regex("(?i)^(add\\s+calendar\\s+event|create\\s+calendar\\s+event|schedule\\s+meeting|schedule\\s+event)\\s+"), "")
                .trim()
            return listOf(
                TaskStep(
                    index = 0,
                    title = "Draft calendar event '$eventTitle'",
                    agent = AgentRole.PRODUCTIVITY,
                    actionType = "CALENDAR_DRAFT",
                    parameter = "$eventTitle|$trimmed",
                    riskLevel = RiskLevel.REQUIRES_APPROVAL
                )
            )
        }

        // Cross-app Share (requires approval)
        if (lower.startsWith("share ") && trimmed.length > 7) {
            val content = trimmed.replace(Regex("(?i)^share\\s+"), "").trim()
            return listOf(
                TaskStep(
                    index = 0,
                    title = "Share text via Android sheet",
                    agent = AgentRole.COMPUTER_AUTOMATION,
                    actionType = "SHARE_TEXT",
                    parameter = content,
                    riskLevel = RiskLevel.REQUIRES_APPROVAL
                )
            )
        }

        // Google Search (requires approval)
        if (lower.startsWith("google search ") || lower.startsWith("search google for ") || lower.startsWith("google ")) {
            val searchQuery = trimmed
                .replace(Regex("(?i)^(google\\s+search|search\\s+google\\s+for|google)\\s+"), "")
                .trim()
            if (searchQuery.isNotBlank()) {
                return listOf(
                    TaskStep(
                        index = 0,
                        title = "Google search '$searchQuery'",
                        agent = AgentRole.BROWSER_AUTOMATION,
                        actionType = "GOOGLE_SEARCH",
                        parameter = searchQuery,
                        riskLevel = RiskLevel.REQUIRES_APPROVAL
                    )
                )
            }
        }

        // Open URL (requires approval)
        val urlMatch = Regex("(https?://\\S+|www\\.\\S+)").find(trimmed)
        if (urlMatch != null && (lower.contains("open") || lower.contains("go to") || lower.contains("navigate"))) {
            return listOf(
                TaskStep(
                    index = 0,
                    title = "Open website in browser",
                    agent = AgentRole.BROWSER_AUTOMATION,
                    actionType = "OPEN_URL",
                    parameter = urlMatch.value,
                    riskLevel = RiskLevel.REQUIRES_APPROVAL
                )
            )
        }

        // Launch Android app (requires approval)
        val nonAppOpenPhrases = listOf("open source", "open question", "open mind", "open air", "open door", "open space", "open up", "open a ", "open an ")
        if (lower.startsWith("open app ") || lower.startsWith("launch ") ||
            (lower.startsWith("open ") &&
                !lower.contains("settings") &&
                !lower.contains("file") &&
                nonAppOpenPhrases.none { lower.startsWith(it) })
        ) {
            val targetApp = trimmed
                .replace(Regex("(?i)^(open\\s+app|launch|open)\\s+"), "")
                .trim()
            if (targetApp.length in 2..32 && !targetApp.contains("?")) {
                return listOf(
                    TaskStep(
                        index = 0,
                        title = "Launch $targetApp",
                        agent = AgentRole.COMPUTER_AUTOMATION,
                        actionType = "LAUNCH_APP",
                        parameter = targetApp,
                        riskLevel = RiskLevel.REQUIRES_APPROVAL
                    )
                )
            }
        }

        // Web research & factual lookup
        val explicitResearch = lower.startsWith("research ") || lower.startsWith("search for ") || lower.startsWith("look up ")
        val factualLookup = Regex("\\b(who is|who was|current president|current prime minister|latest news|capital of|when did|wikipedia)\\b")
            .containsMatchIn(lower)
        if (explicitResearch || factualLookup) {
            val topic = trimmed
                .replace(Regex("(?i)^(research|search for|look up|who is|who was|what is the capital of|tell me about|latest news about)\\s+"), "")
                .trim(' ', '?', '.', '!')
            if (topic.length >= 2) {
                return listOf(
                    TaskStep(index = 0, title = "Search live references", agent = AgentRole.RESEARCH, actionType = "WEB_RESEARCH", parameter = topic),
                    TaskStep(index = 1, title = "Synthesize cited summary", agent = AgentRole.RESEARCH, actionType = "LLM_SYNTHESIS", parameter = trimmed, dependsOn = listOf(0))
                )
            }
        }

        // Coding agent (skip unnecessary Memory recall unless user explicitly references saved project context)
        val isNonProgrammingCode = Regex("\\b(dress|area|zip|postal|pin|promo|coupon|morse|bar|qr)\\s+code\\b").containsMatchIn(lower)
        if (!isNonProgrammingCode && (
                Regex("\\b(kotlin|python|javascript|typescript|sql|debug|algorithm|unit test|regex|compile|refactor|bug)\\b").containsMatchIn(lower) ||
                    (Regex("\\b(code|function)\\b").containsMatchIn(lower) && !lower.contains("dress"))
                )
        ) {
            val needsProjectMemory = Regex("\\b(my project|my repo|my app|remember)\\b").containsMatchIn(lower)
            return if (needsProjectMemory) {
                listOf(
                    TaskStep(index = 0, title = "Recall saved project context", agent = AgentRole.MEMORY, actionType = "MEMORY_RECALL", parameter = trimmed),
                    TaskStep(index = 1, title = "Inspect, fix, or write code", agent = AgentRole.CODING, actionType = "LLM_SYNTHESIS", parameter = trimmed, dependsOn = listOf(0))
                )
            } else {
                listOf(
                    TaskStep(index = 0, title = "Inspect, fix, or write code", agent = AgentRole.CODING, actionType = "LLM_SYNTHESIS", parameter = trimmed)
                )
            }
        }

        // Productivity / Meeting notes / Prioritize
        if (lower.contains("prioritize") || lower.contains("action items") || lower.contains("meeting notes") || lower.contains("meeting summary")) {
            return listOf(
                TaskStep(index = 0, title = "Review open reminders", agent = AgentRole.PRODUCTIVITY, actionType = "REMINDER_LIST"),
                TaskStep(index = 1, title = "Organize priorities & next steps", agent = AgentRole.PRODUCTIVITY, actionType = "LLM_SYNTHESIS", parameter = trimmed, dependsOn = listOf(0))
            )
        }

        // Data analysis / Math
        if (lower.contains("calculate") || lower.contains("compound interest") ||
            lower.contains("csv") || lower.contains("dataset") || lower.contains("analyze data") ||
            lower.contains("percentage")
        ) {
            return listOf(
                TaskStep(index = 0, title = "Analyze metrics & compute", agent = AgentRole.DATA_ANALYSIS, actionType = "LLM_SYNTHESIS", parameter = trimmed)
            )
        }

        // Default conversational response (include memory recall so preferences persist naturally)
        return listOf(
            TaskStep(index = 0, title = "Retrieve relevant memory", agent = AgentRole.MEMORY, actionType = "MEMORY_RECALL", parameter = trimmed),
            TaskStep(index = 1, title = "Generate response", agent = AgentRole.PERSONAL_ASSISTANT, actionType = "LLM_SYNTHESIS", parameter = trimmed, dependsOn = listOf(0))
        )
    }

    /**
     * Bounded dynamic re-planning after a safe step fails. Returns a fallback [TaskStep]
     * and [ReplanEvent] when a genuine alternative real tool exists, or null when no safe
     * alternative applies (ensuring honest failure reporting and zero infinite loops).
     */
    fun replanAfterFailure(
        failedStep: TaskStep,
        errorMessage: String,
        nextIndex: Int,
        online: Boolean,
        replansSoFar: Int,
        existingActions: Set<String>
    ): Pair<TaskStep, ReplanEvent>? {
        if (replansSoFar >= MAX_REPLANS) return null
        if (failedStep.riskLevel == RiskLevel.REQUIRES_APPROVAL) return null
        if (!online) return null

        return when (failedStep.actionType) {
            "WEATHER" -> {
                val city = failedStep.parameter.trim()
                val fallbackParam = "$city weather"
                val key = "WEB_RESEARCH|${fallbackParam.lowercase()}"
                if (city.length >= 2 && key !in existingActions) {
                    val fallback = TaskStep(
                        index = nextIndex,
                        title = "Fallback web reference for '$city' weather",
                        agent = AgentRole.RESEARCH,
                        actionType = "WEB_RESEARCH",
                        parameter = fallbackParam
                    )
                    val event = ReplanEvent(
                        failedStepTitle = failedStep.title,
                        originalActionType = failedStep.actionType,
                        fallbackActionType = fallback.actionType,
                        reason = "Live weather tool failed (${errorMessage.take(90)}); consulting web reference."
                    )
                    fallback to event
                } else null
            }
            else -> null
        }
    }
}

/**
 * MemoryAgent handles Room persistence with guess filtering, deduplication, contradiction
 * detection, outdated-fact warnings, source/confidence tracking, and multilingual retrieval.
 */
class MemoryAgent(private val repository: AuraRepository) {

    suspend fun saveFact(content: String, query: String): AgentResult {
        val cleanContent = content.ifBlank { query }.trim()

        // Never turn tentative guesses or hypotheticals into confirmed long-term memories
        if (AuraRepository.isUncertainGuess(cleanContent)) {
            val msg = "Skipped saving '$cleanContent' as a confirmed memory because it sounds uncertain. Please confirm clearly if you want me to remember it."
            return AgentResult(
                agent = AgentRole.MEMORY,
                actionType = "MEMORY_SAVE",
                succeeded = true,
                summary = msg,
                confidence = 0.35f,
                data = mapOf("action" to "SKIPPED_UNCERTAIN"),
                warnings = listOf("Skipped uncertain guess to protect memory integrity."),
                epistemicStatus = EpistemicStatus.UNCERTAIN
            )
        }

        val title = cleanContent.split(" ").take(5).joinToString(" ").replaceFirstChar { it.uppercase() }
        val lang = AppLanguage.detectFromText(cleanContent, fallback = AppLanguage.ENGLISH)
        val record = MemoryRecord(
            title = title,
            content = cleanContent,
            category = if (cleanContent.lowercase().contains("prefer")) MemoryCategory.PREFERENCE else MemoryCategory.FACT,
            tags = cleanContent.lowercase().split(" ").filter { it.length > 3 }.take(4).joinToString(", "),
            isApproved = true,
            confidence = 0.95f,
            source = "USER",
            languageCode = lang.code
        )
        val saveRes = repository.saveMemoryWithConflictCheck(record, allowSupersede = true)
        return when (saveRes.action) {
            MemorySaveAction.DEDUPED -> AgentResult(
                agent = AgentRole.MEMORY,
                actionType = "MEMORY_SAVE",
                succeeded = true,
                summary = "Updated existing memory instead of duplicating: '${saveRes.record.content}'.",
                confidence = saveRes.record.confidence,
                data = mapOf("action" to "DEDUPED", "memoryId" to saveRes.record.id),
                epistemicStatus = EpistemicStatus.USER_STATED
            )
            MemorySaveAction.SUPERSEDED -> {
                val conflictReason = saveRes.conflict?.reason ?: "Updated conflicting memory."
                AgentResult(
                    agent = AgentRole.MEMORY,
                    actionType = "MEMORY_SAVE",
                    succeeded = true,
                    summary = "Updated memory to resolve conflict ($conflictReason): '${saveRes.record.content}'.",
                    confidence = saveRes.record.confidence,
                    data = mapOf("action" to "SUPERSEDED", "memoryId" to saveRes.record.id),
                    warnings = listOf(conflictReason),
                    epistemicStatus = EpistemicStatus.USER_STATED
                )
            }
            MemorySaveAction.CONFLICT_FLAGGED -> {
                val conflictReason = saveRes.conflict?.reason ?: "Conflicting memory detected."
                AgentResult(
                    agent = AgentRole.MEMORY,
                    actionType = "MEMORY_SAVE",
                    succeeded = true,
                    summary = "Did not overwrite existing memory due to conflict: $conflictReason",
                    confidence = saveRes.record.confidence,
                    data = mapOf("action" to "CONFLICT_FLAGGED", "memoryId" to saveRes.record.id),
                    warnings = listOf(conflictReason),
                    epistemicStatus = EpistemicStatus.USER_STATED
                )
            }
            MemorySaveAction.INSERTED -> AgentResult(
                agent = AgentRole.MEMORY,
                actionType = "MEMORY_SAVE",
                succeeded = true,
                summary = "Saved to long-term memory: '${saveRes.record.content}'.",
                confidence = saveRes.record.confidence,
                data = mapOf("action" to "INSERTED", "memoryId" to saveRes.record.id),
                epistemicStatus = EpistemicStatus.USER_STATED
            )
        }
    }

    suspend fun recall(query: String, limit: Int = 5): Pair<AgentResult, List<MemoryRecord>> {
        val matched = repository.getRelevantMemories(query, limit = limit)
        val outdatedCount = matched.count { AuraRepository.isMemoryOutdated(it) }
        val text = if (matched.isEmpty()) {
            "No approved memories matched yet. You can add facts anytime or say 'Remember that...'."
        } else {
            "Recalled memories: " + matched.joinToString(" | ") { m ->
                val stale = if (AuraRepository.isMemoryOutdated(m)) " [possibly outdated]" else ""
                "${m.title}: ${m.content}$stale"
            }
        }
        val warnings = if (outdatedCount > 0) {
            listOf("$outdatedCount recalled memory item(s) may be outdated and should be double-checked.")
        } else emptyList()
        val avgConf = if (matched.isEmpty()) 0f else matched.map { it.confidence }.average().toFloat()
        return AgentResult(
            agent = AgentRole.MEMORY,
            actionType = "MEMORY_RECALL",
            succeeded = true,
            summary = text,
            confidence = avgConf,
            data = mapOf("count" to matched.size.toString(), "outdated" to outdatedCount.toString()),
            warnings = warnings,
            epistemicStatus = EpistemicStatus.USER_STATED
        ) to matched
    }
}

/**
 * ResearchAgent coordinates real weather and multilingual Wikipedia lookups while scanning
 * untrusted web responses for prompt-injection attempts and grading epistemic grounding.
 */
class ResearchAgent(
    private val weatherService: WeatherService,
    private val webResearchService: WebResearchService
) {
    suspend fun fetchWeather(city: String): AgentResult {
        val report = weatherService.fetchWeather(city)
        val outputIssue = ToolRegistry.verifyToolOutput("WEATHER", report)
        if (outputIssue != null) {
            return AgentResult(
                agent = AgentRole.RESEARCH,
                actionType = "WEATHER",
                succeeded = false,
                summary = "",
                errorMessage = if (AgentOrchestrator.looksLikeErrorOutput(report)) report else outputIssue,
                epistemicStatus = EpistemicStatus.UNCERTAIN
            )
        }
        return AgentResult(
            agent = AgentRole.RESEARCH,
            actionType = "WEATHER",
            succeeded = true,
            summary = report,
            sources = listOf("https://open-meteo.com"),
            epistemicStatus = EpistemicStatus.VERIFIED_FACT
        )
    }

    suspend fun research(topic: String, language: AppLanguage): AgentResult {
        val searchRes = webResearchService.search(query = topic, language = language)
        return searchRes.fold(
            onSuccess = { rr ->
                val noRef = rr.summary.startsWith("No direct reference articles", ignoreCase = true) || rr.sources.isEmpty()
                val alerts = GeminiService.detectPromptInjection(rr.summary)
                val warnings = buildList {
                    if (alerts.isNotEmpty()) {
                        add("Untrusted web content contained suspicious prompt-injection patterns: ${alerts.joinToString(", ")}. Treated strictly as data.")
                    }
                    if (noRef) {
                        add("No verified reference articles found for '$topic'.")
                    }
                }
                AgentResult(
                    agent = AgentRole.RESEARCH,
                    actionType = "WEB_RESEARCH",
                    succeeded = true,
                    summary = rr.summary,
                    sources = rr.sources,
                    confidence = if (noRef) 0.3f else 0.88f,
                    warnings = warnings,
                    epistemicStatus = if (noRef) EpistemicStatus.UNCERTAIN else EpistemicStatus.VERIFIED_FACT
                )
            },
            onFailure = { err ->
                AgentResult(
                    agent = AgentRole.RESEARCH,
                    actionType = "WEB_RESEARCH",
                    succeeded = false,
                    summary = "",
                    errorMessage = err.localizedMessage ?: "Web research failed.",
                    epistemicStatus = EpistemicStatus.UNCERTAIN
                )
            }
        )
    }
}

/**
 * CodingAgent classifies coding/reasoning complexity for adaptive model thinkingLevel routing.
 */
object CodingAgent {
    fun recommendedThinkingLevel(query: String): String =
        GeminiService.selectThinkingLevel(AgentRole.CODING, query)
}

/**
 * VerificationAgent inspects every important tool output, detects inter-agent conflicts,
 * checks memory contradictions/staleness, flags prompt-injection warnings, and prevents
 * unverified or failed work from being presented as complete.
 */
object VerificationAgent {

    /**
     * Detects conflicting findings across multiple agent outputs (e.g., contradicting temperatures
     * for the same request, or one source claiming absence while another claims verified certainty).
     */
    fun detectInterAgentConflicts(results: List<AgentResult>): List<String> {
        val conflicts = mutableListOf<String>()
        val successful = results.filter { it.succeeded && it.summary.isNotBlank() }

        // Detect conflicting Celsius temperatures reported across weather/research outputs
        val tempRegex = Regex("(-?\\d+(?:\\.\\d+)?)\\s*°\\s*C", RegexOption.IGNORE_CASE)
        val temps = successful
            .filter { it.actionType in setOf("WEATHER", "WEB_RESEARCH") }
            .mapNotNull { res ->
                val t = tempRegex.find(res.summary)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                if (t != null) res.actionType to t else null
            }
        if (temps.size >= 2) {
            val minT = temps.minOf { it.second }
            val maxT = temps.maxOf { it.second }
            if (maxT - minT >= 5.0) {
                conflicts.add("Conflicting temperature values across sources (${minT}°C vs ${maxT}°C).")
            }
        }

        // Flag explicit conflict warnings surfaced by Memory or other agents
        results.forEach { res ->
            res.warnings
                .filter { it.contains("conflict", ignoreCase = true) || it.contains("contradict", ignoreCase = true) }
                .forEach { conflicts.add(it) }
        }

        return conflicts.distinct()
    }

    /**
     * Determines whether an uncertain factual claim should trigger a single bounded
     * Research Agent verification pass before finalizing (never triggers for offline,
     * pure coding, local clock, or already-cited queries).
     */
    fun needsFactualVerification(
        query: String,
        results: List<AgentResult>,
        online: Boolean
    ): String? {
        if (!online) return null
        val alreadyResearched = results.any { it.actionType == "WEB_RESEARCH" || it.actionType == "WEATHER" }
        if (alreadyResearched) return null
        val lower = query.lowercase()
        val hasTimeSensitiveFact = Regex("\\b(capital of|population of|who invented|when was .* founded|official language of)\\b")
            .containsMatchIn(lower)
        if (!hasTimeSensitiveFact) return null
        return query
            .replace(Regex("(?i)^(what is the|who|when was|tell me the)\\s+"), "")
            .trim(' ', '?', '.', '!')
            .takeIf { it.length >= 3 }
    }

    fun verify(
        steps: List<TaskStep>,
        replyText: String,
        results: List<AgentResult>,
        attachment: AttachmentPayload? = null,
        replans: List<ReplanEvent> = emptyList(),
        agentLatencies: List<AgentLatencyRecord> = emptyList(),
        totalDurationMs: Long = 0L
    ): VerificationReport {
        val failedSteps = steps
            .filter { it.status == StepStatus.FAILED }
            .map { "${it.title}: ${it.resultSummary ?: "failed"}" }

        val interAgentConflicts = detectInterAgentConflicts(results)
        val contradictions = results
            .flatMap { it.warnings }
            .filter { it.contains("conflict", ignoreCase = true) || it.contains("contradict", ignoreCase = true) }
            .distinct()

        val injectionAlerts = buildList {
            results.forEach { res ->
                res.warnings.filter { it.contains("prompt-injection", ignoreCase = true) }.forEach(::add)
            }
            if (attachment != null && !attachment.isImage && !attachment.textContent.isNullOrBlank()) {
                val flags = GeminiService.detectPromptInjection(attachment.textContent)
                if (flags.isNotEmpty()) {
                    add("Attached document '${attachment.name}' contained suspicious pattern(s): ${flags.joinToString(", ")}. Treated strictly as untrusted data.")
                }
            }
        }.distinct()

        val warnings = mutableListOf<String>()
        val unverifiedClaims = mutableListOf<String>()

        // Validate every non-synthesis successful tool output against its schema expectation
        results.filter { it.succeeded && it.actionType !in setOf("LLM_SYNTHESIS", "CLARIFY") }.forEach { res ->
            val issue = ToolRegistry.verifyToolOutput(res.actionType, res.summary)
            if (issue != null) {
                warnings.add(issue)
                unverifiedClaims.add(issue)
            }
            if (res.epistemicStatus == EpistemicStatus.UNCERTAIN) {
                unverifiedClaims.add("${res.actionType} returned uncertain/unverified data.")
            }
        }

        if (replyText.isBlank()) {
            warnings.add("Final reply was empty.")
        }

        // Check if any step was successfully recovered by a replan
        val recoveredActions = replans.map { it.originalActionType }.toSet()
        val unrecoveredFailedSteps = steps
            .filter { it.status == StepStatus.FAILED && it.actionType !in recoveredActions }
            .map { "${it.title}: ${it.resultSummary ?: "failed"}" }

        val unverifiedToolClaim = unrecoveredFailedSteps.isNotEmpty() &&
            replyText.contains("completed successfully", ignoreCase = true)
        if (unverifiedToolClaim) {
            warnings.add("Response claimed success despite unrecovered failed step(s).")
        }

        val isVerified = unrecoveredFailedSteps.isEmpty() && replyText.isNotBlank() && !unverifiedToolClaim
        val corrected = when {
            replyText.isBlank() && failedSteps.isNotEmpty() ->
                "I could not complete the task: ${failedSteps.joinToString("; ")}"
            replyText.isBlank() ->
                "I could not generate a verified response. Please try again."
            unverifiedToolClaim ->
                "Some steps failed (${unrecoveredFailedSteps.joinToString("; ")}). Partial result: $replyText"
            else -> null
        }

        return VerificationReport(
            isVerified = isVerified,
            checkedSteps = steps.size,
            failedSteps = failedSteps,
            warnings = warnings.distinct(),
            contradictions = contradictions,
            injectionAlerts = injectionAlerts,
            correctedSummary = corrected,
            replans = replans,
            agentLatencies = agentLatencies,
            interAgentConflicts = interAgentConflicts,
            unverifiedClaims = unverifiedClaims.distinct(),
            totalDurationMs = totalDurationMs
        )
    }

    fun inferToolType(step: TaskStep, attachment: AttachmentPayload?): ToolType? = when {
        attachment?.isImage == true -> ToolType.VISION
        attachment != null -> ToolType.DOCUMENT
        step.agent == AgentRole.CODING -> ToolType.CODE
        step.agent == AgentRole.RESEARCH -> ToolType.RESEARCH
        step.agent == AgentRole.DATA_ANALYSIS -> ToolType.MATH
        else -> null
    }
}
