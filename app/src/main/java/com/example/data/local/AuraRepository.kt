package com.example.data.local

import com.example.data.model.AgentRole
import com.example.data.model.AppLanguage
import com.example.data.model.AuditLogEntry
import com.example.data.model.ChatMessage
import com.example.data.model.IntelligenceMode
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryRecord
import com.example.data.model.ReminderItem
import com.example.data.model.RiskLevel
import com.example.data.model.StepStatus
import com.example.data.model.TaskPlan
import com.example.data.model.TaskStatus
import com.example.data.model.TaskStep
import com.example.data.model.ThemeMode
import com.example.data.model.ToolType
import com.example.data.model.VoicePersonality
import com.example.data.model.VoiceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

enum class MemorySaveAction {
    INSERTED,
    DEDUPED,
    SUPERSEDED,
    CONFLICT_FLAGGED
}

data class MemoryConflict(
    val existingRecord: MemoryRecord,
    val slot: String,
    val existingValue: String,
    val newValue: String,
    val reason: String
)

data class MemorySaveResult(
    val record: MemoryRecord,
    val action: MemorySaveAction,
    val conflict: MemoryConflict? = null
)

class AuraRepository(private val dao: AuraDao) {

    companion object {
        private const val SOURCE_DELIM = "|||"

        private val STOP_WORDS = setOf(
            "the", "a", "an", "is", "are", "was", "were", "to", "for", "of",
            "in", "on", "at", "my", "me", "i", "you", "your", "what", "who",
            "how", "when", "where", "why", "and", "or", "with", "that", "this",
            "it", "be", "can", "do", "does", "please", "about", "tell", "give"
        )

        private val SHORT_DOMAIN_TOKENS = setOf("ai", "ui", "ux", "ml", "db", "os", "uk", "us", "ip", "id")

        fun normalizeMemoryText(raw: String): String {
            return raw.lowercase()
                .replace(Regex("[^a-z0-9\\u0900-\\u097F\\u0C80-\\u0CFF\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun tokenizeMemory(raw: String): Set<String> {
            return normalizeMemoryText(raw)
                .split(" ")
                .filter { tok ->
                    if (tok.isBlank() || tok in STOP_WORDS) return@filter false
                    val hasIndic = tok.any { ch -> ch.code in 0x0900..0x097F || ch.code in 0x0C80..0x0CFF }
                    when {
                        hasIndic -> tok.length >= 2
                        tok in SHORT_DOMAIN_TOKENS -> true
                        else -> tok.length > 2
                    }
                }
                .toSet()
        }

        /**
         * Detects exact or high-overlap near-duplicate memory facts so repeated
         * "Remember that..." requests update the existing entry instead of duplicating rows.
         */
        fun findDuplicateMemory(
            candidateContent: String,
            existing: List<MemoryRecord>,
            excludeId: String? = null
        ): MemoryRecord? {
            val normCandidate = normalizeMemoryText(candidateContent)
            if (normCandidate.isBlank()) return null

            val candidateTokens = tokenizeMemory(candidateContent)
            for (record in existing) {
                if (excludeId != null && record.id == excludeId) continue
                val normExisting = normalizeMemoryText(record.content)
                if (normExisting == normCandidate) return record

                if (candidateTokens.size >= 2) {
                    val existingTokens = tokenizeMemory(record.content)
                    if (existingTokens.size >= 2) {
                        val intersection = candidateTokens.intersect(existingTokens).size
                        val union = candidateTokens.union(existingTokens).size
                        val jaccard = if (union > 0) intersection.toDouble() / union else 0.0
                        if (jaccard >= 0.80) return record
                    }
                }
            }
            return null
        }

        /**
         * Extracts normalized factual slot-value pairs (English, Hindi, Kannada) used to
         * detect contradictory memories before saving conflicting truths into Room.
         */
        private fun extractMemorySlots(raw: String): Map<String, Pair<String, Boolean>> {
            val text = raw.trim().replace(Regex("[.?!।]+$"), "").trim()
            val lower = text.lowercase()
            val slots = mutableMapOf<String, Pair<String, Boolean>>() // slot -> (value, isNegated)

            // Name
            Regex("^(?:my name is|i am called|call me)\\s+([a-zA-Z][a-zA-Z\\s]{1,30})$").find(lower)?.let {
                slots["name"] = it.groupValues[1].trim() to false
            }
            Regex("(?:मेरा नाम)\\s+([^\\s।,]+)").find(text)?.let {
                slots["name"] = it.groupValues[1].trim() to false
            }
            Regex("(?:ನನ್ನ ಹೆಸರು)\\s+([^\\s।,]+)").find(text)?.let {
                slots["name"] = it.groupValues[1].trim() to false
            }

            // Location / Residence
            Regex("(?:i live in|i am living in|i moved to|i am based in)\\s+([a-zA-Z][a-zA-Z\\s]{1,30})$").find(lower)?.let {
                slots["location"] = it.groupValues[1].trim() to false
            }
            Regex("मैं\\s+([^\\s।,]+)\\s+में\\s+रह(?:ता|ती)\\s*हूँ").find(text)?.let {
                slots["location"] = it.groupValues[1].trim() to false
            }
            Regex("ನಾನು\\s+([^\\s।,]+)(?:ನಲ್ಲಿ|ದಲ್ಲಿ|ಯಲ್ಲಿ)\\s+ಇರುತ್ತೇನೆ").find(text)?.let {
                slots["location"] = it.groupValues[1].trim() to false
            }

            // Workplace
            Regex("(?:i work at|i work for)\\s+([a-zA-Z0-9][a-zA-Z0-9\\s&.-]{1,32})$").find(lower)?.let {
                slots["workplace"] = it.groupValues[1].trim() to false
            }

            // Language preference
            Regex("(?:i prefer|always reply in|respond in|speak in)\\s+(english|hindi|kannada)\\b").find(lower)?.let {
                slots["language_pref"] = it.groupValues[1].trim() to false
            }

            // Theme preference
            Regex("(?:i prefer|use|set)\\s+(dark|light)\\s+(?:mode|theme)").find(lower)?.let {
                slots["theme_pref"] = it.groupValues[1].trim() to false
            }
            Regex("(?:i don't like|i do not like|i dislike)\\s+(dark|light)\\s+(?:mode|theme)").find(lower)?.let {
                slots["theme_pref"] = it.groupValues[1].trim() to true
            }

            // General positive vs negative sentiment/preference statements
            Regex("^i\\s+(?:don't|do not|never)\\s+(?:like|prefer|want|eat|drink|use)\\s+(.+)$").find(lower)?.let {
                val obj = normalizeMemoryText(it.groupValues[1])
                if (obj.length >= 2) slots["sentiment:$obj"] = obj to true
            }
            Regex("^i\\s+dislike\\s+(.+)$").find(lower)?.let {
                val obj = normalizeMemoryText(it.groupValues[1])
                if (obj.length >= 2) slots["sentiment:$obj"] = obj to true
            }
            Regex("^i\\s+hate\\s+(.+)$").find(lower)?.let {
                val obj = normalizeMemoryText(it.groupValues[1])
                if (obj.length >= 2) slots["sentiment:$obj"] = obj to true
            }
            Regex("^i\\s+(?:like|love|prefer|want|eat|drink|use)\\s+(.+)$").find(lower)?.let {
                val obj = normalizeMemoryText(it.groupValues[1])
                if (obj.length >= 2 && !obj.contains("mode") && !obj.contains("theme") && obj !in setOf("english", "hindi", "kannada")) {
                    slots["sentiment:$obj"] = obj to false
                }
            }

            // Hindi like/dislike
            Regex("मुझे\\s+(.+?)\\s+पसंद\\s+नहीं").find(text)?.let {
                val obj = normalizeMemoryText(it.groupValues[1])
                if (obj.length >= 2) slots["sentiment:$obj"] = obj to true
            } ?: Regex("मुझे\\s+(.+?)\\s+पसंद\\s+है").find(text)?.let {
                val obj = normalizeMemoryText(it.groupValues[1])
                if (obj.length >= 2) slots["sentiment:$obj"] = obj to false
            }

            // Kannada like/dislike
            Regex("ನನಗೆ\\s+(.+?)\\s+ಇಷ್ಟ\\s+ಇಲ್ಲ").find(text)?.let {
                val obj = normalizeMemoryText(it.groupValues[1])
                if (obj.length >= 2) slots["sentiment:$obj"] = obj to true
            } ?: Regex("ನನಗೆ\\s+(.+?)\\s+ಇಷ್ಟ").find(text)?.let {
                val obj = normalizeMemoryText(it.groupValues[1])
                if (obj.length >= 2) slots["sentiment:$obj"] = obj to false
            }

            return slots
        }

        /**
         * Detects contradictory facts or preference flips against existing saved memories
         * (e.g., "I prefer dark mode" vs "I prefer light mode", "My name is Alice" vs "My name is Bob",
         * "I like coffee" vs "I don't like coffee").
         */
        fun detectContradiction(
            candidateContent: String,
            existing: List<MemoryRecord>,
            excludeId: String? = null
        ): MemoryConflict? {
            val newSlots = extractMemorySlots(candidateContent)
            if (newSlots.isEmpty()) return null

            for (record in existing) {
                if (excludeId != null && record.id == excludeId) continue
                val existingSlots = extractMemorySlots(record.content)
                for ((slot, newPair) in newSlots) {
                    val existingPair = existingSlots[slot] ?: continue
                    val (newVal, newNeg) = newPair
                    val (oldVal, oldNeg) = existingPair

                    val isConflict = if (slot.startsWith("sentiment:")) {
                        newNeg != oldNeg
                    } else {
                        !newVal.equals(oldVal, ignoreCase = true) || newNeg != oldNeg
                    }
                    if (isConflict) {
                        val reason = if (slot.startsWith("sentiment:")) {
                            "New statement contradicts saved preference for '${slot.removePrefix("sentiment:")}'."
                        } else {
                            "Conflicts with existing $slot memory ('$oldVal' vs '$newVal')."
                        }
                        return MemoryConflict(
                            existingRecord = record,
                            slot = slot,
                            existingValue = if (oldNeg) "not $oldVal" else oldVal,
                            newValue = if (newNeg) "not $newVal" else newVal,
                            reason = reason
                        )
                    }
                }
            }
            return null
        }

        const val OUTDATED_EPHEMERAL_MS = 7L * 24 * 60 * 60 * 1000L // 7 days for time-sensitive notes
        const val OUTDATED_GENERAL_MS = 180L * 24 * 60 * 60 * 1000L // 180 days for stale factual records

        private val UNCERTAINTY_GUESS_REGEX = Regex(
            "(?:\\b(?:maybe|perhaps|might|probably|i guess|i think maybe|not sure if|possibly|supposedly)\\b|शायद|ಬಹುಶಃ)",
            RegexOption.IGNORE_CASE
        )

        private val EPHEMERAL_TIME_REGEX = Regex(
            "(?:\\b(?:today|tonight|tomorrow|yesterday|this morning|this evening|right now|currently)\\b|आज|कल|ಇಂದು|ನಾಳೆ|ನಿನ್ನೆ)",
            RegexOption.IGNORE_CASE
        )

        /**
         * Prevents turning tentative guesses or hypotheticals into confirmed long-term memories.
         */
        fun isUncertainGuess(content: String): Boolean {
            return UNCERTAINTY_GUESS_REGEX.containsMatchIn(content.trim())
        }

        /**
         * Flags memories that appear outdated based on time-sensitive phrasing or age.
         */
        fun isMemoryOutdated(record: MemoryRecord, nowMs: Long = System.currentTimeMillis()): Boolean {
            val ageMs = (nowMs - record.updatedAt).coerceAtLeast(0L)
            return if (EPHEMERAL_TIME_REGEX.containsMatchIn(record.content)) {
                ageMs > OUTDATED_EPHEMERAL_MS
            } else {
                record.category == MemoryCategory.FACT && ageMs > OUTDATED_GENERAL_MS
            }
        }

        private fun sourceTrustWeight(source: String): Double = when (source.uppercase()) {
            "USER", "USER_CONFIRMED" -> 1.0
            "USER_VOICE" -> 0.96
            "TOOL", "VERIFIED_TOOL" -> 0.92
            "INFERRED" -> 0.65
            else -> 0.85
        }

        /**
         * Pure semantic-keyword relevance scorer (no external vector DB needed on-device).
         * Combines keyword matches (title, tags, content), confidence, recency, source trust,
         * language affinity, and outdated-fact penalty.
         */
        fun rankRelevantMemories(
            query: String,
            memories: List<MemoryRecord>,
            limit: Int = 5,
            preferredLanguageCode: String? = null,
            nowMs: Long = System.currentTimeMillis()
        ): List<MemoryRecord> {
            val approved = memories.filter { it.isApproved }
            if (approved.isEmpty()) return emptyList()

            val tokens = tokenizeMemory(query)
            val queryLang = preferredLanguageCode
                ?: AppLanguage.detectFromText(query, fallback = AppLanguage.ENGLISH).code

            if (tokens.isEmpty()) {
                return approved
                    .sortedByDescending { mem ->
                        val catBoost = if (mem.category == MemoryCategory.PREFERENCE) 1000.0 else 0.0
                        val confScore = mem.confidence.coerceIn(0f, 1f) * 100.0
                        val langBoost = if (mem.languageCode.equals(queryLang, ignoreCase = true)) 15.0 else 0.0
                        val outdatedPenalty = if (isMemoryOutdated(mem, nowMs)) -60.0 else 0.0
                        val ageDays = ((nowMs - mem.updatedAt).coerceAtLeast(0L)) / (24.0 * 3600_000.0)
                        val recencyBonus = 30.0 / (1.0 + ageDays / 14.0)
                        catBoost + confScore * sourceTrustWeight(mem.source) + langBoost + recencyBonus + outdatedPenalty
                    }
                    .take(limit)
            }

            return approved
                .map { memory ->
                    val titleLower = memory.title.lowercase()
                    val contentLower = memory.content.lowercase()
                    val tagsLower = memory.tags.lowercase()
                    var score = 0.0
                    for (tok in tokens) {
                        val isShort = tok.length <= 2
                        val matchedTitle = if (isShort) Regex("\\b${Regex.escape(tok)}\\b").containsMatchIn(titleLower) else titleLower.contains(tok)
                        val matchedTags = if (isShort) Regex("\\b${Regex.escape(tok)}\\b").containsMatchIn(tagsLower) else tagsLower.contains(tok)
                        val matchedContent = if (isShort) Regex("\\b${Regex.escape(tok)}\\b").containsMatchIn(contentLower) else contentLower.contains(tok)
                        if (matchedTitle) score += 5.0
                        if (matchedTags) score += 4.0
                        if (matchedContent) score += 2.0
                    }
                    if (score > 0.0) {
                        val ageDays = ((nowMs - memory.updatedAt).coerceAtLeast(0L)) / (24.0 * 3600_000.0)
                        val recencyFactor = 0.85 + 0.15 / (1.0 + ageDays / 30.0)
                        val langFactor = if (memory.languageCode.equals(queryLang, ignoreCase = true)) 1.12 else 1.0
                        val outdatedFactor = if (isMemoryOutdated(memory, nowMs)) 0.65 else 1.0
                        val confFactor = 0.65 + 0.35 * memory.confidence.coerceIn(0f, 1f)
                        score *= confFactor * sourceTrustWeight(memory.source) * recencyFactor * langFactor * outdatedFactor
                    } else if (memory.category == MemoryCategory.PREFERENCE && !isMemoryOutdated(memory, nowMs)) {
                        score = 0.45 * memory.confidence.coerceIn(0f, 1f)
                    }
                    memory to score
                }
                .filter { it.second > 0.0 }
                .sortedWith(compareByDescending<Pair<MemoryRecord, Double>> { it.second }.thenByDescending { it.first.updatedAt })
                .take(limit)
                .map { it.first }
        }
    }

    val messages: Flow<List<ChatMessage>> = dao.observeMessages().map { list ->
        list.map { it.toDomain() }
    }

    val memories: Flow<List<MemoryRecord>> = dao.observeMemories().map { list ->
        list.map { it.toDomain() }
    }

    val reminders: Flow<List<ReminderItem>> = dao.observeReminders().map { list ->
        list.map { it.toDomain() }
    }

    val tasks: Flow<List<TaskPlan>> = dao.observeTasks().map { list ->
        list.map { it.toDomain() }
    }

    val pluginStates: Flow<Map<String, Boolean>> = dao.observePluginConfigs().map { list ->
        list.associate { it.pluginId to it.isEnabled }
    }

    val auditLogs: Flow<List<AuditLogEntry>> = dao.observeAuditLogs().map { list ->
        list.map { it.toDomain() }
    }

    val settings: Flow<VoiceSettings?> = dao.observeSettings().map { entity ->
        entity?.toDomain()
    }

    suspend fun saveMessage(message: ChatMessage) = dao.insertMessage(message.toEntity())
    suspend fun clearMessages() = dao.clearMessages()

    suspend fun getRelevantMemories(query: String, limit: Int = 5): List<MemoryRecord> {
        val approved = dao.getApprovedMemories().map { it.toDomain() }
        return rankRelevantMemories(query, approved, limit)
    }

    suspend fun saveMemoryWithConflictCheck(
        memory: MemoryRecord,
        allowSupersede: Boolean = false
    ): MemorySaveResult {
        val existingList = memories.first()
        val detectedLang = AppLanguage.detectFromText(memory.content, fallback = AppLanguage.fromCode(memory.languageCode)).code
        val normalizedMemory = memory.copy(
            content = memory.content.trim(),
            confidence = memory.confidence.coerceIn(0f, 1f),
            source = memory.source.ifBlank { "USER" },
            languageCode = detectedLang
        )

        val duplicate = findDuplicateMemory(normalizedMemory.content, existingList, excludeId = normalizedMemory.id)
        if (duplicate != null) {
            val mergedTags = (duplicate.tags.split(",") + normalizedMemory.tags.split(","))
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(6)
                .joinToString(", ")
            val updated = duplicate.copy(
                title = normalizedMemory.title.ifBlank { duplicate.title },
                content = if (normalizedMemory.content.length >= duplicate.content.length) normalizedMemory.content else duplicate.content,
                category = normalizedMemory.category,
                tags = mergedTags,
                isApproved = duplicate.isApproved || normalizedMemory.isApproved,
                confidence = maxOf(duplicate.confidence, normalizedMemory.confidence),
                source = normalizedMemory.source,
                languageCode = detectedLang,
                updatedAt = System.currentTimeMillis()
            )
            dao.upsertMemory(updated.toEntity())
            return MemorySaveResult(updated, MemorySaveAction.DEDUPED)
        }

        val conflict = detectContradiction(normalizedMemory.content, existingList, excludeId = normalizedMemory.id)
        if (conflict != null) {
            if (!allowSupersede) {
                return MemorySaveResult(
                    record = conflict.existingRecord,
                    action = MemorySaveAction.CONFLICT_FLAGGED,
                    conflict = conflict
                )
            }
            val superseded = conflict.existingRecord.copy(
                title = normalizedMemory.title.ifBlank { conflict.existingRecord.title },
                content = normalizedMemory.content,
                category = normalizedMemory.category,
                tags = normalizedMemory.tags.ifBlank { conflict.existingRecord.tags },
                isApproved = normalizedMemory.isApproved,
                confidence = normalizedMemory.confidence,
                source = normalizedMemory.source,
                languageCode = detectedLang,
                updatedAt = System.currentTimeMillis()
            )
            dao.upsertMemory(superseded.toEntity())
            return MemorySaveResult(superseded, MemorySaveAction.SUPERSEDED, conflict = conflict)
        }

        dao.upsertMemory(normalizedMemory.toEntity())
        return MemorySaveResult(normalizedMemory, MemorySaveAction.INSERTED)
    }

    suspend fun saveMemoryWithDedupe(memory: MemoryRecord): Pair<MemoryRecord, Boolean> {
        val result = saveMemoryWithConflictCheck(memory, allowSupersede = true)
        return result.record to (result.action != MemorySaveAction.INSERTED)
    }

    suspend fun saveMemory(memory: MemoryRecord) {
        saveMemoryWithDedupe(memory)
    }
    suspend fun deleteMemory(id: String) = dao.deleteMemoryById(id)
    suspend fun clearMemories() = dao.clearAllMemories()

    suspend fun saveReminder(reminder: ReminderItem) = dao.upsertReminder(reminder.toEntity())
    suspend fun deleteReminder(id: String) = dao.deleteReminderById(id)

    suspend fun saveTask(task: TaskPlan) = dao.upsertTask(task.toEntity())
    suspend fun clearTasks() = dao.clearTasks()

    suspend fun setPluginEnabled(pluginId: String, enabled: Boolean) =
        dao.upsertPluginConfig(PluginConfigEntity(pluginId, enabled))

    suspend fun recordAudit(actor: String, action: String, status: String, detail: String) {
        val sanitizedDetail = detail.take(240)
        dao.insertAuditLog(
            AuditLogEntry(
                actor = actor,
                action = action,
                status = status,
                detail = sanitizedDetail
            ).toEntity()
        )
    }

    suspend fun clearAuditLogs() = dao.clearAuditLogs()

    suspend fun saveSettings(settings: VoiceSettings) = dao.upsertSettings(settings.toEntity())

    // --- Mappers ---
    private fun ChatMessageEntity.toDomain() = ChatMessage(
        id = id,
        text = text,
        isUser = isUser,
        timestamp = timestamp,
        language = AppLanguage.fromCode(languageCode),
        isError = isError,
        toolType = toolTypeName?.let { name -> ToolType.entries.find { it.name == name } },
        toolDetail = toolDetail,
        agentRole = AgentRole.fromName(agentRoleName),
        attachmentLabel = attachmentLabel,
        sources = if (sourcesDelimited.isBlank()) emptyList() else sourcesDelimited.split(SOURCE_DELIM).filter { it.isNotBlank() },
        taskId = taskId
    )

    private fun ChatMessage.toEntity() = ChatMessageEntity(
        id = id,
        text = text,
        isUser = isUser,
        timestamp = timestamp,
        languageCode = language.code,
        isError = isError,
        toolTypeName = toolType?.name,
        toolDetail = toolDetail,
        agentRoleName = agentRole?.name,
        attachmentLabel = attachmentLabel,
        sourcesDelimited = sources.joinToString(SOURCE_DELIM),
        taskId = taskId
    )

    private fun MemoryEntity.toDomain() = MemoryRecord(
        id = id,
        title = title,
        content = content,
        category = MemoryCategory.fromName(categoryName),
        tags = tags,
        isApproved = isApproved,
        createdAt = createdAt,
        updatedAt = updatedAt,
        confidence = confidence,
        source = source,
        languageCode = languageCode
    )

    private fun MemoryRecord.toEntity() = MemoryEntity(
        id = id,
        title = title,
        content = content,
        categoryName = category.name,
        tags = tags,
        isApproved = isApproved,
        createdAt = createdAt,
        updatedAt = updatedAt,
        confidence = confidence.coerceIn(0f, 1f),
        source = source.ifBlank { "USER" },
        languageCode = languageCode.ifBlank { "en" }
    )

    private fun ReminderEntity.toDomain() = ReminderItem(
        id = id,
        title = title,
        timeDescription = timeDescription,
        createdAt = createdAt,
        isDone = isDone
    )

    private fun ReminderItem.toEntity() = ReminderEntity(
        id = id,
        title = title,
        timeDescription = timeDescription,
        createdAt = createdAt,
        isDone = isDone
    )

    private fun TaskExecutionEntity.toDomain(): TaskPlan {
        val steps = mutableListOf<TaskStep>()
        try {
            val arr = JSONArray(stepsJson)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val deps = mutableListOf<Int>()
                val depsArr = obj.optJSONArray("dependsOn")
                if (depsArr != null) {
                    for (j in 0 until depsArr.length()) {
                        deps.add(depsArr.optInt(j))
                    }
                }
                steps.add(
                    TaskStep(
                        id = obj.optString("id"),
                        index = obj.optInt("index", i),
                        title = obj.optString("title"),
                        agent = AgentRole.fromName(obj.optString("agent")) ?: AgentRole.PERSONAL_ASSISTANT,
                        actionType = obj.optString("actionType"),
                        parameter = obj.optString("parameter"),
                        riskLevel = if (obj.optString("riskLevel") == RiskLevel.REQUIRES_APPROVAL.name) {
                            RiskLevel.REQUIRES_APPROVAL
                        } else RiskLevel.SAFE,
                        status = StepStatus.entries.find { it.name == obj.optString("status") } ?: StepStatus.PENDING,
                        resultSummary = obj.optString("resultSummary").ifBlank { null },
                        attempts = obj.optInt("attempts", 0),
                        dependsOn = deps
                    )
                )
            }
        } catch (_: Exception) {
            // Leave empty if legacy/corrupt JSON
        }
        return TaskPlan(
            id = id,
            goal = goal,
            status = TaskStatus.entries.find { it.name == statusName } ?: TaskStatus.COMPLETED,
            steps = steps,
            createdAt = createdAt,
            completedAt = completedAt,
            finalSummary = finalSummary,
            isOfflineFallback = isOfflineFallback
        )
    }

    private fun TaskPlan.toEntity(): TaskExecutionEntity {
        val arr = JSONArray()
        for (step in steps) {
            val obj = JSONObject().apply {
                put("id", step.id)
                put("index", step.index)
                put("title", step.title)
                put("agent", step.agent.name)
                put("actionType", step.actionType)
                put("parameter", step.parameter)
                put("riskLevel", step.riskLevel.name)
                put("status", step.status.name)
                put("resultSummary", step.resultSummary ?: "")
                put("attempts", step.attempts)
                put("dependsOn", JSONArray(step.dependsOn))
            }
            arr.put(obj)
        }
        return TaskExecutionEntity(
            id = id,
            goal = goal,
            statusName = status.name,
            stepsJson = arr.toString(),
            createdAt = createdAt,
            completedAt = completedAt,
            finalSummary = finalSummary,
            isOfflineFallback = isOfflineFallback
        )
    }

    private fun AuditLogEntity.toDomain() = AuditLogEntry(
        id = id,
        timestamp = timestamp,
        actor = actor,
        action = action,
        status = status,
        detail = detail
    )

    private fun AuditLogEntry.toEntity() = AuditLogEntity(
        id = id,
        timestamp = timestamp,
        actor = actor,
        action = action,
        status = status,
        detail = detail
    )

    private fun UserSettingsEntity.toDomain() = VoiceSettings(
        language = AppLanguage.fromCode(languageCode),
        speechRate = speechRate,
        speechPitch = speechPitch,
        continuousConversation = continuousConversation,
        autoSpeak = autoSpeak,
        themeMode = ThemeMode.fromName(themeModeName),
        personality = VoicePersonality.fromName(personalityName),
        autoLanguageSwitch = autoLanguageSwitch,
        wakePhraseEnabled = wakePhraseEnabled,
        wakePhrase = wakePhrase,
        intelligenceMode = IntelligenceMode.fromName(intelligenceModeName),
        voiceBiometricsConsent = voiceBiometricsConsent,
        enrolledUserName = enrolledUserName
    )

    private fun VoiceSettings.toEntity() = UserSettingsEntity(
        id = 1,
        languageCode = language.code,
        speechRate = speechRate,
        speechPitch = speechPitch,
        continuousConversation = continuousConversation,
        autoSpeak = autoSpeak,
        themeModeName = themeMode.name,
        personalityName = personality.name,
        autoLanguageSwitch = autoLanguageSwitch,
        wakePhraseEnabled = wakePhraseEnabled,
        wakePhrase = wakePhrase,
        intelligenceModeName = intelligenceMode.name,
        voiceBiometricsConsent = voiceBiometricsConsent,
        enrolledUserName = enrolledUserName
    )
}
