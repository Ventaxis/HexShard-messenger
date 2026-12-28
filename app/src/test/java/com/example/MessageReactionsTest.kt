package com.example

import com.example.util.MessageReactions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MessageReactionsTest {

    @Test
    fun `json uid map is parsed with counts and own reaction flag`() {
        val raw = JSONObject().apply {
            put("❤️", org.json.JSONArray(listOf("alice", "bob")))
            put("🔥", org.json.JSONArray(listOf("alice")))
        }.toString()

        val parsed = MessageReactions.parse(raw, myUserId = "alice")

        assertEquals(2, parsed.size)
        // Sorted by count descending, ties by emoji.
        assertEquals("❤️", parsed[0].emoji)
        assertEquals(2, parsed[0].count)
        assertTrue(parsed[0].mine)
        assertEquals("🔥", parsed[1].emoji)
        assertEquals(1, parsed[1].count)
        assertTrue(parsed[1].mine)
    }

    @Test
    fun `reaction placed by someone else is not mine`() {
        val raw = JSONObject().apply {
            put("😂", org.json.JSONArray(listOf("bob")))
        }.toString()

        val parsed = MessageReactions.parse(raw, myUserId = "alice")

        assertEquals(1, parsed.size)
        assertFalse(parsed[0].mine)
        assertFalse(MessageReactions.hasMine(raw, "alice", "😂"))
        assertTrue(MessageReactions.hasMine(raw, "bob", "😂"))
    }

    @Test
    fun `legacy emoji colon count payload still parses`() {
        val parsed = MessageReactions.parse("❤️:3,😂:1", myUserId = "alice")

        assertEquals(2, parsed.size)
        assertEquals("❤️", parsed[0].emoji)
        assertEquals(3, parsed[0].count)
        assertEquals("😂", parsed[1].emoji)
        assertEquals(1, parsed[1].count)
        assertFalse(parsed[0].mine)
    }

    @Test
    fun `empty and malformed payloads yield no reactions`() {
        assertEquals(0, MessageReactions.parse("", "alice").size)
        assertEquals(0, MessageReactions.parse("{}", "alice").size)
        assertEquals(0, MessageReactions.parse("[]", "alice").size)
        assertEquals(0, MessageReactions.parse("not-json{", "alice").size)
        assertEquals(0, MessageReactions.parse(null, "alice").size)
    }

    @Test
    fun `blank uid never matches any reactor`() {
        val raw = JSONObject().apply {
            put("👍", org.json.JSONArray(listOf("alice")))
        }.toString()

        assertFalse(MessageReactions.hasMine(raw, "", "👍"))
    }
}
