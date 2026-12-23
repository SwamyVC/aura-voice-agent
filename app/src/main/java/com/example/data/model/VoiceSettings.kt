package com.example.data.model

import java.util.Locale

enum class AppLanguage(
    val code: String,
    val displayName: String,
    val nativeName: String,
    val locale: Locale,
    val speechCode: String
) {
    ENGLISH("en", "English", "English (US/India)", Locale.US, "en-US"),
    HINDI("hi", "Hindi", "हिन्दी (Hindi)", Locale.forLanguageTag("hi-IN"), "hi-IN"),
    KANNADA("kn", "Kannada", "ಕನ್ನಡ (Kannada)", Locale.forLanguageTag("kn-IN"), "kn-IN");

    companion object {
        fun fromCode(code: String): AppLanguage {
            return entries.find { it.code.equals(code, ignoreCase = true) } ?: ENGLISH
        }

        /**
         * Detects spoken/written language from Unicode script ranges so replies,
         * memory matching, and TTS voice selection match Hindi, Kannada, or English accurately.
         * Returns [fallback] when the text has no clear alphabetic characters (e.g. numbers only).
         */
        fun detectFromText(text: String, fallback: AppLanguage = ENGLISH): AppLanguage {
            var devanagariCount = 0
            var kannadaCount = 0
            var latinCount = 0

            for (ch in text) {
                when (ch.code) {
                    in 0x0900..0x097F -> devanagariCount++
                    in 0x0C80..0x0CFF -> kannadaCount++
                    in 'A'.code..'Z'.code, in 'a'.code..'z'.code -> latinCount++
                }
            }

            val total = devanagariCount + kannadaCount + latinCount
            if (total == 0) return fallback

            return when {
                kannadaCount >= devanagariCount && kannadaCount >= latinCount && kannadaCount >= 2 -> KANNADA
                devanagariCount >= kannadaCount && devanagariCount >= latinCount && devanagariCount >= 2 -> HINDI
                kannadaCount > 0 && latinCount == 0 -> KANNADA
                devanagariCount > 0 && latinCount == 0 -> HINDI
                latinCount > 0 -> ENGLISH
                else -> fallback
            }
        }
    }
}

enum class VoicePersonality(
    val displayName: String,
    val subtitle: String,
    val defaultRate: Float,
    val defaultPitch: Float,
    val toneInstruction: String
) {
    JARVIS_CALM(
        displayName = "JARVIS Calm",
        subtitle = "Measured, composed, crisp",
        defaultRate = 0.98f,
        defaultPitch = 0.92f,
        toneInstruction = "Speak with composed British-inspired precision, calm authority, and dry warmth."
    ),
    AURA_BALANCED(
        displayName = "Aura Balanced",
        subtitle = "Warm, natural, conversational",
        defaultRate = 1.0f,
        defaultPitch = 1.0f,
        toneInstruction = "Be warm, natural, concise, and genuinely helpful."
    ),
    NOVA_ENERGETIC(
        displayName = "Nova Energetic",
        subtitle = "Upbeat, fast-paced, motivating",
        defaultRate = 1.12f,
        defaultPitch = 1.08f,
        toneInstruction = "Be upbeat, concise, encouraging, and quick to the point."
    ),
    SAGE_ANALYTICAL(
        displayName = "Sage Analytical",
        subtitle = "Structured, thorough, precise",
        defaultRate = 0.95f,
        defaultPitch = 0.95f,
        toneInstruction = "Be analytical, structured, accurate, and clearly distinguish verified facts from assumptions."
    );

    companion object {
        fun fromName(name: String?): VoicePersonality {
            return entries.find { it.name == name } ?: AURA_BALANCED
        }
    }
}

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT;

    companion object {
        fun fromName(name: String?): ThemeMode {
            return entries.find { it.name == name } ?: DARK
        }
    }
}

enum class IntelligenceMode(val displayName: String) {
    HYBRID("Hybrid Auto"),
    ONLINE_ONLY("Online Cloud"),
    OFFLINE_FIRST("Offline First");

    companion object {
        fun fromName(name: String?): IntelligenceMode {
            return entries.find { it.name == name } ?: HYBRID
        }
    }
}

data class VoiceSettings(
    val language: AppLanguage = AppLanguage.ENGLISH,
    val speechRate: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val continuousConversation: Boolean = false,
    val autoSpeak: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val personality: VoicePersonality = VoicePersonality.AURA_BALANCED,
    val autoLanguageSwitch: Boolean = false,
    val wakePhraseEnabled: Boolean = false,
    val wakePhrase: String = "hey aura",
    val intelligenceMode: IntelligenceMode = IntelligenceMode.HYBRID,
    val voiceBiometricsConsent: Boolean = false,
    val enrolledUserName: String = ""
)
