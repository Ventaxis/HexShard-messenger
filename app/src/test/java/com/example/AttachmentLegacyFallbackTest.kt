package com.example

import com.example.data.repository.AttachmentRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** S-4: raw-shared-secret attachment decryption is a legacy-only fallback. */
class AttachmentLegacyFallbackTest {

    @Test
    fun `legacy versions keep the raw-secret fallback`() {
        assertTrue(AttachmentRepository.allowLegacyRawFallback(null))
        assertTrue(AttachmentRepository.allowLegacyRawFallback(0))
        assertTrue(AttachmentRepository.allowLegacyRawFallback(1))
    }

    @Test
    fun `current and newer versions refuse the raw-secret fallback`() {
        assertFalse(AttachmentRepository.allowLegacyRawFallback(2))
        assertFalse(AttachmentRepository.allowLegacyRawFallback(3))
    }
}
