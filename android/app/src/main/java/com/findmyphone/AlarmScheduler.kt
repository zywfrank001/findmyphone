package com.findmyphone

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

object AlarmScheduler {
    const val ACTION_POLL = "com.findmyphone.action.POLL"
    private const val REQUEST_CODE = 1001

    fun schedule(context: Context, config: DeviceConfig) {
        if (config.deviceId.isBlank()) return
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = pollIntent(context)
        manager.cancel(pendingIntent)

        val intervalMs = config.pollIntervalMinutes.coerceIn(5, 60) * 60_000L
        val triggerAt = System.currentTimeMillis() + intervalMs
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !manager.canScheduleExactAlarms() -> {
                // User has not granted the special alarm permission: still wake in idle,
                // but allow the OS to shift the time slightly.
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
            else -> {
                @Suppress("DEPRECATION")
                manager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        }
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pollIntent(context))
    }

    private fun pollIntent(context: Context): PendingIntent {
        val intent = Intent(context, PollReceiver::class.java).setAction(ACTION_POLL)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }
}
