package com.example.data.agent

import com.example.data.model.AgentRole
import com.example.data.model.RiskLevel
import com.example.data.model.TaskStep

/**
 * Classifies how grounded a piece of agent output is so downstream agents and the user
 * never confuse assumptions or uncertain guesses with verified facts.
 */
enum class EpistemicStatus {
    VERIFIED_FACT,
    USER_STATED,
    INFERRED_ASSUMPTION,
    UNCERTAIN
}

/**
 * Structured parameter schema entry used for tool selection and pre-execution validation.
 */
data class ToolParameterSpec(
    val name: String,
    val type: String,
    val description: String,
    val required: Boolean,
    val formatHint: String = ""
)

/**
 * Typed description and validation contract for every real executable tool in Aura Voice AI.
 */
data class ToolDefinition(
    val actionType: String,
    val displayName: String,
    val description: String,
    val defaultAgent: AgentRole,
    val riskLevel: RiskLevel,
    val requiredParams: List<String>,
    val optionalParams: List<String> = emptyList(),
    val pluginId: String? = null,
    val requiresNetwork: Boolean = false,
    val parameterSchemas: List<ToolParameterSpec> = emptyList(),
    val keywords: Set<String> = emptySet(),
    val outputExpectation: String = ""
)

/**
 * Ranked candidate returned by [ToolRegistry.rankToolsForObjective].
 */
data class ToolCandidate(
    val definition: ToolDefinition,
    val score: Double,
    val isAvailable: Boolean,
    val unavailableReason: String? = null
)

/**
 * Structured typed contract passed between specialized agents and the VerificationAgent.
 */
data class AgentResult(
    val agent: AgentRole,
    val actionType: String,
    val succeeded: Boolean,
    val summary: String,
    val data: Map<String, String> = emptyMap(),
    val confidence: Float = 1.0f,
    val sources: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val verified: Boolean = succeeded,
    val errorMessage: String? = null,
    val latencyMs: Long = 0L,
    val epistemicStatus: EpistemicStatus = if (succeeded) EpistemicStatus.VERIFIED_FACT else EpistemicStatus.UNCERTAIN,
    val reviewedBy: String? = null,
    val conflictsWith: List<String> = emptyList()
)

/**
 * Records a bounded dynamic re-plan performed after a recoverable tool failure.
 */
data class ReplanEvent(
    val failedStepTitle: String,
    val originalActionType: String,
    val fallbackActionType: String,
    val reason: String,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Tracks execution latency per individual agent step for performance observability.
 */
data class AgentLatencyRecord(
    val agent: AgentRole,
    val actionType: String,
    val latencyMs: Long,
    val succeeded: Boolean,
    val wave: Int
)

/**
 * Shared structured handoff passed to downstream synthesis and verification agents,
 * cleanly separating verified facts, user memory, outdated notes, failures, and conflicts.
 */
data class AgentCollaborationContext(
    val results: List<AgentResult> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val replans: List<ReplanEvent> = emptyList()
) {
    fun toPromptBlock(): String {
        if (results.isEmpty() && conflicts.isEmpty() && replans.isEmpty()) return ""
        return buildString {
            val verified = results.filter { it.succeeded && it.summary.isNotBlank() && it.epistemicStatus == EpistemicStatus.VERIFIED_FACT }
            val userStated = results.filter { it.succeeded && it.summary.isNotBlank() && it.epistemicStatus == EpistemicStatus.USER_STATED }
            val uncertain = results.filter { it.succeeded && it.summary.isNotBlank() && it.epistemicStatus in setOf(EpistemicStatus.UNCERTAIN, EpistemicStatus.INFERRED_ASSUMPTION) }
            val failed = results.filter { !it.succeeded }

            if (verified.isNotEmpty()) {
                appendLine("[VERIFIED TOOL FACTS]")
                verified.forEach { res ->
                    val srcTag = if (res.sources.isNotEmpty()) " (sources: ${res.sources.joinToString(", ")})" else ""
                    appendLine("- ${res.agent.shortName}/${res.actionType}: ${res.summary}$srcTag")
                }
            }
            if (userStated.isNotEmpty()) {
                appendLine("[USER MEMORY]")
                userStated.forEach { res ->
                    val warnTag = if (res.warnings.isNotEmpty()) " [NOTE: ${res.warnings.joinToString("; ")}]" else ""
                    appendLine("- ${res.summary}$warnTag")
                }
            }
            if (uncertain.isNotEmpty()) {
                appendLine("[UNCERTAIN / ASSUMED - DO NOT STATE AS CONFIRMED FACT]")
                uncertain.forEach { res ->
                    appendLine("- ${res.agent.shortName}/${res.actionType}: ${res.summary}")
                }
            }
            if (failed.isNotEmpty()) {
                appendLine("[FAILED / UNAVAILABLE STEPS]")
                failed.forEach { res ->
                    appendLine("- ${res.agent.shortName}/${res.actionType}: ${res.errorMessage ?: "failed"}")
                }
            }
            if (conflicts.isNotEmpty()) {
                appendLine("[CONFLICTS DETECTED]")
                conflicts.forEach { appendLine("- $it") }
            }
            if (replans.isNotEmpty()) {
                appendLine("[PLAN ADAPTATIONS]")
                replans.forEach { appendLine("- ${it.originalActionType} -> ${it.fallbackActionType}: ${it.reason}") }
            }
        }.trim()
    }
}

/**
 * Output of the bounded self-verification stage before returning a final response to the user.
 */
data class VerificationReport(
    val isVerified: Boolean,
    val checkedSteps: Int,
    val failedSteps: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val contradictions: List<String> = emptyList(),
    val injectionAlerts: List<String> = emptyList(),
    val correctedSummary: String? = null,
    val replans: List<ReplanEvent> = emptyList(),
    val agentLatencies: List<AgentLatencyRecord> = emptyList(),
    val interAgentConflicts: List<String> = emptyList(),
    val unverifiedClaims: List<String> = emptyList(),
    val totalDurationMs: Long = 0L
)

/**
 * Central catalog of real tools available to Aura's Planning, Execution, and Verification agents.
 * Supports schema-aware tool ranking, pre-execution validation, and post-execution output verification.
 * Contains zero mock or simulated tools.
 */
object ToolRegistry {

    val definitions: List<ToolDefinition> = listOf(
        ToolDefinition(
            actionType = "CLARIFY",
            displayName = "Clarification Prompt",
            description = "Requests missing details when user intent is ambiguous or incomplete.",
            defaultAgent = AgentRole.PERSONAL_ASSISTANT,
            riskLevel = RiskLevel.SAFE,
            requiredParams = listOf("question"),
            parameterSchemas = listOf(
                ToolParameterSpec("question", "string", "Clear clarifying question for the user", required = true)
            ),
            keywords = setOf("clarify", "ambiguous", "missing", "which"),
            outputExpectation = "Non-empty question ending with '?'"
        ),
        ToolDefinition(
            actionType = "DATE_TIME",
            displayName = "Device Clock & Date",
            description = "Reads the device's real local date, time, and timezone.",
            defaultAgent = AgentRole.PERSONAL_ASSISTANT,
            riskLevel = RiskLevel.SAFE,
            requiredParams = emptyList(),
            keywords = setOf("time", "date", "clock", "today", "day", "timezone", "समय", "तारीख", "ಸಮಯ", "ದಿನಾಂಕ"),
            outputExpectation = "Contains formatted local date or time"
        ),
        ToolDefinition(
            actionType = "SYSTEM_HEALTH",
            displayName = "Device Telemetry",
            description = "Reads real RAM, storage, battery, CPU cores, and network status.",
            defaultAgent = AgentRole.SYSTEM_MONITORING,
            riskLevel = RiskLevel.SAFE,
            requiredParams = emptyList(),
            pluginId = "system_monitor_local",
            keywords = setOf("battery", "ram", "memory", "storage", "cpu", "health", "device", "status", "diagnostic", "बैटरी", "स्टोरेज", "ಬ್ಯಾಟರಿ", "ಸಂಗ್ರಹಣೆ"),
            outputExpectation = "Contains device hardware telemetry metrics"
        ),
        ToolDefinition(
            actionType = "MEMORY_SAVE",
            displayName = "Long-Term Memory Store",
            description = "Persists a user-approved fact or preference in Room with deduplication, confidence, and conflict checks.",
            defaultAgent = AgentRole.MEMORY,
            riskLevel = RiskLevel.SAFE,
            requiredParams = listOf("fact"),
            optionalParams = listOf("category", "source", "confidence"),
            pluginId = "memory_room_db",
            parameterSchemas = listOf(
                ToolParameterSpec("fact", "string", "Confirmed fact or preference to persist", required = true),
                ToolParameterSpec("category", "enum", "PREFERENCE, FACT, PROJECT, or NOTE", required = false),
                ToolParameterSpec("source", "string", "USER, USER_VOICE, or TOOL", required = false),
                ToolParameterSpec("confidence", "float", "0.0 to 1.0 confidence score", required = false)
            ),
            keywords = setOf("remember", "save", "store", "note", "preference", "याद", "ನೆನಪಿಟ್ಟುಕೊಳ್ಳಿ", "ನೆನಪಿಡು"),
            outputExpectation = "Explicit confirmation of saved, updated, superseded, or skipped memory"
        ),
        ToolDefinition(
            actionType = "MEMORY_RECALL",
            displayName = "Long-Term Memory Recall",
            description = "Searches approved Room memories using multilingual relevance, recency, confidence, and language ranking.",
            defaultAgent = AgentRole.MEMORY,
            riskLevel = RiskLevel.SAFE,
            requiredParams = listOf("query"),
            pluginId = "memory_room_db",
            parameterSchemas = listOf(
                ToolParameterSpec("query", "string", "Keywords or natural question to search memories", required = true)
            ),
            keywords = setOf("recall", "remember", "memories", "history", "prefer", "know", "याद", "ನೆನಪು"),
            outputExpectation = "Matched memories list or explicit empty-match notice"
        ),
        ToolDefinition(
            actionType = "REMINDER_CREATE",
            displayName = "Create Reminder",
            description = "Saves a persistent reminder locally in Room.",
            defaultAgent = AgentRole.PERSONAL_ASSISTANT,
            riskLevel = RiskLevel.SAFE,
            requiredParams = listOf("title"),
            optionalParams = listOf("timeDescription"),
            pluginId = "reminders_local",
            parameterSchemas = listOf(
                ToolParameterSpec("title", "string", "Reminder task description", required = true),
                ToolParameterSpec("timeDescription", "string", "Target time or date description", required = false)
            ),
            keywords = setOf("remind", "reminder", "alarm", "notify", "रिमाइंडर", "ಜ್ಞಾಪನೆ"),
            outputExpectation = "Explicit confirmation containing saved reminder title"
        ),
        ToolDefinition(
            actionType = "REMINDER_LIST",
            displayName = "List Active Reminders",
            description = "Reads incomplete local reminders from Room.",
            defaultAgent = AgentRole.PERSONAL_ASSISTANT,
            riskLevel = RiskLevel.SAFE,
            requiredParams = emptyList(),
            pluginId = "reminders_local",
            keywords = setOf("reminders", "tasks", "todo", "active", "prioritize", "रिमाइंडर", "ಜ್ಞಾಪನೆ"),
            outputExpectation = "List of active reminders or explicit none notice"
        ),
        ToolDefinition(
            actionType = "WEATHER",
            displayName = "Live Weather (Open-Meteo)",
            description = "Fetches real-time weather conditions, temperature, and humidity for a named city via Open-Meteo.",
            defaultAgent = AgentRole.RESEARCH,
            riskLevel = RiskLevel.SAFE,
            requiredParams = listOf("city"),
            pluginId = "weather_open_meteo",
            requiresNetwork = true,
            parameterSchemas = listOf(
                ToolParameterSpec("city", "string", "Explicit city name", required = true, formatHint = "e.g., Bengaluru")
            ),
            keywords = setOf("weather", "temperature", "forecast", "rain", "humidity", "climate", "मौसम", "ಹವಾಮಾನ"),
            outputExpectation = "Weather metrics including temperature or forecast condition"
        ),
        ToolDefinition(
            actionType = "WEB_RESEARCH",
            displayName = "Web Research (Wikipedia)",
            description = "Searches live multilingual Wikipedia summaries and attaches HTTPS source citations.",
            defaultAgent = AgentRole.RESEARCH,
            riskLevel = RiskLevel.SAFE,
            requiredParams = listOf("topic"),
            pluginId = "web_research_wiki",
            requiresNetwork = true,
            parameterSchemas = listOf(
                ToolParameterSpec("topic", "string", "Subject or factual claim to research", required = true)
            ),
            keywords = setOf("research", "lookup", "wikipedia", "compare", "sources", "facts", "who", "history", "खोज", "ಸಂಶೋಧನೆ"),
            outputExpectation = "Summary extract with HTTPS source references or explicit not-found notice"
        ),
        ToolDefinition(
            actionType = "OPEN_URL",
            displayName = "Open HTTPS URL",
            description = "Opens a validated HTTPS website in the user's browser after explicit approval.",
            defaultAgent = AgentRole.BROWSER_AUTOMATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            requiredParams = listOf("httpsUrl"),
            pluginId = "android_app_launcher",
            parameterSchemas = listOf(
                ToolParameterSpec("httpsUrl", "url", "Secure HTTPS website address", required = true, formatHint = "https://...")
            ),
            keywords = setOf("url", "website", "link", "https", "browse", "navigate"),
            outputExpectation = "Confirmation that browser Intent was dispatched"
        ),
        ToolDefinition(
            actionType = "GOOGLE_SEARCH",
            displayName = "Google Web Search",
            description = "Opens a URL-encoded HTTPS Google search in the browser after explicit approval.",
            defaultAgent = AgentRole.BROWSER_AUTOMATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            requiredParams = listOf("searchQuery"),
            pluginId = "browser_search_google",
            requiresNetwork = true,
            parameterSchemas = listOf(
                ToolParameterSpec("searchQuery", "string", "Search query string", required = true)
            ),
            keywords = setOf("google", "search", "web"),
            outputExpectation = "Confirmation that Google search Intent was launched"
        ),
        ToolDefinition(
            actionType = "LAUNCH_APP",
            displayName = "Launch Installed App",
            description = "Launches an installed Android app matching the requested name after approval.",
            defaultAgent = AgentRole.COMPUTER_AUTOMATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            requiredParams = listOf("appName"),
            pluginId = "android_app_launcher",
            parameterSchemas = listOf(
                ToolParameterSpec("appName", "string", "Installed app display name", required = true)
            ),
            keywords = setOf("open", "launch", "app", "start"),
            outputExpectation = "Confirmation that app launch Intent succeeded"
        ),
        ToolDefinition(
            actionType = "CALENDAR_DRAFT",
            displayName = "Draft Calendar Event",
            description = "Opens the device calendar composer with event details after approval.",
            defaultAgent = AgentRole.PRODUCTIVITY,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            requiredParams = listOf("title"),
            optionalParams = listOf("description"),
            pluginId = "productivity_calendar",
            parameterSchemas = listOf(
                ToolParameterSpec("title", "string", "Event title", required = true),
                ToolParameterSpec("description", "string", "Event notes or time description", required = false)
            ),
            keywords = setOf("calendar", "event", "meeting", "schedule", "appointment"),
            outputExpectation = "Confirmation that calendar composer opened"
        ),
        ToolDefinition(
            actionType = "SHARE_TEXT",
            displayName = "Android Share Sheet",
            description = "Opens the system share sheet for approved text content.",
            defaultAgent = AgentRole.COMPUTER_AUTOMATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            requiredParams = listOf("text"),
            pluginId = "android_share_text",
            parameterSchemas = listOf(
                ToolParameterSpec("text", "string", "Text content to share", required = true)
            ),
            keywords = setOf("share", "send text", "export"),
            outputExpectation = "Confirmation that share chooser opened"
        ),
        ToolDefinition(
            actionType = "DRAFT_EMAIL",
            displayName = "Draft Email",
            description = "Prepares an email composer Intent with explicit user approval.",
            defaultAgent = AgentRole.COMMUNICATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            requiredParams = listOf("recipientOrPrompt"),
            optionalParams = listOf("subject", "body"),
            pluginId = "comms_email_drafter",
            parameterSchemas = listOf(
                ToolParameterSpec("recipientOrPrompt", "string", "Valid email address or drafting instruction", required = true, formatHint = "user@example.com|Subject|Body"),
                ToolParameterSpec("subject", "string", "Email subject line", required = false),
                ToolParameterSpec("body", "string", "Email body text", required = false)
            ),
            keywords = setOf("email", "mail", "compose", "message", "draft"),
            outputExpectation = "Confirmation that email draft Intent opened"
        ),
        ToolDefinition(
            actionType = "CLIPBOARD_COPY",
            displayName = "Copy to Clipboard",
            description = "Copies approved text output to the Android clipboard.",
            defaultAgent = AgentRole.COMPUTER_AUTOMATION,
            riskLevel = RiskLevel.SAFE,
            requiredParams = listOf("text"),
            pluginId = "clipboard_utility",
            parameterSchemas = listOf(
                ToolParameterSpec("text", "string", "Text to copy", required = true)
            ),
            keywords = setOf("copy", "clipboard"),
            outputExpectation = "Confirmation that text was copied"
        ),
        ToolDefinition(
            actionType = "LLM_SYNTHESIS",
            displayName = "Gemini Reasoning Synthesis",
            description = "Synthesizes grounded responses, comparisons, code, or multimodal analysis via Gemini streaming API.",
            defaultAgent = AgentRole.PERSONAL_ASSISTANT,
            riskLevel = RiskLevel.SAFE,
            requiredParams = listOf("prompt"),
            optionalParams = listOf("context", "memories", "attachment"),
            requiresNetwork = true,
            parameterSchemas = listOf(
                ToolParameterSpec("prompt", "string", "Grounded reasoning prompt", required = true)
            ),
            keywords = setOf("explain", "write", "code", "debug", "refactor", "analyze", "summarize", "compare", "calculate", "report"),
            outputExpectation = "Non-empty grounded answer respecting factual-vs-assumption rules"
        )
    )

    private val byActionType: Map<String, ToolDefinition> = definitions.associateBy { it.actionType }

    fun find(actionType: String): ToolDefinition? = byActionType[actionType]

    /**
     * Ranks registered tools against a natural-language objective using keywords, descriptions,
     * and parameter schema descriptions while flagging unavailable/disabled plugins honestly.
     */
    fun rankToolsForObjective(
        objective: String,
        pluginOverrides: Map<String, Boolean> = emptyMap(),
        limit: Int = 3
    ): List<ToolCandidate> {
        val tokens = objective.lowercase()
            .replace(Regex("[^a-z0-9\\u0900-\\u097F\\u0C80-\\u0CFF\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
            .toSet()
        if (tokens.isEmpty()) return emptyList()

        return definitions.map { def ->
            val descLower = def.description.lowercase()
            val schemaText = def.parameterSchemas.joinToString(" ") { "${it.name} ${it.description}".lowercase() }
            var score = 0.0
            for (tok in tokens) {
                if (tok in def.keywords) score += 4.0
                else if (def.keywords.any { it.length >= 4 && (tok.startsWith(it) || it.startsWith(tok)) }) score += 2.5
                if (descLower.contains(tok)) score += 1.5
                if (schemaText.contains(tok)) score += 1.0
            }
            val enabled = def.pluginId == null || PluginRegistry.isPluginEnabled(def.pluginId, pluginOverrides)
            ToolCandidate(
                definition = def,
                score = score,
                isAvailable = enabled,
                unavailableReason = if (enabled) null else "${def.displayName} plugin is disabled."
            )
        }
            .filter { it.score > 0.0 }
            .sortedWith(compareByDescending<ToolCandidate> { it.score }.thenBy { !it.isAvailable })
            .take(limit)
    }

    fun validateStep(step: TaskStep, pluginOverrides: Map<String, Boolean>): String? {
        val def = find(step.actionType)
            ?: return "Unsupported tool action '${step.actionType}'."
        if (def.pluginId != null && !PluginRegistry.isPluginEnabled(def.pluginId, pluginOverrides)) {
            return "${def.displayName} plugin is disabled in System settings."
        }
        return AgentOrchestrator.validateActionParameters(step.actionType, step.parameter)
    }

    /**
     * Verifies that a tool's output actually satisfies the objective contract rather than
     * silently accepting empty, truncated, or disguised error payloads.
     * Returns a descriptive issue string when invalid, or null when output passes verification.
     */
    fun verifyToolOutput(actionType: String, output: String): String? {
        val trimmed = output.trim()
        if (trimmed.isBlank()) return "Tool '$actionType' returned empty output."
        if (AgentOrchestrator.looksLikeErrorOutput(trimmed)) {
            return "Tool '$actionType' returned an error message instead of valid data."
        }
        val lower = trimmed.lowercase()
        return when (actionType) {
            "WEATHER" -> {
                val hasMetric = Regex("(-?\\d+\\s*°|temp|humidity|wind|clear|cloud|rain|storm|fog|drizzle|snow|sunny)", RegexOption.IGNORE_CASE)
                    .containsMatchIn(trimmed)
                if (!hasMetric) "Weather output lacked temperature or condition data." else null
            }
            "DATE_TIME" -> {
                if (!Regex("\\d{1,2}:\\d{2}|\\d{4}").containsMatchIn(trimmed)) "Clock output lacked a valid date/time." else null
            }
            "SYSTEM_HEALTH" -> {
                if (!Regex("(ram|storage|battery|cpu|network|online|offline|memory)", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
                    "System health output lacked device telemetry metrics."
                } else null
            }
            "REMINDER_CREATE" -> {
                if (!lower.contains("reminder") && !lower.contains("saved")) "Reminder tool did not confirm persistence." else null
            }
            "MEMORY_SAVE" -> {
                if (!Regex("(saved|updated|conflict|did not|skipped|guess|uncertain)", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
                    "Memory tool did not confirm storage status."
                } else null
            }
            "WEB_RESEARCH" -> {
                if (trimmed.length < 12) "Web research returned insufficient detail." else null
            }
            else -> null
        }
    }
}
