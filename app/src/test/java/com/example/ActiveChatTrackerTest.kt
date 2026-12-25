package com.example

import com.example.data.ActiveChatTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveChatTrackerTest {
    @Test
    fun `recent or unknown timestamp counts as unread`() {
        val now = 10_000_000_000L
        assertTrue(ActiveChatTracker.isWithinUnreadWindow(now - 60_000, now))
        assertTrue(ActiveChatTracker.isWithinUnreadWindow(now, now))
        assertTrue(ActiveChatTracker.isWithinUnreadWindow(null, now))
    }

    @Test
    fun `old history is not counted as unread`() {
        val now = 10_000_000_000L
        assertFalse(ActiveChatTracker.isWithinUnreadWindow(now - ActiveChatTracker.UNREAD_WINDOW_MS - 1, now))
    }
}
