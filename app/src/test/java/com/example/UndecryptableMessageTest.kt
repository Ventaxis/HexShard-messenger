package com.example

import com.example.data.database.MessageEntity
import com.example.ui.isUndecryptableMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UndecryptableMessageTest {

    private fun msg(text: String, status: String = "delivered") = MessageEntity(
        chatId = 1,
        sender = "peer",
        text = text,
        time = "10:00",
        timestamp = 1L,
        isMe = false,
        status = status
    )

    @Test
    fun `decryption failure markers are detected`() {
        assertTrue(isUndecryptableMessage(msg("[Message integrity verification failed: tampered ciphertext]", "integrity_error")))
        assertTrue(isUndecryptableMessage(msg("[Decryption Error: Key mismatch or corrupted data]")))
        assertTrue(isUndecryptableMessage(msg("[Corrupt payload: invalid encoding]")))
        assertTrue(isUndecryptableMessage(msg("[⚠️ Security Alert: Message signature missing or invalid. Content withheld.]")))
        assertTrue(isUndecryptableMessage(msg("whatever", "integrity_error")))
    }

    @Test
    fun `normal plaintext messages are not flagged`() {
        assertFalse(isUndecryptableMessage(msg("Привет")))
        assertFalse(isUndecryptableMessage(msg("[bracket] ordinary text")))
    }
}
