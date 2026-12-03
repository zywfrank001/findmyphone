package com.findmyphone

/**
 * Pure command-format logic shared by the SMS path and its tests.
 * Format: FINDMYPHONE#RING#123456
 */
object SmsCommandParser {
    private const val PREFIX = "FINDMYPHONE"
    private const val ACTION_RING = "RING"
    private val CODE_PATTERN = Regex("^[0-9]{6}$")

    data class Parsed(val action: String, val securityCode: String)

    fun parse(body: String?): Parsed? {
        if (body.isNullOrBlank()) return null
        val parts = body.trim().split('#')
        if (parts.size != 3) return null
        if (parts[0] != PREFIX) return null
        if (parts[1] != ACTION_RING) return null
        if (!CODE_PATTERN.matches(parts[2])) return null
        return Parsed(action = parts[1], securityCode = parts[2])
    }

    fun matches(body: String?, expectedCode: String): Boolean {
        if (expectedCode.length != 6) return false
        val parsed = parse(body) ?: return false
        return constantTimeEquals(parsed.securityCode, expectedCode)
    }

    fun smsText(securityCode: String): String = "$PREFIX#$ACTION_RING#$securityCode"

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}
