package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val text: String,
    val isUser: Boolean,
    val timestamp: Long,
    val languageCode: String,
    val isError: Boolean,
    val toolTypeName: String?,
    val toolDetail: String?,
    val agentRoleName: String?,
    val attachmentLabel: String?,
    val sourcesDelimited: String,
    val taskId: String?
)

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val categoryName: String,
    val tags: String,
    val isApproved: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val confidence: Float = 1.0f,
    val source: String = "USER",
    val languageCode: String = "en"
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey val id: String,
    val title: String,
    val timeDescription: String,
    val createdAt: Long,
    val isDone: Boolean
)

@Entity(tableName = "task_executions")
data class TaskExecutionEntity(
    @PrimaryKey val id: String,
    val goal: String,
    val statusName: String,
    val stepsJson: String,
    val createdAt: Long,
    val completedAt: Long?,
    val finalSummary: String?,
    val isOfflineFallback: Boolean
)

@Entity(tableName = "plugin_configs")
data class PluginConfigEntity(
    @PrimaryKey val pluginId: String,
    val isEnabled: Boolean
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val timestamp: Long,
    val actor: String,
    val action: String,
    val status: String,
    val detail: String
)

@Entity(tableName = "user_settings")
data class UserSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val languageCode: String,
    val speechRate: Float,
    val speechPitch: Float,
    val continuousConversation: Boolean,
    val autoSpeak: Boolean,
    val themeModeName: String,
    val personalityName: String,
    val autoLanguageSwitch: Boolean,
    val wakePhraseEnabled: Boolean,
    val wakePhrase: String,
    val intelligenceModeName: String,
    val voiceBiometricsConsent: Boolean,
    val enrolledUserName: String
)
