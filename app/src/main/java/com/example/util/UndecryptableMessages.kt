package com.example.util

/**
 * Single source of truth for "this row is a persisted decryption-failure marker,
 * not real text". Used both by the chat UI (bubbles + banner) and by the
 * repository when the user asks to hide/delete such rows.
 */
object UndecryptableMessages {
    private val MARKERS = listOf(
        "[Corrupt payload:",
        "[Decryption Error:",
        "[Message integrity verification failed:",
        "[⚠️ Security Alert:",
        "[Waiting for sender public key"
    )

    fun isUndecryptable(text: String, status: String): Boolean =
        status == "integrity_error" || status == "tampered" ||
            TextSanitizer.looksLikeCiphertext(text) ||
            MARKERS.any { text.startsWith(it) }
}
