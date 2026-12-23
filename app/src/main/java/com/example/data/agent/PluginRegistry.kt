package com.example.data.agent

import com.example.data.model.AgentRole
import com.example.data.model.PluginInfo
import com.example.data.model.RiskLevel

object PluginRegistry {
    val defaultPlugins: List<PluginInfo> = listOf(
        PluginInfo(
            id = "weather_open_meteo",
            name = "Live Weather (Open-Meteo)",
            description = "Fetches real-time temperature, humidity, wind, and conditions for any city worldwide.",
            agent = AgentRole.RESEARCH,
            riskLevel = RiskLevel.SAFE,
            version = "1.2.0",
            requiresNetwork = true
        ),
        PluginInfo(
            id = "web_research_wiki",
            name = "Web Research & Citations",
            description = "Searches public Wikipedia OpenSearch & Summary APIs and attaches HTTPS source citations.",
            agent = AgentRole.RESEARCH,
            riskLevel = RiskLevel.SAFE,
            version = "1.0.0",
            requiresNetwork = true
        ),
        PluginInfo(
            id = "system_monitor_local",
            name = "Device System Telemetry",
            description = "Reads real on-device RAM, storage, battery, CPU cores, and network connectivity.",
            agent = AgentRole.SYSTEM_MONITORING,
            riskLevel = RiskLevel.SAFE,
            version = "1.1.0",
            requiresNetwork = false
        ),
        PluginInfo(
            id = "memory_room_db",
            name = "Long-Term Memory Store",
            description = "Stores and retrieves user-approved facts, preferences, and project context locally via Room.",
            agent = AgentRole.MEMORY,
            riskLevel = RiskLevel.SAFE,
            version = "1.0.0",
            requiresNetwork = false
        ),
        PluginInfo(
            id = "reminders_local",
            name = "Reminders & Briefing",
            description = "Creates, lists, completes, and prioritizes persistent local reminders and daily briefings.",
            agent = AgentRole.PERSONAL_ASSISTANT,
            riskLevel = RiskLevel.SAFE,
            version = "1.2.0",
            requiresNetwork = false
        ),
        PluginInfo(
            id = "multimodal_vision_doc",
            name = "Vision & Document Analyzer",
            description = "Analyzes attached photos (Photo Picker) and documents (SAF) via Gemini multimodal API.",
            agent = AgentRole.DOCUMENT,
            riskLevel = RiskLevel.SAFE,
            version = "1.0.0",
            requiresNetwork = true
        ),
        PluginInfo(
            id = "android_app_launcher",
            name = "App Launcher & Browser",
            description = "Launches installed Android apps or opens validated HTTPS URLs with explicit user approval.",
            agent = AgentRole.COMPUTER_AUTOMATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            version = "1.0.0",
            requiresNetwork = false
        ),
        PluginInfo(
            id = "comms_email_drafter",
            name = "Email & Message Drafter",
            description = "Drafts emails and opens your mail client only after explicit approval.",
            agent = AgentRole.COMMUNICATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            version = "1.0.0",
            requiresNetwork = false
        ),
        PluginInfo(
            id = "clipboard_utility",
            name = "Clipboard Manager",
            description = "Safely copies generated answers, drafts, or code snippets to the device clipboard.",
            agent = AgentRole.COMPUTER_AUTOMATION,
            riskLevel = RiskLevel.SAFE,
            version = "1.0.0",
            requiresNetwork = false
        ),
        PluginInfo(
            id = "browser_search_google",
            name = "Google Web Search Intent",
            description = "Launches URL-encoded HTTPS Google searches in your browser after approval.",
            agent = AgentRole.BROWSER_AUTOMATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            version = "1.0.0",
            requiresNetwork = true
        ),
        PluginInfo(
            id = "android_share_text",
            name = "Cross-App Share Sheet",
            description = "Shares notes, summaries, or drafts to another Android app via system chooser.",
            agent = AgentRole.COMPUTER_AUTOMATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            version = "1.0.0",
            requiresNetwork = false
        ),
        PluginInfo(
            id = "productivity_calendar",
            name = "Calendar Event Composer",
            description = "Drafts events directly in your device calendar app (zero calendar permission).",
            agent = AgentRole.PRODUCTIVITY,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            version = "1.0.0",
            requiresNetwork = false
        ),
        PluginInfo(
            id = "smart_home_bridge",
            name = "Smart Home Bridge (Optional)",
            description = "Disabled until a local Home Assistant URL and token are configured. No simulated actions.",
            agent = AgentRole.COMPUTER_AUTOMATION,
            riskLevel = RiskLevel.REQUIRES_APPROVAL,
            version = "0.1.0",
            requiresNetwork = true,
            isEnabled = false
        )
    )

    fun resolvePlugins(overrides: Map<String, Boolean>): List<PluginInfo> {
        return defaultPlugins.map { plugin ->
            plugin.copy(isEnabled = overrides[plugin.id] ?: plugin.isEnabled)
        }
    }

    fun isPluginEnabled(pluginId: String, overrides: Map<String, Boolean>): Boolean {
        return overrides[pluginId] ?: defaultPlugins.firstOrNull { it.id == pluginId }?.isEnabled ?: false
    }
}
