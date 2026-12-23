package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AgentRole
import com.example.data.model.AttachmentPayload
import com.example.data.model.ChatMessage
import com.example.data.model.PendingApproval
import com.example.data.model.VoiceSettings
import com.example.data.model.VoiceState
import com.example.ui.components.MessageBubble
import com.example.ui.components.SuggestionChipsRow
import com.example.ui.components.VoiceOrb
import com.example.ui.theme.AmbientEmerald
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.GlowingPurple
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.WarmAmber

@Composable
fun CommandScreen(
    voiceState: VoiceState,
    audioAmp: Float,
    liveTranscript: String,
    activeAgent: AgentRole?,
    messages: List<ChatMessage>,
    settings: VoiceSettings,
    errorMessage: String?,
    pendingApproval: PendingApproval?,
    pendingAttachment: AttachmentPayload?,
    isOnline: Boolean,
    isGeminiConfigured: Boolean,
    isPermissionError: Boolean = false,
    isFallbackRecording: Boolean = false,
    geminiStatusText: String = "",
    isResponding: Boolean = false,
    onOrbClick: () -> Unit,
    onStartListening: () -> Unit,
    onStopSpeaking: () -> Unit,
    onCancelAction: () -> Unit,
    onSubmitText: (String) -> Unit,
    onReplayMessage: (ChatMessage) -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onPickImage: () -> Unit,
    onPickDocument: () -> Unit,
    onClearAttachment: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showTextInput by remember { mutableStateOf(false) }
    var typedQuery by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val lastMessageLength = messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(messages.size, lastMessageLength, liveTranscript, pendingApproval) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
    ) {
        // Hybrid mode / Offline / API Key status strip
        if (!isOnline || !isGeminiConfigured) {
            Surface(
                color = WarmAmber.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, WarmAmber.copy(alpha = 0.4f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = WarmAmber, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (!isOnline) {
                            "Offline Mode: Local memory, reminders & device telemetry active."
                        } else {
                            "Add GEMINI_API_KEY in Secrets for cloud AI; local tools work offline."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = WarmAmber
                    )
                }
            }
        }

        // Error Banner with Retry (accessible 48dp IconButton)
        AnimatedVisibility(
            visible = errorMessage != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = onRetry, modifier = Modifier.testTag("retry_button")) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isPermissionError) "Fix Mic" else "Retry",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismissError) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss error", tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Human Approval Checkpoint Card
        AnimatedVisibility(
            visible = pendingApproval != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            pendingApproval?.let { approval ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = WarmAmber.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, WarmAmber.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag("approval_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = WarmAmber, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Approval Required • ${approval.agent.displayName}",
                                style = MaterialTheme.typography.titleSmall,
                                color = WarmAmber,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = approval.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onApprove,
                                colors = ButtonDefaults.buttonColors(containerColor = AmbientEmerald, contentColor = Color.Black),
                                modifier = Modifier.weight(1f).testTag("approve_action_button")
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Approve", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onDeny,
                                border = BorderStroke(1.dp, CrimsonRed),
                                modifier = Modifier.weight(1f).testTag("deny_action_button")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = null, tint = CrimsonRed, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Deny", color = CrimsonRed)
                            }
                        }
                    }
                }
            }
        }

        // Scrollable Conversation Feed
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                MessageBubble(message = msg, onReplayAudio = onReplayMessage)
            }

            if ((voiceState == VoiceState.LISTENING || voiceState == VoiceState.TRANSCRIBING) && liveTranscript.isNotBlank()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Mic, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(liveTranscript, style = MaterialTheme.typography.bodyMedium, color = NeonCyan, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            if (voiceState == VoiceState.TRANSCRIBING || voiceState == VoiceState.PLANNING || (voiceState == VoiceState.PROCESSING && !isResponding)) {
                item {
                    val (label, tint) = when (voiceState) {
                        VoiceState.TRANSCRIBING -> (
                            if (geminiStatusText.startsWith("Retrying")) geminiStatusText else "Processing speech transcript..."
                            ) to NeonCyan
                        VoiceState.PLANNING -> (
                            if (geminiStatusText.startsWith("Retrying")) geminiStatusText else "Processing..."
                            ) to GlowingPurple
                        else -> (
                            if (geminiStatusText.startsWith("Retrying")) geminiStatusText
                            else "${activeAgent?.displayName ?: "Aura"} processing..."
                            ) to GlowingPurple
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = tint, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
                    }
                }
            }
        }

        // Quick Workflow Suggestions
        SuggestionChipsRow(language = settings.language, onSelectSuggestion = onSubmitText)

        // Pending Multimodal Attachment Pill
        AnimatedVisibility(visible = pendingAttachment != null) {
            pendingAttachment?.let { att ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (att.isImage) Icons.Default.Image else Icons.Default.AttachFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${att.name} (${att.sizeBytes / 1024} KB)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        IconButton(onClick = onClearAttachment) {
                            Icon(Icons.Default.Close, contentDescription = "Remove attachment", tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Text Backup Bar
        AnimatedVisibility(
            visible = showTextInput || pendingAttachment != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val canSubmitText = (typedQuery.isNotBlank() || pendingAttachment != null) &&
                    voiceState != VoiceState.TRANSCRIBING &&
                    voiceState != VoiceState.PLANNING &&
                    voiceState != VoiceState.PROCESSING
                val submitCurrentText: () -> Unit = {
                    if (canSubmitText) {
                        onSubmitText(typedQuery)
                        typedQuery = ""
                    }
                }
                OutlinedTextField(
                    value = typedQuery,
                    onValueChange = { typedQuery = it },
                    placeholder = {
                        Text(
                            if (pendingAttachment != null) "Ask about ${pendingAttachment.name}..."
                            else "Type command or question..."
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitCurrentText() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    ),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f).testTag("text_query_input")
                )
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(
                    onClick = submitCurrentText,
                    enabled = canSubmitText,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (canSubmitText) Brush.linearGradient(listOf(NeonCyan, ElectricBlue))
                            else Brush.linearGradient(listOf(Color(0xFF475569), Color(0xFF334155)))
                        )
                        .testTag("send_text_query_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Query", tint = if (canSubmitText) Color(0xFF002530) else Color(0xFFCBD5E1))
                }
            }
        }

        // Tactical HUD Voice Console
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val statusLabel = when (voiceState) {
                    VoiceState.IDLE -> "${settings.personality.displayName} • Tap orb to speak"
                    VoiceState.REQUESTING_PERMISSION -> "Requesting microphone access..."
                    VoiceState.LISTENING -> if (isFallbackRecording) "Recording audio • Tap orb to send" else "Listening • Speak naturally"
                    VoiceState.TRANSCRIBING -> "Processing speech..."
                    VoiceState.PLANNING -> "Processing..."
                    VoiceState.PROCESSING -> if (isResponding) "Responding..." else "${activeAgent?.shortName ?: "Aura"} processing..."
                    VoiceState.AWAITING_APPROVAL -> "Awaiting your approval above"
                    VoiceState.SPEAKING -> if (isResponding) "Responding & speaking..." else "Speaking • Tap to interrupt"
                    VoiceState.ERROR -> if (isPermissionError) "Tap orb to allow microphone" else "Tap orb to retry"
                }
                val statusColor = when (voiceState) {
                    VoiceState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
                    VoiceState.LISTENING -> NeonCyan
                    VoiceState.TRANSCRIBING -> ElectricBlue
                    VoiceState.PLANNING, VoiceState.PROCESSING -> GlowingPurple
                    VoiceState.AWAITING_APPROVAL, VoiceState.REQUESTING_PERMISSION -> WarmAmber
                    VoiceState.SPEAKING -> AmbientEmerald
                    VoiceState.ERROR -> CrimsonRed
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor
                )

                // Live RMS Audio Waveform Strip (active only during listening or speaking)
                AnimatedVisibility(visible = voiceState == VoiceState.LISTENING || voiceState == VoiceState.SPEAKING) {
                    AudioWaveformStrip(
                        amplitude = if (voiceState == VoiceState.LISTENING) audioAmp else 0.42f,
                        color = statusColor,
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(22.dp)
                            .padding(top = 4.dp)
                            .testTag("live_audio_waveform")
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Keyboard toggle
                    IconButton(
                        onClick = { showTextInput = !showTextInput },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .testTag("toggle_keyboard_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Keyboard,
                            contentDescription = "Toggle text input",
                            tint = if (showTextInput) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Photo Picker (Vision Q&A / OCR)
                    IconButton(
                        onClick = onPickImage,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .testTag("attach_image_button")
                    ) {
                        Icon(Icons.Default.Image, contentDescription = "Attach image for vision analysis", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    // Signature Reactive Voice Orb
                    VoiceOrb(
                        state = voiceState,
                        amplitude = audioAmp,
                        onClick = onOrbClick,
                        orbSizeDp = 128f
                    )

                    // Document Picker (SAF)
                    IconButton(
                        onClick = onPickDocument,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .testTag("attach_document_button")
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Attach document for analysis", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    // Stop / Cancel / Direct Mic
                    when {
                        voiceState == VoiceState.SPEAKING -> {
                            IconButton(
                                onClick = onStopSpeaking,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(CrimsonRed.copy(alpha = 0.2f))
                                    .testTag("stop_speaking_button")
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "Stop speaking", tint = CrimsonRed)
                            }
                        }
                        voiceState == VoiceState.LISTENING || voiceState == VoiceState.TRANSCRIBING ||
                            voiceState == VoiceState.PLANNING || voiceState == VoiceState.PROCESSING -> {
                            IconButton(
                                onClick = onCancelAction,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .testTag("cancel_action_button")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        else -> {
                            IconButton(
                                onClick = onStartListening,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .testTag("direct_mic_button")
                            ) {
                                Icon(Icons.Default.Mic, contentDescription = "Start listening", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }

                if (settings.continuousConversation || settings.wakePhraseEnabled) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Box(modifier = Modifier.padding(bottom = 2.dp)) {
                        Text(
                            text = buildString {
                                if (settings.continuousConversation) append("• Continuous Mode ")
                                if (settings.wakePhraseEnabled) append("• Wake: '${settings.wakePhrase}'")
                            }.trim(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioWaveformStrip(
    amplitude: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    val barCount = 19
    val clamped = amplitude.coerceIn(0.05f, 1f)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val mid = barCount / 2
        for (i in 0 until barCount) {
            val distance = kotlin.math.abs(i - mid).toFloat() / mid.toFloat()
            val envelope = (1f - distance * 0.75f).coerceIn(0.2f, 1f)
            val heightFraction = (0.18f + clamped * 0.82f * envelope).coerceIn(0.18f, 1f)
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((4f + 16f * heightFraction).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color.copy(alpha = 0.45f + 0.55f * envelope))
            )
        }
    }
}
