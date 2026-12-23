package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.AccuracyTelemetry
import com.example.data.model.VoiceDiagnostics
import com.example.ui.theme.AmbientEmerald
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.NeonCyan

@Composable
fun DiagnosticsDialog(
    diagnostics: VoiceDiagnostics,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val accuracy = diagnostics.accuracy

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.BugReport,
                        contentDescription = null,
                        tint = NeonCyan
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Diagnostics & Accuracy",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                IconButton(
                    onClick = {
                        val fullLog = buildDiagnosticsExport(diagnostics)
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Aura Diagnostics", fullLog))
                        Toast.makeText(context, "Diagnostics copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.testTag("copy_diagnostics_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy diagnostics report",
                        tint = NeonCyan
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // Clear Live vs Synthetic Source Badge
                Surface(
                    color = AmbientEmerald.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Analytics,
                            contentDescription = null,
                            tint = AmbientEmerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "LIVE DEVICE TELEMETRY (excludes simulated unit tests)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = AmbientEmerald
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Measured Accuracy Summary Card
                AccuracySummaryCard(accuracy = accuracy)

                Spacer(modifier = Modifier.height(12.dp))

                // Per-language live breakdown
                if (accuracy.perLanguage.isNotEmpty()) {
                    Text(
                        text = "Language-Wise Live Performance",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeonCyan
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            accuracy.perLanguage.values.forEachIndexed { idx, stats ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 6.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant
                                    )
                                }
                                Text(
                                    text = "${stats.displayName} (${stats.languageCode})",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                DiagnosticStatusRow(
                                    label = "Speech Success",
                                    value = stats.speechSuccessRatePercent?.let { "$it% (${stats.voiceSuccesses}/${stats.voiceAttempts})" } ?: "No voice yet",
                                    isSuccess = (stats.speechSuccessRatePercent ?: 100) >= 70
                                )
                                DiagnosticStatusRow(
                                    label = "API Success",
                                    value = stats.apiSuccessRatePercent?.let { "$it% (${stats.apiSuccesses}/${stats.apiCalls})" } ?: "No API calls",
                                    isSuccess = (stats.apiSuccessRatePercent ?: 100) >= 70
                                )
                                stats.avgTtftMs?.let { ttft ->
                                    DiagnosticStatusRow(
                                        label = "Avg TTFT / Total",
                                        value = "${ttft}ms / ${stats.avgTotalMs ?: 0}ms",
                                        isSuccess = ttft < 2500L
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // Current Pipeline Status Card
                Text(
                    text = "Current Pipeline Status",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NeonCyan
                )
                Spacer(modifier = Modifier.height(6.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        DiagnosticStatusRow(
                            label = "Microphone Permission",
                            value = if (diagnostics.hasMicPermission) "Granted" else "Denied",
                            isSuccess = diagnostics.hasMicPermission
                        )
                        DiagnosticStatusRow(
                            label = "Microphone Hardware",
                            value = if (diagnostics.isMicAvailable) "Available" else "Unavailable",
                            isSuccess = diagnostics.isMicAvailable
                        )
                        DiagnosticStatusRow(
                            label = "Selected Language",
                            value = diagnostics.selectedLanguage,
                            isSuccess = true
                        )
                        DiagnosticStatusRow(
                            label = "Recording Status",
                            value = diagnostics.recordingStatus,
                            isSuccess = !diagnostics.recordingStatus.contains("Fail", true) && !diagnostics.recordingStatus.contains("Error", true)
                        )
                        DiagnosticStatusRow(
                            label = "SpeechRecognizer Service",
                            value = if (diagnostics.isSpeechRecognizerAvailable) "Available" else "Fallback Active",
                            isSuccess = diagnostics.isSpeechRecognizerAvailable
                        )
                        DiagnosticStatusRow(
                            label = "Callback Status",
                            value = diagnostics.callbackStatus,
                            isSuccess = !diagnostics.callbackStatus.contains("Error", true)
                        )
                        DiagnosticStatusRow(
                            label = "Last Engine Resolved",
                            value = diagnostics.lastEngineUsed,
                            isSuccess = diagnostics.lastEngineUsed != "None"
                        )
                        DiagnosticStatusRow(
                            label = "Gemini Request",
                            value = diagnostics.geminiRequestStatus,
                            isSuccess = !diagnostics.geminiRequestStatus.contains("Fail", true) && !diagnostics.geminiRequestStatus.contains("Blocked", true)
                        )
                        DiagnosticStatusRow(
                            label = "Gemini Response",
                            value = diagnostics.geminiResponseStatus,
                            isSuccess = diagnostics.geminiResponseStatus != "Error" && diagnostics.geminiResponseStatus != "Empty"
                        )
                        DiagnosticStatusRow(
                            label = "API Error Category",
                            value = diagnostics.apiErrorCategory,
                            isSuccess = diagnostics.apiErrorCategory == "NONE"
                        )
                        diagnostics.lastHttpStatus?.let { code ->
                            DiagnosticStatusRow(
                                label = "Last HTTP Status",
                                value = "HTTP $code",
                                isSuccess = code in 200..299
                            )
                        }
                        if (diagnostics.speechRecognitionMs > 0) {
                            DiagnosticStatusRow(
                                label = "Speech Rec Time",
                                value = "${diagnostics.speechRecognitionMs} ms",
                                isSuccess = true
                            )
                        }
                        if (diagnostics.geminiRequestSendMs > 0) {
                            DiagnosticStatusRow(
                                label = "Gemini Send Time",
                                value = "${diagnostics.geminiRequestSendMs} ms",
                                isSuccess = true
                            )
                        }
                        if (diagnostics.geminiFirstTokenMs > 0) {
                            DiagnosticStatusRow(
                                label = "First Token (TTFT)",
                                value = "${diagnostics.geminiFirstTokenMs} ms",
                                isSuccess = true
                            )
                        }
                        if (diagnostics.geminiTotalResponseMs > 0) {
                            DiagnosticStatusRow(
                                label = "Total Response Time",
                                value = "${diagnostics.geminiTotalResponseMs} ms",
                                isSuccess = true
                            )
                        }
                        if (diagnostics.lastFailureReason.isNotBlank()) {
                            DiagnosticStatusRow(
                                label = "Failure Reason",
                                value = diagnostics.lastFailureReason.take(36),
                                isSuccess = false
                            )
                        }
                        DiagnosticStatusRow(
                            label = "TTS Status",
                            value = diagnostics.ttsStatus,
                            isSuccess = diagnostics.ttsStatus != "Error" && diagnostics.ttsStatus != "Unavailable"
                        )
                        if (diagnostics.lastRecordingDurationMs > 0) {
                            DiagnosticStatusRow(
                                label = "Last Audio Buffer",
                                value = "${diagnostics.lastRecordingDurationMs}ms (${diagnostics.lastAudioSizeBytes} B WAV)",
                                isSuccess = diagnostics.lastAudioSizeBytes > 1024
                            )
                        }
                        if (diagnostics.lastRecognizedTranscript.isNotBlank()) {
                            DiagnosticStatusRow(
                                label = "Transcript Length",
                                value = "${diagnostics.lastRecognizedTranscript.length} chars",
                                isSuccess = true
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Live Execution Event Log:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NeonCyan
                )
                Spacer(modifier = Modifier.height(6.dp))

                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF090D16)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp)
                    ) {
                        if (diagnostics.recentLogs.isEmpty()) {
                            item {
                                Text(
                                    text = "No events logged yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.Gray
                                )
                            }
                        } else {
                            items(diagnostics.recentLogs) { logLine ->
                                Text(
                                    text = logLine,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp
                                    ),
                                    color = when {
                                        logLine.contains("error", ignoreCase = true) || logLine.contains("failed", ignoreCase = true) -> CrimsonRed
                                        logLine.contains("success", ignoreCase = true) || logLine.contains("reply", ignoreCase = true) -> AmbientEmerald
                                        else -> NeonCyan
                                    },
                                    modifier = Modifier.padding(vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("close_diagnostics_button")
            ) {
                Text("Close")
            }
        },
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
private fun AccuracySummaryCard(accuracy: AccuracyTelemetry) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("accuracy_dashboard_card")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            if (!accuracy.hasLiveMeasurements) {
                Text(
                    text = "No live session measurements yet. Speak or send a typed prompt to collect real-device metrics.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                DiagnosticStatusRow(
                    label = "Speech Success Rate",
                    value = accuracy.speechSuccessRatePercent?.let { "$it% (${accuracy.voiceSuccesses}/${accuracy.voiceAttempts})" } ?: "—",
                    isSuccess = (accuracy.speechSuccessRatePercent ?: 100) >= 75
                )
                DiagnosticStatusRow(
                    label = "Transcript Correction Rate",
                    value = accuracy.transcriptCorrectionRatePercent?.let { "$it% (${accuracy.transcriptCorrections} fixed)" } ?: "—",
                    isSuccess = true
                )
                DiagnosticStatusRow(
                    label = "Intent Routing Split",
                    value = "Local ${accuracy.intentLocalCount} • Cloud ${accuracy.intentCloudCount} • Clarify ${accuracy.intentClarifyCount}",
                    isSuccess = true
                )
                DiagnosticStatusRow(
                    label = "Input Mode Split",
                    value = "Spoken ${accuracy.spokenRequests} • Typed ${accuracy.typedRequests}",
                    isSuccess = true
                )
                DiagnosticStatusRow(
                    label = "Avg Gemini TTFT",
                    value = accuracy.avgTtftMs?.let { "${it} ms (${accuracy.ttftSamples} calls)" } ?: "—",
                    isSuccess = (accuracy.avgTtftMs ?: 0L) < 2500L
                )
                DiagnosticStatusRow(
                    label = "Avg Total Response",
                    value = accuracy.avgTotalMs?.let { "${it} ms (${accuracy.responseSamples} calls)" } ?: "—",
                    isSuccess = (accuracy.avgTotalMs ?: 0L) < 5000L
                )
                DiagnosticStatusRow(
                    label = "API Success / Failure",
                    value = accuracy.apiSuccessRatePercent?.let {
                        "$it% OK / ${accuracy.apiFailureRatePercent ?: 0}% fail (${accuracy.apiCalls})"
                    } ?: "—",
                    isSuccess = (accuracy.apiSuccessRatePercent ?: 100) >= 80
                )
            }
        }
    }
}

private fun buildDiagnosticsExport(diagnostics: VoiceDiagnostics): String {
    val accuracy = diagnostics.accuracy
    return buildString {
        appendLine("--- Aura Voice AI Diagnostics (LIVE DEVICE SESSION) ---")
        appendLine("Note: Live device telemetry only; synthetic unit tests are excluded.")
        appendLine("Mic Permission: ${diagnostics.hasMicPermission}")
        appendLine("Mic Available: ${diagnostics.isMicAvailable}")
        appendLine("Selected Language: ${diagnostics.selectedLanguage}")
        appendLine("Recording Status: ${diagnostics.recordingStatus}")
        appendLine("SpeechRecognizer Available: ${diagnostics.isSpeechRecognizerAvailable}")
        appendLine("Last Engine Used: ${diagnostics.lastEngineUsed}")
        appendLine("Speech Success: ${accuracy.voiceSuccesses}/${accuracy.voiceAttempts} (${accuracy.speechSuccessRatePercent?.let { "$it%" } ?: "N/A"})")
        appendLine("Transcript Corrections: ${accuracy.transcriptCorrections} (${accuracy.transcriptCorrectionRatePercent?.let { "$it%" } ?: "N/A"})")
        appendLine("Input Split: spoken=${accuracy.spokenRequests}, typed=${accuracy.typedRequests}")
        appendLine("Intent Split: local=${accuracy.intentLocalCount}, cloud=${accuracy.intentCloudCount}, clarify=${accuracy.intentClarifyCount}")
        appendLine("API Success/Failure: ${accuracy.apiSuccesses}/${accuracy.apiFailures} of ${accuracy.apiCalls} (${accuracy.apiSuccessRatePercent?.let { "$it%" } ?: "N/A"})")
        appendLine("Avg Gemini TTFT / Total: ${accuracy.avgTtftMs ?: "N/A"}ms / ${accuracy.avgTotalMs ?: "N/A"}ms")
        if (accuracy.perLanguage.isNotEmpty()) {
            appendLine("Language Breakdown:")
            accuracy.perLanguage.values.forEach { s ->
                appendLine("  - ${s.displayName}: voice=${s.voiceSuccesses}/${s.voiceAttempts}, api=${s.apiSuccesses}/${s.apiCalls}, avgTtft=${s.avgTtftMs ?: "N/A"}ms, avgTotal=${s.avgTotalMs ?: "N/A"}ms")
            }
        }
        appendLine("Last Recording: ${diagnostics.lastRecordingDurationMs}ms, ${diagnostics.lastAudioSizeBytes} bytes, peak: ${diagnostics.lastPeakAmplitude}")
        appendLine("Speech Recognition Time: ${diagnostics.speechRecognitionMs}ms")
        appendLine("Transcript Length: ${diagnostics.lastRecognizedTranscript.length} chars")
        appendLine("Gemini Request: ${diagnostics.geminiRequestStatus}")
        appendLine("Gemini Response: ${diagnostics.geminiResponseStatus}")
        appendLine("Gemini Send / TTFT / Total: ${diagnostics.geminiRequestSendMs}ms / ${diagnostics.geminiFirstTokenMs}ms / ${diagnostics.geminiTotalResponseMs}ms")
        appendLine("Last HTTP Status: ${diagnostics.lastHttpStatus ?: "N/A"}")
        appendLine("API Error Category: ${diagnostics.apiErrorCategory}")
        if (diagnostics.lastFailureReason.isNotBlank()) {
            appendLine("Failure Reason: ${diagnostics.lastFailureReason}")
        }
        appendLine("TTS Status: ${diagnostics.ttsStatus}")
        appendLine("Recent Logs:")
        diagnostics.recentLogs.forEach { appendLine(it) }
    }
}

@Composable
fun DiagnosticStatusRow(label: String, value: String, isSuccess: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (isSuccess) AmbientEmerald else CrimsonRed)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
