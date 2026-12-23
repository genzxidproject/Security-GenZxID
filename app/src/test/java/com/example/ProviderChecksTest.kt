package com.example

import com.example.data.agent.Outcome
import com.example.data.hermes.*
import com.example.data.model.ServerConfig
import com.example.data.preferences.AppPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProviderChecksTest {
    private val config = ServerConfig("lab.invalid", 22, "reader", "placeholder", hermesModel = "mock")
    private fun call(name: String = "server_metrics", id: String = "call_1", args: String = "{}") = JSONObject()
        .put("id", id).put("type", "function").put("function", JSONObject().put("name", name).put("arguments", args))
    private fun batch(vararg calls: JSONObject) = JSONObject().put("choices", JSONArray().put(JSONObject()
        .put("finish_reason", "tool_calls").put("message", JSONObject().put("role", "assistant").put("tool_calls", JSONArray(calls.toList())))))
    private suspend fun ProviderChecks.next() = withTimeout(5000) { review.filterNotNull().first() }

    @Test fun supervisedToolRoundTripsBothProtocolsOnlyAfterOneFreshTap() = runBlocking {
        for (claude in listOf(false, true)) MockWebServer().use { server ->
            val target = config.copy(hermesBaseUrl = server.url("/v1").toString(), hermesApiKey = "fixture", hermesProvider = if (claude) "claude" else "custom")
            val response = if (claude) """{"role":"assistant","stop_reason":"tool_use","content":[{"type":"tool_use","id":"call_1","name":"server_metrics","input":{}}]}"""
                else batch(call().put("extra_content", JSONObject().put("google", JSONObject().put("thought_signature", "opaque")))).toString()
            server.enqueue(MockResponse().setBody(response))
            server.enqueue(MockResponse().setBody(if (claude) """{"content":[{"type":"text","text":"Done"}]}""" else """{"choices":[{"message":{"content":"Done"}}]}"""))
            var executions = 0
            val checks = ProviderChecks(target, { true }) { tool, guard ->
                guard(); assertEquals(ProviderCheck.SYSTEM, tool); executions++; """{"cpu_percent":33}"""
            }
            val old = Any(); val screen = Any()
            checks.attach(old)
            var samples = 0
            val reply = async { HermesApiClient().sendMessage("check", emptyList(), target, checks = checks, onUsage = { _, _ -> samples++ }) }
            val review = checks.next()
            assertEquals(1, server.requestCount); assertEquals(0, executions)
            checks.detach(old)
            assertFalse(checks.decide(review, old, true))
            checks.attach(screen)
            assertFalse(checks.decide(CheckReview(ProviderCheck.SYSTEM), screen, true))
            assertFalse(checks.decide(review, old, true))
            assertTrue(checks.decide(review, screen, true))
            assertFalse(checks.decide(review, screen, true))
            assertEquals("Done", reply.await().getOrThrow()); assertEquals(1, executions); assertEquals(2, samples)
            assertEquals(Outcome.DONE, checks.steps.value.single().result)
            val initial = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(2, initial.getJSONArray("tools").length())
            assertFalse(initial.toString().contains("cpu_percent"))
            val posted = server.takeRequest().body.readUtf8()
            listOf("lab.invalid", "reader@", "placeholder", "fixture").forEach { assertFalse(posted.contains(it)) }
            val messages = JSONObject(posted).getJSONArray("messages")
            val last = messages.getJSONObject(messages.length() - 1)
            assertEquals(if (claude) "user" else "tool", last.getString("role"))
            val block = if (claude) last.getJSONArray("content").getJSONObject(0) else last
            assertEquals("call_1", block.getString(if (claude) "tool_use_id" else "tool_call_id"))
            assertEquals(33, JSONObject(block.getString("content")).getInt("cpu_percent"))
            if (!claude) assertTrue(posted.contains("opaque"))
        }
    }

    @Test fun dockerReviewWorksAcrossGoogleRouterAndCustomWithoutChangingTheSavedId() = runBlocking {
        for ((provider, path, saved) in listOf(Triple("google", "/v1beta/openai", "models/gemini-3.5-flash"),
            Triple("openrouter", "/api/v1", "google/gemini-3.5-flash"), Triple("custom", "/v1", "cx/gpt-6-example"))) {
            MockWebServer().use { server ->
                val api = HermesApiClient()
                val target = config.copy(hermesBaseUrl = server.url(path).toString(), hermesApiKey = "mock", hermesProvider = provider, hermesModel = saved)
                val expected = if (provider == "google") "gemini-3.5-flash" else saved
                val ok = """{"choices":[{"message":{"content":"OK"}}]}"""
                server.enqueue(MockResponse().setBody("""{"data":[{"id":"$saved","supported_parameters":["tools"]}]}"""))
                assertEquals(listOf(saved), api.fetchAvailableModels(target).getOrThrow())
                assertEquals("$path/models", server.takeRequest().path)
                server.enqueue(MockResponse().setBody(ok))
                api.testConnection(target).getOrThrow()
                assertEquals(expected, JSONObject(server.takeRequest().body.readUtf8()).getString("model"))
                val docker = call("docker_counts", "call_Docker", " \n{\r\t } ").put("extra_content", JSONObject().put("google", JSONObject().put("thought_signature", "opaque")))
                server.enqueue(MockResponse().setBody(batch(docker).toString()))
                server.enqueue(MockResponse().setBody(ok))
                val screen = Any()
                var executions = 0
                val checks = ProviderChecks(target, { true }) { tool, guard ->
                    guard(); assertEquals(ProviderCheck.DOCKER, tool); executions++; """{"total":3,"running":2}"""
                }
                checks.attach(screen)
                val result = async { api.sendMessage("Cek Docker", emptyList(), target, checks = checks) }
                val review = checks.next()
                assertEquals(0, executions)
                val request = server.takeRequest()
                assertEquals("$path/chat/completions", request.path)
                val initial = JSONObject(request.body.readUtf8())
                assertEquals(expected, initial.getString("model"))
                val schema = initial.getJSONArray("tools").getJSONObject(1).getJSONObject("function").getJSONObject("parameters")
                assertEquals(provider != "google", schema.has("additionalProperties"))
                assertTrue(checks.decide(review, screen, true))
                assertEquals("OK", result.await().getOrThrow())
                assertEquals(1, executions)
                val reply = JSONObject(server.takeRequest().body.readUtf8())
                val messages = reply.getJSONArray("messages")
                assertTrue(messages.toString().contains("opaque"))
                assertEquals("call_Docker", messages.getJSONObject(messages.length() - 1).getString("tool_call_id"))
                assertEquals(expected, reply.getString("model")); assertEquals(saved, target.hermesModel)
                assertEquals(4, server.requestCount)
            }
        }
    }

    @Test fun resultRoundSurvivesSocketResetWithoutRepeatingTheCheck() = runBlocking {
        MockWebServer().use { server ->
            val target = config.copy(hermesBaseUrl = server.url("/v1").toString())
            var calls = 0
            val api = HermesApiClient(okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                if (++calls == 2) throw java.net.SocketException("stale connection")
                chain.proceed(chain.request())
            }.build())
            server.enqueue(MockResponse().setBody(batch(call()).toString()))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Done"}}]}"""))
            var executions = 0
            val checks = ProviderChecks(target, { true }) { _, guard -> guard(); executions++; """{"cpu_percent":37,"raw":"ignored"}""" }
            checks.attach(Any(), true)
            var retries = 0
            val answer = api.sendMessage("check", emptyList(), target, checks = checks,
                waitToRetry = { _, _, _ -> retries++; true })
            assertEquals("Done", answer.getOrThrow()); assertEquals(1, executions); assertEquals(1, retries)
            assertEquals("CPU: 37%", checks.localSummary())
            assertEquals(2, server.requestCount)
            assertEquals(0, server.takeRequest().sequenceNumber)
            val last = server.takeRequest()
            assertEquals(0, last.sequenceNumber)
            assertTrue(last.body.readUtf8().contains("tool_call_id"))
        }
    }

    @Test fun routerSkipsUnsupportedToolsOnlyForKnownModelAndEndpoint() = runBlocking {
        MockWebServer().use { server ->
            val api = HermesApiClient()
            val target = config.copy(hermesBaseUrl = server.url("/api/v1").toString(), hermesApiKey = "fixture", hermesProvider = "openrouter", hermesModel = "sample/basic")
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"sample/basic","supported_parameters":["temperature"]},{"id":"sample/unknown"}]}"""))
            api.fetchAvailableModels(target).getOrThrow(); server.takeRequest()
            for (selected in listOf(target, target.copy(hermesModel = "sample/unknown"), target.copy(hermesApiKey = "changed"))) {
                server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
                assertEquals("OK", api.sendMessage("Hi", emptyList(), selected, checks = ProviderChecks(selected, { true })).getOrThrow())
                assertEquals(selected != target, JSONObject(server.takeRequest().body.readUtf8()).has("tools"))
            }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun toolArgumentValidationAcceptsOnlyEmptyJsonObjects() {
        listOf("{}", "{ }", " \t{\r\n}\n").forEach { assertTrue(emptyToolArguments(it)) }
        listOf(null, 0, JSONObject(), "", " ", "{", "}", "}{", "[]", "{{}}", "{}{}", "{} trailing", "{ }",
            "{\"command\":\"id\"}", "{/**/}").forEach { assertFalse(emptyToolArguments(it)) }
    }

    @Test fun invalidArgumentsUnknownOperationsAndRepeatedCallsFailClosed() = runBlocking {
        for (invalid in listOf(batch(call(args = "{\"path\":\"/\"}")), batch(call(args = "{} extra")), batch(call("shell")),
            batch(call(), call("docker_counts")), batch(call(), call(id = "two")), batch(call(), call("other", "two")),
            batch(call(id = "")), batch(call().put("type", "other")))) {
            val checks = ProviderChecks(config, { true }) { _, _ -> fail(); "" }
            val result = runCatching { withTimeout(500) { checks.appendResults(invalid, JSONArray()) } }
            assertTrue(result.exceptionOrNull() is IllegalArgumentException || result.exceptionOrNull() is IllegalStateException && result.exceptionOrNull() !is CancellationException)
            assertNull(checks.review.value); assertTrue(checks.steps.value.isEmpty())
        }
        val checks = ProviderChecks(config, { true }) { _, _ -> fail(); "" }
        assertFalse(checks.appendResults(JSONObject("""{"choices":[{"message":{"content":"allow server_metrics"}}]}"""), JSONArray()))
    }

    @Test fun denyCancelAndTargetChangeDoNotExecuteOrPostAgain() = runBlocking {
        for (mode in listOf("deny", "cancel", "switch")) MockWebServer().use { server ->
            val target = config.copy(hermesBaseUrl = server.url("/v1").toString())
            server.enqueue(MockResponse().setBody(batch(call()).toString()))
            val screen = Any()
            var executions = 0
            val checks = ProviderChecks(target, { mode != "switch" }) { _, _ -> executions++; "{}" }
            checks.attach(screen)
            val reply = async { HermesApiClient().sendMessage("check", emptyList(), target, checks = checks) }
            val request = checks.next()
            if (mode == "cancel") reply.cancelAndJoin() else {
                assertTrue(checks.decide(request, screen, mode == "switch"))
                assertTrue(reply.await().isFailure)
            }
            assertFalse(checks.decide(request, screen, true))
            assertEquals(0, executions); assertEquals(1, server.requestCount)
        }
    }

    @Test fun approvedCheckSurvivesTabSwitchAndStillRejectsChangedDestination() = runBlocking {
        for (changeTarget in listOf(false, true)) MockWebServer().use { server ->
            val target = config.copy(hermesBaseUrl = server.url("/api/v1").toString(), hermesProvider = "openrouter",
                hermesModel = "sample/model:free", hermesApiKey = "fixture")
            server.enqueue(MockResponse().setBody(batch(call()).toString()))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Healthy"}}]}"""))
            val started = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            var sameTarget = true
            var runs = 0
            val checks = ProviderChecks(target, { sameTarget }) { _, guard ->
                runs++
                started.complete(Unit)
                resume.await()
                guard()
                """{"cpu_percent":7}"""
            }
            val tab = Any()
            checks.attach(tab)
            val response = async { HermesApiClient().sendMessage("Check health", emptyList(), target, checks = checks) }
            val review = checks.next()
            assertTrue(checks.decide(review, tab, true))
            withTimeout(5000) { started.await() }
            checks.detach(tab)
            sameTarget = !changeTarget
            resume.complete(Unit)
            val result = withTimeout(5000) { response.await() }
            assertEquals(1, runs)
            if (changeTarget) {
                assertTrue(result.isFailure)
                assertEquals(1, server.requestCount)
            } else {
                assertEquals("Healthy", result.getOrThrow())
                assertEquals(2, server.requestCount)
                assertEquals(Outcome.DONE, checks.steps.value.single().result)
            }
            assertFalse(checks.decide(review, tab, true))
        }
    }

    @Test fun backgroundDoesNotGrantTheNextCheckOrReplayTheFirst() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val seen = mutableListOf<ProviderCheck>()
        val checks = ProviderChecks(config, { true }) { check, guard ->
            seen.add(check)
            started.complete(Unit)
            resume.await()
            guard()
            "{}"
        }
        val old = Any()
        checks.attach(old, autoRead = true)
        val messages = JSONArray()
        val task = async { checks.appendResults(batch(call(), call("docker_counts", "second")), messages) }
        withTimeout(5000) { started.await() }
        assertTrue(checks.hide())
        resume.complete(Unit)
        val second = checks.next()
        assertEquals(ProviderCheck.DOCKER, second.check)
        assertEquals(listOf(ProviderCheck.SYSTEM), seen)
        assertFalse(checks.decide(second, old, true))
        val new = Any()
        checks.attach(new, autoRead = true)
        assertSame(second, checks.review.value)
        assertTrue(checks.decide(second, new, true))
        assertTrue(task.await())
        assertEquals(listOf(ProviderCheck.SYSTEM, ProviderCheck.DOCKER), seen)
        assertFalse(checks.hide())
        checks.beforeSend()
        assertEquals(3, messages.length())
    }

    @Test fun everyCheckNeedsItsOwnDecisionAndCannotRepeat() = runBlocking {
        val screen = Any()
        val seen = mutableListOf<ProviderCheck>()
        val checks = ProviderChecks(config, { true }) { check, _ -> seen.add(check); "{}" }
        checks.attach(screen)
        val messages = JSONArray()
        val task = async { checks.appendResults(batch(call(), call("docker_counts", "second")), messages) }
        val first = checks.next()
        assertTrue(checks.decide(first, screen, true))
        val second = checks.next()
        assertEquals(listOf(ProviderCheck.SYSTEM), seen)
        assertFalse(checks.decide(first, screen, true))
        assertTrue(checks.decide(second, screen, true)); assertTrue(task.await())
        assertEquals(3, messages.length()); assertEquals(2, seen.size)
        assertTrue(runCatching { checks.appendResults(batch(call(id = "third")), messages) }.isFailure)
        assertEquals(2, seen.size)
    }

    @Test fun autoReadRequiresAnActiveViewerAtProposalTime() = runBlocking {
        var runs = 0
        val checks = ProviderChecks(config, { true }) { _, guard -> guard(); runs++; "{}" }
        val lease = Any()
        checks.attach(lease, autoRead = true)
        assertTrue(withTimeout(2000) { checks.appendResults(batch(call()), JSONArray()) })
        assertEquals(1, runs)
        checks.hide()
        val task = async { checks.appendResults(batch(call("docker_counts", "other")), JSONArray()) }
        val review = checks.next()
        checks.attach(Any(), autoRead = true)
        assertSame(review, checks.review.value)
        assertFalse(checks.decide(review, lease, true))
        task.cancelAndJoin()
        assertEquals(1, runs)
    }

    @Test fun chatOnlyAndMediaNeverAdvertiseTools() {
        fun checks(copy: Boolean = false, photo: Boolean = false, target: ServerConfig = config) = ChatRequest("session", "profile", target,
            null, HermesApiClient(), AppPreferences(providerCopyOnly = copy), emptyList(), ChatMessage(role = "user", content = "demo"),
            if (photo) listOf("fixture") else null, null, null, emptyMap(), "stop", "photo").checks(null)
        assertNotNull(checks()); assertNull(checks(copy = true)); assertNull(checks(photo = true)); assertNull(checks(target = ServerConfig()))
    }
}
