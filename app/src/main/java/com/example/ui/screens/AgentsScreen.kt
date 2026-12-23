package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RemoveRedEye
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AgentRole
import com.example.data.model.DefaultWorkflows
import com.example.data.model.RiskLevel
import com.example.data.model.StepStatus
import com.example.data.model.TaskPlan
import com.example.data.model.TaskStatus
import com.example.ui.theme.AmbientEmerald
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.GlowingPurple
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.WarmAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AgentsScreen(
    activeAgent: AgentRole?,
    activeTaskPlan: TaskPlan?,
    taskHistory: List<TaskPlan>,
    onRunPrompt: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 820.dp),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Active Multi-Step Task Plan Card
        item {
            Text(
                text = "ACTIVE ORCHESTRATION",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (activeTaskPlan == null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Orchestrator Standing By", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "Ask a multi-step command or launch a workflow below to inspect step-by-step agent execution.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                TaskPlanCard(plan = activeTaskPlan)
            }
        }

        // Autonomous Workflows
        item {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "AUTONOMOUS WORKFLOWS",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        items(DefaultWorkflows, key = { it.id }) { wf ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onRunPrompt(wf.prompt) }
                    .testTag("workflow_${wf.id}")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(agentIcon(wf.primaryAgent), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(wf.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(wf.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Default.PlayArrow, contentDescription = "Run ${wf.title}", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // 9 Specialized Agents Roster
        item {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "SPECIALIZED AGENTS (${AgentRole.entries.size})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        items(AgentRole.entries.chunked(2)) { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEach { role ->
                    val isSelected = role == activeAgent
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) NeonCyan else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onRunPrompt(role.samplePrompt) }
                            .testTag("agent_card_${role.name.lowercase()}")
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(agentIcon(role), contentDescription = null, tint = if (isSelected) NeonCyan else MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) AmbientEmerald else MaterialTheme.colorScheme.outline)
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(role.shortName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(role.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }

        // Persisted Task History
        item {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "EXECUTION HISTORY (${taskHistory.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                if (taskHistory.isNotEmpty()) {
                    IconButton(onClick = onClearHistory) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear task history", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (taskHistory.isEmpty()) {
            item {
                Text(
                    "Completed task plans are logged here automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        } else {
            items(taskHistory.take(12), key = { it.id }) { plan ->
                TaskPlanCard(plan = plan)
            }
        }
    }
}

@Composable
private fun TaskPlanCard(plan: TaskPlan) {
    val statusColor = when (plan.status) {
        TaskStatus.COMPLETED -> AmbientEmerald
        TaskStatus.RUNNING, TaskStatus.PLANNING -> GlowingPurple
        TaskStatus.AWAITING_APPROVAL -> WarmAmber
        TaskStatus.FAILED -> CrimsonRed
        TaskStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val timeText = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(plan.createdAt))

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = plan.goal,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = plan.status.name.replace("_", " "),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(
                text = if (plan.isOfflineFallback) "$timeText • Local/Offline" else "$timeText • Hybrid Cloud",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            plan.steps.forEach { step ->
                val stepColor = when (step.status) {
                    StepStatus.COMPLETED -> AmbientEmerald
                    StepStatus.RUNNING -> NeonCyan
                    StepStatus.AWAITING_APPROVAL -> WarmAmber
                    StepStatus.FAILED -> CrimsonRed
                    StepStatus.SKIPPED, StepStatus.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val stepIcon = when (step.status) {
                    StepStatus.COMPLETED -> Icons.Default.CheckCircle
                    StepStatus.AWAITING_APPROVAL -> Icons.Default.Security
                    StepStatus.FAILED -> Icons.Default.Error
                    StepStatus.RUNNING -> Icons.Default.HourglassTop
                    else -> Icons.Default.Schedule
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(stepIcon, contentDescription = null, tint = stepColor, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${step.index + 1}. ${step.title}${if (step.riskLevel == RiskLevel.REQUIRES_APPROVAL) " [Approval]" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${step.agent.shortName} • ${step.actionType}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

private fun agentIcon(role: AgentRole): ImageVector {
    return when (role) {
        AgentRole.PERSONAL_ASSISTANT -> Icons.Default.Person
        AgentRole.RESEARCH -> Icons.Default.Public
        AgentRole.CODING -> Icons.Default.Code
        AgentRole.COMPUTER_AUTOMATION -> Icons.Default.Bolt
        AgentRole.DOCUMENT -> Icons.Default.Description
        AgentRole.COMMUNICATION -> Icons.Default.Email
        AgentRole.DATA_ANALYSIS -> Icons.Default.Analytics
        AgentRole.SYSTEM_MONITORING -> Icons.Default.Memory
        AgentRole.MEMORY -> Icons.Default.Psychology
        AgentRole.BROWSER_AUTOMATION -> Icons.Default.TravelExplore
        AgentRole.VISION_INTELLIGENCE -> Icons.Default.RemoveRedEye
        AgentRole.PRODUCTIVITY -> Icons.Default.Event
    }
}
