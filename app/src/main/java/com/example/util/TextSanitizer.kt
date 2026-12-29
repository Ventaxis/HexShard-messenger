package com.example.util

/**
 * Plain-text projections of rich content for previews and search. Chat bubbles
 * render markdown, but one-line previews must not show raw **, ` or stray model
 * HTML tags like <bf4>.
 */
object TextSanitizer {
    // Stray or truncated HTML emitted by models (<bf4>, <b>, <br>, …) — never shown raw.
    private val htmlTag = Regex("</?[a-zA-Z][^>\\n]{0,120}>")
    private val link = Regex("(!?)\\[([^\\]\\n]{0,120})]\\((https?://[^)\\s\\n]{1,300})\\)")
    private val bold = Regex("\\*\\*([^*\\n]+?)\\*\\*|__([^_\\n]+?)__")
    private val inlineCode = Regex("`([^`\\n]+?)`")
    private val fence = Regex("```+[^\\n]*")
    private val header = Regex("(?m)^#{1,6}\\s+")
    private val quote = Regex("(?m)^>\\s?")
    private val bullet = Regex("(?m)^[-*+]\\s+")

    fun stripMarkdown(raw: String): String {
        if (raw.isBlank()) return raw
        return raw
            .replace(fence, "")
            .replace(htmlTag, "")
            .replace(link, "$2")
            .replace(inlineCode, "$1")
            .replace(bold, "$1$2")
            .replace(header, "")
            .replace(quote, "")
            .replace(bullet, "• ")
            .trim()
    }

    /**
     * True when a string is an E2EE v3 payload rather than readable text: either
     * the raw binary envelope ("HX3…") or its Base64 form ("SFgzT…", which decodes
     * to the same four magic bytes). Used to stop ciphertext leaking into previews
     * or bubbles when a row was stored without decryption (e.g. legacy AI history).
     */
    fun looksLikeCiphertext(raw: String): Boolean {
        val s = raw.trim()
        if (s.length < 16) return false
        if (s.startsWith("HX3")) return true
        if (!s.startsWith("SFgzT")) return false
        return s.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
    }
}
