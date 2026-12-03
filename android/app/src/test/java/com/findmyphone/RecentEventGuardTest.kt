package com.findmyphone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentEventGuardTest {
    @Test
    fun blocksDuplicateInsideWindow() {
        val guard = RecentEventGuard(windowMs = 30_000L)
        assertTrue(guard.shouldAllow("sms:123:abc", 1_000L))
        assertFalse(guard.shouldAllow("sms:123:abc", 10_000L))
    }

    @Test
    fun allowsAfterWindow() {
        val guard = RecentEventGuard(windowMs = 30_000L)
        assertTrue(guard.shouldAllow("sms:123:abc", 1_000L))
        assertTrue(guard.shouldAllow("sms:123:abc", 31_000L))
    }

    @Test
    fun tracksKeysIndependently() {
        val guard = RecentEventGuard(windowMs = 30_000L)
        assertTrue(guard.shouldAllow("sms:123:abc", 1_000L))
        assertTrue(guard.shouldAllow("sms:456:def", 2_000L))
    }
}
