package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.SecurePrefsManager
import com.example.data.repository.BlockedUser
import com.example.data.repository.ModerationError
import com.example.data.repository.ModerationRepository
import com.example.network.SupabaseHttp
import com.example.network.supabase.SupabaseConfig
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import timber.log.Timber
import java.util.Locale

/**
 * Contract tests for [ModerationRepository]: wire format of the SECURITY DEFINER
 * PostgREST RPCs (block_user / unblock_user / report_user / list_blocked_users)
 * and the blocked-state GET, local validation before any network call, typed
 * error mapping, cancellation and log hygiene.
 *
 * The repository resolves SupabaseConfig statically and owns its OkHttpClient;
 * following AvatarMetadataGuardTest, SupabaseConfig is mocked with mockkObject so
 * requests land on a local MockWebServer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModerationRepositoryTest {

    private lateinit var server: MockWebServer
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        SecurePrefsManager.clear(context)
        SecurePrefsManager.saveProfile(
            context,
            userId = OWNER_ID,
            username = "moderation-tester",
            phone = "+10000000000"
        )
        SecurePrefsManager.saveSupabaseTokens(context, ACCESS_TOKEN, "test-refresh-token")
        mockkObject(SupabaseConfig)
        every { SupabaseConfig.getBaseUrl() } returns server.url("/").toString().removeSuffix("/")
        every { SupabaseConfig.getAnonKey(any()) } returns ANON_KEY
    }

    @After
    fun tearDown() {
        unmockkObject(SupabaseConfig)
        server.shutdown()
        SecurePrefsManager.clear(context)
    }

    // ---------------------------------------------------------------------
    // Success paths / wire contract
    // ---------------------------------------------------------------------

    @Test
    fun `reportUser posts canonical headers and payload to report_user rpc`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"reported":true,"id":"report-123"}""")
        )

        val result = ModerationRepository(context)
            .reportUser("  $TARGET_ID  ", " SpAm ", "  rude behavior  ")

        result.assertSuccess()

        val request = server.takeRequest()
        assertEquals("POST", request.method.orEmpty())
        assertEquals("/rest/v1/rpc/report_user", request.path.orEmpty())
        assertEquals(ANON_KEY, request.getHeader("apikey").orEmpty())
        assertEquals("Bearer $ACCESS_TOKEN", request.getHeader("Authorization").orEmpty())
        assertTrue(
            "JSON Content-Type expected",
            request.getHeader("Content-Type").orEmpty().startsWith("application/json")
        )

        val body = JSONObject(request.body.readUtf8())
        assertEquals(TARGET_ID, body.getString("p_target"))
        assertEquals("spam", body.getString("p_reason"))
        assertEquals("rude behavior", body.getString("p_details"))
        assertTrue("p_message_id must be present", body.has("p_message_id"))
        assertTrue("p_message_id must be JSON null by default", body.isNull("p_message_id"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `reportUser trims and truncates details to 500 characters`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"reported":true,"id":"r-1"}""")
        )
        val details = "   " + "a".repeat(500) + "b".repeat(120) + "   "

        ModerationRepository(context).reportUser(TARGET_ID, "spam", details).assertSuccess()

        val body = JSONObject(server.takeRequest().body.readUtf8())
        val sent = body.getString("p_details")
        assertEquals(500, sent.length)
        assertEquals("a".repeat(500), sent)
    }

    @Test
    fun `reportUser sends trimmed messageId and maps blank to JSON null`() = runBlocking {
        val repository = ModerationRepository(context)

        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"reported":true,"id":"r-1"}""")
        )
        repository.reportUser(TARGET_ID, "spam", "details", messageId = "  msg-123  ")
            .assertSuccess()
        val sent = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("msg-123", sent.getString("p_message_id"))

        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"reported":true,"id":"r-2"}""")
        )
        repository.reportUser(TARGET_ID, "spam", "details", messageId = "   ")
            .assertSuccess()
        val blank = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue("p_message_id must be present", blank.has("p_message_id"))
        assertTrue("blank messageId must become JSON null", blank.isNull("p_message_id"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `reportUser truncates messageId to 128 characters`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"reported":true,"id":"r-1"}""")
        )
        val longId = "m".repeat(200)

        ModerationRepository(context)
            .reportUser(TARGET_ID, "spam", "details", messageId = longId)
            .assertSuccess()

        val sent = JSONObject(server.takeRequest().body.readUtf8()).getString("p_message_id")
        assertEquals(128, sent.length)
        assertEquals("m".repeat(128), sent)
    }

    @Test
    fun `reportUser accepts every whitelisted reason and lowercases it`() = runBlocking {
        val allowed = listOf("spam", "abuse", "scam", "impersonation", "other")
        assertEquals(allowed.toSet(), ModerationRepository.ALLOWED_REPORT_REASONS)

        val repository = ModerationRepository(context)
        for (reason in allowed) {
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("""{"reported":true,"id":"r-$reason"}""")
            )
            repository.reportUser(
                TARGET_ID,
                "  ${reason.uppercase(Locale.ROOT)}  ",
                "details"
            ).assertSuccess()
            val body = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(reason, body.getString("p_reason"))
        }
        assertEquals(allowed.size, server.requestCount)
    }

    @Test
    fun `blockUser posts p_blocked and succeeds when server confirms blocked true`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"blocked":true}"""))

        ModerationRepository(context).blockUser("  $TARGET_ID  ").assertSuccess()

        val request = server.takeRequest()
        assertEquals("POST", request.method.orEmpty())
        assertEquals("/rest/v1/rpc/block_user", request.path.orEmpty())
        assertEquals(ANON_KEY, request.getHeader("apikey").orEmpty())
        assertEquals("Bearer $ACCESS_TOKEN", request.getHeader("Authorization").orEmpty())
        assertEquals(TARGET_ID, JSONObject(request.body.readUtf8()).getString("p_blocked"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `unblockUser posts p_blocked and succeeds when server confirms blocked false`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"blocked":false}"""))

        ModerationRepository(context).unblockUser(TARGET_ID).assertSuccess()

        val request = server.takeRequest()
        assertEquals("POST", request.method.orEmpty())
        assertEquals("/rest/v1/rpc/unblock_user", request.path.orEmpty())
        assertEquals(ANON_KEY, request.getHeader("apikey").orEmpty())
        assertEquals("Bearer $ACCESS_TOKEN", request.getHeader("Authorization").orEmpty())
        assertEquals(TARGET_ID, JSONObject(request.body.readUtf8()).getString("p_blocked"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `listBlockedUsers posts list_blocked_users rpc and parses blocked user rows`() = runBlocking {
        val response = """
            [
              {"blocked_id":"$TARGET_ID","display_name":" Alice ","username":"alice","blocked_at":"2026-12-27T10:00:00Z"},
              {"blocked_id":"$OTHER_ID","display_name":null,"username":"   ","blocked_at":null},
              {"blocked_id":"","display_name":"skip","username":"skip","blocked_at":null},
              {"blocked_id":null,"display_name":"skip","username":"skip","blocked_at":null},
              {},
              "not-an-object"
            ]
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(response))

        val users = ModerationRepository(context).listBlockedUsers().getOrThrow()

        assertEquals(2, users.size)
        assertEquals(
            BlockedUser(TARGET_ID, "Alice", "alice", "2026-12-27T10:00:00Z"),
            users[0]
        )
        assertEquals(BlockedUser(OTHER_ID, null, null, null), users[1])

        val request = server.takeRequest()
        assertEquals("POST", request.method.orEmpty())
        assertEquals("/rest/v1/rpc/list_blocked_users", request.path.orEmpty())
        assertEquals(ANON_KEY, request.getHeader("apikey").orEmpty())
        assertEquals("Bearer $ACCESS_TOKEN", request.getHeader("Authorization").orEmpty())
        assertTrue(
            "JSON Content-Type expected",
            request.getHeader("Content-Type").orEmpty().startsWith("application/json")
        )
        assertEquals(0, JSONObject(request.body.readUtf8()).length())
    }

    @Test
    fun `listBlockedUsers accepts empty or null body as an empty list`() = runBlocking {
        val repository = ModerationRepository(context)
        for (body in listOf("", "   ", "null")) {
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))
            val result = repository.listBlockedUsers()
            assertTrue(
                "Expected success for body '$body', got ${result.exceptionOrNull()}",
                result.isSuccess
            )
            assertTrue(result.getOrThrow().isEmpty())
            server.takeRequest()
        }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `isBlockedByMe queries own blocked_users row and interprets the array`() = runBlocking {
        val repository = ModerationRepository(context)

        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""[{"blocked_id":"$TARGET_ID"}]""")
        )
        val blocked = repository.isBlockedByMe(TARGET_ID).getOrThrow()
        assertTrue("Non-empty array means blocked", blocked)

        val request = server.takeRequest()
        assertEquals("GET", request.method.orEmpty())
        assertEquals(
            "/rest/v1/blocked_users?blocker_id=eq.$OWNER_ID" +
                "&blocked_id=eq.$TARGET_ID&select=blocked_id&limit=1",
            request.path.orEmpty()
        )
        assertEquals(ANON_KEY, request.getHeader("apikey").orEmpty())
        assertEquals("Bearer $ACCESS_TOKEN", request.getHeader("Authorization").orEmpty())

        for (body in listOf("[]", "")) {
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))
            assertTrue(
                "Body '$body' means not blocked",
                !repository.isBlockedByMe(TARGET_ID).getOrThrow()
            )
            server.takeRequest()
        }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `empty or null success bodies are accepted as success`() = runBlocking {
        val repository = ModerationRepository(context)
        for (body in listOf("", "null", "  null  ")) {
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))
            repository.blockUser(TARGET_ID).assertSuccess()
            server.takeRequest()
        }
        assertEquals(3, server.requestCount)
    }

    // ---------------------------------------------------------------------
    // Contradictory / unreadable bodies
    // ---------------------------------------------------------------------

    @Test
    fun `blockUser rejects a contradictory blocked false flag`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"blocked":false}"""))

        ModerationRepository(context).blockUser(TARGET_ID)
            .assertFailure(ModerationError.ActionFailed)
    }

    @Test
    fun `unblockUser rejects a contradictory blocked true flag`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"blocked":true}"""))

        ModerationRepository(context).unblockUser(TARGET_ID)
            .assertFailure(ModerationError.ActionFailed)
    }

    @Test
    fun `reportUser rejects a contradictory reported false flag`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"reported":false,"id":"r-1"}""")
        )

        ModerationRepository(context).reportUser(TARGET_ID, "spam", "details")
            .assertFailure(ModerationError.ActionFailed)
    }

    @Test
    fun `unreadable json success body maps to ActionFailed`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>not json</html>"))

        ModerationRepository(context).reportUser(TARGET_ID, "spam", "details")
            .assertFailure(ModerationError.ActionFailed)

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `listBlockedUsers maps unreadable or non-array body to ActionFailed`() = runBlocking {
        val repository = ModerationRepository(context)
        for (body in listOf("not-json", "{}")) {
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))
            repository.listBlockedUsers().assertFailure(ModerationError.ActionFailed)
            server.takeRequest()
        }
        assertEquals(2, server.requestCount)
    }

    // ---------------------------------------------------------------------
    // Local validation (must never hit the network)
    // ---------------------------------------------------------------------

    @Test
    fun `invalid user id is rejected locally before any network call`() = runBlocking {
        val repository = ModerationRepository(context)
        val invalidIds = listOf(
            "",
            "   ",
            "not-a-uuid",
            "11111111-1111-1111-1111-11111111111",
            "11111111-1111-1111-1111-1111111111111",
            "11111111-1111-1111-1111-11111111111g",
            "11111111111111111111111111111111"
        )
        for (id in invalidIds) {
            repository.blockUser(id).assertFailure(ModerationError.InvalidUserId)
            repository.unblockUser(id).assertFailure(ModerationError.InvalidUserId)
            repository.reportUser(id, "spam", "details")
                .assertFailure(ModerationError.InvalidUserId)
            repository.isBlockedByMe(id).assertFailure(ModerationError.InvalidUserId)
        }
        // Identity validation runs before reason validation.
        repository.reportUser("bad-id", "not-a-reason", "details")
            .assertFailure(ModerationError.InvalidUserId)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `self-targeted actions are rejected locally`() = runBlocking {
        SecurePrefsManager.saveProfile(
            context,
            userId = TARGET_ID,
            username = "owner-is-target",
            phone = "+10000000001"
        )
        val repository = ModerationRepository(context)

        repository.blockUser(TARGET_ID_UPPER).assertFailure(ModerationError.InvalidTarget)
        repository.unblockUser("  $TARGET_ID  ").assertFailure(ModerationError.InvalidTarget)
        repository.reportUser(TARGET_ID_UPPER, "spam", "details")
            .assertFailure(ModerationError.InvalidTarget)

        assertEquals(0, server.requestCount)
    }

    @Test
    fun `reason outside the whitelist is rejected locally before any network call`() = runBlocking {
        val repository = ModerationRepository(context)
        for (reason in listOf("", "   ", "harassment", "spam!", "hate speech", "spam,abuse")) {
            repository.reportUser(TARGET_ID, reason, "details")
                .assertFailure(ModerationError.InvalidReason)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `repository without context fails closed with NotSignedIn`() = runBlocking {
        val repository = ModerationRepository(null)

        repository.blockUser(TARGET_ID).assertFailure(ModerationError.NotSignedIn)
        repository.unblockUser(TARGET_ID).assertFailure(ModerationError.NotSignedIn)
        repository.reportUser(TARGET_ID, "spam", "details")
            .assertFailure(ModerationError.NotSignedIn)
        repository.listBlockedUsers().assertFailure(ModerationError.NotSignedIn)
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.NotSignedIn)

        assertEquals(0, server.requestCount)
    }

    @Test
    fun `isBlockedByMe requires a valid locally stored user id`() = runBlocking {
        val repository = ModerationRepository(context)

        SecurePrefsManager.saveProfile(context, userId = "not-a-uuid", username = "x", phone = "y")
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.NotSignedIn)

        SecurePrefsManager.saveProfile(context, userId = "", username = "", phone = "")
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.NotSignedIn)

        assertEquals(0, server.requestCount)
    }

    @Test
    fun `missing access token fails closed with NotSignedIn without network`() = runBlocking {
        SecurePrefsManager.clearTokensOnly(context)
        val repository = ModerationRepository(context)

        repository.blockUser(TARGET_ID).assertFailure(ModerationError.NotSignedIn)
        repository.listBlockedUsers().assertFailure(ModerationError.NotSignedIn)
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.NotSignedIn)

        assertEquals(0, server.requestCount)
    }

    @Test
    fun `missing anon key fails with ActionFailed without network`() = runBlocking {
        every { SupabaseConfig.getAnonKey(any()) } returns ""
        val repository = ModerationRepository(context)

        repository.blockUser(TARGET_ID).assertFailure(ModerationError.ActionFailed)
        repository.listBlockedUsers().assertFailure(ModerationError.ActionFailed)
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.ActionFailed)

        assertEquals(0, server.requestCount)
    }

    // ---------------------------------------------------------------------
    // HTTP error mapping
    // ---------------------------------------------------------------------

    @Test
    fun `http status codes and PostgREST error bodies map to typed errors`() = runBlocking {
        val repository = ModerationRepository(context)
        val cases = listOf(
            Triple(401, """{"message":"invalid token"}""", ModerationError.NotSignedIn),
            Triple(403, """{"message":"row-level security"}""", ModerationError.AccessDenied),
            Triple(
                403,
                """{"code":"42501","message":"authentication required"}""",
                ModerationError.NotSignedIn
            ),
            Triple(
                429,
                """{"code":"PT429","message":"report_rate_limit_exceeded"}""",
                ModerationError.RateLimited
            ),
            // report_user PT429 can surface as HTTP 400 through a proxy/gateway.
            Triple(
                400,
                """{"code":"PT429","message":"report_rate_limit_exceeded"}""",
                ModerationError.RateLimited
            ),
            Triple(
                400,
                """{"message":"report_rate_limit_exceeded"}""",
                ModerationError.RateLimited
            ),
            Triple(
                400,
                """{"code":"22023","message":"invalid report reason"}""",
                ModerationError.InvalidReason
            ),
            Triple(
                400,
                """{"code":"22023","message":"invalid message"}""",
                ModerationError.ActionFailed
            ),
            Triple(
                400,
                """{"code":"P0001","message":"report_failed"}""",
                ModerationError.ActionFailed
            ),
            Triple(
                404,
                """{"code":"PGRST202","message":"function not found"}""",
                ModerationError.ActionFailed
            ),
            Triple(409, """{"code":"23505","message":"duplicate"}""", ModerationError.ActionFailed),
            Triple(500, """{"message":"internal"}""", ModerationError.ServerUnavailable),
            Triple(503, "", ModerationError.ServerUnavailable)
        )
        for ((status, body, expected) in cases) {
            server.enqueue(MockResponse().setResponseCode(status).setBody(body))
            repository.blockUser(TARGET_ID).assertFailure(expected)
            assertEquals("/rest/v1/rpc/block_user", server.takeRequest().path.orEmpty())
        }
    }

    @Test
    fun `listBlockedUsers and isBlockedByMe map http errors`() = runBlocking {
        val repository = ModerationRepository(context)

        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"jwt expired"}"""))
        repository.listBlockedUsers().assertFailure(ModerationError.NotSignedIn)
        server.takeRequest()

        server.enqueue(
            MockResponse().setResponseCode(403)
                .setBody("""{"code":"42501","message":"authentication required"}""")
        )
        repository.listBlockedUsers().assertFailure(ModerationError.NotSignedIn)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"message":"boom"}"""))
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.ServerUnavailable)
        server.takeRequest()

        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"code":"PT429","message":"report_rate_limit_exceeded"}""")
        )
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.RateLimited)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(200).setBody("not-json"))
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.ActionFailed)
        server.takeRequest()

        assertEquals(5, server.requestCount)
    }

    @Test
    fun `connection failure maps to NoConnection`() = runBlocking {
        val deadServer = MockWebServer()
        deadServer.start()
        val deadPort = deadServer.port
        deadServer.shutdown()
        every { SupabaseConfig.getBaseUrl() } returns "http://127.0.0.1:$deadPort"

        val repository = ModerationRepository(context)
        repository.blockUser(TARGET_ID).assertFailure(ModerationError.NoConnection)
        repository.isBlockedByMe(TARGET_ID).assertFailure(ModerationError.NoConnection)
    }

    // ---------------------------------------------------------------------
    // Cancellation and log hygiene
    // ---------------------------------------------------------------------

    @Test
    fun `cancellation propagates instead of being mapped to ActionFailed`() = runBlocking {
        mockkObject(SupabaseHttp)
        try {
            every {
                SupabaseHttp.jsonRequest(any(), any(), any(), any(), any())
            } throws CancellationException("cancelled")

            val outcome = runCatching {
                ModerationRepository(context).blockUser(TARGET_ID)
            }
            val thrown = outcome.exceptionOrNull()
            assertTrue(
                "Expected CancellationException, got $thrown",
                thrown is CancellationException
            )
        } finally {
            unmockkObject(SupabaseHttp)
        }
    }

    @Test
    fun `http error logging contains status code only and never token target or body`() = runBlocking {
        val tree = RecordingTree()
        Timber.plant(tree)
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(500)
                    .setBody("body-canary $ACCESS_TOKEN $TARGET_ID")
            )

            ModerationRepository(context).reportUser(TARGET_ID, "spam", "details")
                .assertFailure(ModerationError.ServerUnavailable)

            val logs = tree.entries.joinToString("\n")
            assertTrue("Expected a status-only warning, got: $logs", logs.contains("HTTP 500"))
            assertTrue("Access token must not be logged", !logs.contains(ACCESS_TOKEN))
            assertTrue("Target user id must not be logged", !logs.contains(TARGET_ID))
            assertTrue("Response body must not be logged", !logs.contains("body-canary"))
        } finally {
            Timber.uproot(tree)
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private fun <T> Result<T>.assertSuccess(): T {
        assertTrue("Expected success, but was ${exceptionOrNull()}", isSuccess)
        return getOrThrow()
    }

    private fun <T> Result<T>.assertFailure(expected: ModerationError) {
        assertTrue("Expected failure $expected, but was success", isFailure)
        assertEquals(expected, exceptionOrNull())
    }

    private class RecordingTree : Timber.Tree() {
        val entries = mutableListOf<String>()

        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            entries.add(message)
            if (t != null) entries.add(t.toString())
        }
    }

    private companion object {
        const val OWNER_ID = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        const val TARGET_ID = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
        const val TARGET_ID_UPPER = "BBBBBBBB-BBBB-BBBB-BBBB-BBBBBBBBBBBB"
        const val OTHER_ID = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        const val ACCESS_TOKEN = "test-access-token-canary"
        const val ANON_KEY = "public-test-key"
    }
}
