package com.example

import com.example.util.MessageTime
import com.example.util.TextSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plain JUnit tests for ciphertext preview guard and chat time normalisation. */
class ChatTextUtilsTest {

    @Test
    fun base64EnvelopeIsDetectedAsCiphertext() {
        // Base64 of the binary "HX3O…" envelope always starts with "SFgzT".
        assertTrue(
            TextSanitizer.looksLikeCiphertext(
                "SFgzTx9R/O1KSQ5yxk9Nx8pX1K6luj1EyNjmLgeIKpZoaYFHq+03fPUfdA2Rrm00LItR/i"
            )
        )
    }

    @Test
    fun rawEnvelopeMagicIsDetected() {
        assertTrue(TextSanitizer.looksLikeCiphertext("HX3O" + "x".repeat(20)))
    }

    @Test
    fun ordinaryTextIsNotMistakenForCiphertext() {
        assertFalse(TextSanitizer.looksLikeCiphertext("Привет, как дела?"))
        assertFalse(TextSanitizer.looksLikeCiphertext("SFgzT is ordinary text with spaces inside"))
        assertFalse(TextSanitizer.looksLikeCiphertext("SFgzTshort"))
        assertFalse(TextSanitizer.looksLikeCiphertext(""))
    }

    @Test
    fun storedTimeNormalizesToTwentyFourHour() {
        assertEquals("22:26", MessageTime.normalize("10:26 PM"))
        assertEquals("11:26", MessageTime.normalize("11:26 AM"))
        assertEquals("09:05", MessageTime.normalize("9:05"))
        assertEquals("09:05", MessageTime.normalize("09:05"))
        assertEquals("23:59", MessageTime.normalize("23:59"))
    }

    @Test
    fun unparseableTimeIsKeptVerbatim() {
        assertEquals("soon", MessageTime.normalize("soon"))
        assertEquals("", MessageTime.normalize(""))
    }
}
