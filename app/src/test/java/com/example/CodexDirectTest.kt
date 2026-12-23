package com.example

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.data.codex.CodexAuthClient
import com.example.data.codex.CodexAuthStore
import com.example.data.codex.CodexCredentials
import com.example.data.codex.CodexDeviceChallenge
import com.example.data.codex.CodexResponsesClient
import com.example.data.codex.readCodexStream
import com.example.data.hermes.ChatMessage
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class CodexDirectTest {
    private fun reply(request: Request, body: String, code: Int = 200, type: String = "application/json") =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .header("Content-Type", type).body(body.toResponseBody(type.toMediaType())).build()

    private fun client(block: (Request) -> Response): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { block(it.request()) }
        // No fixture is allowed to fall through to a real network connection.
        .addInterceptor { throw AssertionError("Unexpected network access") }.build()

    private fun jwt(claims: JSONObject): String = "header." + Base64.encodeToString(claims.toString().toByteArray(),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) + ".signature"

    private fun tokens(account: String = "account-fixture", access: String? = null, refresh: String = "refresh-fixture") = JSONObject()
        .put("access_token", access ?: jwt(JSONObject().put("exp", System.currentTimeMillis() / 1000 + 3600)))
        .put("refresh_token", refresh).put("expires_in", 3600)
        .put("id_token", jwt(JSONObject().put("email", "fixture@example.invalid").put("https://api.openai.com/auth",
            JSONObject().put("chatgpt_account_id", account).put("chatgpt_plan_type", "plus"))))

    private fun credentials(access: String = "access-fixture", expires: Long = System.currentTimeMillis() + 3_600_000) =
        CodexCredentials(access, "refresh-fixture", "", "account-fixture", expires)

    private class Fixture {
        var profile = "profile-a"
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences("codex-fixture-${java.util.UUID.randomUUID()}", Context.MODE_PRIVATE)
        val store = CodexAuthStore(prefs, { raw -> "encrypted:" + Base64.encodeToString(raw.toByteArray(), Base64.NO_WRAP) },
            { encrypted -> String(Base64.decode(encrypted.removePrefix("encrypted:"), Base64.NO_WRAP)) }, { profile })
    }

    @Test fun performsOfficialDeviceFlowAndSingleUseCodeExchangeWithoutExposingSecrets() = runBlocking {
        val requests = mutableListOf<Request>()
        val bodies = mutableListOf<String>()
        val auth = CodexAuthClient(client { request ->
            requests.add(request)
            val text = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            bodies.add(text)
            when (requests.size) {
                1 -> reply(request, """{"device_auth_id":"device-secret","user_code":"ABCD-EFGH","interval":"1"}""")
                2 -> reply(request, """{"authorization_code":"one-use-code","code_verifier":"verifier-secret","code_challenge":"challenge"}""")
                3 -> reply(request, tokens().toString())
                else -> throw AssertionError("Unexpected request")
            }
        })
        val challenge = auth.start()
        assertEquals("https://auth.openai.com/codex/device", challenge.verificationUrl)
        assertEquals("ABCD-EFGH", challenge.userCode)
        assertEquals(1_000L, challenge.intervalMillis)
        assertFalse(challenge.toString().contains("ABCD"))
        val result = auth.await(challenge)
        assertEquals("account-fixture", result.accountId)
        assertEquals("fixture@example.invalid", result.displayName)
        assertFalse(result.toString().contains("refresh-fixture"))
        assertEquals(listOf("/api/accounts/deviceauth/usercode", "/api/accounts/deviceauth/token", "/oauth/token"), requests.map { it.url.encodedPath })
        assertEquals(CodexAuthClient.CLIENT_ID, JSONObject(bodies[0]).getString("client_id"))
        assertEquals("device-secret", JSONObject(bodies[1]).getString("device_auth_id"))
        assertTrue(bodies[2].contains("grant_type=authorization_code"))
        assertTrue(bodies[2].contains("redirect_uri=https%3A%2F%2Fauth.openai.com%2Fdeviceauth%2Fcallback"))
        assertTrue(bodies[2].contains("code_verifier=verifier-secret"))
        assertTrue(runCatching { auth.await(challenge) }.isFailure)
        assertEquals(3, requests.size)
    }

    @Test fun pendingPollingWaitsAndCancellationStopsBeforeAnotherRequest() = runBlocking {
        val calls = AtomicInteger()
        val polled = CompletableDeferred<Unit>()
        val auth = CodexAuthClient(client { request ->
            calls.incrementAndGet()
            polled.complete(Unit)
            reply(request, "{}", 403)
        })
        val challenge = CodexDeviceChallenge("code", "https://auth.openai.com/codex/device", System.currentTimeMillis() + 60_000,
            "secret", 30_000, System.nanoTime() + TimeUnit.MINUTES.toNanos(1))
        val waiting = async { auth.await(challenge) }
        withTimeout(3_000) { polled.await() }
        withTimeout(3_000) { waiting.cancelAndJoin() }
        assertTrue(waiting.isCancelled)
        assertEquals(1, calls.get())
        val expired = CodexDeviceChallenge("code", challenge.verificationUrl, 0, "secret", 1_000, System.nanoTime() - 1)
        assertTrue(runCatching { auth.await(expired) }.isFailure)
        assertEquals(1, calls.get())
    }

    @Test fun refreshUsesJsonAndRejectsAccountChangesWithoutEchoingErrorBodies() = runBlocking {
        var calls = 0
        val auth = CodexAuthClient(client { request ->
            val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            assertEquals("refresh_token", body.getString("grant_type"))
            assertEquals(CodexAuthClient.CLIENT_ID, body.getString("client_id"))
            assertEquals("refresh-fixture", body.getString("refresh_token"))
            if (++calls == 1) reply(request, tokens(access = "rotated-access", refresh = "rotated-refresh").toString())
            else if (calls == 2) reply(request, tokens(account = "different-account").toString())
            else reply(request, """{"error":"refresh-fixture bearer-secret"}""", 401)
        })
        val refreshed = auth.refresh(credentials())
        assertEquals("rotated-access", refreshed.accessToken)
        assertEquals("rotated-refresh", refreshed.refreshToken)
        assertTrue(runCatching { auth.refresh(credentials()) }.isFailure)
        val error = runCatching { auth.refresh(credentials()) }.exceptionOrNull()!!
        assertFalse(error.toString().contains("refresh-fixture"))
        assertFalse(error.toString().contains("bearer-secret"))
    }

    @Test fun profileStoreUsesOpaqueReferencesAndInvalidatesOldOrClearedRefreshes() {
        val fixture = Fixture()
        val original = credentials()
        val reference = fixture.store.save("profile-a", original)
        assertTrue(reference.startsWith("codex:"))
        assertFalse(reference.contains("access-fixture"))
        assertFalse(fixture.prefs.all.values.joinToString().contains("refresh-fixture"))
        assertEquals(reference, fixture.store.reference("profile-a"))
        assertEquals("access-fixture", fixture.store.read("profile-a")!!.accessToken)
        fixture.profile = "profile-b"
        assertNull(fixture.store.load(reference))
        assertNull(fixture.store.reference("profile-a"))
        assertFalse(fixture.store.saveRefreshed(reference, original, credentials("rotated")))
        fixture.profile = "profile-a"
        val replacement = fixture.store.save("profile-a", credentials("replacement"))
        assertNull(fixture.store.load(reference))
        assertFalse(fixture.store.saveRefreshed(reference, original, credentials("late")))
        fixture.store.clear(replacement)
        assertNull(fixture.store.load(replacement))
        assertFalse(fixture.store.saveRefreshed(replacement, credentials("replacement"), credentials("late")))
        fixture.store.save("profile-a", original)
        fixture.store.clearProfile("profile-a")
        assertNull(fixture.store.reference("profile-a"))
        fixture.store.save("profile-a", original)
        fixture.store.clearAll()
        assertTrue(fixture.prefs.all.isEmpty())
    }

    @Test fun catalogAndResponsesUseFixedOriginsAccountHeadersAndNativeSse() = runBlocking {
        val fixture = Fixture()
        val reference = fixture.store.save("profile-a", credentials())
        val requests = mutableListOf<Request>()
        val usage = mutableListOf<JSONObject?>()
        val deltas = mutableListOf<String>()
        var body = JSONObject()
        val transport = CodexResponsesClient(fixture.store, baseClient = client { request ->
            requests.add(request)
            assertEquals("chatgpt.com", request.url.host)
            assertEquals("Bearer access-fixture", request.header("Authorization"))
            assertEquals("account-fixture", request.header("ChatGPT-Account-Id"))
            when (requests.size) {
                1 -> reply(request, """{"models":[{"slug":"available","visibility":"list"},{"slug":"hidden","visibility":"hide"}]}""")
                2 -> {
                    body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                    reply(request, ": keepalive\r\n\r\ndata: {\"type\":\"response.output_text.delta\",\"delta\":\"Halo \"}\r\n\r\n" +
                        "data: {\"type\":\"response.output_text.delta\",\"delta\":\"dunia\"}\n\n" +
                        "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"model\":\"available\",\"usage\":{\"input_tokens\":7,\"output_tokens\":2}}}\n\n",
                        type = "text/event-stream")
                }
                else -> throw AssertionError("Unexpected request")
            }
        })
        assertEquals(listOf("available"), transport.listModels(reference).getOrThrow())
        assertNotNull(requests[0].url.queryParameter("client_version"))
        assertEquals("Halo dunia", transport.sendMessages(reference, "available", listOf(ChatMessage(role = "user", content = "Halo")),
            "System instruction", "high", onDelta = { deltas.add(it) }, onUsage = { u, model -> usage.add(u); assertEquals("available", model) }).getOrThrow())
        assertEquals(listOf("Halo ", "dunia"), deltas)
        assertEquals(7, usage.single()!!.getInt("input_tokens"))
        assertTrue(body.getBoolean("stream"))
        assertFalse(body.getBoolean("store"))
        // Standard Responses models take top-level instructions, like the Codex CLI.
        assertEquals("System instruction", body.getString("instructions"))
        val first = body.getJSONArray("input").getJSONObject(0)
        assertEquals("user", first.getString("role"))
        assertEquals("input_text", first.getJSONArray("content").getJSONObject(0).getString("type"))
        assertEquals("high", body.getJSONObject("reasoning").getString("effort"))
        assertEquals("auto", body.getJSONObject("reasoning").getString("summary"))
        assertEquals("reasoning.encrypted_content", body.getJSONArray("include").getString(0))
        assertEquals("/backend-api/codex/responses", requests[1].url.encodedPath)
    }

    @Test fun neverReplaysAfterBodyDeliveryOrServerFailureAndDoesNotFollowRedirects() = runBlocking {
        val fixture = Fixture()
        val reference = fixture.store.save("profile-a", credentials())
        val calls = AtomicInteger()
        val transport = CodexResponsesClient(fixture.store, baseClient = client { request ->
            Buffer().also { request.body!!.writeTo(it) }
            when (calls.incrementAndGet()) {
                1 -> throw IOException("access-fixture request may already be delivered")
                2 -> reply(request, "access-fixture", 503)
                3 -> reply(request, "", 307).newBuilder().header("Location", "https://untrusted.example.invalid/responses").build()
                else -> throw AssertionError("Generation replayed")
            }
        })
        repeat(3) {
            val result = transport.sendMessages(reference, "model", listOf(ChatMessage(role = "user", content = "hi")), "system")
            assertTrue(result.isFailure)
            assertFalse(result.exceptionOrNull().toString().contains("access-fixture"))
        }
        assertEquals(3, calls.get())
        fixture.store.clear(reference)
        assertTrue(transport.sendMessages(reference, "model", listOf(ChatMessage(role = "user", content = "hi")), "system").isFailure)
        assertEquals(3, calls.get())
    }

    @Test fun logoutDuringRefreshCannotResurrectTheCredentialOrSendGeneration() = runBlocking {
        val fixture = Fixture()
        val reference = fixture.store.save("profile-a", credentials(expires = 0))
        val calls = AtomicInteger()
        val auth = CodexAuthClient(client { request ->
            calls.incrementAndGet()
            fixture.store.clear(reference)
            reply(request, tokens(access = "new-access").toString())
        })
        val transport = CodexResponsesClient(fixture.store, auth, client { throw AssertionError("Generation after logout") })
        assertTrue(transport.sendMessages(reference, "model", listOf(ChatMessage(role = "user", content = "hi")), "system").isFailure)
        assertNull(fixture.store.load(reference))
        assertEquals(1, calls.get())
    }

    @Test fun changedConnectionStopsLateStreamAndUsageWithoutAnotherGeneration() = runBlocking {
        val fixture = Fixture()
        val reference = fixture.store.save("profile-a", credentials())
        val calls = AtomicInteger()
        var current = true
        var usage = false
        val deltas = mutableListOf<String>()
        val transport = CodexResponsesClient(fixture.store, baseClient = client { request ->
            calls.incrementAndGet()
            reply(request, "data: {\"type\":\"response.output_text.delta\",\"delta\":\"first\"}\n\n" +
                "data: {\"type\":\"response.output_text.delta\",\"delta\":\"late\"}\n\n" +
                "data: {\"type\":\"response.completed\",\"response\":{\"usage\":{\"input_tokens\":1,\"output_tokens\":2}}}\n\n",
                type = "text/event-stream")
        })
        val result = transport.sendMessages(reference, "model", listOf(ChatMessage(role = "user", content = "hi")), "system",
            onDelta = { deltas.add(it); current = false }, onUsage = { _, _ -> usage = true }, currentConnection = { current })
        assertTrue(result.isFailure)
        assertEquals(listOf("first"), deltas)
        assertFalse(usage)
        assertEquals(1, calls.get())
        assertTrue(transport.sendMessages(reference, "model", listOf(ChatMessage(role = "user", content = "hi")), "system",
            currentConnection = { false }).isFailure)
        assertEquals(1, calls.get())
    }

    @Test fun sseRequiresCompletionAndHandlesMultilineAndFinalEventAtEof() {
        val deltas = mutableListOf<String>()
        assertEquals("done", readCodexStream(Buffer().writeUtf8("\uFEFFdata: {\"type\":\"response.completed\",\n" +
            "data: \"response\":{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"done\"}]}]}}"), onDelta = { deltas.add(it) }))
        assertEquals(listOf("done"), deltas)
        assertTrue(runCatching { readCodexStream(Buffer().writeUtf8("data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n")) }.isFailure)
        assertTrue(runCatching { readCodexStream(Buffer().writeUtf8("data: {\"type\":\"response.failed\",\"error\":\"secret\"}\n\n")) }.exceptionOrNull().toString().let { !it.contains("secret") })
    }

    private fun stream(text: String) = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"$text\"}\n\n" +
        "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n"

    @Test fun liteModelsFollowTheCatalogAndCodexIdentityHeaders() = runBlocking {
        val fixture = Fixture()
        val reference = fixture.store.save("profile-a", credentials())
        val bodies = mutableListOf<Pair<Request, JSONObject>>()
        val transport = CodexResponsesClient(fixture.store, baseClient = client { request ->
            if (request.url.encodedPath.endsWith("/models")) {
                assertEquals(com.example.data.codex.CODEX_CLIENT_VERSION, request.url.queryParameter("client_version"))
                reply(request, """{"models":[{"slug":"lite-model","use_responses_lite":true},{"slug":"full-model","use_responses_lite":false}]}""")
            } else {
                bodies += request to JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                reply(request, stream("ok"), type = "text/event-stream")
            }
        })
        transport.listModels(reference).getOrThrow()
        transport.sendMessages(reference, "lite-model", listOf(ChatMessage(role = "user", content = "Hi")), "Be brief", "minimal").getOrThrow()
        transport.sendMessages(reference, "full-model", listOf(ChatMessage(role = "user", content = "Hi")), "Be brief").getOrThrow()
        val (liteRequest, lite) = bodies[0]
        assertEquals("true", liteRequest.header("x-openai-internal-codex-responses-lite"))
        assertEquals(com.example.data.codex.CODEX_CLIENT_VERSION, liteRequest.header("version"))
        assertNotNull(liteRequest.header("session_id"))
        assertFalse(lite.has("tools"))
        assertFalse(lite.getBoolean("parallel_tool_calls"))
        // The lite endpoint rejects requests without reasoning.context = all_turns.
        assertEquals("low", lite.getJSONObject("reasoning").getString("effort"))
        assertEquals("all_turns", lite.getJSONObject("reasoning").getString("context"))
        assertEquals("", lite.getString("instructions"))
        val prefix = lite.getJSONArray("input")
        assertEquals("additional_tools", prefix.getJSONObject(0).getString("type"))
        assertEquals(0, prefix.getJSONObject(0).getJSONArray("tools").length())
        assertEquals("developer", prefix.getJSONObject(1).getString("role"))
        assertEquals("Be brief", prefix.getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("text"))
        assertEquals("user", prefix.getJSONObject(2).getString("role"))
        assertEquals("reasoning.encrypted_content", lite.getJSONArray("include").getString(0))
        // Without a chosen effort, lite defaults to medium like the CLI.
        transport.sendMessages(reference, "lite-model", listOf(ChatMessage(role = "user", content = "Hi")), "").getOrThrow()
        assertEquals("medium", bodies[2].second.getJSONObject("reasoning").getString("effort"))
        assertEquals("all_turns", bodies[2].second.getJSONObject("reasoning").getString("context"))
        val (fullRequest, full) = bodies[1]
        assertNull(fullRequest.header("x-openai-internal-codex-responses-lite"))
        assertEquals(0, full.getJSONArray("tools").length())
        assertEquals("Be brief", full.getString("instructions"))
        assertFalse(full.getJSONObject("reasoning").has("context"))
        assertEquals("user", full.getJSONArray("input").getJSONObject(0).getString("role"))
    }

    @Test fun streamsWithoutContentTypeAreReadAndRejectionsExplainTheReason() = runBlocking {
        val fixture = Fixture()
        val reference = fixture.store.save("profile-a", credentials())
        var mode = 0
        val transport = CodexResponsesClient(fixture.store, baseClient = client { request ->
            when (mode) {
                0 -> Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                    .body(stream("tanpa header").toResponseBody(null)).build()
                1 -> reply(request, """{"detail":"Unsupported model for this account"}""")
                2 -> reply(request, "<html>challenge</html>", type = "text/html")
                else -> reply(request, """{"error":{"code":"model_not_found","message":"The model does not exist"}}""", code = 400)
            }
        })
        val hi = listOf(ChatMessage(role = "user", content = "Hi"))
        assertEquals("tanpa header", transport.sendMessages(reference, "m", hi, "").getOrThrow())
        mode = 1
        assertTrue(transport.sendMessages(reference, "m", hi, "").exceptionOrNull()!!.message!!.contains("Unsupported model for this account"))
        mode = 2
        assertTrue(transport.sendMessages(reference, "m", hi, "").exceptionOrNull()!!.message!!.contains("halaman web"))
        mode = 3
        val error = transport.sendMessages(reference, "m", hi, "").exceptionOrNull()!!.message!!
        assertTrue(error, error.contains("model_not_found") && error.contains("HTTP 400"))
        assertFalse(error.contains("access-fixture"))
    }

    @Test fun browserLoginUsesPkceAndAcceptsOnlyItsOwnCallback() = runBlocking {
        var form = ""
        val auth = CodexAuthClient(client { request ->
            assertEquals("/oauth/token", request.url.encodedPath)
            form = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            reply(request, tokens().toString())
        })
        val login = auth.beginBrowserLogin()
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("x").build().resolve(login.authorizeUrl)!!
        assertEquals("auth.openai.com", url.host)
        assertEquals(CodexAuthClient.REDIRECT_URI, url.queryParameter("redirect_uri"))
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertEquals(CodexAuthClient.CLIENT_ID, url.queryParameter("client_id"))
        val state = url.queryParameter("state")!!
        val challenge = url.queryParameter("code_challenge")!!

        val wrong = runCatching { auth.finishBrowserLogin(login, "http://localhost:1455/auth/callback?code=abc&state=other") }
        assertTrue(wrong.exceptionOrNull()!!.message!!.contains("percobaan login lain"))
        val denied = runCatching { auth.finishBrowserLogin(login, "http://localhost:1455/auth/callback?error=access_denied&state=$state") }
        assertTrue(denied.exceptionOrNull()!!.message!!.contains("ditolak"))
        assertEquals("", form)

        val credentials = auth.finishBrowserLogin(login, "http://localhost:1455/auth/callback?code=the-code&scope=x&state=$state")
        assertEquals("account-fixture", credentials.accountId)
        val fields = form.split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        assertEquals("authorization_code", fields["grant_type"])
        assertEquals("the-code", fields["code"])
        val verifier = fields["code_verifier"]!!
        val expected = Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        assertEquals(challenge, expected)
        // The authorization code is single-use.
        assertTrue(runCatching { auth.finishBrowserLogin(login, "?code=again&state=$state") }.isFailure)
    }

    @Test fun callbackServerCatchesTheRedirectOnLoopbackOnly() = runBlocking {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val server = com.example.data.codex.CodexCallbackServer(port)
        server.open()
        val waiting = async(kotlinx.coroutines.Dispatchers.IO) { server.await() }
        java.net.Socket("127.0.0.1", port).use { socket ->
            socket.getOutputStream().write("GET /favicon.ico HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            assertTrue(socket.getInputStream().bufferedReader().readLine().contains("404"))
        }
        java.net.Socket("127.0.0.1", port).use { socket ->
            socket.getOutputStream().write("GET /auth/callback?code=c&state=s HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            assertTrue(socket.getInputStream().bufferedReader().readLine().contains("200"))
        }
        assertEquals("http://localhost:$port/auth/callback?code=c&state=s", withTimeout(5000) { waiting.await() })
        assertTrue(runCatching { java.net.Socket("127.0.0.1", port).close() }.isFailure)
    }
}
