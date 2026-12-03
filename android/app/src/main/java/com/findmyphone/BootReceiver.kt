package com.findmyphone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val config = ConfigStore.load(context.applicationContext)
        if (config.deviceId.isBlank()) return
        AlarmScheduler.schedule(context.applicationContext, config)
    }
}
