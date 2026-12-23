package com.example.data.model

import java.util.UUID

enum class AgentRole(
    val displayName: String,
    val shortName: String,
    val description: String,
    val samplePrompt: String
) {
    PERSONAL_ASSISTANT(
        displayName = "Personal Assistant",
        shortName = "Personal",
        description = "Daily briefings, reminders, scheduling, and preference tracking.",
        samplePrompt = "Give me my daily briefing"
    ),
    RESEARCH(
        displayName = "Research Agent",
        shortName = "Research",
        description = "Live web lookups, Wikipedia summaries, weather, and source citations.",
        samplePrompt = "Research quantum computing breakthroughs"
    ),
    CODING(
        displayName = "Coding Agent",
        shortName = "Coding",
        description = "Writes, debugs, explains, and reviews code in Python, Kotlin, JS, SQL, and C.",
        samplePrompt = "Write a clean Kotlin coroutine retry helper"
    ),
    COMPUTER_AUTOMATION(
        displayName = "Device Automation",
        shortName = "Automation",
        description = "Launches apps, opens URLs, manages clipboard, and runs permitted Intents.",
        samplePrompt = "Open YouTube"
    ),
    DOCUMENT(
        displayName = "Document Agent",
        shortName = "Document",
        description = "Reads, extracts, summarizes, and analyzes attached text, CSV, or PDF files.",
        samplePrompt = "Summarize the document I attach"
    ),
    COMMUNICATION(
        displayName = "Communication Agent",
        shortName = "Comms",
        description = "Drafts emails and messages with explicit user approval before opening sender.",
        samplePrompt = "Draft an email to my manager about project progress"
    ),
    DATA_ANALYSIS(
        displayName = "Data Analysis",
        shortName = "Data",
        description = "Calculates formulas, analyzes CSV/numeric data, and extracts insights.",
        samplePrompt = "Calculate compound interest on 10000 at 8% for 5 years"
    ),
    SYSTEM_MONITORING(
        displayName = "System Monitor",
        shortName = "System",
        description = "Monitors real device RAM, storage, battery, CPU cores, and network status.",
        samplePrompt = "Run a system health check"
    ),
    MEMORY(
        displayName = "Memory Agent",
        shortName = "Memory",
        description = "Stores, searches, and recalls user-approved facts, preferences, and projects.",
        samplePrompt = "Remember that I prefer concise bullet-free answers"
    ),
    BROWSER_AUTOMATION(
        displayName = "Browser Agent",
        shortName = "Browser",
        description = "Searches Google, opens validated HTTPS pages, and gathers cited web references.",
        samplePrompt = "Google search Android Jetpack Compose performance tips"
    ),
    VISION_INTELLIGENCE(
        displayName = "Vision Intelligence",
        shortName = "Vision",
        description = "Understands attached photos, screenshots, OCR text, and visual Q&A.",
        samplePrompt = "Analyze the image I attach"
    ),
    PRODUCTIVITY(
        displayName = "Productivity Agent",
        shortName = "Productivity",
        description = "Drafts calendar events, extracts meeting action items, and prioritizes tasks.",
        samplePrompt = "Add calendar event Team Sync tomorrow"
    );

    companion object {
        fun fromName(name: String?): AgentRole? {
            return entries.find { it.name.equals(name, ignoreCase = true) }
        }
    }
}

enum class AgentStatus {
    IDLE,
    ACTIVE,
    WAITING_APPROVAL,
    COMPLETED,
    FAILED
}

enum class TaskStatus {
    PLANNING,
    RUNNING,
    AWAITING_APPROVAL,
    COMPLETED,
    FAILED,
    CANCELLED
}

enum class StepStatus {
    PENDING,
    RUNNING,
    AWAITING_APPROVAL,
    COMPLETED,
    FAILED,
    SKIPPED
}

enum class RiskLevel {
    SAFE,
    REQUIRES_APPROVAL
}

data class TaskStep(
    val id: String = UUID.randomUUID().toString(),
    val index: Int,
    val title: String,
    val agent: AgentRole,
    val actionType: String,
    val parameter: String = "",
    val riskLevel: RiskLevel = RiskLevel.SAFE,
    val status: StepStatus = StepStatus.PENDING,
    val resultSummary: String? = null,
    val attempts: Int = 0,
    val dependsOn: List<Int> = emptyList()
)

data class TaskPlan(
    val id: String = UUID.randomUUID().toString(),
    val goal: String,
    val status: TaskStatus = TaskStatus.PLANNING,
    val steps: List<TaskStep> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val finalSummary: String? = null,
    val isOfflineFallback: Boolean = false
)

data class PendingApproval(
    val taskId: String,
    val stepId: String,
    val title: String,
    val description: String,
    val agent: AgentRole,
    val actionType: String,
    val parameter: String
)

enum class MemoryCategory(val label: String) {
    PREFERENCE("Preference"),
    FACT("Fact"),
    PROJECT("Project"),
    NOTE("Note");

    companion object {
        fun fromName(name: String?): MemoryCategory {
            return entries.find { it.name.equals(name, ignoreCase = true) } ?: NOTE
        }
    }
}

data class MemoryRecord(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val category: MemoryCategory = MemoryCategory.NOTE,
    val tags: String = "",
    val isApproved: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val confidence: Float = 1.0f,
    val source: String = "USER",
    val languageCode: String = "en"
)

data class PluginInfo(
    val id: String,
    val name: String,
    val description: String,
    val agent: AgentRole,
    val riskLevel: RiskLevel,
    val version: String,
    val requiresNetwork: Boolean,
    val isEnabled: Boolean = true
)

data class AuditLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val actor: String,
    val action: String,
    val status: String,
    val detail: String
)

data class AttachmentPayload(
    val name: String,
    val mimeType: String,
    val isImage: Boolean,
    val base64Data: String? = null,
    val textContent: String? = null,
    val sizeBytes: Long = 0L
)

data class WorkflowTemplate(
    val id: String,
    val title: String,
    val description: String,
    val prompt: String,
    val primaryAgent: AgentRole
)

val DefaultWorkflows = listOf(
    WorkflowTemplate(
        id = "wf_briefing",
        title = "Daily Briefing",
        description = "Date, device health, active reminders, and memory context.",
        prompt = "Give me my daily briefing",
        primaryAgent = AgentRole.PERSONAL_ASSISTANT
    ),
    WorkflowTemplate(
        id = "wf_system",
        title = "System Health Check",
        description = "Live RAM, storage, battery, network diagnostics, and tips.",
        prompt = "Run a system health check",
        primaryAgent = AgentRole.SYSTEM_MONITORING
    ),
    WorkflowTemplate(
        id = "wf_research",
        title = "Web Research Brief",
        description = "Search live sources, verify facts, and summarize findings.",
        prompt = "Research the latest solid state battery developments",
        primaryAgent = AgentRole.RESEARCH
    ),
    WorkflowTemplate(
        id = "wf_code",
        title = "Code Helper",
        description = "Generate, debug, and explain clean production code.",
        prompt = "Write a concise Python function to safely parse CSV rows with error handling",
        primaryAgent = AgentRole.CODING
    ),
    WorkflowTemplate(
        id = "wf_email",
        title = "Draft Email",
        description = "Drafts a clean email and asks approval before opening mail app.",
        prompt = "Draft an email to team@example.com about weekly sprint status",
        primaryAgent = AgentRole.COMMUNICATION
    ),
    WorkflowTemplate(
        id = "wf_reminders",
        title = "Organize Reminders",
        description = "Review open tasks and suggest next priorities.",
        prompt = "Show my active reminders and help prioritize them",
        primaryAgent = AgentRole.PRODUCTIVITY
    ),
    WorkflowTemplate(
        id = "wf_browser",
        title = "Google Search",
        description = "Prepare a safe HTTPS web search (asks approval before opening browser).",
        prompt = "Google search latest Kotlin coroutines best practices",
        primaryAgent = AgentRole.BROWSER_AUTOMATION
    ),
    WorkflowTemplate(
        id = "wf_calendar",
        title = "Schedule Event Draft",
        description = "Opens your calendar app with event details after approval.",
        prompt = "Add calendar event Project Review",
        primaryAgent = AgentRole.PRODUCTIVITY
    )
)
