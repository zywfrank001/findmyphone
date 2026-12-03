package com.findmyphone

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

data class PendingCommand(val commandId: String, val type: String)

/**
 * Minimal HTTPS client built on platform APIs only, so the alarm window is short
 * and the app has no third-party runtime dependencies.
 */
object ApiClient {
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 5_000

    class ApiException(message: String) : IOException(message)

    fun poll(context: Context, config: DeviceConfig): PendingCommand? {
        if (config.deviceId.isBlank() || config.securityCode.isBlank()) return null
        val base = config.apiBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://") && !base.startsWith("http://")) return null
        val battery = batteryPercent(context)
        val batteryPart = if (battery == null) "" else "?battery=$battery"
        val url = "$base/devices/${encode(config.deviceId)}/pending-command$batteryPart"

        val connection = open(url, "GET", config.securityCode)
        try {
            val body = readBody(connection)
            if (body.isNullOrBlank() || body == "null") return null
            val command = JSONObject(body).optJSONObject("command") ?: return null
            val commandId = command.optString("commandId", "")
            val type = command.optString("type", "")
            if (commandId.isBlank() || type != "RING") return null
            return PendingCommand(commandId, type)
        } finally {
            connection.disconnect()
        }
    }

    fun ack(config: DeviceConfig, commandId: String): Boolean {
        val base = config.apiBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://") && !base.startsWith("http://")) return false
        val url = "$base/devices/${encode(config.deviceId)}/ack"
        val payload = JSONObject().put("commandId", commandId).toString()
        val connection = open(url, "POST", config.securityCode)
        try {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            return connection.responseCode in 200..299
        } finally {
            connection.disconnect()
        }
    }

    private fun batteryPercent(context: Context): Int? {
        return try {
            @Suppress("DEPRECATION")
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val sticky = context.registerReceiver(null, filter) ?: return null
            val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) (level * 100) / scale else null
        } catch (_: Exception) {
            null
        }
    }

    private fun open(urlString: String, method: String, securityCode: String): HttpURLConnection {
        val connection = URL(urlString).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("Authorization", "Bearer $securityCode")
        connection.setRequestProperty("Accept", "application/json")
        return connection
    }

    private fun readBody(connection: HttpURLConnection): String? {
        val code = connection.responseCode
        if (code !in 200..299) throw ApiException("HTTP $code")
        return connection.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
