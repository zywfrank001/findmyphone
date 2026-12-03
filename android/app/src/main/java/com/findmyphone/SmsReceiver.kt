package com.findmyphone

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.telephony.SmsMessage

/**
 * System SMS broadcast receiver. It does not abort, delete or reply to the SMS:
 * the message stays in the inbox as a record of what happened.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) return

        val config = ConfigStore.load(context)
        if (config.securityCode.length != 6) return

        val messages: Array<SmsMessage> = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val bySender = messages.groupBy { it.displayOriginatingAddress.orEmpty() }
        for ((sender, fragments) in bySender) {
            val body = fragments.joinToString("") { it.messageBody.orEmpty() }
            if (!SmsCommandParser.matches(body, config.securityCode)) continue

            // Hash only for a stable opaque key; never log the body or the code.
            val key = "sms:$sender:${body.hashCode()}"
            if (!TriggerGuard.shouldAllow(context, key, TriggerGuard.SMS_WINDOW_MS)) continue

            val pending = goAsync()
            Ringer.ring(context.applicationContext, "SMS") { pending.finish() }
        }
    }
}
