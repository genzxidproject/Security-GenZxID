package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.agent.*
import com.example.data.hermes.*
import com.example.data.preferences.AppPreferences
import com.example.data.ssh.SshBackgroundPolicy
import com.example.ui.hermes.conversation
import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.forward.AcceptAllForwardingFilter
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.InetAddress

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class AgentTunnelTest {
    private fun fixture(directory: java.io.File? = null, test: suspend (ServerConfig, MockWebServer) -> Unit) = runBlocking {
        SshTrust.initialize(ApplicationProvider.getApplicationContext<Context>())
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider().apply { algorithm = "RSA"; keySize = 2048 }
            setPasswordAuthenticator { user, pass, _ -> user == "test" && pass == "fixture" }
            forwardingFilter = AcceptAllForwardingFilter.INSTANCE
            if (directory != null) {
                fileSystemFactory = org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory(directory.toPath())
                subsystemFactories = listOf(org.apache.sshd.sftp.server.SftpSubsystemFactory.Builder().build())
            }
            start()
        }
        val trust = launch(Dispatchers.IO) { SshTrust.pending.collect { it?.answer?.complete(true) } }
        try {
            MockWebServer().use { http ->
                http.start(InetAddress.getByName("127.0.0.1"), 0)
                withTimeout(35_000) { test(ServerConfig("127.0.0.1", server.port, "test", "fixture"), http) }
            }
        } finally { trust.cancelAndJoin(); server.stop(true) }
    }
    private fun MockWebServer.reply(body: String) = enqueue(MockResponse().setBody(body))

    private val runFlags = """{"features":{"run_submission":true,"run_status":true,"run_approval_response":true,"run_stop":true}}"""
    private fun localAgent(server: MockWebServer) = AgentConnection(AgentTarget(AgentKind.HERMES, server.port), "fixture", "hermes-agent", emptyList())
    private suspend fun chat(config: ServerConfig, agent: AgentConnection, progress: RunProgress, id: String? = null) =
        AgentClient.send(config, agent, "sample", emptyList(), ChatMessage(role = "user", content = "Review", agentId = agent.id, remoteId = id),
            emptyList(), true, "", progress = progress)

    @Test fun hermesQuestionCardsUseProviderFormatForRunsAndPhotos() = fixture { config, http ->
        val agent = localAgent(http)
        val prompt = ChatMessage(role = "user", content = "adat coba pake question tool", agentId = agent.id)
        val form = """{"type":"question","questions":[{"question":"Adat mana?","options":["Bali","Minang"]},{"question":"Topik?","options":["Pakaian","Upacara"],"multiple":true}]}"""
        http.reply(runFlags)
        http.reply("""{"run_id":"run_card"}""")
        http.reply("""{"run_id":"run_card","status":"completed","output":${JSONObject.quote(form)}}""")
        val result = AgentClient.send(config, agent, "demo", emptyList(), prompt, emptyList(), false, "", progress = RunProgress())
        val cards = checkNotNull(questions(result.text))
        assertEquals(2, cards.size)
        assertEquals(listOf("Bali", "Minang"), cards.first().options)
        assertTrue(cards.last().multiple)
        http.takeRequest()
        val run = JSONObject(http.takeRequest().body.readUtf8())
        assertTrue(run.getString("instructions").contains("built-in Question Tool"))
        assertTrue(run.getString("input").endsWith(prompt.content))
        assertTrue(run.getString("input").contains("No server tool is needed"))
        http.takeRequest()
        http.reply("""{"choices":[{"message":{"content":${JSONObject.quote(form)}}}]}""")
        val photo = AgentClient.send(config, agent, "demo", emptyList(), prompt.copy(hasPhoto = true), listOf("AAAA"), false, "")
        assertEquals(cards, questions(photo.text))
        val messages = JSONObject(http.takeRequest().body.readUtf8()).getJSONArray("messages")
        assertEquals(run.getString("instructions"), messages.getJSONObject(0).getString("content"))
        val parts = messages.getJSONObject(1).getJSONArray("content")
        assertEquals("image_url", parts.getJSONObject(0).getString("type"))
        assertEquals(run.getString("input"), parts.getJSONObject(1).getString("text"))
        val card = ChatMessage(role = "assistant", content = form, agentId = agent.id, questionAnswered = true)
        val reply = ChatMessage(role = "user", content = "1. Bali\n2. Upacara", replyToId = card.id, agentId = agent.id)
        http.reply("""{"choices":[{"message":{"content":"OK"}}]}""")
        AgentClient.send(config, agent, "demo", listOf(prompt, card), reply, emptyList(), false, "")
        assertEquals(5, http.requestCount)
        val sent = http.takeRequest()
        assertEquals("/v1/chat/completions", sent.path)
        val rows = JSONObject(sent.body.readUtf8()).getJSONArray("messages")
        val answer = rows.getJSONObject(rows.length() - 1)
        assertEquals("user", answer.getString("role"))
        assertTrue(answer.getString("content").endsWith(reply.content))
        assertFalse(answer.getString("content").contains("No server tool is needed"))
    }

    @Test fun hermesEffortReachesNativeRunsAndPhotoCompletionsOnlyWhenSet() = fixture { config, http ->
        val agent = localAgent(http).select(AgentModel("sample-model", "local"))
        val message = ChatMessage(role = "user", content = "Review", agentId = agent.id)
        http.reply(runFlags)
        http.reply("""{"run_id":"run_demo"}""")
        http.reply("""{"run_id":"run_demo","status":"completed","output":"Done"}""")
        AgentClient.send(config, agent, "sample", emptyList(), message, emptyList(), true, "", progress = RunProgress(), effort = "xhigh")
        http.takeRequest()
        val body = JSONObject(http.takeRequest().body.readUtf8())
        assertEquals("xhigh", body.getJSONObject("model_options").getString("reasoning_effort"))
        assertEquals("local", body.getString("provider"))
        assertEquals("sample-model", body.getString("model"))
        http.takeRequest()
        for (level in listOf("high", "", "invalid")) {
            http.reply("""{"choices":[{"message":{"content":"Done"}}]}""")
            AgentClient.send(config, agent, "sample", emptyList(), message, listOf("AAAA"), true, "", effort = level)
            val payload = JSONObject(http.takeRequest().body.readUtf8())
            if (level == "high") assertEquals(level, payload.getJSONObject("model_options").getString("reasoning_effort"))
            else assertFalse(payload.has("model_options"))
        }
    }

    @Test fun denyModeAnswersOnlyTheMatchingStructuredApprovalOnce() = fixture { config, http ->
        http.reply(runFlags)
        http.reply("""{"run_id":"run_test"}""")
        val pending = """{"run_id":"run_test","status":"waiting_for_approval","pending_controls":[{"kind":"approval","prompt_id":"demo","execution_generation":3,"command":"pwd"}]}"""
        http.reply(pending)
        http.reply("{}")
        http.reply(pending)
        http.reply("""{"run_id":"run_test","status":"completed","output":"Done"}""")
        chat(config, localAgent(http), RunProgress(denyRequests = true))
        val requests = List(6) { http.takeRequest() }
        val approval = requests.single { it.path == "/v1/runs/run_test/approval" }
        assertEquals(2, requests.count { it.method == "POST" })
        val decision = JSONObject(approval.body.readUtf8())
        assertEquals("deny", decision.getString("choice"))
        assertEquals(3, decision.getInt("execution_generation"))
        assertEquals("demo", decision.getString("request_id"))
    }

    @Test fun lostRunTransportReopensOnlyStatusAndAccountsOnce() = fixture { config, http ->
        http.reply(runFlags)
        http.reply("""{"run_id":"run_test","status":"started"}""")
        http.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST))
        http.reply("""{"run_id":"run_test","status":"completed","output":"Done","usage":{"input_tokens":12,"output_tokens":8},"runtime":{"model":"demo"}}""")
        val saved = mutableListOf<String>()
        val answer = chat(config, localAgent(http), RunProgress { saved.add(it) })
        assertEquals(listOf("run_test"), saved)
        assertEquals("Done", answer.text)
        assertEquals("demo", answer.model)
        assertEquals(20L, answer.usage.total)
        assertEquals(4, http.requestCount)
        val requests = List(4) { http.takeRequest() }
        assertEquals(listOf("GET", "POST", "GET", "GET"), requests.map { it.method })
        assertEquals(listOf("/v1/capabilities", "/v1/runs", "/v1/runs/run_test", "/v1/runs/run_test"), requests.map { it.path })
        assertEquals("Review", JSONObject(requests[1].body.readUtf8()).getString("input"))
    }

    @Test fun restoredRunCanOnlyReadAndNeverResubmitEvenWithOldServer() = fixture { config, http ->
        http.reply(runFlags)
        http.reply("""{"run_id":"run_test","status":"completed","output":"finished"}""")
        val agent = localAgent(http)
        assertEquals("finished", chat(config, agent, RunProgress(), "run_test").text)
        http.reply("{}")
        assertTrue(runCatching { chat(config, agent, RunProgress(), "run_test") }.isFailure)
        assertTrue(runCatching { chat(config, agent, RunProgress(), "run_../bad") }.isFailure)
        assertEquals(3, http.requestCount)
        repeat(3) { assertEquals("GET", http.takeRequest().method) }
    }

    @Test fun runApprovalIsBoundToRequestAndNeverSentByAnEvent() = fixture { config, http ->
        http.reply(runFlags)
        http.reply("""{"run_id":"run_test"}""")
        http.reply("""{"run_id":"run_test","status":"running","pending_controls":[{"kind":"approval","prompt_id":"ask","execution_generation":2,"command":"pwd"}]}""")
        http.reply("{}")
        http.reply("""{"run_id":"run_test","status":"completed","output":"Approved"}""")
        val progress = RunProgress()
        coroutineScope {
            val answer = async { chat(config, localAgent(http), progress) }
            while (progress.state.value.approval == null) delay(10)
            val prompt = progress.state.value.approval!!
            assertEquals(3, http.requestCount)
            progress.decide(RunApproval("wrong", 2, "pwd", true), true)
            assertSame(prompt, progress.state.value.approval)
            progress.decide(prompt, true)
            progress.decide(prompt, true)
            assertEquals("Approved", answer.await().text)
        }
        assertEquals(5, http.requestCount)
        repeat(3) { http.takeRequest() }
        val approval = http.takeRequest()
        assertEquals("/v1/runs/run_test/approval", approval.path)
        val body = JSONObject(approval.body.readUtf8())
        assertEquals("once", body.getString("choice"))
        assertEquals(2, body.getInt("execution_generation"))
        assertEquals("ask", body.getString("request_id"))
    }

    @Test fun liveClarificationUsesOnlyItsOwnGenerationAndNeverApprovesAnything() = fixture { config, http ->
        http.reply(runFlags)
        http.reply("""{"run_id":"run_question"}""")
        http.reply("""{"run_id":"run_question","status":"running","pending_controls":[{"kind":"clarify","question":"Choose","choices":["A","B"],"prompt_id":"which","execution_generation":7}]}""")
        http.reply("{}")
        http.reply("""{"run_id":"run_question","status":"completed","output":"Done"}""")
        val progress = RunProgress()
        coroutineScope {
            val answer = async { chat(config, localAgent(http), progress) }
            while (progress.state.value.question == null) delay(10)
            val prompt = progress.state.value.question!!
            assertNull(progress.state.value.approval)
            assertEquals(listOf("A", "B"), prompt.options)
            progress.clarify(prompt, "B")
            assertEquals("Done", answer.await().text)
        }
        assertEquals(5, http.requestCount)
        repeat(3) { http.takeRequest() }
        val reply = http.takeRequest()
        assertEquals("/v1/runs/run_question/clarify", reply.path)
        val body = JSONObject(reply.body.readUtf8())
        assertEquals("B", body.getString("answer"))
        assertEquals(7, body.getInt("execution_generation"))
        assertFalse(body.has("choice"))
    }

    @Test fun stopRequiresExplicitActionAndTerminalStatus() = fixture { config, http ->
        http.reply(runFlags)
        http.reply("""{"run_id":"run_test"}""")
        http.reply("""{"run_id":"run_test","status":"running"}""")
        http.reply("{}")
        http.reply("""{"run_id":"run_test","status":"cancelled"}""")
        val progress = RunProgress()
        coroutineScope {
            val error = async { runCatching { chat(config, localAgent(http), progress) }.exceptionOrNull() }
            while (!progress.state.value.canStop) delay(10)
            progress.stop()
            assertEquals(AgentError.Reason.STOPPED, (error.await() as AgentError).reason)
        }
        assertEquals(5, http.requestCount)
        repeat(3) { http.takeRequest() }
        assertEquals("/v1/runs/run_test/stop", http.takeRequest().path)
    }

    @Test fun unsupportedRunsFallbackOnlyBeforeSendingAndNeverOnLostAcknowledgement() = fixture { config, http ->
        val agent = localAgent(http)
        http.enqueue(MockResponse().setResponseCode(404))
        http.reply("""{"choices":[{"message":{"content":"Legacy"}}]}""")
        assertEquals("Legacy", chat(config, agent, RunProgress()).text)
        http.reply(runFlags)
        http.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertTrue(runCatching { chat(config, agent, RunProgress()) }.isFailure)
        assertEquals(4, http.requestCount)
        assertEquals(listOf("/v1/capabilities", "/v1/chat/completions", "/v1/capabilities", "/v1/runs"), List(4) { http.takeRequest().path })
    }

    @Test fun streamedRunUsesToolEventsButOnlyFinalStatusForAnswer() = fixture { config, http ->
        http.reply(runFlags.replace("run_stop", "run_events_sse"))
        http.reply("""{"run_id":"run_test"}""")
        val frames = listOf(
            """{"run_id":"run_test","event":"tool.started","tool":"terminal","preview":"git status --private"}""",
            """{"run_id":"run_test","event":"tool.completed","tool":"terminal","preview":"sensitive-result"}""",
            """{"run_id":"run_test","event":"approval.request","command":"unexpected"}""",
            """{"run_id":"run_other","event":"message.delta","delta":"wrong"}""",
            """{"run_id":"run_test","event":"reasoning.available","text":"internal"}""",
            """{"run_id":"run_test","event":"message.delta","delta":"first"}"""
        ).joinToString("") { "data: $it\n\n" }
        http.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(frames))
        http.reply("""{"run_id":"run_test","status":"completed","output":"Final"}""")
        val progress = RunProgress()
        val previews = mutableListOf<String>()
        val agent = localAgent(http)
        val answer = AgentClient.send(config, agent, "sample", emptyList(), ChatMessage(role = "user", content = "Review", agentId = agent.id),
            emptyList(), true, "", progress = progress) { previews.add(it) }
        assertEquals("Final", answer.text)
        assertEquals(listOf("first"), previews)
        assertNull(progress.state.value.approval)
        val step = progress.state.value.steps.single()
        assertEquals("git …", step.detail)
        assertEquals("TERMINAL/DONE", step.archive())
        assertEquals(4, http.requestCount)
    }

    @Test fun completedRunDoesNotWaitForTheEventStreamToClose() = fixture { config, http ->
        http.reply(runFlags.replace("run_stop", "run_events_sse"))
        http.reply("""{"run_id":"run_test"}""")
        val preview = "data: {\"run_id\":\"run_test\",\"event\":\"message.delta\",\"delta\":\"Preview\"}\n\n"
        // Keep the stream open beyond the deadline, but let the mock server detect
        // the client disconnect on the next heartbeat rather than sleeping through shutdown.
        val heartbeat = ":" + " ".repeat(preview.length - 3) + "\n\n"
        http.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody(preview + heartbeat.repeat(12))
            .throttleBody(preview.toByteArray().size.toLong(), 1, java.util.concurrent.TimeUnit.SECONDS))
        http.reply("""{"run_id":"run_test","status":"completed","output":"Final"}""")
        val result = withTimeout(6_000) { chat(config, localAgent(http), RunProgress()) }
        assertEquals("Final", result.text)
        assertEquals(4, http.requestCount)
        assertEquals(1, List(4) { http.takeRequest() }.count { it.method == "POST" })
    }

    @Test fun backgroundRunRecoversStatusWithoutResubmitting() = fixture { config, http ->
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val replies = ChatReplies.shared
        val agent = localAgent(http)
        val tunnel = replies.newTunnel()
        val service = org.robolectric.Robolectric.buildService(ChatReplyService::class.java).create()
        http.reply(runFlags)
        http.reply("""{"run_id":"run_test"}""")
        repeat(2) { http.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        http.reply("""{"run_id":"run_test","status":"completed","output":"Recovered"}""")
        try {
            val message = ChatMessage(role = "user", content = "Test", agentId = agent.id)
            val request = ChatRequest("run-chat", "profile", config, agent, HermesApiClient(), AppPreferences(),
                emptyList(), message, null, tunnel, null, emptyMap(), "cancelled", "")
            // JVM has no AndroidKeyStore. Exercise the Runs path and notification cleanup even when saving fails.
            replies.start(context, com.example.data.security.EncryptedStorage(context), request)
            service.get().onStartCommand(null, 0, 1)
            val turn = checkNotNull(replies.running.value)
            withTimeout(15_000) {
                while (http.requestCount < 3) { main.idle(); delay(10) }
                replies.background(context)
                tunnel.clear()
                while (replies.running.value != null) { main.idle(); delay(10) }
            }
            assertEquals("Recovered", replies.result.value?.message?.content)
            assertNull(turn.reconnect.notice.value)
            assertTrue(manager.activeNotifications.none { it.id == ChatReplyService.ID })
            assertTrue(manager.activeNotifications.any { it.id == ChatReplyService.RESULT_ID })
            assertEquals(5, http.requestCount)
            val requests = List(5) { http.takeRequest() }
            assertEquals(listOf("GET", "POST", "GET", "GET", "GET"), requests.map { it.method })
            assertTrue(requests.drop(2).all { it.path == "/v1/runs/run_test" })
        } finally {
            service.destroy()
            replies.running.value?.cancel()
            replies.result.value?.let { replies.consume(it) }
            ChatReplyService.opened(context)
        }
    }

    @Test fun hermesAgentFinishesWaitingInChatAndInBackground() = fixture { config, http ->
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val replies = ChatReplies.shared
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
        }
        val removeReader = replies.observeReader(context, owner.lifecycle, "agent-chat")
        val agent = localAgent(http)
        SshBackgroundPolicy.setKeepConnected(context, true)
        try {
            for (stage in listOf("reading", "paused", "stopped")) {
                val background = stage != "reading"
                val service = org.robolectric.Robolectric.buildService(ChatReplyService::class.java).create()
                val first = "data: {\"choices\":[{\"delta\":{\"content\":\"Final\"}}]}\n\n"
                http.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody(first + "data: [DONE]\n\n").setBodyDelay(250, java.util.concurrent.TimeUnit.MILLISECONDS))
                val message = ChatMessage(role = "user", content = "Test", agentId = agent.id)
                val request = ChatRequest("agent-chat", "profile", config, agent, HermesApiClient(), AppPreferences(),
                    emptyList(), message, null, null, null, emptyMap(), "cancelled", "")
                owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
                replies.start(context, null, request)
                service.get().onStartCommand(null, 0, 1)
                if (background) owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.STARTED
                if (stage == "stopped") replies.background(context)
                assertTrue(manager.activeNotifications.any { it.id == ChatReplyService.ID })
                withTimeout(10_000) {
                    while (replies.running.value != null) { main.idle(); delay(10) }
                }
                service.destroy()
                assertEquals("Final", replies.result.value?.message?.content)
                assertTrue(manager.activeNotifications.none { it.id == ChatReplyService.ID })
                val result = manager.activeNotifications.singleOrNull { it.id == ChatReplyService.RESULT_ID }
                assertEquals(background, result != null)
                if (background) assertEquals("chat_reply_result", result?.notification?.channelId)
                owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
                assertTrue(manager.activeNotifications.none { it.id == ChatReplyService.RESULT_ID })
            }
            assertEquals(3, http.requestCount)
        } finally {
            removeReader()
            replies.running.value?.cancel()
            replies.result.value?.let { replies.consume(it) }
            ChatReplyService.opened(context)
            SshBackgroundPolicy.reset(context)
        }
    }

    @Test fun discoveryChecksOnlyTheSelectedPortWithoutCredentialsOrChat() = fixture { config, http ->
        val target = AgentTarget(AgentKind.HERMES, http.port)
        http.enqueue(MockResponse().setResponseCode(401))
        http.reply("""{"data":[{"id":"demo","owned_by":"hermes"}]}""")
        http.reply("<html>Dashboard</html>")
        http.reply("""{"data":[{"id":"bad name","owned_by":"hermes"}]}""")
        assertEquals(AgentError.Reason.AUTH, AgentClient.discover(config, target).problem)
        assertNull(AgentClient.discover(config, target).problem)
        repeat(2) { assertEquals(AgentError.Reason.INCOMPATIBLE, AgentClient.discover(config, target).problem) }
        assertEquals(4, http.requestCount)
        repeat(4) {
            val request = http.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/v1/models", request.path)
            assertNull(request.getHeader("Authorization"))
        }
    }

    @Test fun authenticatedSkillsAndPhotosStayOnSelectedChannel() = fixture { config, http ->
        http.reply("""{"data":[{"id":"agent-a","owned_by":"hermes"}]}""")
        http.reply("""{"data":[{"name":"review","description":"Review"},{"name":"bad/name"}]}""")
        val agent = AgentClient.connect(config, AgentTarget(AgentKind.HERMES, http.port), "fixture")
        assertEquals("review", agent.skills.single().name)
        assertEquals("Bearer fixture", http.takeRequest().getHeader("Authorization"))
        assertEquals("/v1/skills", http.takeRequest().path)
        http.reply("""{"choices":[{"message":{"content":"ok"}}]}""")
        val user = ChatMessage(role = "user", content = "/review note", agentId = agent.id)
        val result = AgentClient.send(config, agent, "demo", listOf(user.copy(agentId = null, content = "private-other-provider")),
            user, listOf("AAA", "BBB"), false, "")
        assertEquals("ok", result.text)
        val request = http.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        val body = request.body.readUtf8()
        assertFalse(body.contains("private-other-provider"))
        assertTrue(body.contains("installed skill review"))
        assertEquals(3, JSONObject(body).getJSONArray("messages").getJSONObject(1).getJSONArray("content").length())
    }
    @Test fun openClawRejectsRedirectsAndDoesNotRetryChargedRequests() = fixture { config, http ->
        val target = AgentTarget(AgentKind.CLAW, http.port)
        http.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/other"))
        val problem = runCatching { AgentClient.connect(config, target, "fixture") }.exceptionOrNull()
        assertEquals(AgentError.Reason.INCOMPATIBLE, (problem as AgentError).reason)
        http.reply("""{"data":[{"id":"openclaw/default"}]}""")
        val agent = AgentClient.connect(config, target, "fixture")
        http.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        val message = ChatMessage(role = "user", content = "hello", agentId = agent.id)
        assertTrue(runCatching { AgentClient.send(config, agent, "demo", emptyList(), message, emptyList(), true, "") }.isFailure)
        assertEquals(3, http.requestCount)
    }
    @Test fun codeWaitsForCompletionAndOnlyReadsNewText() = fixture { config, http ->
        http.reply("""{"data":[]}""")
        val agent = AgentClient.connect(config, AgentTarget(AgentKind.CODE, http.port), "fixture")
        assertTrue(http.takeRequest().getHeader("Authorization")!!.startsWith("Basic "))
        http.reply("""{"data":{"id":"ses_demo"}}""")
        http.reply("""{"data":{"id":"msg_1"}}""")
        http.enqueue(MockResponse().setResponseCode(204))
        http.reply("""{"data":[{"type":"assistant","model":{"id":"demo-model"},"tokens":{"input":2,"output":6},"cost":0.0123,"content":[{"type":"reasoning","text":"private"},{"type":"text","text":"Done"}]},{"id":"msg_1","type":"user"}]}""")
        val message = ChatMessage(role = "user", content = "hello", agentId = agent.id)
        val result = AgentClient.send(config, agent, "demo", emptyList(), message, emptyList(), false, "")
        assertEquals("Done", result.text)
        assertEquals("demo-model", result.model)
        assertEquals(8L, result.usage.total)
        assertEquals(0.0123, result.usage.usd, 0.000001)
        assertEquals("ses_demo", result.remoteId)
        assertEquals("/api/session", http.takeRequest().path)
        assertEquals("/api/session/ses_demo/prompt", http.takeRequest().path)
        assertEquals("/api/experimental/session/ses_demo/wait", http.takeRequest().path)
    }

    @Test fun explicitAuthErrorsNeverExposeResponseBodiesOrTryAnotherService() = fixture { config, http ->
        http.enqueue(MockResponse().setResponseCode(401).setBody("do not display"))
        val target = AgentTarget(AgentKind.HERMES, http.port)
        val error = runCatching { AgentClient.connect(config, target, "fixture") }.exceptionOrNull()
        assertEquals(AgentError.Reason.AUTH, (error as AgentError).reason)
        assertFalse(error.toString().contains("do not display"))
        assertEquals(1, http.requestCount)
    }

    @Test fun cancellingAnAgentClosesTheRequestWithoutReplayingIt() = fixture { config, http ->
        http.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
        coroutineScope {
            val agent = AgentConnection(AgentTarget(AgentKind.HERMES, http.port), "fixture", "hermes-agent", emptyList())
            val request = async(Dispatchers.IO) {
                AgentClient.send(config, agent, "example", emptyList(), ChatMessage(role = "user", content = "hello", agentId = agent.id), emptyList(), false, "")
            }
            assertNotNull(http.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS))
            withTimeout(5000) { request.cancelAndJoin() }
            assertTrue(request.isCancelled)
            assertEquals(1, http.requestCount)
        }
    }

    @Test fun hermesPicksProviderAndModelWithoutChangingAgentOrSendingDraft() = fixture { config, http ->
        val agent = AgentConnection(AgentTarget(AgentKind.HERMES, http.port), "fixture", "hermes-agent", emptyList())
        http.reply("""{"data":[{"id":"hermes-agent","owned_by":"hermes"},{"id":"fast","owned_by":"hermes"}]}""")
        http.reply("""{"model":"small","provider":"local","providers":[{"slug":"local","models":["small","large","large","fast","bad id"]},{"slug":"other","models":["large"]},{"slug":"skip","authenticated":false,"models":["disabled"]}]}""")
        val options = loadAgentModels(config, agent)
        assertEquals(listOf(AgentModel("hermes-agent"), AgentModel("fast"), AgentModel("small", "local"),
            AgentModel("large", "local"), AgentModel("large", "other")), options.models)
        val chosen = agent.select(options.models.last())
        assertEquals(agent.id, chosen.id)
        assertEquals(2, http.requestCount)
        assertEquals("/v1/models", http.takeRequest().path)
        assertEquals("/api/model/options", http.takeRequest().path)
        http.reply("""{"choices":[{"message":{"content":"OK"}}]}""")
        AgentClient.send(config, chosen, "demo", emptyList(), ChatMessage(role = "user", content = "test", agentId = agent.id), emptyList(), false, "")
        val request = JSONObject(http.takeRequest().body.readUtf8())
        assertEquals("large", request.getString("model"))
        assertEquals("other", request.getString("provider"))
        assertEquals(agent.model, chosen.select(null).selectedModel)
        assertTrue(agentCatalog(agent.model, null, null).limited)
    }

    @Test fun streamingShowsTextBeforeFinishAndKeepsOnlyAnswerAndUsage() = fixture { config, http ->
        val agent = AgentConnection(AgentTarget(AgentKind.HERMES, http.port), "fixture", "hermes-agent", emptyList())
        val message = ChatMessage(role = "user", content = "test", agentId = agent.id)
        val first = ": keepalive\r\n\r\n" +
            "event: hermes.tool.progress\ndata: {\"choices\":[{\"delta\":{\"content\":\"tool data\"}}]}\n\n" +
            "event: approval.request\ndata: hidden\n\n" +
            "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"private\"}}]}\n\n" +
            "data: {\"model\":\"sample\",\"choices\":[{\"delta\":{\"content\":\"Halo\"}}]}\r\n\r\n"
        val last = "data: {\"choices\":[{\"delta\":{\"content\":\" dunia 🌏\"}}]}\n\n" +
            "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":4}}\n\n" +
            "data: [DONE]\n\n"
        http.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream; charset=utf-8").setBody(first + last)
            .throttleBody(first.toByteArray().size.toLong(), 1200, java.util.concurrent.TimeUnit.MILLISECONDS))
        val updates = mutableListOf<String>()
        val start = System.nanoTime()
        var firstAt = 0L
        val result = AgentClient.send(config, agent, "test", emptyList(), message, emptyList(), false, "") {
            if (updates.isEmpty()) firstAt = System.nanoTime()
            updates.add(it)
        }
        val end = System.nanoTime()
        assertEquals("Halo", updates.first())
        assertTrue("Expected text before the delayed terminal frame", end - firstAt > 400_000_000L)
        println("Simulated SSE first=${(firstAt-start)/1_000_000}ms complete=${(end-start)/1_000_000}ms")
        assertEquals("Halo dunia 🌏", result.text)
        assertEquals("sample", result.model)
        assertEquals(11L, result.usage.total)
        assertEquals(1, http.requestCount)
        assertTrue(JSONObject(http.takeRequest().body.readUtf8()).getBoolean("stream"))
    }

    @Test fun incompleteStreamErrorsAndQuestionsNeverBecomePrematureAnswers() = fixture { config, http ->
        val agent = AgentConnection(AgentTarget(AgentKind.HERMES, http.port), "", "hermes-agent", emptyList())
        val message = ChatMessage(role = "user", content = "test", agentId = agent.id)
        fun queue(body: String) { http.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setChunkedBody(body, 5)) }
        val partial = "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n"
        queue(partial)
        queue(partial + "data: {\"error\":{\"message\":\"hidden\"}}\n\ndata: [DONE]\n\n")
        queue("data: {\"choices\":[{\"delta\":{\"content\":\"{\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"}  🐾\"}}]}\n\ndata: [DONE]\n\n")
        repeat(2) {
            val error = runCatching { AgentClient.send(config, agent, "demo", emptyList(), message, emptyList(), false, "") }.exceptionOrNull()
            assertEquals(AgentError.Reason.FAILED, (error as AgentError).reason)
            assertFalse(error.toString().contains("hidden"))
        }
        val result = AgentClient.send(config, agent, "demo", emptyList(), message, emptyList(), false, "") { fail("Raw question preview") }
        assertEquals("{}  🐾", result.text)
        assertEquals(3, http.requestCount)
    }

    @Test fun idleTunnelIsReusedForTheSameAgentAndReleasedOnExitOrExpiry() = fixture { config, _ ->
        coroutineScope {
            val tunnel = ChatTunnel(this, idleMillis = 500)
            val first = viaAgentSsh(config, tunnel, "one") { it }
            val second = viaAgentSsh(config, tunnel, "one") { it }
            assertSame(first, second)
            val other = viaAgentSsh(config, tunnel, "two") { it }
            assertNotSame(first, other)
            tunnel.clear()
            withTimeout(5000) { while (other.isConnected || first.isConnected) delay(20) }
            val expired = viaAgentSsh(config, tunnel, "two") { it }
            withTimeout(5000) { while (expired.isConnected) delay(20) }
            val background = viaAgentSsh(config, tunnel, "two") { tunnel.clear(); it }
            assertFalse(background.isConnected)
        }
    }

    @Test fun workspaceIsLiteralVerifiedAndScopedToOneAgentAndProfile() {
        val directory = kotlin.io.path.createTempDirectory("chat_folder_").toFile()
        try {
            val child = directory.resolve("Sample * ? project").apply { mkdir() }
            child.resolve("notes.txt").writeText("excluded file contents")
            child.resolve("docs").mkdir()
            child.resolve(".hidden").mkdir()
            fixture(directory) { config, http ->
                val path = "/${child.name}"
                val page = browseWorkspace(config, path)
                assertEquals(path, page.path)
                assertEquals(listOf("docs"), page.folders)
                assertTrue(runCatching { browseWorkspace(config, "$path/notes.txt") }.isFailure)
                assertEquals(0, http.requestCount)
                val agent = AgentConnection(AgentTarget(AgentKind.HERMES, http.port), "", "hermes-agent", emptyList())
                val folder = ChatWorkspace(path, agentIdentity("one", config), agent.id)
                val restored = checkNotNull(ChatWorkspace.parse(folder.json()))
                val message = ChatMessage(role = "user", content = "Inspect project", agentId = agent.id)
                assertFalse(restored.matches(agentIdentity("one", config.copy(sshUser = "another")), agent))
                assertFalse(restored.matches(agentIdentity("one", config), null))
                assertFalse(restored.matches(agentIdentity("one", config), AgentConnection(agent.target, "", agent.model, emptyList())))
                assertTrue(runCatching { AgentClient.send(config, agent, "example", emptyList(), message, emptyList(), false, "",
                    workspace = restored, profile = "two") }.isFailure)
                assertEquals(0, http.requestCount)
                http.reply("""{"choices":[{"message":{"content":"ok"}}]}""")
                AgentClient.send(config, agent, "example", emptyList(), message, emptyList(), false, "", workspace = restored, profile = "one")
                val raw = http.takeRequest().body.readUtf8()
                val items = JSONObject(raw).getJSONArray("messages")
                assertFalse(items.getJSONObject(0).getString("content").contains(child.name))
                val text = items.getJSONObject(1).getString("content")
                assertEquals(path, JSONObject(text.substringBefore('\n')).getString("working_directory"))
                assertTrue(text.endsWith(message.content))
                assertFalse(raw.contains("notes.txt") || raw.contains("excluded file contents"))
                assertEquals(1, http.requestCount)
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun backgroundStreamSurvivesUiDisposalAndCountsOneAnswer() = fixture { config, http ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        SshBackgroundPolicy.setKeepConnected(context, true)
        ChatUsage.clear(context)
        // MockWebServer throttles incoming request bodies too. Make the first SSE block
        // larger than the posted JSON so only the terminal [DONE] frame is delayed.
        val first = ": " + "x".repeat(8192) + "\n\n" + "data: {\"choices\":[{\"delta\":{\"content\":\"first\"}}]}\n\n"
        http.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(first + "data: [DONE]\n\n")
            .throttleBody(first.toByteArray().size.toLong(), 1500, java.util.concurrent.TimeUnit.MILLISECONDS))
        val agent = AgentConnection(AgentTarget(AgentKind.HERMES, http.port), "", "hermes-agent", emptyList())
        val prompt = ChatMessage(role = "user", content = "hello", agentId = agent.id)
        val session = HermesChatSession(messages = listOf(prompt))
        val ui = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tunnel = ChatTunnel(ui)
        val owner = ChatReplies(CoroutineScope(currentCoroutineContext()))
        val request = ChatRequest(session.id, "demo", config, agent, HermesApiClient(), AppPreferences(), emptyList(), prompt,
            null, tunnel, null, emptyMap(), "cancelled", "")
        owner.start(context, null, request)
        val running = checkNotNull(owner.running.value)
        while (http.requestCount == 0 && running.job.isActive) delay(20)
        assertEquals(1, http.requestCount)
        owner.background(context)
        while (running.preview.value.isEmpty() && running.job.isActive) delay(20)
        assertEquals("Live text expected before stream completion, error=${owner.result.value?.message?.isError}", "first", running.preview.value)
        tunnel.clear()
        ui.cancel()
        owner.background(context)
        owner.start(context, null, request)
        assertSame(running, owner.running.value)
        assertEquals(listOf(prompt), session.conversation(running.promptId))
        assertTrue(session.conversation().last().isError)
        running.job.join()
        assertNull(owner.running.value)
        val result = checkNotNull(owner.result.value)
        assertEquals(session.id, result.session)
        assertEquals("first", result.message.content)
        assertEquals(running.bubble.id, result.message.id)
        assertEquals(running.bubble.timestamp, result.message.timestamp)
        assertEquals("first".length, result.streamedChars)
        assertFalse(result.message.isError)
        assertEquals(1, http.requestCount)
        assertEquals(1, ChatUsage.samples(context, 0, System.currentTimeMillis()).size)
        owner.consume(result)
        assertNull(owner.result.value)
    }

    @Test fun disconnectPolicyStopsAgentWithoutResubmitting() = fixture { config, http ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        SshBackgroundPolicy.setKeepConnected(context, false)
        try {
            http.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            val agent = AgentConnection(AgentTarget(AgentKind.HERMES, http.port), "", "hermes-agent", emptyList())
            val prompt = ChatMessage(role = "user", content = "hello", agentId = agent.id)
            val owner = ChatReplies(CoroutineScope(currentCoroutineContext()))
            owner.start(context, null, ChatRequest("conversation", "demo", config, agent, HermesApiClient(), AppPreferences(),
                emptyList(), prompt, null, null, null, emptyMap(), "cancelled", ""))
            val turn = checkNotNull(owner.running.value)
            while (http.requestCount == 0) delay(20)
            val held = FollowUp(prompt.copy(id = "next", content = "later"))
            assertTrue(turn.queue.enqueue(held))
            owner.background(context)
            turn.job.join()
            assertSame(held, owner.result.value?.paused?.pending?.value?.single())
            assertNull(owner.running.value)
            assertEquals("cancelled", owner.result.value?.message?.content)
            assertEquals(1, http.requestCount)
        } finally { SshBackgroundPolicy.reset(context) }
    }

    @Test fun originalFilesUsePrivateSftpFolderAndVerifySizeWithoutChatOrShell() {
        val directory = kotlin.io.path.createTempDirectory("agent_files_").toFile()
        try {
            fixture(directory) { config, http ->
                val pdf = byteArrayOf(37, 80, 68, 70, 0, -1)
                val file = AgentFile("../../report [1].pdf", pdf.size.toLong()) { pdf.inputStream() }
                var sent = 0L
                val paths = uploadAgentFiles(config, listOf(file, file)) { sent = it }
                assertEquals(12L, sent)
                assertEquals(2, paths.distinct().size)
                paths.forEach { path ->
                    assertTrue(path.startsWith("/Hermes-Chat-") && path.endsWith(".pdf") && !path.contains(".."))
                    assertArrayEquals(pdf, directory.resolve(path.removePrefix("/")).readBytes())
                }
                val changed = AgentFile("changed.bin", 99L) { pdf.inputStream() }
                assertTrue(runCatching { uploadAgentFiles(config, listOf(changed)) {} }.isFailure)
                assertEquals(1, directory.listFiles()!!.size)
                assertEquals(0, http.requestCount)
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun lostCapabilityCheckRetriesBeforeOnlyOneSubmission() = fixture { config, http ->
        http.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST))
        http.reply(runFlags)
        http.reply("""{"run_id":"run_test","status":"started"}""")
        http.reply("""{"run_id":"run_test","status":"completed","output":"Ready"}""")
        assertEquals("Ready", chat(config, localAgent(http), RunProgress()).text)
        assertEquals(4, http.requestCount)
        assertEquals(listOf("GET", "GET", "POST", "GET"), List(4) { http.takeRequest().method })
    }

    @Test fun openClawStreamsAndDoesNotReplayDroppedPhoto() = fixture { config, http ->
        val agent = AgentConnection(AgentTarget(AgentKind.CLAW, http.port), "fixture", "openclaw/default", emptyList())
        val message = ChatMessage(role = "user", content = "sample", agentId = agent.id)
        http.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Ready\"}}]}\n\ndata: [DONE]\n\n"))
        val updates = mutableListOf<String>()
        val reply = AgentClient.send(config, agent, "sample", emptyList(), message, emptyList(), false, "") { updates.add(it) }
        assertEquals("Ready", reply.text)
        assertEquals("Ready", updates.first())
        val body = JSONObject(http.takeRequest().body.readUtf8())
        assertTrue(body.getBoolean("stream"))
        assertEquals("${agent.id}-sample", body.getString("user"))
        http.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST))
        val failure = runCatching { AgentClient.send(config, agent, "sample", emptyList(), message, listOf("AAAA"), false, "") }.exceptionOrNull()
        assertEquals(AgentError.Reason.INTERRUPTED, (failure as AgentError).reason)
        assertEquals(2, http.requestCount)
    }

    @Test fun failedPhotosStayBoundToOneTurnAndQueuePauses() = fixture { config, http ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        val agent = localAgent(http)
        val prompt = ChatMessage(role = "user", content = "sample", agentId = agent.id, hasPhoto = true)
        val owner = ChatReplies(CoroutineScope(currentCoroutineContext()))
        val errors = mapOf(AgentError.Reason.PAYLOAD to "large", AgentError.Reason.BUSY to "busy")
        try {
            listOf(413 to "large", 429 to "busy").forEach { (status, expected) ->
                http.enqueue(MockResponse().setResponseCode(status))
                owner.start(context, null, ChatRequest("chat", "profile", config, agent, HermesApiClient(), AppPreferences(),
                    emptyList(), prompt, listOf("AAAA"), null, null, errors, "cancelled", "hint"))
                val turn = checkNotNull(owner.running.value)
                assertTrue(turn.queue.enqueue(FollowUp(prompt.copy(id = "next", hasPhoto = false))))
                turn.job.join()
                assertEquals(expected, owner.result.value?.message?.content)
                assertTrue(owner.result.value?.paused?.paused == true)
                val retry = checkNotNull(owner.retryPhotos.value)
                val identity = photoBinding("profile", config, agent)
                assertEquals(listOf("AAAA"), retry.forTurn("chat", prompt.id, identity))
                assertNull(retry.forTurn("other", prompt.id, identity))
                assertNull(retry.forTurn("chat", "other", identity))
                assertNull(retry.forTurn("chat", prompt.id, photoBinding("profile", config, agent.select(AgentModel("other")))))
            }
            assertEquals(2, http.requestCount)
        } finally { owner.clearPhotos() }
    }

    @Test fun followUpsRunInOrderWithPriorAnswersAndPauseOnQuestion() = fixture { config, http ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        val agent = localAgent(http)
        val prompt = ChatMessage(role = "user", content = "first", agentId = agent.id)
        val owner = ChatReplies(CoroutineScope(currentCoroutineContext()))
        val question = """{"type":"question","questions":[{"question":"Choose","options":["A","B"]}]}"""
        val ordinary = """{"status":"ok"}"""
        for (text in listOf("one", ordinary, question)) http.reply("""{"choices":[{"message":{"content":${JSONObject.quote(text)}}}]}""")
        owner.start(context, null, ChatRequest("chat", "profile", config, agent, HermesApiClient(), AppPreferences(),
            emptyList(), prompt, null, null, null, emptyMap(), "cancelled", ""))
        val queue = checkNotNull(owner.running.value).queue
        for (text in listOf("second", "third", "held")) assertTrue(queue.enqueue(FollowUp(prompt.copy(id = text, content = text))))
        while (owner.running.value != null) owner.running.value?.job?.join()
        assertEquals(3, http.requestCount)
        val messages = List(3) { JSONObject(http.takeRequest().body.readUtf8()).getJSONArray("messages") }
        assertEquals(listOf(2, 4, 6), messages.map { it.length() })
        assertEquals(listOf("first", "one", "second", ordinary, "third"), (1..5).map { messages.last().getJSONObject(it).getString("content") })
        assertEquals(question, owner.result.value?.message?.content)
        assertEquals("held", owner.result.value?.paused?.pending?.value?.single()?.message?.content)
        assertNull(queue.take())
    }

    @Test fun uploadRetrySkipsVerifiedFilesAndCountsTheirBytes() {
        val directory = kotlin.io.path.createTempDirectory("retry_files_").toFile()
        try {
            fixture(directory) { config, http ->
                var firstReads = 0
                var secondReads = 0
                val batch = AgentUpload(config, listOf(AgentFile("one.txt", 3) { firstReads++; "one".byteInputStream() },
                    AgentFile("two.txt", 3) { if (secondReads++ == 0) throw java.io.IOException(); "two".byteInputStream() }))
                assertTrue(runCatching { batch.send {} }.isFailure)
                assertEquals(1, batch.completed)
                val bytes = mutableListOf<Long>()
                val paths = batch.send { bytes.add(it) }
                assertEquals(listOf(3L, 6L), bytes)
                assertEquals(listOf("one", "two"), paths.map { directory.resolve(it.removePrefix("/")).readText() })
                assertEquals(1, firstReads)
                assertEquals(2, secondReads)
                assertEquals(0, http.requestCount)
            }
        } finally { directory.deleteRecursively() }
    }
}
