package com.example

import com.example.data.hermes.ChatMessage
import com.example.ui.hermes.conversation
import com.example.data.hermes.HermesApiClient
import com.example.data.model.ServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class ChatTransportTest {
    private fun config(server: MockWebServer) = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "chat")

    @Test fun retriesOnlyBeforeBodyDeliveryAndNeverOnLostResponses() = runBlocking {
        MockWebServer().use { server ->
            val attempts = java.util.concurrent.atomic.AtomicInteger()
            val client = HermesApiClient(OkHttpClient.Builder().addInterceptor { chain ->
                if (attempts.incrementAndGet() <= 2) throw java.net.UnknownHostException()
                val response = chain.proceed(chain.request())
                if (attempts.get() == 4) {
                    response.close()
                    throw java.net.ConnectException("late failure")
                }
                response
            }.build())
            repeat(2) { server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}""")) }
            val retries = mutableListOf<Int>()
            val wait: suspend (Int, Int, Long) -> Boolean = { i, max, _ -> assertEquals(9, max); retries.add(i); true }
            val target = config(server).copy(hermesModel = "cx/gpt-6-example")
            assertEquals("OK", client.sendMessage("one", emptyList(), target, reasoningEffort = "high", waitToRetry = wait).getOrThrow())
            assertEquals("high", org.json.JSONObject(server.takeRequest().body.readUtf8()).getString("reasoning_effort"))
            assertTrue(client.sendMessage("two", emptyList(), target, waitToRetry = wait).isFailure)
            assertEquals(listOf(1, 2), retries)
            assertEquals(2, server.requestCount)
            assertEquals(4, attempts.get())
        }
    }

    @Test fun offlineRetryPausesUntilNetworkReturnsAndCanBeCancelled() = runBlocking {
        val retry = com.example.data.hermes.ChatReconnect()
        retry.network.lost()
        val wait = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { retry.waitForRoute(1, 9, 1L) }
        assertFalse(wait.isCompleted)
        assertEquals(1, retry.notice.value?.attempt)
        retry.network.available()
        assertTrue(withTimeout(2000) { wait.await() })
        retry.connected()
        assertNull(retry.notice.value)
        retry.network.lost()
        val next = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { retry.waitForRoute(2, 9, 1L) }
        next.cancelAndJoin()
        assertTrue(next.isCancelled)
    }

    @Test fun lateLossCannotHideTheReplacementNetwork() = runBlocking {
        val route = com.example.data.ssh.SshNetwork()
        route.available(1L)
        val waiting = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { route.awaitRetry(30_000) }
        route.available(2L)
        route.lost(1L)
        assertEquals(true, route.state.value?.online)
        withTimeout(2000) { waiting.await() }
        route.lost(2L)
        assertEquals(false, route.state.value?.online)
        val offline = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { route.awaitRetry(1) }
        assertFalse(offline.isCompleted)
        route.reset()
        withTimeout(2000) { offline.await() }
        assertNull(route.state.value)
    }

    @Test fun recoversBeforeWriteButNeverRetriesTlsOrAnAmbiguousDelivery() = runBlocking {
        MockWebServer().use { server ->
            var calls = 0
            val api = HermesApiClient(OkHttpClient.Builder().addInterceptor { chain ->
                when (++calls) {
                    1 -> throw SocketTimeoutException()
                    2 -> throw java.io.EOFException()
                    3 -> throw java.net.SocketException("Connection reset")
                    5 -> throw javax.net.ssl.SSLHandshakeException("TLS")
                    6 -> throw java.io.IOException("blocked by policy")
                    7 -> { chain.proceed(chain.request()).close(); throw java.net.SocketException("reset after write") }
                    else -> chain.proceed(chain.request())
                }
            }.build())
            repeat(2) { server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}""")) }
            val waits = mutableListOf<Int>()
            suspend fun send() = api.sendMessage("Hello", emptyList(), config(server), waitToRetry = { i, _, _ -> waits.add(i); true })
            assertEquals("OK", send().getOrThrow())
            assertTrue(send().isFailure)
            assertTrue(send().isFailure)
            assertTrue(send().exceptionOrNull()!!.message!!.contains("mungkin sudah"))
            assertEquals(listOf(1, 2, 3), waits)
            assertEquals(7, calls)
            assertEquals(2, server.requestCount)
            repeat(2) { assertEquals(0, server.takeRequest().sequenceNumber) }
        }
    }

    @Test fun transientFailuresStayBoundedAndStopCancelsBackoff() = runBlocking {
        MockWebServer().use { server ->
            val attempts = java.util.concurrent.atomic.AtomicInteger()
            val api = HermesApiClient(OkHttpClient.Builder().addInterceptor { attempts.incrementAndGet(); throw java.net.SocketException() }.build())
            val target = config(server)
            assertTrue(api.sendMessage("test", emptyList(), target, waitToRetry = { _, _, _ -> true }).isFailure)
            assertEquals(10, attempts.get())
            val waiting = kotlinx.coroutines.CompletableDeferred<Unit>()
            val task = async { api.sendMessage("test", emptyList(), target, waitToRetry = { _, _, _ -> waiting.complete(Unit); kotlinx.coroutines.awaitCancellation() }) }
            withTimeout(3000) { waiting.await() }
            task.cancelAndJoin()
            assertEquals(11, attempts.get())
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun destinationIsRecheckedAfterBackoffBeforeAnyBodyIsWritten() = runBlocking {
        MockWebServer().use { server ->
            val attempts = mutableListOf<Int>()
            var current = true
            val api = HermesApiClient(OkHttpClient.Builder().addInterceptor { throw java.net.SocketException() }.build())
            val result = api.sendMessage("test", emptyList(), config(server), beforeAttempt = { attempt ->
                attempts.add(attempt); check(current)
            }, waitToRetry = { _, _, _ -> current = false; true })
            assertTrue(result.exceptionOrNull() is IllegalStateException)
            assertEquals(listOf(0, 1), attempts)
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun customRouterCanListAndChatWithoutAnOpenAiKey() = runBlocking {
        MockWebServer().use { server ->
            val api = HermesApiClient()
            val router = config(server).copy(hermesModel = "cx/example")
            assertTrue(router.isHermesConfigured)
            assertFalse(router.copy(hermesProvider = "openai").isHermesConfigured)
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"cx/example"}]}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            assertEquals(listOf("cx/example"), api.fetchAvailableModels(router).getOrThrow())
            assertEquals("OK", api.sendMessage("Halo", emptyList(), router).getOrThrow())
            val catalog = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            val chat = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("/v1/models", catalog.path)
            assertEquals("/v1/chat/completions", chat.path)
            assertNull(catalog.getHeader("Authorization"))
            assertNull(chat.getHeader("Authorization"))
            assertEquals("cx/example", org.json.JSONObject(chat.body.readUtf8()).getString("model"))
        }
    }

    @Test fun generationHasMoreTimeThanOtherCalls() = runBlocking {
        MockWebServer().use { server ->
            val timeouts = mutableListOf<Int>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                timeouts.add(chain.readTimeoutMillis())
                chain.proceed(chain.request())
            }.build()
            val api = HermesApiClient(client)
            // An opt-in wall-clock regression run crosses the old 60-second timeout without slowing down CI.
            val delaySeconds = if (System.getenv("TEST_SLOW_CHAT") == "1") 65L else 0L
            server.enqueue(MockResponse().setHeadersDelay(delaySeconds, TimeUnit.SECONDS).setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"chat"}]}"""))
            assertEquals("OK", api.sendMessage("Halo", emptyList(), config(server)).getOrThrow())
            assertEquals(listOf("chat"), api.fetchAvailableModels(config(server)).getOrThrow())
            assertEquals(180_000, timeouts.first())
            assertEquals(60_000, timeouts[1])
        }
    }

    @Test fun cancellationStopsThePendingNetworkCall() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val active = AtomicReference<Call>()
            val api = HermesApiClient(OkHttpClient.Builder().addInterceptor {
                active.set(it.call())
                it.proceed(it.request())
            }.build())
            val target = config(server)
            val reply = async(Dispatchers.IO) { api.sendMessage("Halo", emptyList(), target) }
            try {
                assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            } finally {
                withTimeout(3000) { reply.cancelAndJoin() }
            }
            assertTrue(active.get().isCanceled())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun leavingCatalogStopsCustomEndpointFallbacks() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val api = HermesApiClient()
            val target = config(server)
            val listing = async(Dispatchers.IO) { api.fetchAvailableModels(target) }
            try {
                assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            } finally {
                withTimeout(3000) { listing.cancelAndJoin() }
            }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun distinguishesProviderTimeoutFromLocalTimeoutAndDoesNotReplay() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(504).setBody("gateway timeout"))
            val config = config(server)
            val remote = HermesApiClient().sendMessage("Halo", emptyList(), config).exceptionOrNull()
            assertTrue(remote?.message.orEmpty().contains("HTTP 504"))
            assertEquals(1, server.requestCount)
            val api = HermesApiClient(OkHttpClient.Builder().addInterceptor { throw SocketTimeoutException("timeout") }.build())
            val local = api.sendMessage("Halo", emptyList(), config).exceptionOrNull()
            assertTrue(local?.message.orEmpty().contains("Waktu tunggu chat"))
            assertTrue(local?.cause is SocketTimeoutException)
        }
    }

    @Test fun openAiCatalogAndChargedGenerationAreIndependent() = runBlocking {
        MockWebServer().use { server ->
            val target = config(server).copy(hermesProvider = "openai", hermesModel = "gpt-6-sol",
                hermesApiKey = "test-access", sshHost = "private.example", sshUser = "demo")
            val api = HermesApiClient()
            assertTrue(api.checkModelAccess(target.copy(hermesApiKey = "")).isFailure)
            assertTrue(api.checkModelAccess(target.copy(hermesBaseUrl = server.url("/v1?token=invalid").toString())).isFailure)
            assertEquals(0, server.requestCount)
            for (status in listOf(401, 403)) {
                server.enqueue(MockResponse().setResponseCode(status).setBody("""{"error":{"message":"test-access"}}"""))
                val failure = api.checkModelAccess(target).exceptionOrNull()!!.message!!
                assertTrue(failure.contains("HTTP $status"))
                assertFalse(failure.contains("test-access"))
                assertEquals("GET", server.takeRequest().method)
            }
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"other"}]}"""))
            assertTrue(api.checkModelAccess(target).exceptionOrNull()!!.message!!.contains("tidak tercantum"))
            assertEquals("GET", server.takeRequest().method)
            server.enqueue(MockResponse().setBody("""{"object":"list","data":[{"id":"gpt-6-sol","object":"model"}]}"""))
            assertTrue(api.checkModelAccess(target).getOrThrow().contains("belum diuji"))
            server.takeRequest().let {
                assertEquals("GET", it.method)
                assertEquals("/v1/models", it.path)
                assertEquals("Bearer test-access", it.getHeader("Authorization"))
                assertEquals(0L, it.bodySize)
            }
            assertEquals(4, server.requestCount)
            val ok = """{"choices":[{"message":{"role":"assistant","content":"OK"}}]}"""
            server.enqueue(MockResponse().setBody(ok))
            assertTrue(api.testConnection(target).getOrThrow().contains("berhasil menjawab"))
            val probe = server.takeRequest()
            assertEquals("/v1/chat/completions", probe.path)
            val messages = org.json.JSONObject(probe.body.readUtf8()).getJSONArray("messages")
            assertEquals(1, messages.length())
            assertEquals("Reply with OK.", messages.getJSONObject(0).getString("content"))
            server.enqueue(MockResponse().setBody(ok))
            assertEquals("OK", api.sendMessage("Halo", emptyList(), target, reasoningEffort = "high").getOrThrow())
            server.takeRequest().let {
                assertEquals("POST", it.method)
                assertEquals("/v1/chat/completions", it.path)
                assertEquals("Bearer test-access", it.getHeader("Authorization"))
                val json = org.json.JSONObject(it.body.readUtf8())
                assertEquals("gpt-6-sol", json.getString("model"))
                assertEquals("high", json.getString("reasoning_effort"))
                assertEquals("Halo", json.getJSONArray("messages").getJSONObject(1).getString("content"))
            }
            assertEquals(6, server.requestCount)
        }
    }

    @Test fun noReplayOn503AndFailedTurnsStayLocalOnProviderSwitch() = runBlocking {
        MockWebServer().use { server ->
            val target = config(server).copy(hermesProvider = "openai", hermesApiKey = "test-access")
            val api = HermesApiClient()
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            assertTrue(api.sendMessage("Halo", emptyList(), target).isFailure)
            assertEquals(1, server.requestCount)
            server.takeRequest()
            val pending = com.example.data.hermes.HermesChatSession(messages = listOf(
                ChatMessage(role = "user", content = "sent successfully"), ChatMessage(role = "assistant", content = "reply"),
                ChatMessage(role = "user", content = "/status"), ChatMessage(role = "assistant", content = "private-host"),
                ChatMessage(role = "user", content = "cancelled document"), ChatMessage(role = "assistant", content = "cancelled", isError = true),
                ChatMessage(role = "user", content = "interrupted upload", hasPhoto = true)))
            val restored = pending.conversation()
            assertTrue(restored.last().isError)
            assertTrue(restored.last().content.contains("foto"))
            assertEquals("OK", api.sendMessage("next", restored, target).getOrThrow())
            val history = org.json.JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
            assertEquals(listOf("sent successfully", "reply", "next"), (1 until history.length()).map { history.getJSONObject(it).getString("content") })
        }
    }

    @Test fun openAiLimitsDistinguishCreditsBudgetsAndTemporaryThrottling() = runBlocking {
        MockWebServer().use { server ->
            val target = config(server).copy(hermesProvider = "openai", hermesApiKey = "fixture-key")
            val api = HermesApiClient()
            val cases = listOf("insufficient_quota" to "saldo", "credit_balance_exhausted" to "Kredit API",
                "project_spend_limit_exceeded" to "anggaran proyek", "organization_spend_limit_exceeded" to "admin organisasi",
                "rate_limit_exceeded" to "17 detik", "slow_down" to "17 detik")
            for ((code, expected) in cases) {
                server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "17")
                    .setBody("""{"error":{"code":"$code","message":"fixture-key secret-echo"}}"""))
                val message = api.sendMessage("test", emptyList(), target).exceptionOrNull()!!.message!!
                assertTrue(message.startsWith("HTTP 429"))
                assertTrue(message.contains(expected))
                assertFalse(message.contains("secret-echo"))
                assertEquals(expected == "17 detik", message.contains("17 detik"))
            }
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"type":"insufficient_quota"}}"""))
            assertTrue(api.testConnection(target).exceptionOrNull()!!.message!!.contains("Kuota API"))
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "9").setBody("""{"error":{"code":"slow_down"}}"""))
            assertTrue(api.fetchAvailableModels(target).exceptionOrNull()!!.message!!.contains("9 detik"))
            assertEquals(cases.size + 2, server.requestCount)
        }
    }
}
