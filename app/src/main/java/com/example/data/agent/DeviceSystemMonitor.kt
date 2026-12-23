package com.example.data.agent

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.util.Locale

data class SystemTelemetry(
    val timestamp: Long = System.currentTimeMillis(),
    val deviceModel: String = "${Build.MANUFACTURER} ${Build.MODEL}",
    val androidVersion: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    val cpuCores: Int = Runtime.getRuntime().availableProcessors(),
    val ramUsedMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val ramUsagePercent: Int = 0,
    val storageUsedGb: Float = 0f,
    val storageTotalGb: Float = 0f,
    val storageUsagePercent: Int = 0,
    val batteryPercent: Int = -1,
    val isCharging: Boolean = false,
    val batteryTempCelsius: Float = 0f,
    val isNetworkConnected: Boolean = false,
    val networkType: String = "Offline",
    val healthScore: Int = 100,
    val recommendations: List<String> = emptyList()
) {
    fun toConciseReport(): String {
        val batteryStr = if (batteryPercent >= 0) {
            "$batteryPercent%${if (isCharging) " (Charging)" else ""}"
        } else {
            "Unavailable"
        }
        val advice = if (recommendations.isNotEmpty()) {
            " Recommendations: ${recommendations.joinToString(" ")}"
        } else {
            " All core metrics are within healthy ranges."
        }
        return String.format(
            Locale.US,
            "System check complete on %s. Network: %s. RAM: %d%% used (%d of %d MB). Storage: %d%% used (%.1f of %.1f GB). Battery: %s. CPU cores: %d. Health score: %d/100.%s",
            deviceModel,
            networkType,
            ramUsagePercent,
            ramUsedMb,
            ramTotalMb,
            storageUsagePercent,
            storageUsedGb,
            storageTotalGb,
            batteryStr,
            cpuCores,
            healthScore,
            advice
        )
    }
}

class DeviceSystemMonitor(private val context: Context) {

    fun isOnline(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
        } catch (_: Exception) {
            false
        }
    }

    fun snapshot(): SystemTelemetry {
        val recommendations = mutableListOf<String>()
        var score = 100

        // RAM telemetry
        var ramTotalMb = 0L
        var ramUsedMb = 0L
        var ramPct = 0
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            ramTotalMb = memInfo.totalMem / (1024L * 1024L)
            val availMb = memInfo.availMem / (1024L * 1024L)
            ramUsedMb = (ramTotalMb - availMb).coerceAtLeast(0L)
            ramPct = if (ramTotalMb > 0) ((ramUsedMb * 100L) / ramTotalMb).toInt().coerceIn(0, 100) else 0
            if (ramPct >= 88) {
                score -= 20
                recommendations.add("Memory pressure is high; consider closing unused background apps.")
            } else if (ramPct >= 75) {
                score -= 8
            }
        } catch (_: Exception) {}

        // Storage telemetry
        var storageTotalGb = 0f
        var storageUsedGb = 0f
        var storagePct = 0
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val totalBytes = stat.totalBytes
            val availBytes = stat.availableBytes
            val usedBytes = (totalBytes - availBytes).coerceAtLeast(0L)
            val gb = 1024f * 1024f * 1024f
            storageTotalGb = totalBytes / gb
            storageUsedGb = usedBytes / gb
            storagePct = if (totalBytes > 0L) ((usedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
            if (storagePct >= 90) {
                score -= 20
                recommendations.add("Storage is nearly full; clear cached media or downloads.")
            } else if (storagePct >= 80) {
                score -= 10
                recommendations.add("Storage usage exceeds 80%.")
            }
        } catch (_: Exception) {}

        // Battery telemetry
        var batteryPct = -1
        var isCharging = false
        var batteryTemp = 0f
        try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) {
                    batteryPct = (level * 100) / scale
                }
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                batteryTemp = tempTenths / 10f

                if (batteryPct in 0..15 && !isCharging) {
                    score -= 15
                    recommendations.add("Battery is below 15%; connect a charger soon.")
                }
                if (batteryTemp >= 43f) {
                    score -= 15
                    recommendations.add("Device temperature is elevated (${batteryTemp}°C).")
                }
            }
        } catch (_: Exception) {}

        // Network telemetry
        val (connected, netType) = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null
            when {
                caps == null -> false to "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> true to "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> true to "Cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> true to "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> true to "VPN"
                else -> false to "Offline"
            }
        } catch (_: Exception) {
            false to "Offline"
        }

        if (!connected) {
            score -= 10
            recommendations.add("Offline mode active: local memory, reminders, and system checks remain operational.")
        }

        return SystemTelemetry(
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
            ramUsagePercent = ramPct,
            storageUsedGb = storageUsedGb,
            storageTotalGb = storageTotalGb,
            storageUsagePercent = storagePct,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            batteryTempCelsius = batteryTemp,
            isNetworkConnected = connected,
            networkType = netType,
            healthScore = score.coerceIn(0, 100),
            recommendations = recommendations
        )
    }
}
