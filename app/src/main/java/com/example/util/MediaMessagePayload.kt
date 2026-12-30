package com.example.util

import org.json.JSONObject

/**
 * Canonical encrypted-envelope JSON for messages that carry structured
 * metadata: a media URL (image / video / voice), a reply reference or a
 * forward attribution. Everything travels INSIDE the encrypted payload: the
 * server row keeps only the bare type flag, and the receiver parses
 * text/audioUrl/duration/reply/forwardedFrom from the decrypted JSON
 * (see SyncManager.resolveMessageContent).
 *
 * Backward compatibility: an outgoing message with no media URL, no reply and
 * no forward attribution is encrypted as raw text — exactly like before.
 * [parse] returns null for plain text and for malformed / unrelated JSON so a
 * user typing `{"hello":1}` is never mistaken for an envelope.
 */
object MediaMessagePayload {

    /** Reference to the message being replied to (ids stay inside E2EE). */
    data class ReplyRef(val id: String, val sender: String, val text: String)

    /** Decoded envelope fields; plain text yields null from [parse]. */
    data class ParsedEnvelope(
        val text: String,
        val audioUrl: String?,
        val duration: Int?,
        val type: String,
        val replyToId: String,
        val replyToSender: String,
        val replyToText: String,
        val forwardedFrom: String
    )

    private fun appendMeta(obj: JSONObject, reply: ReplyRef?, forwardedFrom: String) {
        if (reply != null && reply.text.isNotBlank()) {
            obj.put(
                "replyTo",
                JSONObject().apply {
                    put("id", reply.id)
                    put("sender", reply.sender)
                    put("text", reply.text)
                }
            )
        }
        if (forwardedFrom.isNotBlank()) obj.put("forwardedFrom", forwardedFrom)
    }

    fun encode(
        text: String,
        audioUrl: String,
        type: String,
        duration: Int?,
        reply: ReplyRef? = null,
        forwardedFrom: String = ""
    ): String =
        JSONObject().apply {
            put("text", text)
            put("audioUrl", audioUrl)
            put("type", type)
            if (duration != null) put("duration", duration)
            appendMeta(this, reply, forwardedFrom)
        }.toString()

    /**
     * Plaintext that must be encrypted for an outgoing message row: structured
     * rows (media URL, reply, forward) carry a JSON envelope, plain text rows
     * are encrypted as-is. Used by the immediate send path, edit re-encrypt and
     * the WAITING_FOR_PEER_KEY flush loop so a deferred re-encryption keeps the
     * media URL, reply reference and forward attribution.
     */
    fun plaintextForOutgoing(
        text: String,
        audioUrl: String?,
        type: String,
        duration: Int?,
        reply: ReplyRef? = null,
        forwardedFrom: String = ""
    ): String {
        val hasMeta = (reply != null && reply.text.isNotBlank()) || forwardedFrom.isNotBlank()
        return when {
            audioUrl != null -> encode(text, audioUrl, type, duration, reply, forwardedFrom)
            hasMeta -> JSONObject().apply {
                put("text", text)
                put("type", type)
                appendMeta(this, reply, forwardedFrom)
            }.toString()
            else -> text
        }
    }

    /**
     * Parses a decrypted envelope. Returns null when [plainText] is ordinary
     * text (no recognized envelope keys) or malformed JSON that merely looks
     * like an object — callers then keep the plaintext untouched.
     */
    fun parse(plainText: String, fallbackType: String): ParsedEnvelope? {
        val trimmed = plainText.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val json = try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            return null
        }
        // A bare "type" key is NOT enough: location messages are plain JSON with
        // {"type":"location","latitude":…,"longitude":…} and must stay untouched.
        // Every real envelope written by encode()/plaintextForOutgoing() carries
        // either a media URL, a reply, a forward attribution, or a "text" field
        // next to the "type" (legacy media envelope).
        val hasEnvelopeKeys = json.has("audioUrl") || json.has("replyTo") ||
            json.has("forwardedFrom") || (json.has("type") && json.has("text"))
        if (!hasEnvelopeKeys) return null

        val reply = json.optJSONObject("replyTo")
        val replyText = reply?.optString("text").orEmpty()
        val replySender = reply?.optString("sender").orEmpty()
        val replyId = reply?.optString("id").orEmpty()
        val hasReply = reply != null && (replyText.isNotBlank() || replySender.isNotBlank())

        return ParsedEnvelope(
            text = if (json.has("text")) json.optString("text") else "",
            audioUrl = json.optString("audioUrl").takeIf { it.isNotBlank() },
            duration = if (json.has("duration")) json.optInt("duration") else null,
            type = json.optString("type", fallbackType).ifBlank { fallbackType },
            replyToId = if (hasReply) replyId else "",
            replyToSender = if (hasReply) replySender else "",
            replyToText = if (hasReply) replyText else "",
            forwardedFrom = json.optString("forwardedFrom").takeIf { it.isNotBlank() }.orEmpty()
        )
    }

    /**
     * Whether a local message row has anything to encrypt at all. Media rows
     * are encodable even with a blank caption — the URL alone is the content.
     */
    fun hasEncodableContent(text: String, audioUrl: String?): Boolean =
        text.isNotBlank() || !audioUrl.isNullOrBlank()
}
