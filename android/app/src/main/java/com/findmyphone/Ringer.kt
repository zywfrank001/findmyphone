package com.findmyphone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Single ringing executor used by both the SMS broadcast and the cloud alarm path.
 * It works with no Activity in the foreground: alarm volume, vibration, a high
 * priority notification and a short partial wake lock.
 */
object Ringer {
    const val CHANNEL_ID = "findmyphone_alarm"
    private const val NOTIFICATION_ID = 1001
    private const val RING_DURATION_MS = 10_000L
    private const val WAKE_LOCK_DURATION_MS = 15_000L
    private const val VOLUME_PREFS = "findmyphone_ring_volume"
    private const val KEY_RESTORE_PENDING = "restore_pending"
    private const val KEY_PREVIOUS_VOLUME = "previous_alarm_volume"
    private val VIBRATION_PATTERN = longArrayOf(0, 600, 300, 600, 300)

    private val handler = Handler(Looper.getMainLooper())
    @Volatile
    private var active = false
    private var mediaPlayer: MediaPlayer? = null
    private var toneGenerator: ToneGenerator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var stopRunnable: Runnable? = null
    private var finishCallback: (() -> Unit)? = null

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "找手机强制提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "短信或云端指令触发的响铃提醒"
                enableVibration(false)
                setSound(null, null)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    /**
     * @param source "SMS" or "CLOUD", shown in the notification only.
     * @param onFinished called once the ring session ends (also called immediately
     *                   if another session is already active) so BroadcastReceiver
     *                   goAsync() tokens are always released.
     */
    @JvmOverloads
    fun ring(context: Context, source: String, onFinished: (() -> Unit)? = null) {
        val app = context.applicationContext
        if (active) {
            onFinished?.invoke()
            return
        }
        active = true
        finishCallback = onFinished
        acquireWakeLock(app)
        boostAlarmVolume(app)
        startSound(app)
        startVibration(app)
        showNotification(app, source)
        val runnable = Runnable { stop(app) }
        stopRunnable = runnable
        handler.postDelayed(runnable, RING_DURATION_MS)
    }

    private fun acquireWakeLock(context: Context) {
        wakeLock = try {
            val manager = context.getSystemService(PowerManager::class.java)
            manager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "findmyphone:ring")
                ?.apply { acquire(WAKE_LOCK_DURATION_MS) }
        } catch (_: Exception) {
            null
        }
    }

    private fun boostAlarmVolume(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (audio.isVolumeFixed) return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val previous = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        context.getSharedPreferences(VOLUME_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RESTORE_PENDING, true)
            .putInt(KEY_PREVIOUS_VOLUME, previous)
            .apply()
        if (previous < max) {
            @Suppress("DEPRECATION")
            audio.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
        }
    }

    /** Called on app start too, so a killed ringing process cannot leave the alarm stream at max. */
    fun restoreVolumeIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(VOLUME_PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_RESTORE_PENDING, false)) return
        val previous = prefs.getInt(KEY_PREVIOUS_VOLUME, -1)
        prefs.edit().putBoolean(KEY_RESTORE_PENDING, false).apply()
        if (previous >= 0) setAlarmVolume(context, previous)
    }

    @Suppress("DEPRECATION")
    private fun setAlarmVolume(context: Context, index: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (audio.isVolumeFixed) return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, index.coerceIn(0, max), 0)
    }

    private fun startSound(context: Context) {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            MediaPlayer().apply {
                setDataSource(context, uri)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                isLooping = true
                setOnErrorListener { _, _, _ -> true }
                prepare()
                start()
            }.also { mediaPlayer = it }
        } catch (_: Exception) {
            try {
                ToneGenerator(AudioManager.STREAM_ALARM, 90).apply {
                    startTone(ToneGenerator.TONE_SUP_RINGTONE, RING_DURATION_MS.toInt())
                }.also { toneGenerator = it }
            } catch (_: Exception) {
                // Some devices have no media output; vibration and notification still run.
            }
        }
    }

    private fun startVibration(context: Context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator?.let {
                    it.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, 0))
                }
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, 0))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(VIBRATION_PATTERN, 0)
                }
            }
        } catch (_: Exception) {
            // Vibration is best-effort; ringing continues.
        }
    }

    private fun showNotification(context: Context, source: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        builder.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("找手机：正在响铃")
            .setContentText(
                when (source) {
                    "SMS" -> "短信触发"
                    "CALL" -> "来电触发"
                    "TEST" -> "手动测试"
                    else -> "云端轮询指令触发"
                }
            )
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setAutoCancel(true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            builder.setPriority(Notification.PRIORITY_MAX)
        }
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }

    private fun stop(context: Context) {
        stopRunnable?.let { handler.removeCallbacks(it) }
        stopRunnable = null

        mediaPlayer?.runCatching {
            if (isPlaying) stop()
            release()
        }
        mediaPlayer = null
        toneGenerator?.runCatching { release() }
        toneGenerator = null

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.cancel()
            } else {
                @Suppress("DEPRECATION")
                (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.cancel()
            }
        } catch (_: Exception) {
            // Ignore cleanup failures.
        }

        wakeLock?.runCatching { if (isHeld) release() }
        wakeLock = null
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        restoreVolumeIfNeeded(context)

        active = false
        val callback = finishCallback
        finishCallback = null
        callback?.invoke()
    }
}
