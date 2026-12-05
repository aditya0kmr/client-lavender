package com.lavender.client.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager

data class DeviceHealthSnapshot(
    val batteryPct: Int,
    val isCharging: Boolean,
    val temperatureC: Float,
    val shouldThrottle3d: Boolean,
    val reason: String?,
)

object DeviceHealthPolicy {
    const val THERMAL_LIMIT_C = 41.0f
    const val LOW_BATTERY_PCT = 15

    fun evaluate(batteryPct: Int, isCharging: Boolean, temperatureC: Float): DeviceHealthSnapshot {
        val reason = when {
            temperatureC >= THERMAL_LIMIT_C -> "Thermal guard (${"%.1f".format(temperatureC)}°C >= ${THERMAL_LIMIT_C}°C)"
            batteryPct in 1..LOW_BATTERY_PCT && !isCharging -> "Low battery ($batteryPct%)"
            else -> null
        }
        return DeviceHealthSnapshot(
            batteryPct = batteryPct,
            isCharging = isCharging,
            temperatureC = temperatureC,
            shouldThrottle3d = reason != null,
            reason = reason,
        )
    }

    fun readSnapshot(context: Context): DeviceHealthSnapshot {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return DeviceHealthSnapshot(-1, false, 0f, false, null)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else -1
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        return evaluate(pct, plugged != 0, tempTenths / 10f)
    }
}

object CellularCallAdapter {
    /**
     * Safe Android dialer handoff (Intent.ACTION_DIAL).
     * Never auto-places cellular calls or claims unrestricted telephony control.
     */
    fun openSystemDialer(context: Context, phoneNumber: String): Boolean = runCatching {
        val clean = phoneNumber.trim().filter { it.isDigit() || it in setOf('+', '*', '#') }
        val uri = if (clean.isNotEmpty()) Uri.parse("tel:$clean") else Uri.parse("tel:")
        val intent = Intent(Intent.ACTION_DIAL, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
