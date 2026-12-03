package com.findmyphone

/**
 * Small in-memory de-duplication window. Used for repeated SMS broadcasts and
 * for command IDs that may be returned by the cloud more than once.
 */
class RecentEventGuard(private val windowMs: Long) {
    private val seen = LinkedHashMap<String, Long>()

    @Synchronized
    fun shouldAllow(key: String, nowMs: Long): Boolean {
        val iterator = seen.entries.iterator()
        while (iterator.hasNext()) {
            val (_, at) = iterator.next()
            if (nowMs - at >= windowMs) iterator.remove()
        }
        val last = seen[key]
        if (last != null && nowMs - last < windowMs) return false
        seen[key] = nowMs
        return true
    }

    @Synchronized
    fun clear() = seen.clear()
}
