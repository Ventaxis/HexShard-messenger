package com.example.network

import org.json.JSONObject

/**
 * Per-model reasoning capabilities served by the `ai-models` edge function.
 *
 * Every persona (HexShard AI = "hexagon", Ventaxis AI = "ventaxis") has its own
 * primary model and therefore its own set of reasoning levels: the user can
 * only choose a level that the selected persona's model actually accepts.
 * The server refreshes the map by probing the provider at most once per
 * 5 hours; the client caches the last response for the same window.
 */
data class PersonaCapability(
    val personaId: String,
    val primaryModel: String,
    val reasoningLevels: List<String>
)

data class AiCapabilities(
    val personas: Map<String, PersonaCapability>,
    val fetchedAtMillis: Long,
    val fromServer: Boolean
) {
    /** Levels accepted by the persona's primary model; empty = only "auto". */
    fun levelsFor(personaId: String): List<String> =
        personas[personaId.trim().lowercase()]?.reasoningLevels ?: emptyList()

    /**
     * True only when [level] is "auto" or explicitly supported by the
     * persona's model. An empty level list means the model accepts no
     * reasoning_effort at all — non-auto levels are then rejected.
     */
    fun supportsLevel(personaId: String, level: String): Boolean {
        if (level == "auto") return true
        return levelsFor(personaId).contains(level)
    }

    companion object {
        const val LEVEL_AUTO = "auto"
        val KNOWN_LEVELS = listOf("low", "medium", "high")

        /**
         * Static fallback used before the first server response (or offline):
         * mirrors the default provider chains (Groq). HexShard AI runs on
         * qwen/qwen3.8-27b (low/high); Ventaxis AI runs on openai/gpt-oss-120b
         * (low/medium/high).
         */
        fun defaults(): AiCapabilities = AiCapabilities(
            personas = mapOf(
                "hexagon" to PersonaCapability(
                    personaId = "hexagon",
                    primaryModel = "qwen/qwen3.8-27b",
                    reasoningLevels = listOf("low", "high")
                ),
                "ventaxis" to PersonaCapability(
                    personaId = "ventaxis",
                    primaryModel = "openai/gpt-oss-120b",
                    reasoningLevels = listOf("low", "medium", "high")
                )
            ),
            fetchedAtMillis = 0L,
            fromServer = false
        )

        /** Parses the `ai-models` JSON; returns null when the payload is unusable. */
        fun parse(json: JSONObject, fetchedAtMillis: Long): AiCapabilities? {
            val personasObj = json.optJSONObject("personas") ?: return null
            val out = LinkedHashMap<String, PersonaCapability>()
            for (personaId in listOf("hexagon", "ventaxis")) {
                val obj = personasObj.optJSONObject(personaId) ?: continue
                val primary = obj.optString("primary_model", "").trim()
                val levelsArr = obj.optJSONArray("reasoning_levels") ?: continue
                val levels = ArrayList<String>()
                for (i in 0 until levelsArr.length()) {
                    val raw = levelsArr.optString(i, "").trim().lowercase()
                    if (raw in KNOWN_LEVELS && !levels.contains(raw)) levels.add(raw)
                }
                out[personaId] = PersonaCapability(
                    personaId = personaId,
                    primaryModel = primary,
                    reasoningLevels = levels
                )
            }
            if (out.isEmpty()) return null
            return AiCapabilities(personas = out, fetchedAtMillis = fetchedAtMillis, fromServer = true)
        }
    }
}
