package com.findmyphone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Alarm-triggered cloud poll. Runs one short HTTPS request, reuses Ringer for
 * RING commands, acknowledges them, re-arms the alarm, then exits.
 */
class PollReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_POLL) return
        val app = context.applicationContext
        val pending = goAsync()
        val finished = AtomicBoolean(false)

        fun done() {
            if (finished.compareAndSet(false, true)) pending.finish()
        }

        val config = ConfigStore.load(app)
        if (config.deviceId.isBlank() || config.securityCode.isBlank() || config.apiBaseUrl.isBlank()) {
            done()
            return
        }

        // Re-arm first: if the process is killed during the network call, the
        // next poll still happens on schedule.
        AlarmScheduler.schedule(app, config)

        Thread {
            var command: PendingCommand? = null
            try {
                val found = ApiClient.poll(app, config)
                if (found != null && TriggerGuard.shouldAllow(
                        app,
                        "command:${found.commandId}",
                        TriggerGuard.COMMAND_WINDOW_MS
                    )
                ) {
                    command = found
                }
            } catch (_: Exception) {
                // Offline or server error: the next alarm will try again.
            }

            Handler(Looper.getMainLooper()).post {
                val foundCommand = command
                if (foundCommand == null) {
                    done()
                } else {
                    Ringer.ring(app, "CLOUD") {
                        Thread {
                            try {
                                ApiClient.ack(config, foundCommand.commandId)
                            } catch (_: Exception) {
                                // Acknowledgement will be retried by the idempotent API.
                            } finally {
                                done()
                            }
                        }.start()
                    }
                }
            }
        }.start()
    }
}
