package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.SecurePrefsManager
import com.example.network.AiAssistantService
import com.example.network.AiCapabilities
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Per-persona AI settings and per-model reasoning capabilities.
 *
 * HexShard AI (persona "hexagon") and Ventaxis AI (persona "ventaxis") must
 * have separate temperature / reasoning level / extra instructions, and a
 * reasoning level is offered only when the persona's model accepts it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiSettingsPersonaTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val account = "acc-persona-test"

    @Test
    fun perPersonaSettingsAreStoredSeparately() {
        SecurePrefsManager.setAiTemperature(context, account, "hexagon", 0.3f)
        SecurePrefsManager.setAiReasoningEffort(context, account, "hexagon", "high")
        SecurePrefsManager.setAiExtraPrompt(context, account, "hexagon", "be short")

        SecurePrefsManager.setAiTemperature(context, account, "ventaxis", 0.9f)
        SecurePrefsManager.setAiReasoningEffort(context, account, "ventaxis", "low")
        SecurePrefsManager.setAiExtraPrompt(context, account, "ventaxis", "be deep")

        assertEquals(0.3f, SecurePrefsManager.getAiTemperature(context, account, "hexagon"), 0.0001f)
        assertEquals("high", SecurePrefsManager.getAiReasoningEffort(context, account, "hexagon"))
        assertEquals("be short", SecurePrefsManager.getAiExtraPrompt(context, account, "hexagon"))

        assertEquals(0.9f, SecurePrefsManager.getAiTemperature(context, account, "ventaxis"), 0.0001f)
        assertEquals("low", SecurePrefsManager.getAiReasoningEffort(context, account, "ventaxis"))
        assertEquals("be deep", SecurePrefsManager.getAiExtraPrompt(context, account, "ventaxis"))
    }

    @Test
    fun legacySharedSettingIsOnlyAFallbackUntilPersonaIsSaved() {
        val legacyAccount = "acc-legacy-test"
        SecurePrefsManager.setAiReasoningEffort(context, legacyAccount, "medium")
        SecurePrefsManager.setAiTemperature(context, legacyAccount, 0.6f)

        // No per-persona value yet: both personas read the legacy shared value.
        assertEquals("medium", SecurePrefsManager.getAiReasoningEffort(context, legacyAccount, "hexagon"))
        assertEquals("medium", SecurePrefsManager.getAiReasoningEffort(context, legacyAccount, "ventaxis"))
        assertEquals(0.6f, SecurePrefsManager.getAiTemperature(context, legacyAccount, "ventaxis"), 0.0001f)

        // Saving one persona does not touch the other one.
        SecurePrefsManager.setAiReasoningEffort(context, legacyAccount, "hexagon", "low")
        assertEquals("low", SecurePrefsManager.getAiReasoningEffort(context, legacyAccount, "hexagon"))
        assertEquals("medium", SecurePrefsManager.getAiReasoningEffort(context, legacyAccount, "ventaxis"))
    }

    @Test
    fun defaultCapabilitiesGiveEachPersonaItsOwnAllowedLevels() {
        val defaults = AiCapabilities.defaults()
        val hexagon = defaults.levelsFor("hexagon")
        val ventaxis = defaults.levelsFor("ventaxis")

        assertEquals(listOf("low", "high"), hexagon)
        assertEquals(listOf("low", "medium", "high"), ventaxis)
        assertFalse("HexShard AI (qwen) must not offer medium", defaults.supportsLevel("hexagon", "medium"))
        assertTrue(defaults.supportsLevel("hexagon", "high"))
        assertTrue(defaults.supportsLevel("ventaxis", "medium"))
        assertTrue(defaults.supportsLevel("hexagon", "auto"))
    }

    @Test
    fun capabilitiesJsonParsesPerPersonaLists() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "stale": false,
              "personas": {
                "hexagon": {"primary_model": "qwen/qwen3.8-27b", "reasoning_levels": ["low", "high"]},
                "ventaxis": {"primary_model": "openai/gpt-oss-120b", "reasoning_levels": ["low", "medium", "high"]}
              }
            }
            """.trimIndent()
        )
        val caps = AiCapabilities.parse(json, 123L)
        assertNotNull(caps)
        caps!!
        assertEquals("qwen/qwen3.8-27b", caps.personas["hexagon"]?.primaryModel)
        assertEquals(listOf("low", "high"), caps.levelsFor("hexagon"))
        assertEquals(listOf("low", "medium", "high"), caps.levelsFor("ventaxis"))
        assertFalse(caps.supportsLevel("hexagon", "medium"))
        assertTrue(caps.supportsLevel("ventaxis", "medium"))
        assertTrue(caps.fromServer)
    }

    @Test
    fun capabilitiesCacheHonoursFiveHourTtl() {
        val json = """{"personas":{"hexagon":{"primary_model":"qwen/qwen3.8-27b","reasoning_levels":["low"]}}}"""
        val now = System.currentTimeMillis()
        SecurePrefsManager.setAiCapabilities(context, json, now)
        val fresh = AiAssistantService.cachedCapabilities(context)
        assertNotNull("fresh cache must be returned", fresh)
        assertEquals(listOf("low"), fresh!!.levelsFor("hexagon"))

        // Older than the 5-hour window → treated as stale by cachedCapabilities
        // (capabilitiesOrDefaults still serves the cached map as an offline fallback).
        SecurePrefsManager.setAiCapabilities(context, json, now - AiAssistantService.CAPABILITIES_TTL_MS - 1)
        assertNull(AiAssistantService.cachedCapabilities(context))
        assertEquals(listOf("low"), AiAssistantService.capabilitiesOrDefaults(context).levelsFor("hexagon"))
    }
}
