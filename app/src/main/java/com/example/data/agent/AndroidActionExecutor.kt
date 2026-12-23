package com.example.data.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.provider.Settings
import java.net.URLEncoder

class AndroidActionExecutor(private val context: Context) {

    companion object {
        fun pickBestAppMatch(appQuery: String, labels: List<String>): Int? {
            val needle = appQuery.trim().lowercase()
            if (needle.length < 2) return null
            val scored = labels.mapIndexedNotNull { idx, rawLabel ->
                val label = rawLabel.trim().lowercase()
                val score = when {
                    label == needle -> 100
                    label.startsWith("$needle ") || label.startsWith(needle) -> 80
                    label.split(Regex("\\s+")).any { it == needle } -> 70
                    needle.length >= 3 && label.contains(needle) -> 50
                    else -> 0
                }
                if (score > 0) idx to score else null
            }
            return scored.maxByOrNull { it.second }?.first
        }
    }

    fun isSafeHttpsUrl(rawUrl: String): Boolean {
        return try {
            val normalized = rawUrl.trim()
            if (normalized.isEmpty() || normalized.length > 2048) return false
            val uri = Uri.parse(normalized)
            val scheme = uri.scheme?.lowercase()
            scheme == "https" && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun buildGoogleSearchUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim().take(240), "UTF-8")
        return "https://www.google.com/search?q=$encoded"
    }

    fun openUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim()
        val candidate = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) ->
                return Result.failure(IllegalArgumentException("Blocked insecure HTTP URL. Only HTTPS links are permitted."))
            trimmed.contains("://") ->
                return Result.failure(IllegalArgumentException("Blocked unsupported URL scheme: $rawUrl"))
            else -> "https://$trimmed"
        }
        if (!isSafeHttpsUrl(candidate)) {
            return Result.failure(IllegalArgumentException("Blocked invalid or unsafe URL: $rawUrl"))
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(candidate)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) == null) {
                return Result.failure(Exception("No browser app is available to open $candidate."))
            }
            context.startActivity(intent)
            Result.success("Opened $candidate in your browser.")
        } catch (e: Exception) {
            Result.failure(Exception("Could not open browser for $candidate: ${e.localizedMessage}"))
        }
    }

    fun launchAppByName(appQuery: String): Result<String> {
        val needle = appQuery.trim()
        if (needle.length < 2) {
            return Result.failure(IllegalArgumentException("Please specify the full app name you want to open."))
        }
        return try {
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val apps = pm.queryIntentActivities(mainIntent, 0)
            val labels = apps.map { it.loadLabel(pm).toString() }
            val bestIdx = pickBestAppMatch(needle, labels)
                ?: return Result.failure(
                    Exception("Could not find an installed app matching '$appQuery'.")
                )
            val match = apps[bestIdx]
            val matchLabel = labels[bestIdx]

            val launchIntent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return Result.failure(Exception("App '$matchLabel' has no launchable entry."))

            context.startActivity(launchIntent)
            Result.success("Launched $matchLabel.")
        } catch (e: Exception) {
            Result.failure(Exception("Failed to launch '$appQuery': ${e.localizedMessage}"))
        }
    }

    fun googleSearch(query: String): Result<String> {
        val clean = query.trim()
        if (clean.isBlank()) {
            return Result.failure(IllegalArgumentException("No search query provided."))
        }
        return openUrl(buildGoogleSearchUrl(clean)).map {
            "Opened Google search for '$clean'."
        }
    }

    fun shareText(title: String, text: String): Result<String> {
        val clean = text.trim()
        if (clean.isBlank()) {
            return Result.failure(IllegalArgumentException("Nothing to share."))
        }
        return try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title.take(120))
                putExtra(Intent.EXTRA_TEXT, clean.take(4000))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) == null) {
                return Result.failure(Exception("No compatible app is available to receive shared text."))
            }
            context.startActivity(
                Intent.createChooser(intent, "Share via").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            Result.success("Opened Android share sheet.")
        } catch (e: Exception) {
            Result.failure(Exception("Could not open share sheet: ${e.localizedMessage}"))
        }
    }

    fun openCalendarDraft(title: String, description: String): Result<String> {
        val cleanTitle = title.trim().ifBlank { "New Event" }.take(120)
        return try {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, cleanTitle)
                putExtra(CalendarContract.Events.DESCRIPTION, description.trim().take(1000))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) == null) {
                return Result.failure(Exception("No calendar app is installed on this device."))
            }
            context.startActivity(intent)
            Result.success("Opened calendar composer for '$cleanTitle'.")
        } catch (e: Exception) {
            Result.failure(Exception("No calendar app available: ${e.localizedMessage}"))
        }
    }

    fun openEmailDraft(recipient: String, subject: String, body: String): Result<String> {
        return try {
            val safeRecipient = recipient.trim().take(180)
            val mailtoUri = Uri.parse("mailto:${Uri.encode(safeRecipient)}")
            val intent = Intent(Intent.ACTION_SENDTO, mailtoUri).apply {
                putExtra(Intent.EXTRA_SUBJECT, subject.take(200))
                putExtra(Intent.EXTRA_TEXT, body.take(4000))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) == null) {
                return Result.failure(Exception("No email app is installed on this device to open the draft."))
            }
            context.startActivity(Intent.createChooser(intent, "Open email draft").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            Result.success("Opened email draft in your mail app${if (safeRecipient.isNotBlank()) " for $safeRecipient" else ""}.")
        } catch (e: Exception) {
            Result.failure(Exception("No email app available to open draft: ${e.localizedMessage}"))
        }
    }

    fun copyToClipboard(label: String, text: String): Result<String> {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            Result.success("Copied ${text.length} characters to clipboard.")
        } catch (e: Exception) {
            Result.failure(Exception("Clipboard copy failed: ${e.localizedMessage}"))
        }
    }

    fun openSystemSettings(section: String = "main"): Result<String> {
        val action = when (section.lowercase()) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "app" -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            val intent = Intent(action).apply {
                if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                    data = Uri.parse("package:${context.packageName}")
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) == null) {
                return Result.failure(Exception("Settings screen '$section' is unavailable on this device."))
            }
            context.startActivity(intent)
            Result.success("Opened Android $section settings.")
        } catch (e: Exception) {
            Result.failure(Exception("Could not open settings: ${e.localizedMessage}"))
        }
    }
}
