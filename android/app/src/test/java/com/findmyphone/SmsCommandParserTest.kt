package com.findmyphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsCommandParserTest {
    private val code = "123456"

    @Test
    fun parsesExactFormat() {
        val parsed = SmsCommandParser.parse("FINDMYPHONE#RING#123456")
        assertNotNull(parsed)
        assertEquals("RING", parsed!!.action)
        assertEquals(code, parsed.securityCode)
    }

    @Test
    fun toleratesSurroundingWhitespace() {
        assertTrue(SmsCommandParser.matches("  FINDMYPHONE#RING#123456\n", code))
    }

    @Test
    fun rejectsWrongFormat() {
        assertNull(SmsCommandParser.parse("RING#123456"))
        assertNull(SmsCommandParser.parse("FINDMYPHONE#RING#1234"))
        assertNull(SmsCommandParser.parse("FINDMYPHONE#RING#123456#extra"))
        assertNull(SmsCommandParser.parse("FINDMYPHONE#ring#123456"))
        assertNull(SmsCommandParser.parse(null))
        assertNull(SmsCommandParser.parse(""))
    }

    @Test
    fun rejectsWrongCode() {
        assertFalse(SmsCommandParser.matches("FINDMYPHONE#RING#654321", code))
        assertFalse(SmsCommandParser.matches("FINDMYPHONE#RING#123456", "12345"))
    }

    @Test
    fun generatesCanonicalSmsText() {
        assertEquals("FINDMYPHONE#RING#123456", SmsCommandParser.smsText(code))
    }
}
