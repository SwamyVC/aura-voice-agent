package com.example.data.model

import java.util.UUID

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val isUser: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
    val language: AppLanguage = AppLanguage.ENGLISH,
    val isError: Boolean = false,
    val toolType: ToolType? = null,
    val toolDetail: String? = null,
    val agentRole: AgentRole? = null,
    val attachmentLabel: String? = null,
    val sources: List<String> = emptyList(),
    val taskId: String? = null
)

enum class ToolType {
    WEATHER,
    DATE_TIME,
    REMINDER,
    MATH,
    RESEARCH,
    SYSTEM,
    MEMORY,
    ACTION,
    VISION,
    DOCUMENT,
    CODE,
    COMMUNICATION,
    GENERAL
}
