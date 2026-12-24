package com.example

import com.example.data.repository.AttachmentRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec (K08): "strict allowed MIME validation". The validator must match the exact
 * type/subtype — prefix matching accepted hostile look-alikes such as "image/png-evil".
 */
class AttachmentMimeTypeTest {

    @Test
    fun `exact whitelisted types are accepted`() {
        assertTrue(AttachmentRepository.isMimeTypeAllowed("image/png"))
        assertTrue(AttachmentRepository.isMimeTypeAllowed("image/jpeg"))
        assertTrue(AttachmentRepository.isMimeTypeAllowed("application/pdf"))
        assertTrue(AttachmentRepository.isMimeTypeAllowed("image/heic"))
        assertTrue(AttachmentRepository.isMimeTypeAllowed("image/heif"))
        assertTrue(AttachmentRepository.isMimeTypeAllowed("video/mp4"))
        assertTrue(AttachmentRepository.isMimeTypeAllowed("text/plain"))
    }

    @Test
    fun `suffix look-alikes are rejected`() {
        // Each of these passed the old startsWith() check.
        assertFalse(AttachmentRepository.isMimeTypeAllowed("image/png-evil"))
        assertFalse(AttachmentRepository.isMimeTypeAllowed("image/pngx"))
        assertFalse(AttachmentRepository.isMimeTypeAllowed("text/plaintext"))
        assertFalse(AttachmentRepository.isMimeTypeAllowed("application/pdfx"))
    }

    @Test
    fun `mime parameters are stripped before matching`() {
        assertTrue(AttachmentRepository.isMimeTypeAllowed("text/plain; charset=utf-8"))
        assertTrue(AttachmentRepository.isMimeTypeAllowed("image/png; filename=x.png"))
    }

    @Test
    fun `case and surrounding whitespace are normalized`() {
        assertTrue(AttachmentRepository.isMimeTypeAllowed("IMAGE/PNG"))
        assertTrue(AttachmentRepository.isMimeTypeAllowed("  image/png  "))
    }

    @Test
    fun `non-whitelisted and malformed values are rejected`() {
        assertFalse(AttachmentRepository.isMimeTypeAllowed("application/zip"))
        assertFalse(AttachmentRepository.isMimeTypeAllowed(""))
        assertFalse(AttachmentRepository.isMimeTypeAllowed("not-a-mime"))
        assertFalse(AttachmentRepository.isMimeTypeAllowed("image/"))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `forwarded media mime is sniffed from magic bytes`() {
        val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10)
        val png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray()
        val mp4 = ByteArray(12).also {
            "ftypisom".toByteArray().copyInto(it, 4)
        }
        val webm = bytes(0x1A, 0x45, 0xDF, 0xA3, 0x01, 0x00)
        assertEquals("image/jpeg", AttachmentRepository.sniffMimeType(jpeg, "image"))
        assertEquals("image/png", AttachmentRepository.sniffMimeType(png, "image"))
        assertEquals("image/webp", AttachmentRepository.sniffMimeType(webp, "image"))
        assertEquals("video/mp4", AttachmentRepository.sniffMimeType(mp4, "video"))
        assertEquals("video/webm", AttachmentRepository.sniffMimeType(webm, "video"))
        // Unknown bytes fall back to the category default, never to a bare "image"/"video".
        assertEquals("image/jpeg", AttachmentRepository.sniffMimeType(bytes(1, 2, 3), "image"))
        assertEquals("video/mp4", AttachmentRepository.sniffMimeType(bytes(1, 2, 3), "video"))
    }
}
