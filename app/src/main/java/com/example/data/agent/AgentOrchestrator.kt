package com.example.data.agent

import com.example.data.local.AuraRepository
import com.example.data.model.AgentRole
import com.example.data.model.AttachmentPayload
import com.example.data.model.ChatMessage
import com.example.data.model.IntelligenceMode
import com.example.data.model.MemoryRecord
import com.example.data.model.PendingApproval
import com.example.data.model.ReminderItem
import com.example.data.model.RiskLevel
import com.example.data.model.StepStatus
import com.example.data.model.TaskPlan
import com.example.data.model.TaskStatus
import com.example.data.model.TaskStep
import com.example.data.model.ToolType
import com.example.data.model.VoiceSettings
import com.example.data.remote.GeminiService
import com.example.data.remote.WeatherService
import com.example.data.remote.WebResearchService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class OrchestrationOutcome(
    val plan: TaskPlan,
    val replyText: String,
    val primaryAgent: AgentRole,
    val toolType: ToolType?,
    val sources: List<String> = emptyList(),
    val pendingApproval: PendingApproval? = null,
    val isOffline: Boolean = false,
    val errorOccurred: Boolean = false,
    val verificationReport: VerificationReport? = null
)

class AgentOrchestrator(
    private val repository: AuraRepository,
    private val geminiService: GeminiService,
    private val weatherService: WeatherService,
    private val webResearchService: WebResearchService,
    private val systemMonitor: DeviceSystemMonitor,
    private val actionExecutor: AndroidActionExecutor
) {
    private val memoryAgent = MemoryAgent(repository)
    private val researchAgent = ResearchAgent(weatherService, webResearchService)

    /**
     * Pure deterministic intent classifier & DAG plan builder delegating to [PlanningAgent].
     */
    fun buildDeterministicPlan(
        query: String,
        attachment: AttachmentPayload? = null
    ): List<TaskStep> = PlanningAgent.buildPlan(query, attachment)

    suspend fun executeQuery(
        query: String,
        history: List<ChatMessage>,
        settings: VoiceSettings,
        pluginOverrides: Map<String, Boolean>,
        attachment: AttachmentPayload? = null,
        onPlanUpdated: (TaskPlan) -> Unit = {},
        onStreamChunk: ((accumulatedText: String, deltaText: String, agent: AgentRole) -> Unit)? = null
    ): OrchestrationOutcome {
        val online = systemMonitor.isOnline()
        val useOfflineOnly = !online || (settings.intelligenceMode == IntelligenceMode.OFFLINE_FIRST && isPurelyLocalQuery(query))

        val steps = buildDeterministicPlan(query, attachment)

        val plan = TaskPlan(
            goal = query.ifBlank { attachment?.name ?: "Multimodal analysis" },
            status = TaskStatus.RUNNING,
            steps = steps,
            isOfflineFallback = useOfflineOnly || !geminiService.isApiKeyConfigured
        )
        onPlanUpdated(plan)
        repository.saveTask(plan)

        return continuePlan(
            initialPlan = plan,
            query = query,
            history = history,
            settings = settings,
            pluginOverrides = pluginOverrides,
            attachment = attachment,
            collectedSources = mutableListOf(),
            approvedStepId = null,
            onPlanUpdated = onPlanUpdated,
            onStreamChunk = onStreamChunk
        )
    }

    /**
     * Resumes an interrupted or cancelled [TaskPlan] persisted in Room without re-executing
     * steps that have already completed successfully.
     */
    suspend fun resumePlan(
        plan: TaskPlan,
        history: List<ChatMessage>,
        settings: VoiceSettings,
        pluginOverrides: Map<String, Boolean>,
        onPlanUpdated: (TaskPlan) -> Unit = {},
        onStreamChunk: ((accumulatedText: String, deltaText: String, agent: AgentRole) -> Unit)? = null
    ): OrchestrationOutcome {
        val normalizedSteps = plan.steps.map { step ->
            if (step.status == StepStatus.RUNNING) step.copy(status = StepStatus.PENDING) else step
        }
        val resumed = plan.copy(status = TaskStatus.RUNNING, steps = normalizedSteps)
        repository.recordAudit("Orchestrator", "RESUME_PLAN", "OK", "Resuming '${plan.goal.take(80)}'")
        repository.saveTask(resumed)
        onPlanUpdated(resumed)

        return continuePlan(
            initialPlan = resumed,
            query = plan.goal,
            history = history,
            settings = settings,
            pluginOverrides = pluginOverrides,
            attachment = null,
            collectedSources = mutableListOf(),
            approvedStepId = null,
            onPlanUpdated = onPlanUpdated,
            onStreamChunk = onStreamChunk
        )
    }

    suspend fun resolveApproval(
        plan: TaskPlan,
        stepId: String,
        approved: Boolean,
        history: List<ChatMessage>,
        settings: VoiceSettings,
        pluginOverrides: Map<String, Boolean>,
        onPlanUpdated: (TaskPlan) -> Unit = {}
    ): OrchestrationOutcome {
        val step = plan.steps.firstOrNull { it.id == stepId }
            ?: return OrchestrationOutcome(
                plan = plan.copy(status = TaskStatus.FAILED, finalSummary = "Approval step not found."),
                replyText = "That pending approval is no longer active.",
                primaryAgent = AgentRole.COMPUTER_AUTOMATION,
                toolType = ToolType.ACTION,
                errorOccurred = true
            )

        if (!approved) {
            val updatedSteps = plan.steps.map {
                if (it.id == stepId) it.copy(status = StepStatus.SKIPPED, resultSummary = "Denied by user.") else it
            }
            val cancelledPlan = plan.copy(
                status = TaskStatus.CANCELLED,
                steps = updatedSteps,
                completedAt = System.currentTimeMillis(),
                finalSummary = "Cancelled: user declined '${step.title}'."
            )
            repository.saveTask(cancelledPlan)
            repository.recordAudit(step.agent.displayName, step.actionType, "DENIED", step.title)
            onPlanUpdated(cancelledPlan)
            return OrchestrationOutcome(
                plan = cancelledPlan,
                replyText = "Understood. I did not execute '${step.title}'.",
                primaryAgent = step.agent,
                toolType = ToolType.ACTION
            )
        }

        repository.recordAudit(step.agent.displayName, step.actionType, "APPROVED", step.title)
        return continuePlan(
            initialPlan = plan.copy(status = TaskStatus.RUNNING),
            query = plan.goal,
            history = history,
            settings = settings,
            pluginOverrides = pluginOverrides,
            attachment = null,
            collectedSources = mutableListOf(),
            approvedStepId = stepId,
            onPlanUpdated = onPlanUpdated,
            onStreamChunk = null
        )
    }

    private suspend fun continuePlan(
        initialPlan: TaskPlan,
        query: String,
        history: List<ChatMessage>,
        settings: VoiceSettings,
        pluginOverrides: Map<String, Boolean>,
        attachment: AttachmentPayload?,
        collectedSources: MutableList<String>,
        approvedStepId: String?,
        onPlanUpdated: (TaskPlan) -> Unit,
        onStreamChunk: ((accumulatedText: String, deltaText: String, agent: AgentRole) -> Unit)? = null
    ): OrchestrationOutcome {
        val runStartedAt = System.currentTimeMillis()
        var plan = initialPlan
        val updatedSteps = plan.steps.toMutableList()
        val agentResults = mutableListOf<AgentResult>()
        val replanEvents = mutableListOf<ReplanEvent>()
        val latencyRecords = mutableListOf<AgentLatencyRecord>()
        val executedActionKeys = mutableSetOf<String>()
        var lastReply: String? = null
        var lastToolType: ToolType? = null
        var primaryAgent: AgentRole = updatedSteps.lastOrNull()?.agent ?: AgentRole.PERSONAL_ASSISTANT
        var recalledMemories: List<MemoryRecord> = emptyList()
        var factualCheckPerformed = false
        val online = systemMonitor.isOnline()

        // Seed structured state from already-completed steps so resumed/approved plans never duplicate work
        updatedSteps.forEach { step ->
            if (step.status == StepStatus.COMPLETED) {
                executedActionKeys.add(dedupeKey(step))
                val restoredSummary = step.resultSummary.orEmpty()
                if (restoredSummary.isNotBlank()) {
                    agentResults.add(
                        AgentResult(
                            agent = step.agent,
                            actionType = step.actionType,
                            succeeded = true,
                            summary = restoredSummary,
                            epistemicStatus = if (step.actionType.startsWith("MEMORY")) EpistemicStatus.USER_STATED else EpistemicStatus.VERIFIED_FACT,
                            reviewedBy = "RESUME_STATE"
                        )
                    )
                }
            } else if (step.status == StepStatus.SKIPPED) {
                executedActionKeys.add(dedupeKey(step))
            }
        }

        val maxWaves = updatedSteps.size.coerceAtLeast(1) + PlanningAgent.MAX_REPLANS + 3
        var waveCount = 0

        try {
            while (waveCount < maxWaves) {
                waveCount++
                val terminalIndices = updatedSteps
                    .filter { it.status == StepStatus.COMPLETED || it.status == StepStatus.SKIPPED || it.status == StepStatus.FAILED }
                    .map { it.index }
                    .toSet()

                val readyIndices = updatedSteps.indices.filter { idx ->
                    val step = updatedSteps[idx]
                    val isPending = step.status == StepStatus.PENDING || step.status == StepStatus.AWAITING_APPROVAL
                    isPending && step.dependsOn.all { it in terminalIndices }
                }
                if (readyIndices.isEmpty()) break

                // Prevent duplicate execution within the same plan lifecycle
                val uniqueReady = mutableListOf<Int>()
                for (idx in readyIndices) {
                    val step = updatedSteps[idx]
                    val key = dedupeKey(step)
                    if (key in executedActionKeys && step.actionType != "LLM_SYNTHESIS") {
                        updatedSteps[idx] = step.copy(
                            status = StepStatus.SKIPPED,
                            resultSummary = "Skipped duplicate execution."
                        )
                        repository.recordAudit(step.agent.displayName, step.actionType, "DEDUPED_STEP", step.title)
                    } else {
                        uniqueReady.add(idx)
                    }
                }
                if (uniqueReady.isEmpty()) continue

                // Validate parameters BEFORE asking approval or executing side-effecting steps
                for (idx in uniqueReady) {
                    val step = updatedSteps[idx]
                    val validationIssue = validateActionParameters(step.actionType, step.parameter)
                    if (validationIssue != null) {
                        val failedStep = step.copy(status = StepStatus.FAILED, resultSummary = validationIssue)
                        updatedSteps[idx] = failedStep
                        plan = plan.copy(
                            status = TaskStatus.FAILED,
                            steps = updatedSteps.toList(),
                            completedAt = System.currentTimeMillis(),
                            finalSummary = validationIssue
                        )
                        repository.saveTask(plan)
                        repository.recordAudit(step.agent.displayName, step.actionType, "INVALID_PARAM", validationIssue)
                        onPlanUpdated(plan)
                        val report = VerificationAgent.verify(
                            updatedSteps, validationIssue, agentResults, attachment,
                            replanEvents, latencyRecords, System.currentTimeMillis() - runStartedAt
                        )
                        return OrchestrationOutcome(
                            plan = plan,
                            replyText = validationIssue,
                            primaryAgent = step.agent,
                            toolType = ToolType.ACTION,
                            errorOccurred = false,
                            verificationReport = report
                        )
                    }
                }

                // Human approval checkpoint (always sequential — pause before any sensitive action)
                val approvalIdx = uniqueReady.firstOrNull { idx ->
                    val s = updatedSteps[idx]
                    s.riskLevel == RiskLevel.REQUIRES_APPROVAL && s.id != approvedStepId
                }
                if (approvalIdx != null) {
                    val step = updatedSteps[approvalIdx].copy(status = StepStatus.AWAITING_APPROVAL)
                    updatedSteps[approvalIdx] = step
                    plan = plan.copy(status = TaskStatus.AWAITING_APPROVAL, steps = updatedSteps.toList())
                    repository.saveTask(plan)
                    onPlanUpdated(plan)

                    val approval = PendingApproval(
                        taskId = plan.id,
                        stepId = step.id,
                        title = step.title,
                        description = describeApproval(step),
                        agent = step.agent,
                        actionType = step.actionType,
                        parameter = step.parameter
                    )
                    return OrchestrationOutcome(
                        plan = plan,
                        replyText = "Approval required before I proceed: ${approval.description}",
                        primaryAgent = step.agent,
                        toolType = ToolType.ACTION,
                        pendingApproval = approval
                    )
                }

                // Select batch: run all independent SAFE non-synthesis steps concurrently
                val safeParallelIndices = uniqueReady.filter { idx ->
                    val s = updatedSteps[idx]
                    s.riskLevel == RiskLevel.SAFE && s.actionType != "LLM_SYNTHESIS"
                }
                val batchIndices = if (safeParallelIndices.isNotEmpty()) {
                    safeParallelIndices
                } else {
                    listOf(uniqueReady.first())
                }

                // Single bounded Research Agent verification pass before synthesis when factual claim lacks citations
                if (batchIndices.size == 1 &&
                    updatedSteps[batchIndices.single()].actionType == "LLM_SYNTHESIS" &&
                    !factualCheckPerformed
                ) {
                    val verifyTopic = VerificationAgent.needsFactualVerification(query, agentResults, online)
                    if (verifyTopic != null && PluginRegistry.isPluginEnabled("web_research_wiki", pluginOverrides)) {
                        factualCheckPerformed = true
                        val newIdx = (updatedSteps.maxOfOrNull { it.index } ?: -1) + 1
                        val verifyStep = TaskStep(
                            index = newIdx,
                            title = "Verify factual claim: '$verifyTopic'",
                            agent = AgentRole.RESEARCH,
                            actionType = "WEB_RESEARCH",
                            parameter = verifyTopic
                        )
                        val synthIdx = batchIndices.single()
                        val synthStep = updatedSteps[synthIdx]
                        updatedSteps[synthIdx] = synthStep.copy(dependsOn = (synthStep.dependsOn + newIdx).distinct())
                        updatedSteps.add(synthIdx, verifyStep)
                        plan = plan.copy(steps = updatedSteps.toList())
                        repository.saveTask(plan)
                        onPlanUpdated(plan)
                        continue
                    }
                }

                // Mark batch RUNNING and persist checkpoint before execution
                batchIndices.forEach { idx ->
                    val s = updatedSteps[idx]
                    updatedSteps[idx] = s.copy(status = StepStatus.RUNNING, attempts = s.attempts + 1)
                }
                plan = plan.copy(steps = updatedSteps.toList())
                repository.saveTask(plan)
                onPlanUpdated(plan)

                val interAgentConflicts = VerificationAgent.detectInterAgentConflicts(agentResults)
                val collabContext = AgentCollaborationContext(
                    results = agentResults.toList(),
                    conflicts = interAgentConflicts,
                    replans = replanEvents.toList()
                )
                val contextSnapshot = collabContext.toPromptBlock()
                    .takeIf { it.isNotBlank() }
                    ?.let { listOf(it) }
                    ?: emptyList()
                val memorySnapshot = recalledMemories.toList()
                val currentWave = waveCount

                val batchOutcomes = if (batchIndices.size > 1) {
                    coroutineScope {
                        batchIndices.map { idx ->
                            async {
                                idx to executeWithTransientRetry(
                                    initialStep = updatedSteps[idx],
                                    query = query,
                                    history = history,
                                    settings = settings,
                                    pluginOverrides = pluginOverrides,
                                    attachment = attachment,
                                    collectedContext = contextSnapshot,
                                    recalledMemories = memorySnapshot,
                                    online = online,
                                    onStreamChunk = null
                                )
                            }
                        }.awaitAll()
                    }
                } else {
                    val idx = batchIndices.single()
                    listOf(
                        idx to executeWithTransientRetry(
                            initialStep = updatedSteps[idx],
                            query = query,
                            history = history,
                            settings = settings,
                            pluginOverrides = pluginOverrides,
                            attachment = attachment,
                            collectedContext = contextSnapshot,
                            recalledMemories = memorySnapshot,
                            online = online,
                            onStreamChunk = onStreamChunk
                        )
                    )
                }

                for ((idx, outcomePair) in batchOutcomes) {
                    val (finalStep, timedResult) = outcomePair
                    val (finalResult, stepLatencyMs) = timedResult
                    primaryAgent = finalStep.agent
                    latencyRecords.add(
                        AgentLatencyRecord(
                            agent = finalStep.agent,
                            actionType = finalStep.actionType,
                            latencyMs = stepLatencyMs,
                            succeeded = finalResult.isSuccess,
                            wave = currentWave
                        )
                    )

                    if (finalResult.isSuccess) {
                        executedActionKeys.add(dedupeKey(finalStep))
                        val res = finalResult.getOrThrow()
                        agentResults.add(res.agentResult.copy(latencyMs = stepLatencyMs))
                        if (res.memories.isNotEmpty()) recalledMemories = res.memories
                        if (res.sources.isNotEmpty()) collectedSources.addAll(res.sources)
                        if (res.toolType != null) lastToolType = res.toolType
                        if (!res.replyText.isNullOrBlank()) lastReply = res.replyText

                        updatedSteps[idx] = finalStep.copy(
                            status = StepStatus.COMPLETED,
                            resultSummary = res.contextNote.take(220).ifBlank { "Completed" }
                        )
                        repository.recordAudit(finalStep.agent.displayName, finalStep.actionType, "OK", "${finalStep.title} (${stepLatencyMs}ms)")
                    } else {
                        val errMsg = finalResult.exceptionOrNull()?.localizedMessage ?: "Step execution failed."
                        updatedSteps[idx] = finalStep.copy(status = StepStatus.FAILED, resultSummary = errMsg)
                        agentResults.add(
                            AgentResult(
                                agent = finalStep.agent,
                                actionType = finalStep.actionType,
                                succeeded = false,
                                summary = "",
                                errorMessage = errMsg,
                                latencyMs = stepLatencyMs,
                                epistemicStatus = EpistemicStatus.UNCERTAIN
                            )
                        )
                        repository.recordAudit(finalStep.agent.displayName, finalStep.actionType, "FAILED", errMsg)

                        // Try bounded dynamic re-planning before failing the task
                        val replanPair = PlanningAgent.replanAfterFailure(
                            failedStep = finalStep,
                            errorMessage = errMsg,
                            nextIndex = (updatedSteps.maxOfOrNull { it.index } ?: -1) + 1,
                            online = online,
                            replansSoFar = replanEvents.size,
                            existingActions = executedActionKeys
                        )
                        if (replanPair != null) {
                            val (fallbackStep, replanEvent) = replanPair
                            replanEvents.add(replanEvent)
                            repository.recordAudit("Planning Agent", "REPLAN", "OK", "${replanEvent.originalActionType} -> ${replanEvent.fallbackActionType}")

                            // Insert fallback step before any pending LLM_SYNTHESIS and wire dependency
                            val synthIdx = updatedSteps.indexOfFirst {
                                it.actionType == "LLM_SYNTHESIS" && it.status == StepStatus.PENDING
                            }
                            if (synthIdx >= 0) {
                                val synth = updatedSteps[synthIdx]
                                updatedSteps[synthIdx] = synth.copy(dependsOn = (synth.dependsOn + fallbackStep.index).distinct())
                                updatedSteps.add(synthIdx, fallbackStep)
                            } else {
                                updatedSteps.add(fallbackStep)
                            }
                            continue
                        }

                        if (finalStep.actionType == "LLM_SYNTHESIS" || updatedSteps.size == 1) {
                            val failedPlan = plan.copy(
                                status = TaskStatus.FAILED,
                                steps = updatedSteps.toList(),
                                completedAt = System.currentTimeMillis(),
                                finalSummary = errMsg
                            )
                            repository.saveTask(failedPlan)
                            onPlanUpdated(failedPlan)
                            val report = VerificationAgent.verify(
                                updatedSteps, errMsg, agentResults, attachment,
                                replanEvents, latencyRecords, System.currentTimeMillis() - runStartedAt
                            )
                            return OrchestrationOutcome(
                                plan = failedPlan,
                                replyText = errMsg,
                                primaryAgent = primaryAgent,
                                toolType = lastToolType,
                                sources = collectedSources.distinct(),
                                isOffline = !online,
                                errorOccurred = true,
                                verificationReport = report
                            )
                        }
                    }
                }

                // Persist wave checkpoint for interruption recovery
                plan = plan.copy(steps = updatedSteps.toList())
                repository.saveTask(plan)
                onPlanUpdated(plan)
            }
        } catch (ce: CancellationException) {
            val pausedSteps = updatedSteps.map { s ->
                if (s.status == StepStatus.RUNNING) s.copy(status = StepStatus.PENDING) else s
            }
            val cancelledPlan = plan.copy(
                status = TaskStatus.CANCELLED,
                steps = pausedSteps,
                completedAt = System.currentTimeMillis(),
                finalSummary = "Interrupted or cancelled; completed steps preserved."
            )
            repository.saveTask(cancelledPlan)
            repository.recordAudit("Orchestrator", "CANCELLED", "OK", cancelledPlan.goal.take(120))
            onPlanUpdated(cancelledPlan)
            throw ce
        }

        val totalDurationMs = System.currentTimeMillis() - runStartedAt
        val unrecoveredFailed = updatedSteps.any { s ->
            s.status == StepStatus.FAILED && replanEvents.none { it.originalActionType == s.actionType }
        }
        val rawReply = lastReply ?: agentResults
            .filter { it.succeeded && it.summary.isNotBlank() }
            .joinToString("\n") { it.summary }
            .ifBlank {
                if (unrecoveredFailed) "Task encountered errors and could not fully complete." else "Task completed."
            }

        val verification = VerificationAgent.verify(
            steps = updatedSteps,
            replyText = rawReply,
            results = agentResults,
            attachment = attachment,
            replans = replanEvents,
            agentLatencies = latencyRecords,
            totalDurationMs = totalDurationMs
        )
        if (verification.injectionAlerts.isNotEmpty()) {
            repository.recordAudit(
                "Security Guard",
                "PROMPT_INJECTION_ALERT",
                "FLAGGED",
                verification.injectionAlerts.joinToString(" | ").take(220)
            )
        }
        val finalReply = verification.correctedSummary ?: rawReply
        val finalStatus = if (unrecoveredFailed || !verification.isVerified) TaskStatus.FAILED else TaskStatus.COMPLETED
        val completedPlan = plan.copy(
            status = finalStatus,
            steps = updatedSteps.toList(),
            completedAt = System.currentTimeMillis(),
            finalSummary = finalReply.take(260)
        )
        repository.saveTask(completedPlan)
        onPlanUpdated(completedPlan)

        return OrchestrationOutcome(
            plan = completedPlan,
            replyText = finalReply,
            primaryAgent = primaryAgent,
            toolType = lastToolType,
            sources = collectedSources.distinct(),
            isOffline = !online,
            errorOccurred = unrecoveredFailed && lastReply == null,
            verificationReport = verification
        )
    }

    private suspend fun executeWithTransientRetry(
        initialStep: TaskStep,
        query: String,
        history: List<ChatMessage>,
        settings: VoiceSettings,
        pluginOverrides: Map<String, Boolean>,
        attachment: AttachmentPayload?,
        collectedContext: List<String>,
        recalledMemories: List<MemoryRecord>,
        online: Boolean,
        onStreamChunk: ((accumulatedText: String, deltaText: String, agent: AgentRole) -> Unit)?
    ): Pair<TaskStep, Pair<Result<StepPayload>, Long>> {
        val startedAt = System.currentTimeMillis()
        var step = initialStep
        var result = executeStep(
            step, query, history, settings, pluginOverrides,
            attachment, collectedContext, recalledMemories, online, onStreamChunk
        )
        if (result.isFailure && step.attempts < 2 && step.actionType in setOf("WEATHER", "WEB_RESEARCH")) {
            step = step.copy(attempts = step.attempts + 1)
            result = executeStep(
                step, query, history, settings, pluginOverrides,
                attachment, collectedContext, recalledMemories, online, onStreamChunk
            )
        }
        val elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        return step to (result to elapsedMs)
    }

    private data class StepPayload(
        val contextNote: String = "",
        val replyText: String? = null,
        val toolType: ToolType? = null,
        val sources: List<String> = emptyList(),
        val memories: List<MemoryRecord> = emptyList(),
        val agentResult: AgentResult
    )

    private suspend fun executeStep(
        step: TaskStep,
        query: String,
        history: List<ChatMessage>,
        settings: VoiceSettings,
        pluginOverrides: Map<String, Boolean>,
        attachment: AttachmentPayload?,
        collectedContext: List<String>,
        recalledMemories: List<MemoryRecord>,
        online: Boolean,
        onStreamChunk: ((accumulatedText: String, deltaText: String, agent: AgentRole) -> Unit)? = null
    ): Result<StepPayload> {
        val def = ToolRegistry.find(step.actionType)
        if (def?.pluginId != null && !PluginRegistry.isPluginEnabled(def.pluginId, pluginOverrides)) {
            if (step.actionType == "MEMORY_RECALL") {
                return Result.success(
                    StepPayload(
                        contextNote = "",
                        agentResult = AgentResult(step.agent, step.actionType, true, "Memory recall skipped (disabled).")
                    )
                )
            }
            return Result.failure(Exception("${def.displayName} plugin is disabled in System settings."))
        }

        return when (step.actionType) {
            "CLARIFY" -> {
                val msg = step.parameter.ifBlank { "Could you clarify what you'd like me to do?" }
                Result.success(
                    StepPayload(
                        contextNote = msg,
                        replyText = msg,
                        toolType = ToolType.GENERAL,
                        agentResult = AgentResult(step.agent, step.actionType, true, msg, epistemicStatus = EpistemicStatus.UNCERTAIN)
                    )
                )
            }

            "DATE_TIME" -> {
                val now = SimpleDateFormat("EEEE, MMMM d, yyyy h:mm a (z)", Locale.getDefault()).format(Date())
                val msg = "Current date and time is $now."
                Result.success(
                    StepPayload(
                        contextNote = msg,
                        replyText = msg,
                        toolType = ToolType.DATE_TIME,
                        agentResult = AgentResult(step.agent, step.actionType, true, msg)
                    )
                )
            }

            "SYSTEM_HEALTH" -> {
                val report = systemMonitor.snapshot().toConciseReport()
                Result.success(
                    StepPayload(
                        contextNote = report,
                        replyText = report,
                        toolType = ToolType.SYSTEM,
                        agentResult = AgentResult(step.agent, step.actionType, true, report)
                    )
                )
            }

            "MEMORY_SAVE" -> {
                val res = memoryAgent.saveFact(step.parameter, query)
                Result.success(
                    StepPayload(
                        contextNote = res.summary,
                        replyText = res.summary,
                        toolType = ToolType.MEMORY,
                        agentResult = res
                    )
                )
            }

            "MEMORY_RECALL" -> {
                val (res, matched) = memoryAgent.recall(step.parameter.ifBlank { query }, limit = 5)
                Result.success(
                    StepPayload(
                        contextNote = res.summary,
                        replyText = res.summary,
                        toolType = ToolType.MEMORY,
                        memories = matched,
                        agentResult = res
                    )
                )
            }

            "REMINDER_CREATE" -> {
                val parts = step.parameter.split("|")
                val title = parts.getOrNull(0)?.trim().orEmpty().ifBlank { "Scheduled task" }
                val timeDesc = parts.getOrNull(1)?.trim().orEmpty().ifBlank {
                    SimpleDateFormat("h:mm a, MMM d", Locale.getDefault()).format(Date(System.currentTimeMillis() + 3600000))
                }
                val reminder = ReminderItem(title = title, timeDescription = timeDesc)
                repository.saveReminder(reminder)
                val msg = "Reminder saved: '$title' for $timeDesc."
                Result.success(
                    StepPayload(
                        contextNote = msg,
                        replyText = msg,
                        toolType = ToolType.REMINDER,
                        agentResult = AgentResult(step.agent, step.actionType, true, msg)
                    )
                )
            }

            "REMINDER_LIST" -> {
                val list = repository.reminders.first().filter { !it.isDone }
                val msg = if (list.isEmpty()) {
                    "You have no active reminders right now."
                } else {
                    "Active reminders (${list.size}): " + list.take(6).joinToString("; ") { "${it.title} (${it.timeDescription})" }
                }
                Result.success(
                    StepPayload(
                        contextNote = msg,
                        replyText = msg,
                        toolType = ToolType.REMINDER,
                        agentResult = AgentResult(step.agent, step.actionType, true, msg)
                    )
                )
            }

            "WEATHER" -> {
                if (!online) return Result.failure(Exception("Weather lookup requires an internet connection."))
                val city = step.parameter.trim().ifBlank { extractCity(query.lowercase()).orEmpty() }
                if (city.isBlank()) {
                    val ask = "Which city would you like me to check the weather for?"
                    return Result.success(
                        StepPayload(
                            contextNote = ask,
                            replyText = ask,
                            toolType = ToolType.WEATHER,
                            agentResult = AgentResult(step.agent, step.actionType, true, ask, epistemicStatus = EpistemicStatus.UNCERTAIN)
                        )
                    )
                }
                val res = researchAgent.fetchWeather(city)
                if (!res.succeeded) return Result.failure(Exception(res.errorMessage ?: "Weather lookup failed."))
                Result.success(
                    StepPayload(
                        contextNote = res.summary,
                        replyText = res.summary,
                        toolType = ToolType.WEATHER,
                        sources = res.sources,
                        agentResult = res
                    )
                )
            }

            "WEB_RESEARCH" -> {
                if (!online) return Result.failure(Exception("Web research requires an internet connection."))
                val res = researchAgent.research(step.parameter.ifBlank { query }, settings.language)
                if (!res.succeeded) return Result.failure(Exception(res.errorMessage ?: "Web research failed."))
                Result.success(
                    StepPayload(
                        contextNote = res.summary,
                        replyText = res.summary,
                        toolType = ToolType.RESEARCH,
                        sources = res.sources,
                        agentResult = res
                    )
                )
            }

            "OPEN_URL" -> actionExecutor.openUrl(step.parameter).map { msg ->
                StepPayload(msg, msg, ToolType.ACTION, agentResult = AgentResult(step.agent, step.actionType, true, msg))
            }

            "GOOGLE_SEARCH" -> actionExecutor.googleSearch(step.parameter).map { msg ->
                StepPayload(
                    msg, msg, ToolType.RESEARCH,
                    sources = listOf(actionExecutor.buildGoogleSearchUrl(step.parameter)),
                    agentResult = AgentResult(step.agent, step.actionType, true, msg)
                )
            }

            "LAUNCH_APP" -> actionExecutor.launchAppByName(step.parameter).map { msg ->
                StepPayload(msg, msg, ToolType.ACTION, agentResult = AgentResult(step.agent, step.actionType, true, msg))
            }

            "CALENDAR_DRAFT" -> {
                val parts = step.parameter.split("|")
                val title = parts.getOrNull(0)?.trim().orEmpty().ifBlank { "New Event" }
                val desc = parts.getOrNull(1)?.trim().orEmpty()
                actionExecutor.openCalendarDraft(title, desc).map { msg ->
                    StepPayload(msg, msg, ToolType.REMINDER, agentResult = AgentResult(step.agent, step.actionType, true, msg))
                }
            }

            "SHARE_TEXT" -> actionExecutor.shareText("Shared from Aura Voice AI", step.parameter).map { msg ->
                StepPayload(msg, msg, ToolType.ACTION, agentResult = AgentResult(step.agent, step.actionType, true, msg))
            }

            "DRAFT_EMAIL" -> {
                val parts = step.parameter.split("|")
                val recipient = parts.getOrNull(0)?.takeIf { it.contains("@") }
                    ?: Regex("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}").find(query)?.value
                    ?: ""
                val subject = parts.getOrNull(1)?.trim().orEmpty().ifBlank { "Message from Aura Voice AI" }
                val body = parts.getOrNull(2)?.trim().orEmpty().ifBlank { query }
                actionExecutor.openEmailDraft(recipient, subject, body).map { msg ->
                    StepPayload(msg, msg, ToolType.COMMUNICATION, agentResult = AgentResult(step.agent, step.actionType, true, msg))
                }
            }

            "CLIPBOARD_COPY" -> actionExecutor.copyToClipboard("Aura Output", step.parameter).map { msg ->
                StepPayload(msg, msg, ToolType.ACTION, agentResult = AgentResult(step.agent, step.actionType, true, msg))
            }

            else -> { // LLM_SYNTHESIS
                if (!online || !geminiService.isApiKeyConfigured) {
                    val offlineReply = buildOfflineFallbackReply(collectedContext, online)
                    return Result.success(
                        StepPayload(
                            contextNote = offlineReply,
                            replyText = offlineReply,
                            toolType = VerificationAgent.inferToolType(step, attachment) ?: ToolType.GENERAL,
                            agentResult = AgentResult(
                                step.agent, step.actionType, true, offlineReply,
                                confidence = 0.7f, epistemicStatus = EpistemicStatus.INFERRED_ASSUMPTION
                            )
                        )
                    )
                }
                val extra = collectedContext.joinToString("\n").ifBlank { null }
                val llmRes = geminiService.generateResponse(
                    userInput = step.parameter.ifBlank { query },
                    history = history,
                    language = settings.language,
                    extraContext = extra,
                    personality = settings.personality,
                    memoryContext = recalledMemories,
                    attachment = attachment,
                    activeAgent = step.agent,
                    autoLanguageSwitch = settings.autoLanguageSwitch,
                    onStreamChunk = if (onStreamChunk != null) {
                        { acc, delta -> onStreamChunk(acc, delta, step.agent) }
                    } else null
                )
                llmRes.map { text ->
                    StepPayload(
                        contextNote = text,
                        replyText = text,
                        toolType = VerificationAgent.inferToolType(step, attachment),
                        agentResult = AgentResult(step.agent, step.actionType, true, text)
                    )
                }
            }
        }
    }

    private fun dedupeKey(step: TaskStep): String =
        "${step.actionType}|${step.parameter.trim().lowercase()}"

    private fun buildOfflineFallbackReply(collectedContext: List<String>, online: Boolean): String {
        if (collectedContext.isNotEmpty()) return collectedContext.joinToString("\n")
        return if (!online) {
            "You are currently offline. Local features remain operational: ask for a system health check, date and time, reminders, or approved memories. Cloud AI will resume automatically once connected."
        } else {
            "Gemini API key is not configured yet. Add GEMINI_API_KEY in the Secrets panel for cloud AI, vision, and research. Local tools (reminders, memory, system telemetry, weather, and date/time) still work right now."
        }
    }

    private fun isPurelyLocalQuery(query: String): Boolean {
        val lower = query.lowercase()
        return lower.contains("system health") || lower.contains("battery") || lower.contains("storage") ||
            lower.contains("reminder") || lower.contains("remember") || lower.contains("what time") ||
            lower.contains("what date")
    }

    private fun describeApproval(step: TaskStep): String = when (step.actionType) {
        "OPEN_URL" -> "Open external HTTPS website: ${step.parameter}"
        "GOOGLE_SEARCH" -> "Open Google search for '${step.parameter}' in your browser"
        "LAUNCH_APP" -> "Launch installed app matching '${step.parameter}'"
        "DRAFT_EMAIL" -> "Open email composer for: ${step.parameter.take(120)}"
        "CALENDAR_DRAFT" -> "Open calendar app to draft event '${step.parameter.substringBefore("|")}'"
        "SHARE_TEXT" -> "Open Android share sheet with '${step.parameter.take(80)}'"
        else -> "Execute '${step.title}' (${step.agent.displayName})"
    }

    companion object {
        /**
         * Pure DAG wave executor used for verifying concurrent scheduling of independent SAFE steps.
         */
        suspend fun <T> executeDagConcurrently(
            steps: List<TaskStep>,
            runner: suspend (TaskStep) -> T
        ): Map<Int, T> {
            val results = mutableMapOf<Int, T>()
            val completed = mutableSetOf<Int>()
            val maxWaves = steps.size.coerceAtLeast(1) + 1
            repeat(maxWaves) {
                val ready = steps.filter { it.index !in completed && it.dependsOn.all { d -> d in completed } }
                if (ready.isEmpty()) return results
                val waveResults = coroutineScope {
                    ready.map { step -> async { step.index to runner(step) } }.awaitAll()
                }
                waveResults.forEach { (idx, res) ->
                    results[idx] = res
                    completed.add(idx)
                }
            }
            return results
        }

        fun extractCity(text: String): String? {
            val lower = text.lowercase().trim()
            val match = Regex("\\b(?:in|for|at)\\s+([a-zA-Z\\s]+)").findAll(lower).lastOrNull() ?: return null
            val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
            val cleaned = raw
                .replace(Regex("\\b(today|tomorrow|tonight|now|right now|currently|please|forecast|weather|like|outside)\\b"), "")
                .replace(Regex("[^a-z\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            val invalidPlaceholders = setOf("my city", "my area", "here", "this city", "town", "city", "the world")
            return cleaned.takeIf { it.length >= 2 && it !in invalidPlaceholders }
        }

        fun validateActionParameters(actionType: String, parameter: String): String? {
            val trimmed = parameter.trim()
            return when (actionType) {
                "LAUNCH_APP" -> when {
                    trimmed.length < 2 -> "Please specify the full name of the app you want to open."
                    trimmed.contains("?") -> "I need a specific app name to launch instead of a question."
                    else -> null
                }
                "OPEN_URL" -> {
                    if (trimmed.isBlank() || trimmed.any { it.isWhitespace() }) {
                        return "Please provide a valid website URL starting with https://."
                    }
                    val lower = trimmed.lowercase()
                    when {
                        lower.startsWith("http://") -> "Only secure HTTPS links are allowed. Please use an https:// address."
                        lower.contains("://") && !lower.startsWith("https://") -> "Unsupported URL scheme. Only https:// links are allowed."
                        else -> {
                            val host = lower.removePrefix("https://").substringBefore("/").substringBefore("?")
                            if (!host.contains(".") || host.startsWith(".") || host.endsWith(".")) {
                                "That doesn't look like a valid web address. Please check the domain name."
                            } else null
                        }
                    }
                }
                "GOOGLE_SEARCH" -> if (trimmed.length < 2) "What would you like me to search on Google?" else null
                "SHARE_TEXT" -> if (trimmed.isBlank()) "What text would you like me to share?" else null
                "CALENDAR_DRAFT" -> {
                    val title = trimmed.substringBefore("|").trim()
                    if (title.length < 2) "Please specify a title for the calendar event." else null
                }
                "DRAFT_EMAIL" -> {
                    val recipientPart = trimmed.substringBefore("|")
                    val maybeEmail = Regex("[^\\s|,;<>]+@[^\\s|,;<>]+").find(recipientPart)?.value
                    if (maybeEmail != null && !Regex("^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$").matches(maybeEmail)) {
                        "The email address '$maybeEmail' appears invalid. Please double-check it."
                    } else null
                }
                "REMINDER_CREATE" -> {
                    val content = trimmed.substringBefore("|").trim()
                    if (content.length < 2) "What would you like me to remind you about?" else null
                }
                else -> null
            }
        }

        fun looksLikeErrorOutput(output: String): Boolean {
            val lower = output.trim().lowercase()
            return lower.startsWith("error ") ||
                lower.startsWith("unable to ") ||
                lower.startsWith("could not ") ||
                lower.startsWith("no location data") ||
                lower.startsWith("weather data unavailable")
        }
    }
}
