package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.agent.*
import com.example.data.hermes.*
import com.example.data.model.ServerConfig
import com.example.ui.hermes.*
import com.example.ui.settings.ChatUsagePanel
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
class AgentChatTest {
    @get:Rule val compose = createComposeRule(kotlinx.coroutines.test.StandardTestDispatcher())
    private val context get() = RuntimeEnvironment.getApplication()
    private val form = """{"type":"question","questions":[{"question":"Mau dirangkum seperti apa?","options":["Poin singkat","Rincian per orang"]},{"question":"Sertakan bagian mana?","multiple":true,"options":["Tugas","Tenggat"]}]}"""
    private fun capture(name: String, tag: String? = null) = (if (tag == null) compose.onRoot() else compose.onNodeWithTag(tag)).captureRoboImage(filePath = "build/outputs/chat-files/$name.png",
        roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))

    @Test fun interruptedRunRestoresFetchTargetAndStatusWithoutReplay() {
        val user = ChatMessage(role = "user", content = "Check", agentId = "demo", remoteId = "run_demo")
        val session = HermesChatSession(messages = listOf(user))
        assertEquals("run_demo", session.conversation().last().remoteId)
        assertTrue(session.conversation().last().isError)
        assertEquals(listOf(user), session.conversation(user.id))
    }

    @Test fun reconnectLineUsesTheRealAttemptAndDistinguishesOfflineFromRetrying() {
        val offline = androidx.compose.runtime.mutableStateOf(true)
        val notice = androidx.compose.runtime.mutableStateOf<com.example.data.hermes.RetryNotice?>(null)
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            androidx.compose.material3.Surface {
                RetryLine(notice.value, offline.value, false)
            }
        } }
        compose.onNodeWithText("Jaringan terputus").assertIsDisplayed()
        compose.runOnIdle { notice.value = com.example.data.hermes.RetryNotice(3, 9) }
        compose.onNodeWithText("Menunggu jaringan (3/9)").assertIsDisplayed()
        compose.runOnIdle { offline.value = false }
        compose.onNodeWithText("Menyambung otomatis (3/9)").assertIsDisplayed()
        capture("retry", "chat_retry_status")
    }

    @Test fun headerSwitchesFromAgentWithoutVisitingSetup() {
        var switches = 0
        compose.setContent { MyApplicationTheme {
            HermesChatHeader("sample", "Sample", "Demo", com.example.data.model.LlmProvider.CUSTOM,
                true, true, true, {}, {}, {}, {}, {}, {}, { switches++ }, { fail("Opened setup") }, "Hermes Agent")
        } }
        compose.onNodeWithTag("chat_destination").performClick()
        compose.onNodeWithTag("switch_agent").assertIsSelected()
        capture("destinations", "action_menu")
        compose.onNodeWithTag("switch_provider").performClick()
        assertEquals(1, switches)
    }

    @Test fun historySeparatesLegacyProviderAndEachAgentWithoutKeepingTranscripts() = kotlinx.coroutines.runBlocking {
        val vault = com.example.data.security.EncryptedStorage(context)
        val prefs = context.getSharedPreferences("homeserver_encrypted_vault", android.content.Context.MODE_PRIVATE)
        val records = mapOf("direct" to null, "alpha" to "a", "beta" to "b", "older" to "a")
        val editor = prefs.edit().putString("hermes_chat_session_ids", "mixed," + records.keys.joinToString(","))
        records.forEach { (id, agent) ->
            val prompt = JSONObject().put("role", "user").put("content", "x".repeat(10_000)).put("agentId", agent)
            val session = JSONObject().put("id", id).put("title", id).put("messages", org.json.JSONArray().put(prompt))
            editor.putString("hermes_session_$id", session.toString())
        }
        editor.putString("hermes_session_mixed", """{"id":"mixed","messages":[{"role":"user","content":"direct"},{"role":"user","content":"agent","agentId":"a"}]}""")
            .putString("active_chat_session_id", "alpha").commit()
        assertEquals("direct", vault.currentChat(null).id)
        assertEquals("alpha", vault.currentChat("a").id)
        assertEquals("beta", vault.currentChat("b").id)
        assertEquals(listOf("direct"), vault.historyFor(null).map { it.id })
        assertEquals(listOf("alpha", "older"), vault.historyFor("a").map { it.id })
        assertEquals(180, vault.historyFor("b").single().excerpt.length)
        assertNull(vault.chatFor("direct", "a"))
        assertNull(vault.chatFor("alpha", null))
        vault.setActiveChatSessionId("older", "a")
        vault.setActiveChatSessionId("", null)
        val reopened = com.example.data.security.EncryptedStorage(context)
        assertTrue(reopened.currentChat(null).messages.isEmpty())
        assertEquals("older", reopened.currentChat("a").id)
        reopened.deleteChatSession("older")
        assertEquals("alpha", reopened.currentChat("a").id)
        assertTrue(reopened.currentChat(null).messages.isEmpty())
        assertTrue(reopened.currentChat("unknown").messages.isEmpty())
    }

    @Test fun compactContextKeepsTranscriptAndIsolatesAgent() {
        val original = List(6) { index -> ChatMessage(role = if (index % 2 == 0) "user" else "assistant",
            content = "entry $index " + "sample text ".repeat(60) + " conclusion $index", agentId = "one") } +
            ChatMessage(role = "user", content = "foreign", agentId = "other")
        val draft = compactChat(original, "one")!!
        assertEquals(6, draft.count)
        assertTrue(draft.excerpt.length < draft.before)
        assertTrue("conclusion 5" in draft.excerpt && "foreign" !in draft.excerpt)
        val marker = ChatMessage(role = "assistant", content = draft.excerpt, agentId = "one", actionType = COMPACT_CONTEXT)
        val all = original + marker
        assertEquals(listOf(marker), agentContext(all, "one"))
        assertEquals(listOf(original.last()), agentContext(all, "other"))
        assertFalse(marker.canOfferCommandActions)
        assertNull(compactChat(all, "one"))
        assertEquals(8, all.size)
    }

    @Test fun sensitiveOrStaleApprovalCannotBeGranted() {
        val raw = JSONObject("""{"status":"waiting_for_approval","approval":{"command":"tool --token sample","request_id":"ask"}}""")
        val request = pendingApproval(raw)!!
        assertNull(request.command)
        assertFalse(request.once)
        val progress = RunProgress()
        progress.state.value = RunState(approval = request)
        progress.decide(request, true)
        assertTrue(progress.actions.tryReceive().isFailure)
        progress.decide(request, false)
        assertFalse(progress.actions.tryReceive().getOrThrow().allow)
        raw.put("status", "completed")
        assertNull(pendingApproval(raw))
    }

    @Test fun activityAndApprovalRequireReviewBeforeApproving() {
        val pending = RunApproval("test", 1, "pwd", true)
        val state = RunState(RunPhase.WORKING, listOf(RunStep(Work.SKILL, Outcome.DONE, "project-review"),
            RunStep(Work.TERMINAL, Outcome.ACTIVE, "git …")), pending, true)
        val review = androidx.compose.runtime.mutableStateOf(false)
        var sent: Boolean? = null
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ActivityList(state.steps, true)
                    RunControls(state) { review.value = true }
                    if (review.value) ReviewApproval(pending, { review.value = false }) { sent = it; review.value = false }
                }
            }
        } }
        compose.onNodeWithTag("review_action").assertIsDisplayed()
        compose.onNodeWithTag("toggle_activity").performClick()
        compose.onNodeWithText("git …").assertIsDisplayed()
        capture("run_activity")
        compose.onNodeWithTag("review_action").performClick()
        compose.onNodeWithText("pwd").assertIsDisplayed()
        assertNull(sent)
        compose.onNodeWithTag("approve_once").performClick()
        assertEquals(true, sent)
    }

    @Test fun workspaceRequiresVerifiedLocationAndExplicitSelection() {
        var chosen: String? = null
        val visited = mutableListOf<String?>()
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            WorkspaceSheet("/work", null, load = { path ->
                visited.add(path)
                when (path) {
                    "/work" -> WorkspaceDirectory(path, listOf("Archive", "Mobile App", "Website"))
                    "/work/Mobile App" -> WorkspaceDirectory(path, listOf("app", "docs", "scripts"))
                    else -> error("private exception")
                }
            }, dismiss = {}, apply = { chosen = it })
        } }
        compose.onNodeWithText("Mobile App").performClick()
        compose.onNodeWithTag("workspace_path").assertTextContains("/work/Mobile App")
        compose.onNodeWithTag("workspace_apply").assertIsEnabled()
        capture("workspace_picker", "workspace_sheet")
        assertNull(chosen)
        compose.onNodeWithTag("workspace_path").performTextReplacement("/work/missing")
        compose.onNodeWithTag("workspace_apply").assertIsNotEnabled()
        compose.onNodeWithTag("workspace_go").performClick()
        compose.onNodeWithTag("workspace_apply").assertIsNotEnabled()
        compose.onNodeWithText("private exception", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("workspace_up").performClick()
        compose.onNodeWithText("Website").assertExists()
        compose.onNodeWithTag("workspace_apply").performClick()
        assertEquals("/work", chosen)
        assertEquals(listOf("/work", "/work/Mobile App", "/work/missing", "/work"), visited)
    }

    @Test fun workingFolderCanBeRemovedEvenWhenServerIsOffline() {
        var path: String? = "/work/old"
        compose.setContent { MyApplicationTheme(darkTheme = false) {
            WorkspaceSheet(path, path, load = { error("offline") }, dismiss = {}, apply = { path = it })
        } }
        compose.onNodeWithTag("workspace_apply").assertIsNotEnabled()
        compose.onNodeWithTag("workspace_remove").performClick()
        assertNull(path)
    }

    @Test fun rejectsAmbiguousOrUnsafeDirectoryNames() {
        listOf("", "local", "/work//dir", "/..", "/a/./b", "/dir/", "/dir\ncmd", "/a\u202eb", "/" + "x".repeat(4096)).forEach {
            assertFalse(validWorkspace(it))
        }
        assertTrue(validWorkspace("/"))
        assertTrue(validWorkspace("/work/Team Project"))
        assertNull(ChatWorkspace.parse(JSONObject().put("path", "/work")))
    }

    @Test fun chatNotificationHasNoPayloadOrLockBypass() {
        val notification = ChatReplyService.notification(context)
        assertEquals(android.app.Notification.VISIBILITY_SECRET, notification.visibility)
        assertTrue(notification.actions.isNullOrEmpty())
        val open = org.robolectric.Shadows.shadowOf(notification.contentIntent).savedIntent
        assertEquals(ChatReplyService.OPEN, open.action)
        assertEquals(MainActivity::class.java.name, open.component?.className)
        assertNull(open.data)
        assertTrue(open.extras?.isEmpty != false)
    }

    @Test fun recreatedChatAttachesToRunningTurnInsteadOfReplayingPrompt() {
        val vault = com.example.data.security.EncryptedStorage(context)
        // Simulate a legacy saved prompt. AndroidKeyStore itself is covered by the device suite.
        context.getSharedPreferences("homeserver_encrypted_vault", android.content.Context.MODE_PRIVATE).edit()
            .putString("hermes_chat_session_ids", "saved")
            .putString("hermes_session_saved", """{"id":"saved","messages":[{"id":"pending","role":"user","content":"Check"}]}""")
            .putString("active_chat_session_id", "saved").commit()
        val visible = androidx.compose.runtime.mutableStateOf(false)
        val gate = java.util.concurrent.CountDownLatch(1)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Complete"}}]}"""))
            val client = HermesApiClient(okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                gate.await(45, java.util.concurrent.TimeUnit.SECONDS)
                response
            }.build())
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString())
            val request = ChatRequest("saved", vault.getActiveProfileId(), config, null, client,
                com.example.data.preferences.AppPreferences(), emptyList(), ChatMessage(id = "pending", role = "user", content = "Check"),
                null, null, null, emptyMap(), "cancelled", "")
            val messages = mutableStateListOf<ChatMessage>()
            compose.setContent { MyApplicationTheme {
                if (visible.value) HermesChatScreen(client, config, encryptedStorage = vault, messages = messages)
                else androidx.compose.material3.Text("Locked")
            } }
            fun awaitTurn() = compose.waitUntil(15000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.onAllNodesWithTag("cancel_generation").fetchSemanticsNodes().isNotEmpty()
            }
            try {
                compose.runOnIdle { ChatReplies.shared.start(context, null, request) }
                assertNotNull(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("pending", ChatReplies.shared.running.value?.promptId)
                assertEquals("pending", vault.getActiveOrLatestChatSession().messages.single().id)
                compose.runOnIdle { visible.value = true }
                awaitTurn()
                compose.runOnIdle { visible.value = false }
                compose.onNodeWithText("Locked").assertIsDisplayed()
                compose.runOnIdle { messages.clear(); ChatReplies.shared.background(context); visible.value = true }
                awaitTurn()
                assertEquals(listOf("Check"), messages.map { it.content })
                gate.countDown()
                compose.waitUntil(15000) {
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    compose.onNodeWithTag("hermes_chat_input").assertExists()
                    messages.size == 2
                }
                assertEquals(listOf("Check", "Complete"), messages.map { it.content })
                assertEquals(1, server.requestCount)
            } finally {
                gate.countDown()
                ChatReplies.shared.running.value?.cancel()
            }
        }
    }

    @Test fun interactiveQuestionIsOnlyAnExplicitTextReply() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Baik"}}],"usage":{"prompt_tokens":3,"completion_tokens":7}}"""))
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString())
            val messages = mutableStateListOf(ChatMessage(role = "user", content = "Bantu rangkum catatan rapat."),
                ChatMessage(role = "assistant", content = "Ada tiga keputusan dan lima tugas."), ChatMessage(role = "assistant", content = form))
            ChatUsage.clear(context)
            compose.setContent { MyApplicationTheme(darkTheme = true) { HermesChatScreen(HermesApiClient(), config, messages = messages) } }
            compose.onNodeWithTag("answer_0").performClick()
            capture("questions")
            compose.onNodeWithTag("question_next").performClick()
            compose.onNodeWithTag("answer_0").performClick()
            compose.onNodeWithTag("answer_1").performClick()
            compose.onNodeWithText("Nanti saja").performClick()
            compose.onNodeWithText("Jawab sekarang").performClick()
            compose.onNodeWithText("Kembali").performClick()
            compose.onNodeWithTag("question_next").performClick()
            compose.onNodeWithTag("custom_answer").performTextInput("Risiko")
            assertEquals(0, server.requestCount)
            compose.onNodeWithTag("question_next").performClick()
            compose.waitUntil(10000) { messages.last().content == "Baik" }
            assertEquals(1, server.requestCount)
            assertEquals("1. Poin singkat\n2. Tugas, Tenggat, Risiko", messages[3].content)
            assertTrue(messages[2].questionAnswered)
            compose.waitUntil(10000) { ChatUsage.samples(context, 0, System.currentTimeMillis()).isNotEmpty() }
            val sample = ChatUsage.samples(context, 0, System.currentTimeMillis()).single()
            assertEquals(10L, sample.count.total)
        }
    }

    @Test fun usageGroupsOnlyKnownSourcesAndKeepsMissingDataSeparate() {
        ChatUsage.clear(context)
        val known = tokenUsage(JSONObject("""{"input_tokens":5,"output_tokens":8,"cache_read_input_tokens":2}"""))
        ChatUsage.record(context, "Hermes Agent", known)
        ChatUsage.record(context, "Hermes Agent", tokenUsage(null))
        ChatUsage.record(context, "OpenCode", tokenUsage(JSONObject("""{"input":5,"output":2,"reasoning":1,"cache":{"read":3,"write":1}}""")))
        ChatUsage.record(context, "not a label", known)
        val summary = ChatUsage.samples(context, 0, System.currentTimeMillis()).groupBy { it.service }.mapValues { it.value.totalUsage() }
        assertEquals(2, summary.size)
        assertEquals(UsageCount(2, 1, 7, 8, 15, cached = 2, cacheReports = 1), summary["Hermes Agent"])
        assertEquals(12L, summary["OpenCode"]!!.total)
        compose.setContent { MyApplicationTheme(darkTheme = false) {
            Column(Modifier.verticalScroll(rememberScrollState())) { ChatUsagePanel() }
        } }
        compose.onNodeWithText("7 hari").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("usage_total").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("usage_total").assertTextEquals("27")
        compose.onNodeWithText("1 sesi · 3 balasan").assertExists()
        compose.onNodeWithText("0 dari 3 balasan").assertExists()
        capture("usage")
        compose.onNodeWithTag("usage_chart").performTouchInput { click(centerRight - androidx.compose.ui.geometry.Offset(3f, 0f)) }
        compose.onNodeWithTag("usage_table").performClick()
        compose.onNodeWithText("Tutup tabel").assertExists()
        compose.onNodeWithText("Biaya").performClick()
        compose.onNodeWithTag("usage_total").assertTextEquals("—")
        compose.onNodeWithText("Batas").assertDoesNotExist()
        compose.onNodeWithTag("usage_metric_2").assertDoesNotExist()
        compose.onNodeWithText("Hapus catatan pemakaian").performScrollTo().performClick()
        compose.onNodeWithText("Hapus").performClick()
        compose.waitUntil(10000) { ChatUsage.samples(context, 0, System.currentTimeMillis()).isEmpty() }
    }

    @Test fun usageSeparatesUnpricedFromFreeAndAvoidsDoubleCountingCacheAndReasoning() {
        val open = tokenUsage(JSONObject("""{"prompt_tokens":80,"completion_tokens":20,"prompt_tokens_details":{"cached_tokens":50},"completion_tokens_details":{"reasoning_tokens":12}}"""), 0.0)
        assertEquals(100L, open.total)
        assertEquals(50L, open.cached)
        assertEquals(12L, open.reasoning)
        assertEquals(1L, open.priced)
        assertEquals(0L, tokenUsage(null).priced)
        assertEquals(0L, tokenUsage(null, -1.0).priced)
        assertEquals(0L, tokenUsage(null, Double.NaN).priced)
        ChatUsage.clear(context)
        val now = System.currentTimeMillis()
        val start = UsagePeriod.HOURS.starts(now).first()
        ChatUsage.record(context, "OpenCode", open, now - 91L * 86400000, session = "pruned")
        ChatUsage.record(context, "OpenCode", open, start - 1, session = "other")
        ChatUsage.record(context, "OpenCode", open, start, session = "demo")
        ChatUsage.record(context, "OpenCode", tokenUsage(null, 0.25), now, session = "demo")
        val recent = ChatUsage.samples(context, start, now)
        assertEquals(2, recent.size)
        assertEquals(1, recent.sessionCount())
        assertNotEquals("demo", recent.first().session)
        assertEquals(0.25, recent.totalUsage().usd, 0.000001)
        assertEquals(3, ChatUsage.samples(context, 0, now).size)
        assertEquals(listOf(24, 7, 30, 90), UsagePeriod.entries.map { it.starts(now).size })
    }

    @Test fun invalidQuestionsCommandsAndOversizeDraftsStayInert() {
        assertNull(questions(form.replace("\"multiple\":true", "\"execute\":true")))
        assertNull(questions(form.replace("question\"", "permission\"")))
        assertNull(questions(form.replace("Tenggat", "Tugas")))
        assertFalse(List(5) { ChatUpload.Document("note.md", "ok") }.fitsDraft())
        assertFalse(List(3) { ChatUpload.Document("note.md", "x".repeat(524288)) }.fitsDraft())
        val config = ServerConfig("demo.invalid", 22, "demo", "fixture")
        assertNotEquals(agentIdentity("a", config), agentIdentity("b", config))
        assertNotEquals(agentIdentity("a", config), agentIdentity("a", config.copy(sshPort = 2222)))
    }

    @Test fun swipeQuotesAndSlashCompletionDoesNotSend() {
        val messages = mutableStateListOf(ChatMessage(id = "old", role = "assistant", content = "Pesan sebelumnya"))
        compose.setContent { MyApplicationTheme { HermesChatScreen(HermesApiClient(), ServerConfig(), messages = messages) } }
        compose.onNodeWithTag("chat_message_old").performTouchInput { swipeRight() }
        compose.onNodeWithTag("draft_quote").assertExists()
        compose.onNodeWithTag("cancel_reply").performClick()
        compose.onNodeWithTag("hermes_chat_input").performTextInput("/hi")
        compose.onNodeWithTag("chat_command_/status").assertDoesNotExist()
        compose.onNodeWithTag("chat_command_/history").performClick()
        compose.onNodeWithTag("hermes_chat_input").assertTextEquals("/history")
        assertEquals(1, messages.size)
    }

    @Test fun agentSetupDoesNotContactServerWhenOpenedOrChangingSelection() {
        val config = ServerConfig("demo.invalid", 22, "demo", "fixture")
        compose.setContent { MyApplicationTheme(darkTheme = false) { HermesChatScreen(HermesApiClient(), config) } }
        compose.onNodeWithTag("chat_destination").performClick()
        compose.onNodeWithTag("chat_agents").performClick()
        compose.onNodeWithTag("find_agents").assertIsEnabled()
        compose.onNodeWithTag("agent_guide").performClick()
        compose.onNodeWithTag("agent_guide_steps").assertIsDisplayed()
        compose.onNodeWithText("curl -sS", substring = true).assertExists()
        compose.onNodeWithTag("agent_guide").performClick()
        compose.onNodeWithText("OpenCode").assertDoesNotExist()
        compose.onNodeWithTag("agent_HERMES").assertIsSelected()
        compose.onNodeWithTag("agent_CLAW").performClick().assertIsSelected()
        compose.onNodeWithText("18789").assertExists()
        compose.onNodeWithTag("agent_secret").assertDoesNotExist()
        compose.onNodeWithTag("connect_agent").assertDoesNotExist()
        compose.onNodeWithText("Gunakan provider langsung").assertDoesNotExist()
        compose.onNodeWithContentDescription("Tutup").performScrollTo().performClick()
        compose.onNodeWithTag("find_agents").assertDoesNotExist()
        compose.onNodeWithTag("chat_destination").performClick()
        compose.onNodeWithTag("switch_provider").assertIsSelected().performClick()
        compose.onNodeWithTag("switch_provider").assertDoesNotExist()
    }

    @Test fun setupReturnsFromSshProfileWithoutOpeningProviderOrConnecting() {
        val config = androidx.compose.runtime.mutableStateOf(ServerConfig())
        val visible = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent { MyApplicationTheme {
            HermesChatScreen(HermesApiClient(), config.value, isTabActive = visible.value,
                onOpenConnectionSettings = { error("Wrong settings destination") },
                onOpenServerProfiles = { visible.value = false })
        } }
        compose.onNodeWithTag("chat_connect_hermes").performClick()
        compose.onNodeWithTag("setup_agent_ssh").performClick()
        compose.onNodeWithTag("setup_agent_ssh").assertDoesNotExist()
        compose.runOnIdle {
            config.value = ServerConfig("demo.invalid", 22, "demo", "fixture")
            visible.value = true
        }
        compose.onNodeWithText("demo@demo.invalid").assertIsDisplayed()
        compose.onNodeWithTag("find_agents").assertIsEnabled()
        compose.onNodeWithTag("agent_secret").assertDoesNotExist()
        compose.onNodeWithTag("agent_server").performClick()
        compose.runOnIdle { assertFalse(visible.value) }
    }

    @Test fun guidedSetupChecksCustomPortRejectsBadAccessAndNeedsExplicitConfirmation() {
        val ports = mutableListOf<Int>()
        var attempts = 0
        var selected: AgentConnection? = null
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            AgentSheet(ServerConfig("demo.invalid", 22, "demo", "fixture"), "demo", null, null, {}, {}, { selected = it },
                checkService = { _, target ->
                    ports += target.port
                    Discovery(target.kind, true, when (target.port) {
                        8642 -> AgentError.Reason.INCOMPATIBLE
                        8765 -> AgentError.Reason.AUTH
                        else -> null
                    })
                }, connect = { _, target, key, _ ->
                    attempts++
                    if (key != "fixture") throw AgentError(AgentError.Reason.AUTH)
                    AgentConnection(target, key, "hermes-agent", emptyList())
                })
        } }
        compose.onNodeWithTag("find_agents").assertIsDisplayed()
        capture("connect_hermes", "agent_setup")
        compose.onNodeWithTag("find_agents").performClick()
        compose.onNodeWithTag("agent_status").assertTextContains("dashboard", substring = true)
        compose.onNodeWithTag("agent_port_toggle").performClick()
        compose.onNodeWithTag("agent_port").performTextReplacement("65536")
        compose.onNodeWithTag("find_agents").assertIsNotEnabled()
        compose.onNodeWithTag("agent_port").performTextReplacement("8765")
        compose.onNodeWithTag("find_agents").performClick()
        compose.onNodeWithTag("connect_agent").assertIsNotEnabled()
        compose.onNodeWithTag("agent_secret").performTextInput("wrong")
        compose.onNodeWithTag("connect_agent").performScrollTo().performClick()
        compose.onNodeWithTag("agent_status").assertTextContains("ditolak", substring = true)
        compose.onNodeWithTag("connect_agent").assertIsNotEnabled()
        compose.onNodeWithTag("agent_secret").performTextInput("fixture")
        compose.onNodeWithTag("agent_port").performScrollTo().performTextReplacement("8766")
        compose.onNodeWithTag("agent_secret").assertDoesNotExist()
        compose.onNodeWithTag("find_agents").performClick()
        compose.onNodeWithTag("connect_agent").assertIsEnabled()
        compose.onNodeWithTag("agent_secret").assertDoesNotExist()
        compose.onNodeWithTag("agent_port").performTextReplacement("8765")
        compose.onNodeWithTag("agent_port_toggle").performClick()
        compose.onNodeWithTag("find_agents").performClick()
        compose.onNodeWithTag("connect_agent").assertIsNotEnabled()
        capture("connect_hermes_key", "agent_setup")
        compose.onNodeWithTag("agent_secret").performTextInput("Bearer fixture")
        assertNull(selected)
        compose.onNodeWithTag("connect_agent").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(8642, 8765, 8766, 8765), ports)
            assertEquals(2, attempts)
            assertEquals(8765, selected?.target?.port)
        }
    }

    @Test fun activeAgentCanBeKeptOrChangedWithoutConnectingOnSelection() {
        val agent = AgentConnection(AgentTarget(AgentKind.HERMES), "fixture", "hermes-agent", emptyList())
        var closed = false
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            AgentSheet(ServerConfig("demo.invalid", 22, "demo", "fixture"), "demo", null, agent,
                {}, { closed = true }, { fail("Unexpected connection change") }, checkService = { _, _ -> error("Unexpected SSH") })
        } }
        compose.onNodeWithTag("agent_HERMES").assertIsSelected()
        compose.onNodeWithText("Sedang dipakai").assertIsDisplayed()
        compose.onNodeWithTag("connect_agent").assertDoesNotExist()
        compose.onNodeWithText("OpenCode").assertDoesNotExist()
        capture("agent_active", "agent_setup")
        compose.onNodeWithTag("agent_CLAW").performClick().assertIsSelected()
        compose.onNodeWithTag("find_agents").assertIsEnabled()
        compose.onNodeWithTag("agent_HERMES").performClick()
        compose.onNodeWithTag("return_to_chat").performClick()
        assertTrue(closed)
    }

    @Test fun liveAgentBubbleKeepsItsBoundsAndDefersActionsUntilDone() {
        val turn = PendingReply("demo", "prompt", "agent", "profile", "binding")
        val body = androidx.compose.runtime.mutableStateOf("")
        val typing = androidx.compose.runtime.mutableStateOf(true)
        var copied = ""
        var replied = ""
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                Column {
                    val msg = turn.bubble.copy(content = body.value)
                    ActivityList(listOf(RunStep(Work.WEB, Outcome.DONE), RunStep(Work.TERMINAL, Outcome.DONE)), typing.value)
                    ChatMessageItem(msg, typing = typing.value, showTime = true)
                    if (!typing.value) AnswerActions(msg, true, { copied = it }, { replied = it.id })
                }
            }
        } }
        val bubble = compose.onNodeWithTag("chat_message_${turn.bubble.id}")
        compose.onNodeWithTag("waiting_reply").assertIsDisplayed()
        compose.onNodeWithTag("toggle_activity").performClick()
        compose.onNodeWithText("Menjalankan terminal").assertIsDisplayed()
        compose.onNodeWithTag("toggle_activity").performClick()
        compose.runOnIdle { body.value = "👍" }
        compose.onNodeWithText("👍").assertIsDisplayed()
        val initial = bubble.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("reply_actions_${turn.bubble.id}").assertDoesNotExist()
        compose.onNodeWithTag("chat_question").assertDoesNotExist()
        capture("live-emoji")
        compose.runOnIdle { typing.value = false }
        assertEquals(initial, bubble.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("copy_reply_${turn.bubble.id}").performClick()
        compose.onNodeWithTag("reply_${turn.bubble.id}").performClick()
        compose.onNodeWithTag("share_reply_${turn.bubble.id}").assertIsDisplayed()
        assertEquals("👍", copied)
        assertEquals(turn.bubble.id, replied)
        capture("final-emoji")
        val chooser = shareReplyIntent("final only", "Share")
        assertEquals(android.content.Intent.ACTION_CHOOSER, chooser.action)
        val share = chooser.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!
        assertEquals(android.content.Intent.ACTION_SEND, share.action)
        assertEquals("text/plain", share.type)
        assertEquals("final only", share.getStringExtra(android.content.Intent.EXTRA_TEXT))
        assertEquals(setOf(android.content.Intent.EXTRA_TEXT), share.extras!!.keySet())
    }

    @Test fun agentFavoritesKeepProviderIdentityAndDoNotChangeTheActiveModel() {
        val agent = AgentConnection(AgentTarget(AgentKind.HERMES), "", "hermes-agent", emptyList())
        val local = AgentModel("example-large", "local")
        val other = AgentModel(local.id, "custom")
        val catalog = AgentCatalog(listOf(local, other, AgentModel("example-small", "custom")), local, false)
        var selections = 0
        var selected: AgentModel? = null
        val prefs = androidx.compose.runtime.mutableStateOf(com.example.data.preferences.AppPreferences())
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            AgentModelSheet(agent, "", catalog, { error("Unexpected fetch") }, {}, { selections++; selected = it }, {},
                options = { ModelPreferenceRows(prefs.value, { prefs.value = it }, agent = true) })
        } }
        compose.onNodeWithTag("favorite_5:localexample-large").performClick().assertIsOn()
        compose.onNodeWithTag("favorite_6:customexample-large").assertIsOff()
        compose.onNodeWithText("Koneksi").assertDoesNotExist()
        compose.onNodeWithText("Topik").assertDoesNotExist()
        compose.onNodeWithTag("model_effort").performClick()
        compose.onNodeWithTag("effort_xhigh").performClick()
        compose.onNodeWithTag("model_effort").assertTextContains("Extra High")
        compose.onNodeWithTag("model_approval").performClick()
        compose.onNodeWithTag("approval_restrict").performClick()
        compose.runOnIdle {
            assertTrue(prefs.value.denyAgentRequests)
            assertFalse(prefs.value.providerCopyOnly)
            assertEquals("xhigh", prefs.value.agentEffort)
            assertEquals("", prefs.value.chatEffort)
        }
        capture("agent-models", "model_picker")
        compose.onNodeWithTag("rail_provider_custom").performClick()
        compose.onNodeWithTag("model_option_5:localexample-large").assertDoesNotExist()
        compose.onNodeWithTag("model_favorites").performClick()
        compose.onNodeWithTag("model_option_6:customexample-large").assertDoesNotExist()
        assertEquals(0, selections)
        compose.onNodeWithTag("model_option_5:localexample-large").performClick()
        assertEquals(local, selected)
        compose.onNodeWithTag("rail_provider_all").performClick()
        compose.onNodeWithText("Ikuti server").performClick()
        assertNull(selected)
        assertEquals(2, selections)
    }

    @Test fun modelSheetSearchAndSelectionUseCachedInventory() {
        val agent = AgentConnection(AgentTarget(AgentKind.HERMES), "", "hermes-agent", emptyList())
        val model = AgentModel("local-large", "local")
        val catalog = AgentCatalog(listOf(AgentModel(agent.model), model), model, false)
        var selected: AgentModel? = null
        var loads = 0
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            AgentModelSheet(agent, "", catalog, { loads++; catalog }, {}, { selected = it }, {})
        } }
        compose.onNodeWithTag("agent_model_query").assertIsDisplayed()
        compose.onNodeWithText("Ikuti server").assertExists()
        compose.onNodeWithTag("agent_model_query").performTextInput("large")
        compose.onNodeWithText("Ikuti server").assertDoesNotExist()
        compose.onNodeWithText("local-large").performClick()
        assertEquals(model, selected)
        assertEquals(0, loads)
    }

    @Test fun serverFileRequiresConfirmationAndFitsOnlyBoundedDrafts() {
        val file = ChatUpload.ServerFile("test.pdf", android.net.Uri.parse("content://test/demo"), AGENT_FILE_LIMIT, "fixture")
        assertTrue(listOf(file).fitsDraft())
        assertFalse(listOf(file, file).fitsDraft())
        var cancelled = false
        compose.setContent { MyApplicationTheme {
            AgentFileDialog(ServerConfig(sshHost = "demo.invalid", sshUser = "demo"), listOf(file), "Hermes Agent", { error("No submit") }, { cancelled = true }, { error("No upload") })
        } }
        capture("review_upload", "chat_review")
        compose.onNodeWithTag("confirm_agent_upload").assertIsEnabled()
        compose.onNodeWithText("Batal").performClick()
        assertTrue(cancelled)
    }

    @Test fun queueRefusesCommandsDuplicatesOversizeAndOtherAgents() {
        val queue = FollowUps("chat", "profile", "agent")
        fun item(text: String) = FollowUp(ChatMessage(role = "user", content = text, agentId = "agent"))
        val first = item("first")
        assertFalse(queue.enqueue(item(" /approve")))
        assertFalse(queue.enqueue(FollowUp(first.message.copy(agentId = "other"))))
        assertFalse(queue.enqueue(FollowUp(first.message.copy(role = "assistant"))))
        assertFalse(queue.enqueue(item("a".repeat(1_100_001))))
        assertTrue(queue.enqueue(first))
        assertFalse(queue.enqueue(first))
        repeat(4) { assertTrue(queue.enqueue(item("next $it"))) }
        assertFalse(queue.enqueue(item("overflow")))
        assertTrue(queue.remove(first))
        assertFalse(queue.remove(first))
        assertEquals("next 0", queue.take()?.message?.content)
        queue.pause()
        assertFalse(queue.enqueue(item("stopped")))
        assertNull(queue.take())
    }

    @Test fun finalReplyReplacesWaitingEvenWithLateServiceAndOtherTabVisible() {
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val replies = ChatReplies.shared
        val reader = Any()
        val id = ChatReplyService.ID
        fun slot(): android.app.Notification? {
            val items = manager.activeNotifications.filter { it.id == id || it.id == ChatReplyService.RESULT_ID }
            assertTrue("Progress and completion must not coexist", items.size <= 1)
            return items.singleOrNull()?.notification
        }
        fun title(item: android.app.Notification?) = item?.extras?.getString(android.app.Notification.EXTRA_TITLE)
        val gate = java.util.concurrent.CountDownLatch(1)
        val service = org.robolectric.Robolectric.buildService(ChatReplyService::class.java).create()
        try {
            MockWebServer().use { server ->
                repeat(2) { server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Ready"}}]}""")) }
                val client = HermesApiClient(okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                    val response = chain.proceed(chain.request())
                    gate.await(15, java.util.concurrent.TimeUnit.SECONDS)
                    response
                }.build())
                val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString())
                fun send(prompt: String) {
                    val request = ChatRequest("chat", "profile", config, null, client,
                        com.example.data.preferences.AppPreferences(), emptyList(), ChatMessage(id = prompt, role = "user", content = "Check"),
                        null, null, null, emptyMap(), "cancelled", "")
                    compose.runOnIdle { replies.start(context, null, request) }
                }
                fun awaitDone() = compose.waitUntil(15000) {
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    replies.running.value == null
                }
                replies.viewing(context, reader, "different")
                send("first")
                assertNotNull(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS))
                service.get().onStartCommand(null, 0, 1)
                assertEquals(title(ChatReplyService.notification(context)), title(slot()))
                gate.countDown()
                awaitDone()
                val ready = title(ChatReplyService.notification(context, true))
                assertEquals(ready, title(slot()))
                assertEquals(0, requireNotNull(slot()).flags and android.app.Notification.FLAG_ONGOING_EVENT)
                service.get().onStartCommand(null, 0, 2)
                service.destroy()
                // Simulate a delayed Android teardown after posting the result.
                manager.cancel(id)
                assertEquals(ready, title(slot()))
                replies.viewing(context, reader, "different")
                assertEquals(ready, title(slot()))
                replies.viewing(context, reader, "chat")
                assertNull(slot())
                send("second")
                awaitDone()
                assertNull(slot())
                assertEquals(2, server.requestCount)
            }
        } finally {
            gate.countDown()
            replies.viewing(context, reader, null)
            replies.running.value?.cancel()
            replies.result.value?.let { replies.consume(it) }
        }
    }

    @Test fun backgroundQueuePostsJustTheLastResultEvenIfTheServiceNeverStarts() {
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val replies = ChatReplies.shared
        val id = ChatReplyService.ID
        val gates = List(2) { java.util.concurrent.CountDownLatch(1) }
        val next = java.util.concurrent.atomic.AtomicInteger()
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Done"}}]}""")) }
            val client = HermesApiClient(okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                gates[next.getAndIncrement()].await(20, java.util.concurrent.TimeUnit.SECONDS)
                response
            }.build())
            val request = ChatRequest("batch", "profile", ServerConfig(hermesBaseUrl = server.url("/v1").toString()), null, client,
                com.example.data.preferences.AppPreferences(), emptyList(), ChatMessage(id = "first", role = "user", content = "First"),
                null, null, null, emptyMap(), "cancelled", "")
            fun waitFor(condition: () -> Boolean) = compose.waitUntil(15000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                condition()
            }
            try {
                compose.runOnIdle {
                    replies.start(context, null, request)
                    assertTrue(requireNotNull(replies.running.value).queue.enqueue(FollowUp(ChatMessage(id = "last", role = "user", content = "Next"))))
                    replies.background(context)
                }
                gates.first().countDown()
                waitFor { next.get() == 2 }
                assertEquals("last", replies.running.value?.promptId)
                assertTrue(manager.activeNotifications.none { it.id == id })
                gates.last().countDown()
                waitFor { replies.running.value == null }
                val result = manager.activeNotifications.single { it.id == id || it.id == ChatReplyService.RESULT_ID }
                assertEquals(ChatReplyService.RESULT_ID, result.id)
                assertEquals(ChatReplyService.notification(context, true).extras.getString(android.app.Notification.EXTRA_TITLE),
                    result.notification.extras.getString(android.app.Notification.EXTRA_TITLE))
                assertEquals(2, server.requestCount)
            } finally {
                gates.forEach { it.countDown() }
                replies.running.value?.cancel()
                replies.result.value?.let { replies.consume(it) }
                ChatReplyService.opened(context)
            }
        }
    }

    @Test fun cancelledOrDeniedNotificationsClearAnyWaitingStatus() {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val id = ChatReplyService.ID
        manager.notify(id, ChatReplyService.notification(context))
        ChatReplyService.finished(context, "chat", null)
        assertTrue(manager.activeNotifications.none { it.id == id })
        org.robolectric.Shadows.shadowOf(context).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        ChatReplyService.finished(context, "chat", true)
        assertTrue(manager.activeNotifications.none { it.id == id || it.id == ChatReplyService.RESULT_ID })
    }

    @Test fun completionRemovesProgressAndSurvivesLateForegroundCleanup() {
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val id = ChatReplyService.ID
        manager.notify(ChatReplyService.RESULT_ID, ChatReplyService.notification(context, complete = true))
        for (success in listOf(true, false)) {
            ChatReplyService.begin(context)
            assertTrue(manager.activeNotifications.none { it.id == ChatReplyService.RESULT_ID })
            manager.notify(id, ChatReplyService.notification(context))
            ChatReplyService.finished(context, "chat", success)
            val only = manager.activeNotifications.single { it.id == id || it.id == ChatReplyService.RESULT_ID }
            assertEquals(ChatReplyService.RESULT_ID, only.id)
            assertEquals(0, only.notification.flags and android.app.Notification.FLAG_ONGOING_EVENT)
            assertEquals(android.app.Notification.VISIBILITY_SECRET, only.notification.visibility)
            assertEquals(ChatReplyService.notification(context, true, success).extras.getString(android.app.Notification.EXTRA_TITLE),
                only.notification.extras.getString(android.app.Notification.EXTRA_TITLE))
        }
        ChatReplyService.opened(context)
        assertTrue(manager.activeNotifications.none { it.id == id || it.id == ChatReplyService.RESULT_ID })
    }

    @Test fun stopOnServerAndLocalDetachAreDifferentActions() {
        val actions = mutableListOf<String>()
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            StopReview({ actions.add("close") }, { actions.add("detach") }, { actions.add("stop") })
        } }
        assertTrue(actions.isEmpty())
        capture("stop_task", "chat_review")
        compose.onNodeWithTag("detach_run").performClick()
        assertEquals(listOf("detach"), actions)
        compose.onNodeWithTag("stop_run").performClick()
        assertEquals(listOf("detach", "stop"), actions)
    }

    @Test fun commandReviewNeedsExplicitAction() {
        var count = 0
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            CommandReview("demo@demo.invalid", "pwd", false, true, {}) { count++ }
        } }
        capture("review_command", "chat_review")
        assertEquals(0, count)
        compose.onNodeWithTag("chat_confirm").performClick()
        assertEquals(1, count)
    }

    @Test fun composerQueuesEditsAndCancelsWhileStillTyping() {
        val messages = mutableStateListOf<ChatMessage>()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesProvider = "custom", hermesModel = "cx/gpt-6-example")
            val client = HermesApiClient()
            val prefs = com.example.data.preferences.AppPreferences(chatEffort = "medium")
            compose.setContent { MyApplicationTheme { HermesChatScreen(client, config, messages = messages, preferences = prefs) } }
            val input = compose.onNodeWithTag("hermes_chat_input")
            input.performTextInput("Baca laporan")
            compose.onNodeWithTag("hermes_send_button").performClick()
            assertNotNull(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS))
            for (text in listOf("Ringkas hasilnya", "Tambahkan contoh")) {
                input.performTextInput(text)
                compose.onNodeWithTag("queue_send").performClick()
            }
            compose.onNodeWithTag("chat_queue").assertIsDisplayed()
            compose.onNodeWithTag("chat_model_button").assertIsDisplayed().assertIsNotEnabled()
                .assertTextContains(config.hermesModel).assertTextContains("Medium")
            compose.onNodeWithTag("chat_commands").assertIsDisplayed()
            compose.onNodeWithTag("cancel_generation").assertIsDisplayed()
            capture("queued_messages")
            compose.onAllNodesWithContentDescription("Edit pesan")[0].performClick()
            input.assertTextContains("Ringkas hasilnya")
            compose.onNodeWithTag("queue_send").performClick()
            compose.onAllNodesWithContentDescription("Keluarkan dari antrean")[0].performClick()
            input.performTextInput("Draf baru")
            compose.onNodeWithTag("cancel_generation").performClick()
            compose.waitUntil(15000) { messages.lastOrNull()?.isError == true }
            input.assertTextContains("Draf baru")
            compose.onNodeWithTag("chat_queue").assertIsDisplayed()
            assertEquals(1, server.requestCount)
        }
    }
}
