package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.AppLanguage
import com.example.data.model.IntelligenceMode
import com.example.data.model.ThemeMode
import com.example.data.model.VoicePersonality
import com.example.data.model.VoiceSettings
import com.example.ui.theme.NeonCyan

@Composable
fun SettingsDialog(
    settings: VoiceSettings,
    onDismiss: () -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onPersonalityChange: (VoicePersonality) -> Unit,
    onRateChange: (Float) -> Unit,
    onPitchChange: (Float) -> Unit,
    onToggleContinuous: () -> Unit,
    onToggleAutoSpeak: () -> Unit,
    onToggleAutoLanguage: () -> Unit,
    onToggleWakePhrase: () -> Unit,
    onIntelligenceModeChange: (IntelligenceMode) -> Unit,
    onThemeChange: (ThemeMode) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Voice & Core Settings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp)
            ) {
                // Voice Personality
                SectionHeader(Icons.Default.RecordVoiceOver, "Voice Personality")
                VoicePersonality.entries.forEach { persona ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = settings.personality == persona,
                            onClick = { onPersonalityChange(persona) },
                            modifier = Modifier.testTag("radio_persona_${persona.name.lowercase()}")
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Column {
                            Text(persona.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(persona.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                // Intelligence Mode (Hybrid / Online / Offline)
                SectionHeader(Icons.Default.Psychology, "Intelligence Mode")
                IntelligenceMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = settings.intelligenceMode == mode,
                            onClick = { onIntelligenceModeChange(mode) },
                            modifier = Modifier.testTag("radio_intel_${mode.name.lowercase()}")
                        )
                        Text(mode.displayName, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                // Language Selection
                SectionHeader(Icons.Default.Language, "Spoken Language")
                AppLanguage.entries.forEach { lang ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = settings.language == lang,
                            onClick = { onLanguageChange(lang) },
                            modifier = Modifier.testTag("radio_language_${lang.code}")
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Column {
                            Text(lang.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(lang.nativeName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                ToggleRow(
                    title = "Auto Language Detection",
                    subtitle = "Respond in the detected language automatically",
                    checked = settings.autoLanguageSwitch,
                    onToggle = onToggleAutoLanguage,
                    tag = "auto_language_switch"
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                // Speech Speed & Pitch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader(Icons.Default.Speed, "Speech Rate")
                    Text("%.2fx".format(settings.speechRate), style = MaterialTheme.typography.labelMedium, color = NeonCyan)
                }
                Slider(
                    value = settings.speechRate,
                    onValueChange = onRateChange,
                    valueRange = 0.5f..1.8f,
                    steps = 12,
                    modifier = Modifier.fillMaxWidth().testTag("speech_rate_slider")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Voice Pitch", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("%.2fx".format(settings.speechPitch), style = MaterialTheme.typography.labelMedium, color = NeonCyan)
                }
                Slider(
                    value = settings.speechPitch,
                    onValueChange = onPitchChange,
                    valueRange = 0.6f..1.4f,
                    steps = 8,
                    modifier = Modifier.fillMaxWidth().testTag("speech_pitch_slider")
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                ToggleRow(
                    title = "Continuous Conversation",
                    subtitle = "Automatically listen again after Aura speaks",
                    checked = settings.continuousConversation,
                    onToggle = onToggleContinuous,
                    tag = "continuous_conversation_switch"
                )
                ToggleRow(
                    title = "Wake Phrase Filter ('${settings.wakePhrase}')",
                    subtitle = "Ignore ambient speech unless wake phrase is heard",
                    checked = settings.wakePhraseEnabled,
                    onToggle = onToggleWakePhrase,
                    tag = "wake_phrase_switch"
                )
                ToggleRow(
                    title = "Auto-Speak Answers",
                    subtitle = "Vocalize replies automatically via Text-To-Speech",
                    checked = settings.autoSpeak,
                    onToggle = onToggleAutoSpeak,
                    tag = "auto_speak_switch"
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Text("Appearance Theme", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ThemeMode.entries.forEach { mode ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = settings.themeMode == mode,
                                onClick = { onThemeChange(mode) },
                                modifier = Modifier.testTag("radio_theme_${mode.name.lowercase()}")
                            )
                            Text(
                                text = mode.name.lowercase().replaceFirstChar { it.uppercase() },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Privacy: Microphone runs only when active. Audio recordings are not permanently stored. Memories and settings stay locally in Room.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 15.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("close_settings_button")) {
                Text("Done")
            }
        },
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
private fun SectionHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = { onToggle() }, modifier = Modifier.testTag(tag))
    }
}
