package com.findmyphone

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import android.telephony.TelephonyManager

/**
 * Third trigger path: an incoming call while the screen is off forces the same
 * alarm ring. The broadcast is delivered by the system even when the app was
 * removed from Recents, as long as the app was not force-stopped.
 */
class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        if (intent.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_RINGING) return

        val config = ConfigStore.load(context)
        if (!config.callTriggerEnabled) return

        // Do not add a second loud ring while the user is actively using the phone.
        val power = context.getSystemService(PowerManager::class.java) ?: return
        if (power.isInteractive) return

        if (!TriggerGuard.shouldAllow(context, "call", TriggerGuard.SMS_WINDOW_MS)) return

        val pending = goAsync()
        Ringer.ring(context.applicationContext, "CALL") { pending.finish() }
    }
}
