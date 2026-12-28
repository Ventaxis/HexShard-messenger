package com.example.util

import org.json.JSONArray
import org.json.JSONObject

/**
 * One reaction chip rendered under a message bubble.
 *
 * @param emoji the reaction symbol (e.g. "❤️")
 * @param count number of distinct users who reacted with it
 * @param mine true when the signed-in account's uid is among the reactors
 */
data class MessageReaction(
    val emoji: String,
    val count: Int,
    val mine: Boolean
)

/**
 * Parses the server-side `messages.reactions` aggregate.
 *
 * Current format (written by the `add_message_reaction` / `remove_message_reaction`
 * RPCs): a JSON object mapping emoji to the list of reactor uids, e.g.
 * `{"❤️":["uid1","uid2"],"🔥":["uid3"]}`.
 *
 * Legacy/fallback format `❤️:3,😂:1` is also accepted (counts only, never "mine").
 * Any unparsable string yields an empty list so a malformed row can never crash
 * the chat list or message list.
 */
object MessageReactions {
    /** Emoji offered in the long-press quick-reaction bar (Telegram/WhatsApp style). */
    val QUICK_EMOJIS: List<String> = listOf("❤️", "😂", "👍", "🔥", "😮", "😢")

    fun parse(raw: String?, myUserId: String): List<MessageReaction> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "{}" || text == "[]") return emptyList()

        if (text.startsWith("{")) {
            return try {
                val obj = JSONObject(text)
                val result = ArrayList<MessageReaction>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val emoji = keys.next()
                    if (emoji.isBlank()) continue
                    val value = obj.opt(emoji)
                    val users: List<String> = when (value) {
                        is JSONArray -> (0 until value.length())
                            .mapNotNull { idx -> value.optString(idx).takeIf { it.isNotBlank() } }
                        is String -> listOf(value)
                        is Number -> emptyList()
                        else -> emptyList()
                    }
                    val count = when (value) {
                        is Number -> value.toInt()
                        else -> users.size
                    }
                    if (count <= 0) continue
                    val mine = myUserId.isNotBlank() && users.any { it == myUserId }
                    result.add(MessageReaction(emoji, count, mine))
                }
                result.sortedWith(compareByDescending<MessageReaction> { it.count }.thenBy { it.emoji })
            } catch (_: Exception) {
                emptyList()
            }
        }

        // Legacy "emoji:count,emoji:count" payload.
        return try {
            text.split(',')
                .mapNotNull { part ->
                    val idx = part.lastIndexOf(':')
                    if (idx <= 0) return@mapNotNull null
                    val emoji = part.substring(0, idx).trim()
                    val count = part.substring(idx + 1).trim().toIntOrNull() ?: return@mapNotNull null
                    if (emoji.isBlank() || count <= 0) null else MessageReaction(emoji, count, false)
                }
                .sortedWith(compareByDescending<MessageReaction> { it.count }.thenBy { it.emoji })
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** True when the given user already holds this exact reaction. */
    fun hasMine(raw: String?, myUserId: String, emoji: String): Boolean =
        parse(raw, myUserId).any { it.emoji == emoji && it.mine }
}
