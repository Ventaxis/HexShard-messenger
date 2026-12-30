package com.example

import com.example.util.MediaMessagePayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MessagePayloadTest {

    @Test
    fun `plain text without metadata stays raw`() {
        val plain = "Привет, как дела? {\"not\": \"envelope\""

        val encrypted = MediaMessagePayload.plaintextForOutgoing(
            text = plain, audioUrl = null, type = "text", duration = null
        )

        assertEquals(plain, encrypted)
        assertNull(MediaMessagePayload.parse(plain, "text"))
    }

    @Test
    fun `media envelope round trips through parse`() {
        val encoded = MediaMessagePayload.plaintextForOutgoing(
            text = "caption", audioUrl = "attachments/abc", type = "image", duration = 7
        )

        val parsed = MediaMessagePayload.parse(encoded, "text")!!

        assertEquals("caption", parsed.text)
        assertEquals("attachments/abc", parsed.audioUrl)
        assertEquals(7, parsed.duration)
        assertEquals("image", parsed.type)
        assertEquals("", parsed.replyToText)
        assertEquals("", parsed.forwardedFrom)
    }

    @Test
    fun `reply and forward metadata round trip inside envelope`() {
        val reply = MediaMessagePayload.ReplyRef(id = "srv-1", sender = "me", text = "original")
        val encoded = MediaMessagePayload.plaintextForOutgoing(
            text = "answer", audioUrl = null, type = "text", duration = null,
            reply = reply, forwardedFrom = "Алиса"
        )

        val parsed = MediaMessagePayload.parse(encoded, "text")!!

        assertEquals("answer", parsed.text)
        assertEquals("srv-1", parsed.replyToId)
        assertEquals("me", parsed.replyToSender)
        assertEquals("original", parsed.replyToText)
        assertEquals("Алиса", parsed.forwardedFrom)
        assertNull(parsed.audioUrl)
    }

    @Test
    fun `blank reply text is not emitted`() {
        val encoded = MediaMessagePayload.plaintextForOutgoing(
            text = "hello", audioUrl = null, type = "text", duration = null,
            reply = MediaMessagePayload.ReplyRef("id", "me", "   ")
        )

        assertEquals("hello", encoded)
    }

    @Test
    fun `legacy media envelope without metadata still parses`() {
        // Shape produced by builds before replies/forwards existed.
        val legacy = """{"text":"photo","audioUrl":"attachments/old","type":"image","duration":3}"""

        val parsed = MediaMessagePayload.parse(legacy, "text")!!

        assertEquals("photo", parsed.text)
        assertEquals("attachments/old", parsed.audioUrl)
        assertEquals(3, parsed.duration)
        assertEquals("image", parsed.type)
        assertEquals("", parsed.replyToText)
    }

    @Test
    fun `malformed json is treated as plain text`() {
        val broken = "{not json at all}"

        assertNull(MediaMessagePayload.parse(broken, "text"))
    }

    @Test
    fun `unrelated json keys are not an envelope`() {
        val json = """{"hello":"world"}"""

        assertNull(MediaMessagePayload.parse(json, "text"))
    }

    @Test
    fun `location json is not mistaken for an envelope`() {
        // LocationPayload.toJson() shape: type alone must not trigger envelope
        // parsing, or the receiver loses the coordinates.
        val location = """{"version":1,"type":"location","latitude":55.7558,"longitude":37.6173}"""

        assertNull(MediaMessagePayload.parse(location, "location"))
    }

    @Test
    fun `forwarded only message encodes without audio url`() {
        val encoded = MediaMessagePayload.plaintextForOutgoing(
            text = "forwarded body", audioUrl = null, type = "text", duration = null,
            forwardedFrom = "Боб"
        )

        assertTrue(encoded.startsWith("{"))
        val parsed = MediaMessagePayload.parse(encoded, "text")!!
        assertEquals("forwarded body", parsed.text)
        assertEquals("Боб", parsed.forwardedFrom)
        assertNull(parsed.audioUrl)
    }
}
