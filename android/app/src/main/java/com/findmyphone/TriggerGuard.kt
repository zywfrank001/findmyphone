package com.findmyphone

import android.content.Context

/**
 * Persisted de-duplication so a repeated broadcast after process death cannot
 * start a second ring session. Keys are opaque identifiers; no message body or
 * secret is stored in plain text.
 */
object TriggerGuard {
    private const val PREFS = "findmyphone_trigger_guard"
    private const val LAST_KEY = "last_key"
    private const val LAST_AT = "last_at"
    const val SMS_WINDOW_MS = 30_000L
    const val COMMAND_WINDOW_MS = 24 * 60 * 60 * 1000L

    @Synchronized
    fun shouldAllow(context: Context, key: String, windowMs: Long = SMS_WINDOW_MS): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastKey = prefs.getString(LAST_KEY, null)
        val lastAt = prefs.getLong(LAST_AT, 0L)
        val allowed = lastKey != key || now - lastAt >= windowMs
        if (allowed) {
            prefs.edit().putString(LAST_KEY, key).putLong(LAST_AT, now).apply()
        }
        return allowed
    }
}
