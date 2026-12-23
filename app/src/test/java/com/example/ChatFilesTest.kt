package com.example

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.hermes.historyItem
import com.example.data.hermes.ChatMessage
import com.example.data.hermes.HermesApiClient
import com.example.data.hermes.HermesChatSession
import com.example.data.model.ServerConfig
import com.example.data.sftp.RemoteFileItem
import com.example.ui.files.FileCategory
import com.example.ui.files.FileBrowserBar
import com.example.ui.files.FileItemsList
import com.example.ui.files.UploadButton
import com.example.ui.hermes.ChatHistory
import com.example.ui.hermes.HermesChatScreen
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [28], qualifiers = "w393dp-h851dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatFilesTest {
    // Resume effects on the Compose test clock after asynchronous catalog requests.
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createComposeRule(kotlinx.coroutines.test.StandardTestDispatcher())
    @Test fun oldEmptyChatsStayOutOfHistoryAndBrowsingDoesNotSelectThem() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val vault = com.example.data.security.EncryptedStorage(context)
        val prefs = context.getSharedPreferences("homeserver_encrypted_vault", android.content.Context.MODE_PRIVATE)
        prefs.edit().putString("hermes_chat_session_ids", "blank,real")
            .putString("hermes_session_blank", """{"id":"blank","messages":[]}""")
            .putString("hermes_session_real", """{"id":"real","messages":[{"role":"user","content":"Halo"}]}""")
            .putString("active_chat_session_id", "").commit()
        repeat(3) {
            val draft = vault.getActiveOrLatestChatSession()
            assertTrue(draft.messages.isEmpty())
            vault.saveChatSession(draft)
            assertEquals(listOf("real"), vault.loadChatSessions().map { it.id })
            assertEquals("", vault.getActiveChatSessionId())
            assertEquals(listOf("blank", "real"), vault.getChatSessionIds())
        }
        vault.setActiveChatSessionId("real")
        assertEquals("Halo", vault.getActiveOrLatestChatSession().messages.single().content)
    }

    @Test fun visitingHistoryThenStartingNewReusesTheUnsentDraft() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val vault = com.example.data.security.EncryptedStorage(context)
        context.getSharedPreferences("homeserver_encrypted_vault", android.content.Context.MODE_PRIVATE).edit()
            .putString("hermes_chat_session_ids", "past")
            .putString("hermes_session_past", """{"id":"past","title":"Previously sent","messages":[{"role":"user","content":"Halo"},{"role":"assistant","content":"Hi"}]}""")
            .putString("active_chat_session_id", "").commit()
        compose.setContent { MyApplicationTheme { HermesChatScreen(client, config, encryptedStorage = vault) } }
        fun waitFor(tag: String) = compose.waitUntil(10000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("chat_welcome")
        repeat(3) { step ->
            if (step == 1) compose.onNodeWithTag("hermes_chat_input").performTextInput("Belum dikirim")
            compose.onNodeWithTag("chat_history_button").performClick()
            waitFor("chat_session_past")
            compose.onNodeWithTag("chat_session_past").performClick()
            compose.waitUntil(10000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                vault.getActiveChatSessionId() == "past"
            }
            compose.onNodeWithTag("hermes_chat_input").assertTextContains("")
            if (step == 2) {
                compose.onNodeWithTag("chat_history_button").performClick()
                compose.onNodeWithTag("start_new_chat_button").assertIsEnabled().performClick()
            } else compose.onNodeWithTag("new_chat_button").assertIsEnabled().performClick()
            compose.onNodeWithTag("new_chat_button").assertIsNotEnabled()
            if (step > 0) compose.onNodeWithTag("hermes_chat_input").assertTextContains("Belum dikirim")
            assertEquals(listOf("past"), vault.getChatSessionIds())
            assertEquals("", vault.getActiveChatSessionId())
        }
    }

    @Test fun noNewChatUntilFirstPromptAndLocalCommandsDoNotCount() {
        val messages = mutableStateListOf<ChatMessage>()
        compose.setContent { MyApplicationTheme { HermesChatScreen(client, config, messages = messages) } }
        compose.onNodeWithTag("new_chat_button").assertIsNotEnabled()
        compose.onNodeWithTag("hermes_chat_input").performTextInput("/help")
        compose.onNodeWithTag("hermes_send_button").performClick()
        compose.onNodeWithTag("new_chat_button").assertIsNotEnabled()
        compose.onNodeWithTag("hermes_chat_input").performTextInput("Draf pertama")
        compose.onNodeWithTag("chat_history_button").performClick()
        compose.onNodeWithTag("start_new_chat_button").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Tutup").performClick()
        compose.onNodeWithTag("hermes_chat_input").assertTextContains("Draf pertama")
        compose.runOnIdle { messages.add(ChatMessage(role = "user", content = "Halo")) }
        compose.onNodeWithTag("new_chat_button").assertIsEnabled().performClick()
        compose.onNodeWithTag("new_chat_button").assertIsNotEnabled()
        assertTrue(messages.isEmpty())
    }

    private val client = HermesApiClient()
    private val config = ServerConfig(hermesBaseUrl = "https://example.org/v1", hermesModel = "example/chat-small")

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String, node: SemanticsNodeInteraction = compose.onRoot()) {
        // Draw the popup's Android view instead of cropping the activity behind it.
        val root = node.fetchSemanticsNode().root as android.view.View
        root.captureRoboImage(filePath = "build/outputs/chat-files/$name.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Composable private fun Frame(tab: AppTab, content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Box(Modifier.fillMaxSize().padding(bottom = 84.dp)) { content() }
            TailHarnessBottomNav(tab, {}, Modifier.align(Alignment.BottomCenter), animationsEnabled = false)
        }
    }

    @Test fun currentModelAndEffortRemainVisibleWhileTypingAndEditingPermissions() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"cx/gpt-6-example"}]}"""))
            val target = config.copy(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "cx/gpt-6-example",
                sshHost = "demo.invalid", sshUser = "demo", sshPassword = "fixture")
            val context = org.robolectric.RuntimeEnvironment.getApplication()
            com.example.data.preferences.AppPreferencesStore(context).use { store ->
                store.update(com.example.data.preferences.AppPreferences())
                compose.setContent { MyApplicationTheme(darkTheme = true) {
                    val prefs by store.state.collectAsState()
                    Frame(AppTab.HERMES) { HermesChatScreen(client, target, preferences = prefs, onPreferencesUpdated = store::update) }
                } }
                compose.onNodeWithTag("hermes_chat_input").performTextInput("draft")
                val model = compose.onNodeWithTag("chat_model_button")
                model.assertTextContains(target.hermesModel).performClick()
                compose.onNodeWithTag("model_effort").performClick()
                compose.onNodeWithTag("effort_high").performClick()
                compose.onNodeWithTag("model_approval").performClick()
                compose.onNodeWithTag("approval_review").assertTextContains("Supervised")
                compose.onNodeWithTag("action_menu").captureRoboImage("build/outputs/chat-files/permissions.png",
                    roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
                compose.onNodeWithTag("approval_auto").performClick()
                compose.onNodeWithTag("model_approval").assertTextContains("Auto Read").performClick()
                compose.onNodeWithTag("approval_restrict").performClick()
                compose.onNodeWithTag("close_model_picker").performClick()
                model.assertTextContains("High").assertTextContains(target.hermesModel)
                compose.onNodeWithTag("hermes_chat_input").assertTextContains("draft")
                capture("model-composer")
                assertEquals("high", store.state.value.chatEffort)
                assertTrue(store.state.value.providerCopyOnly)
                assertFalse(store.state.value.denyAgentRequests)
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun chatModeSwitchKeepsTheDraftAndPersistsForNextLaunch() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        com.example.data.preferences.AppPreferencesStore(context).use { store ->
            store.update(com.example.data.preferences.AppPreferences())
            compose.setContent { MyApplicationTheme(darkTheme = true) {
                val prefs by store.state.collectAsState()
                Frame(AppTab.HERMES) { HermesChatScreen(client, config, preferences = prefs, onPreferencesUpdated = store::update) }
            } }
            compose.onNodeWithText("Buat website").assertIsDisplayed()
            compose.onNodeWithTag("chat_model_button").assertTextContains(config.hermesModel)
            compose.onNodeWithTag("composer_effort").assertDoesNotExist()
            compose.onNodeWithTag("chat_suggestion_2").performClick()
            compose.onNodeWithTag("chat_more").performClick()
            compose.onNodeWithTag("mode_general").performClick()
            compose.onNodeWithTag("hermes_chat_input").assertTextContains("website", substring = true)
            compose.onNodeWithTag("hermes_chat_input").performTextClearance()
            compose.onNodeWithText("Cari ide").assertIsDisplayed()
            com.example.data.preferences.AppPreferencesStore(context).use { assertFalse(it.state.value.chatFocused) }
            compose.onNodeWithTag("chat_more").performClick()
            compose.onNodeWithTag("mode_focused").performClick()
            compose.onNodeWithText("Buat website").assertIsDisplayed()
            assertTrue(store.state.value.chatFocused)
        }
    }

    @Test fun suggestionsStayDraftsAndClearAlwaysRequiresConfirmation() {
        val messages = mutableStateListOf<ChatMessage>()
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            Frame(AppTab.HERMES) { HermesChatScreen(client, config, messages = messages) }
        } }
        val input = compose.onNodeWithTag("hermes_chat_input")
        val send = compose.onNodeWithTag("hermes_send_button")
        send.assertIsNotEnabled()
        capture("welcome")
        compose.onNodeWithTag("chat_commands").performClick()
        capture("add-menu", compose.onNodeWithTag("action_menu"))
        compose.onNodeWithTag("chat_show_commands").performClick()
        compose.onNodeWithTag("chat_command_/model").assertIsDisplayed()
        compose.onNodeWithTag("chat_commands").performClick()
        compose.onNodeWithTag("chat_suggestion_0").performClick()
        input.assertTextContains("server lambat", substring = true)
        send.assertIsEnabled()
        assertTrue(messages.isEmpty())
        input.performTextReplacement("/help")
        send.performClick()
        assertEquals(2, messages.size)
        input.performTextReplacement("/clear")
        send.performClick()
        compose.onNodeWithText("Batal").performClick()
        assertEquals(2, messages.size)
        compose.onNodeWithTag("chat_more").performClick()
        capture("chat-menu", compose.onNodeWithTag("action_menu"))
        compose.onNodeWithTag("clear_chat_button").performClick()
        compose.onNodeWithText("Bersihkan").performClick()
        compose.onNodeWithTag("chat_welcome").assertIsDisplayed()
        assertTrue(messages.isEmpty())
    }

    @Test fun filePreviewWaitsForSendAndRemovalPreservesDraft() {
        val messages = mutableStateListOf<ChatMessage>()
        val file = mutableStateOf<Pair<String, String>?>("config.txt" to "example")
        compose.setContent { MyApplicationTheme(darkTheme = false) {
            Box(Modifier.size(320.dp, 360.dp)) {
                HermesChatScreen(client, config, messages = messages, attachment = file.value, onRemoveAttachment = { file.value = null })
            }
        } }
        compose.onNodeWithTag("hermes_send_button").assertIsEnabled().assertIsDisplayed()
        compose.onNodeWithTag("hermes_chat_input").performTextInput("Cek isi")
        compose.onNodeWithTag("remove_attachment").performClick()
        compose.onNodeWithTag("chat_attachment").assertDoesNotExist()
        compose.onNodeWithTag("hermes_chat_input").assertTextEquals("Cek isi")
        assertTrue(messages.isEmpty())
    }

    @Test fun retrySendsOnlyOneCopyOfReviewedFileAndKeepsTheNextDraft() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val endpoint = config.copy(hermesBaseUrl = server.url("/v1").toString())
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(503).setBody("{}"))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"choices":[{"message":{"content":"Siap"}}]}"""))
            val file = mutableStateOf<Pair<String, String>?>("config.txt" to "demo=value")
            val messages = mutableStateListOf<ChatMessage>()
            compose.setContent { MyApplicationTheme(darkTheme = true) {
                HermesChatScreen(client, endpoint, messages = messages, attachment = file.value, onRemoveAttachment = { file.value = null })
            } }
            compose.onNodeWithTag("hermes_chat_input").performTextInput("Cek konfigurasi")
            assertEquals(0, server.requestCount)
            compose.onNodeWithTag("hermes_send_button").performClick()
            compose.waitUntil(10_000) { messages.lastOrNull()?.isError == true }
            assertNull(file.value)
            compose.onNodeWithTag("hermes_chat_input").performTextInput("Pertanyaan berikutnya")
            compose.onNodeWithTag("retry_reply").performClick()
            compose.waitUntil(10_000) { messages.lastOrNull()?.content == "Siap" }
            assertEquals(2, messages.size)
            assertEquals(2, server.requestCount)
            repeat(2) {
                val request = org.json.JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
                assertEquals(2, request.length())
                assertTrue(request.getJSONObject(1).getString("content").contains("demo=value"))
            }
            compose.onNodeWithTag("hermes_chat_input").assertTextEquals("Pertanyaan berikutnya")
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun switchingProvidersIsExplicitAndKeepsTheDraftAndCredentialsSeparate() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val active = mutableStateOf(config.copy(hermesBaseUrl = server.url("/custom/v1").toString(),
                hermesApiKey = "custom-fixture", llmProviders = mapOf(
                    "google" to com.example.data.model.LlmProviderSettings(server.url("/gemini/v1").toString(), "gemini-fixture", "saved"),
                    "openrouter" to com.example.data.model.LlmProviderSettings(server.url("/router/v1").toString(), "router-fixture", "other")
                )))
            var setup = ""
            fun catalog(model: String) {
                server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Connection", "close")
                    .setBody("""{"data":[{"id":"$model"}]}"""))
            }
            fun checkCatalog(model: String, path: String, key: String) {
                val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                compose.waitUntil(10_000) {
                    main.idle()
                    compose.onAllNodesWithTag("model_option_$model").fetchSemanticsNodes().isNotEmpty()
                }
                val call = checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)) { "Missing catalog for $path" }
                assertEquals("GET", call.method)
                assertEquals("/$path/v1/models", call.path)
                assertEquals("Bearer $key-fixture", call.getHeader("Authorization"))
                compose.onNodeWithTag("reload_models").assertIsEnabled()
                compose.onNodeWithTag("clear_model_search").assertDoesNotExist()
                compose.onNodeWithTag("model_option_$model").assertIsDisplayed()
            }
            fun choose(provider: String) {
                compose.onNodeWithTag("chat_provider").performClick()
                compose.onNodeWithTag("chat_provider_$provider").performClick()
            }
            compose.setContent { MyApplicationTheme(darkTheme = false) {
                Frame(AppTab.HERMES) { HermesChatScreen(client, active.value, onConfigUpdated = { active.value = it },
                    onConfigureProvider = { setup = it.id }) }
            } }
            compose.onNodeWithTag("hermes_chat_input").performTextInput("Draft")
            catalog("local")
            compose.onNodeWithTag("chat_commands").performClick()
            compose.onNodeWithTag("chat_show_commands").performClick()
            compose.onNodeWithTag("chat_command_/model").performClick()
            checkCatalog("local", "custom", "custom")
            compose.onNodeWithTag("model_search").performTextInput("local")
            catalog("remote")
            choose("google")
            checkCatalog("remote", "gemini", "gemini")
            compose.onNodeWithTag("model_option_local").assertDoesNotExist()
            compose.onNodeWithTag("close_model_picker").performClick()
            assertEquals("custom", active.value.hermesProvider)
            catalog("local")
            compose.onNodeWithTag("chat_more").performClick()
            compose.onNodeWithTag("hermes_model_picker").performClick()
            checkCatalog("local", "custom", "custom")
            catalog("remote")
            choose("google")
            checkCatalog("remote", "gemini", "gemini")
            compose.onNodeWithTag("model_option_remote").performClick()
            assertEquals("google", active.value.hermesProvider)
            assertEquals("remote", active.value.hermesModel)
            assertEquals("gemini-fixture", active.value.hermesApiKey)
            assertEquals("custom-fixture", active.value.llmProviders["custom"]?.apiKey)
            catalog("remote")
            compose.onNodeWithTag("chat_more").performClick()
            compose.onNodeWithTag("hermes_model_picker").performClick()
            checkCatalog("remote", "gemini", "gemini")
            catalog("other")
            choose("openrouter")
            checkCatalog("other", "router", "router")
            compose.onNodeWithTag("model_effort").assertIsDisplayed().performClick()
            compose.onNodeWithTag("effort_medium").assertIsDisplayed().performClick()
            compose.onNodeWithTag("model_approval").assertIsDisplayed()
            compose.onNodeWithTag("model_picker").captureRoboImage("build/outputs/chat-files/switch-provider.png",
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            compose.onNodeWithTag("use_saved_model").performClick()
            assertEquals("openrouter", active.value.hermesProvider)
            assertEquals("router-fixture", active.value.hermesApiKey)
            assertEquals("remote", active.value.llmProviders["google"]?.model)
            catalog("other")
            compose.onNodeWithTag("chat_more").performClick()
            compose.onNodeWithTag("hermes_model_picker").performClick()
            checkCatalog("other", "router", "router")
            choose("claude")
            assertEquals("claude", setup)
            assertEquals("openrouter", active.value.hermesProvider)
            compose.onNodeWithTag("hermes_chat_input").assertTextEquals("Draft")
            assertEquals(7, server.requestCount)
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            compose.onNodeWithTag("hermes_send_button").performClick()
            val post = checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("/router/v1/chat/completions", post.path)
            assertEquals("Bearer router-fixture", post.getHeader("Authorization"))
            assertEquals("other", org.json.JSONObject(post.body.readUtf8()).getString("model"))
            compose.waitUntil(5000) { compose.onAllNodesWithTag("cancel_generation").fetchSemanticsNodes().isEmpty() }
            assertEquals(8, server.requestCount)
        }
    }

    @Test @Config(sdk = [34], qualifiers = "w439dp-h970dp-xhdpi")
    fun providerReviewShowsDestinationAndDenialSendsNothing() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","tool_calls":[{"type":"function","id":"sample","function":{"name":"server_metrics","arguments":"{}"}}]}}]}"""))
            val target = config.copy(sshHost = "demo.invalid", sshUser = "demo", sshPassword = "fixture", hermesBaseUrl = server.url("/v1").toString())
            val messages = mutableStateListOf<ChatMessage>()
            val visible = mutableStateOf(true)
            compose.setContent { MyApplicationTheme(darkTheme = true) {
                Frame(AppTab.HERMES) { HermesChatScreen(client, target, messages = messages, isTabActive = visible.value,
                    preferences = com.example.data.preferences.AppPreferences(chatTimestamps = true)) }
            } }
            compose.onNodeWithTag("hermes_chat_input").performTextInput("Cek kondisi server")
            compose.onNodeWithTag("hermes_send_button").performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("provider_review").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("demo@demo.invalid:22").assertIsDisplayed()
            compose.onNodeWithTag("provider_once").assertIsDisplayed()
            compose.onNodeWithTag("sent_time_${messages.first().id}").assertIsDisplayed()
            capture("supervised")
            compose.onNodeWithTag("provider_command").performClick()
            compose.onNodeWithText(com.example.data.ssh.METRICS_COMMAND).assertExists()
            compose.runOnIdle { visible.value = false }
            compose.onNodeWithTag("provider_once").assertDoesNotExist()
            compose.runOnIdle { visible.value = true }
            compose.onNodeWithTag("provider_deny").performScrollTo().performClick()
            compose.waitUntil(10000) { messages.lastOrNull()?.isError == true }
            assertTrue(messages.last().content.contains("ditolak"))
            assertEquals(1, server.requestCount)
        }
    }

    @Test @Config(sdk = [34], qualifiers = "w439dp-h970dp-xhdpi")
    fun fileArtKeepsHistoryAndFolderEditingTouchable() {
        var opened = 0
        val dark = mutableStateOf(false)
        compose.setContent { MyApplicationTheme(darkTheme = dark.value) {
            Frame(AppTab.FILES) { Column {
                FileBrowserBar("demo.invalid", "/srv/Downloads", "", "name", false, { opened++ }, {}, {}, {}, {}, {}, {}, {})
            } }
        } }
        compose.onNodeWithTag("transfer_history_button").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(1, opened)
        capture("file-art-light")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        capture("file-art-dark")
        compose.onNodeWithTag("files_edit_path").performTouchInput { click() }
        compose.onNodeWithTag("files_path_input").assertTextContains("/srv/Downloads")
    }

    @Test fun cancellingGenerationRequiresExplicitRetry() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val endpoint = config.copy(hermesBaseUrl = server.url("/v1").toString())
            val messages = mutableStateListOf<ChatMessage>()
            server.enqueue(okhttp3.mockwebserver.MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            compose.setContent { MyApplicationTheme(darkTheme = false) {
                Frame(AppTab.HERMES) { HermesChatScreen(client, endpoint, messages = messages) }
            } }
            compose.onNodeWithTag("hermes_chat_input").performTextInput("Halo")
            compose.onNodeWithTag("hermes_send_button").performClick()
            compose.waitUntil(5000) { server.requestCount == 1 }
            val initial = checkNotNull(server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS))
            compose.onNodeWithTag("cancel_generation").performClick()
            compose.waitUntil(5000) { messages.lastOrNull()?.isError == true }
            assertEquals(1, server.requestCount)
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            compose.onNodeWithTag("retry_reply").assertIsEnabled().performScrollTo().performClick()
            compose.waitForIdle()
            val replay = checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)) { "Retry missing, last=${messages.last().content}" }
            assertEquals(initial.body.readUtf8(), replay.body.readUtf8())
            compose.waitUntil(10_000) { messages.lastOrNull()?.role == "assistant" }
            assertEquals("OK", messages.last().content)
            assertEquals(2, server.requestCount)
            assertEquals(listOf("Halo", "OK"), messages.map { it.content })
        }
    }

    @Test fun oldReplyCanBeCancelledSentAndRevisited() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val endpoint = config.copy(hermesBaseUrl = server.url("/v1").toString())
            val original = ChatMessage(role = "assistant", content = "Catatan awal")
            val messages = mutableStateListOf(original)
            repeat(16) { messages.add(ChatMessage(role = if (it % 2 == 0) "user" else "assistant", content = "Pesan $it")) }
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"choices":[{"message":{"content":"Sudah"}}]}"""))
            compose.setContent { MyApplicationTheme(darkTheme = false) {
                Frame(AppTab.HERMES) { HermesChatScreen(client, endpoint, messages = messages) }
            } }
            val input = compose.onNodeWithTag("hermes_chat_input")
            input.performTextInput("Bisa dijelaskan lagi?")
            compose.onNodeWithTag("chat_messages").performScrollToIndex(0)
            compose.onNodeWithTag("reply_${messages[1].id}").performClick()
            compose.onNodeWithTag("draft_quote").assertTextContains("Membalas Kamu")
            compose.onNodeWithTag("cancel_reply").performClick()
            input.assertTextEquals("Bisa dijelaskan lagi?")
            compose.onNodeWithTag("reply_${original.id}").performClick()
            compose.onNodeWithTag("draft_quote").assertTextContains("Membalas Hermes")
            capture("quote-draft")
            compose.onNodeWithTag("hermes_send_button").performClick()
            compose.waitUntil(10000) { messages.last().content == "Sudah" }
            compose.mainClock.advanceTimeBy(600)
            assertEquals(original.id, messages[17].replyToId)
            val body = org.json.JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
            assertTrue(body.getJSONObject(body.length() - 1).getString("content").contains(original.content))
            compose.onNodeWithTag("draft_quote").assertDoesNotExist()
            compose.onNodeWithTag("quote_${original.id}").performClick()
            compose.onNodeWithTag("chat_message_${original.id}").assertIsDisplayed()
        }
    }

    @Test fun scrollingBackDuringTypingKeepsTheReadingPositionAndWholeReply() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val endpoint = config.copy(hermesBaseUrl = server.url("/v1").toString())
            val messages = mutableStateListOf<ChatMessage>()
            repeat(24) { messages.add(ChatMessage(role = "user", content = "Riwayat $it")) }
            val answer = "Bagian panjang\n\n".repeat(45) + "Bagian terakhir"
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"choices":[{"message":{"content":${org.json.JSONObject.quote(answer)}}}]}"""))
            compose.setContent { MyApplicationTheme {
                HermesChatScreen(client, endpoint, messages = messages)
            } }
            compose.onNodeWithTag("hermes_chat_input").performTextInput("Contoh")
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("hermes_send_button").performClick()
                compose.waitUntil(10000) {
                    compose.mainClock.advanceTimeByFrame()
                    messages.lastOrNull()?.content == answer
                }
                compose.mainClock.advanceTimeBy(350)
                compose.onNodeWithTag("typing_reply").assertIsDisplayed()
                compose.onNodeWithTag("chat_messages").performTouchInput { swipeDown() }
                compose.mainClock.advanceTimeBy(3200)
            } finally { compose.mainClock.autoAdvance = true }
            compose.onNodeWithTag("chat_latest").assertIsDisplayed().performClick()
            compose.onNodeWithText("Bagian terakhir").assertIsDisplayed()
            compose.onNodeWithTag("typing_reply").assertDoesNotExist()
            compose.onNodeWithTag("reply_${messages.last().id}").performClick()
            compose.onNodeWithTag("draft_quote").assertIsDisplayed()
            compose.onNodeWithTag("new_chat_button").performClick()
            compose.onNodeWithTag("draft_quote").assertDoesNotExist()
            compose.onNodeWithTag("chat_welcome").assertIsDisplayed()
        }
    }

    @Test fun typingRevealsOnlyNewAnswerAndDefersCodeActions() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val endpoint = config.copy(hermesBaseUrl = server.url("/v1").toString())
            val messages = mutableStateListOf<ChatMessage>()
            val answer = "```bash\npwd\n```\n\n" + "Contoh 📝 ".repeat(22) + "\n\nSelesai"
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"choices":[{"message":{"content":${org.json.JSONObject.quote(answer)}}}]}"""))
            val active = mutableStateOf(true)
            compose.setContent { MyApplicationTheme(darkTheme = true) {
                HermesChatScreen(client, endpoint, messages = messages, isTabActive = active.value,
                    onExecuteInTerminal = { error("Unexpected action") })
            } }
            compose.onNodeWithTag("hermes_chat_input").performTextInput("Contoh")
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("hermes_send_button").performClick()
                compose.waitUntil(10000) {
                    compose.mainClock.advanceTimeByFrame()
                    messages.lastOrNull()?.content == answer
                }
                compose.mainClock.advanceTimeBy(650)
                compose.onNodeWithTag("typing_reply").assertIsDisplayed()
                compose.onNodeWithText("pwd").assertIsDisplayed()
                compose.onNodeWithText("Selesai").assertDoesNotExist()
                compose.onNodeWithTag("open_in_terminal_button").assertDoesNotExist()
                compose.onNodeWithTag("copy_code_button").assertDoesNotExist()
                compose.onNodeWithTag("copy_reply_${messages.last().id}").assertDoesNotExist()
                compose.mainClock.advanceTimeBy(2600)
            } finally { compose.mainClock.autoAdvance = true }
            compose.onNodeWithTag("typing_reply").assertDoesNotExist()
            compose.onNodeWithText("Selesai").assertIsDisplayed()
            compose.onNodeWithTag("open_in_terminal_button").assertIsDisplayed()
            compose.onNodeWithTag("copy_code_button").assertIsDisplayed()
            compose.runOnIdle { active.value = false }
            compose.runOnIdle { active.value = true }
            compose.onNodeWithTag("typing_reply").assertDoesNotExist()
        }
    }

    @Test fun assistantCodeRequiresReviewAndLongAnswersCanReachEnd() {
        val messages = mutableStateListOf(ChatMessage(role = "user", content = "Gimana cara cek ruang disk di server?"),
            ChatMessage(role = "assistant", content = "## Cek kapasitas disk\nGunakan perintah ini untuk melihat ruang kosong di partisi utama.\n\n```bash\ndf -h /\n```\n\nLihat kolom **Avail** untuk sisa ruang dan **Use%** untuk persentase yang terpakai."))
        var executed = false
        compose.setContent { MyApplicationTheme(darkTheme = false) {
            Frame(AppTab.HERMES) { HermesChatScreen(client, config.copy(sshHost = "lab.example.org", sshUser = "demo", sshPassword = "fixture"), messages = messages, onExecuteInTerminal = { executed = true }) }
        } }
        compose.onNodeWithTag("hermes_chat_input").performTextInput("Kalau hampir penuh?")
        capture("conversation")
        compose.onNodeWithTag("open_in_terminal_button").performClick()
        compose.onNodeWithText("Batal").performClick()
        assertFalse(executed)
        compose.onNodeWithContentDescription("Salin jawaban").assertIsDisplayed()
        compose.runOnIdle { messages.add(ChatMessage(role = "assistant", content = "Baris panjang\n\n".repeat(60) + "Selesai")) }
        compose.onNodeWithTag("chat_latest").assertIsDisplayed().performClick()
        compose.onNodeWithText("Selesai").assertIsDisplayed()
        compose.onNodeWithTag("chat_latest").assertDoesNotExist()
    }

    @Test fun commandOutputAllowsCopyButNeverOffersExecution() {
        val output = ChatMessage(role = "assistant", content = "```bash\npwd\n```", isServerOutput = true)
        val configured = config.copy(sshHost = "lab.example.org", sshUser = "demo", sshPassword = "fixture")
        compose.setContent { MyApplicationTheme {
            HermesChatScreen(client, configured, messages = mutableStateListOf(output), onExecuteInTerminal = { error("Unexpected action") })
        } }
        compose.onNodeWithTag("run_on_server_button").assertDoesNotExist()
        compose.onNodeWithTag("open_in_terminal_button").assertDoesNotExist()
        compose.onNodeWithContentDescription("Salin kode").assertIsDisplayed()
    }

    @Test fun phoneCommandRequiresReviewAndNeverUsesTheServerAction() {
        val manager = com.example.data.ssh.SshTerminalManager().withTestPty()
        try {
            manager.openTestPty()
            val messages = mutableStateListOf(ChatMessage(role = "assistant", content = "```bash\npwd\n```"))
            var draft: String? = null
            compose.setContent { MyApplicationTheme {
                HermesChatScreen(client, config, messages = messages, sshTerminalManager = manager, onExecuteInTerminal = { draft = it })
            } }
            compose.onNodeWithTag("run_on_server_button").assertDoesNotExist()
            compose.onNodeWithTag("open_in_terminal_button").performClick()
            compose.onNodeWithText("Tinjau di Terminal HP?").assertIsDisplayed()
            assertNull(draft)
            compose.onNodeWithText("Tinjau").performClick()
            assertEquals("pwd", draft)
        } finally { manager.destroy() }
    }

    @Test fun categoryArtworkMatchesFileNamesAndDoesNotChangeFileActions() {
        val cases = listOf("movie.MP4" to FileCategory.VIDEO, "music.ogg" to FileCategory.AUDIO,
            "scan.Pdf" to FileCategory.PDF, "backup.tar.gz" to FileCategory.ARCHIVE,
            "package.apk" to FileCategory.ANDROID, "ledger.csv" to FileCategory.SHEET,
            "deck.pptx" to FileCategory.SLIDES, "index.kt" to FileCategory.CODE,
            "access.log" to FileCategory.LOG, "data.sqlite" to FileCategory.DATABASE,
            "image.png" to FileCategory.PHOTO, "readme.md" to FileCategory.DOCUMENT,
            ".env.example" to FileCategory.CONFIG, "deploy.sh" to FileCategory.SCRIPT,
            "unknown" to FileCategory.OTHER, "link.zip" to FileCategory.LINK, "folder.png" to FileCategory.FOLDER)
        val entries = cases.map { (name, expected) ->
            val permissions = if (expected == FileCategory.LINK) "lrwxrwxrwx" else ""
            RemoteFileItem(name, "/demo/$name", expected == FileCategory.FOLDER, 1024, permissions, 1735689600).also {
                assertEquals(name, expected, FileCategory.of(it))
            }
        }
        assertEquals(FileCategory.entries.size, entries.map { FileCategory.of(it).art }.distinct().size)
        var opened = ""
        compose.setContent { MyApplicationTheme(darkTheme = false) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                FileItemsList(entries, emptySet(), false, 0.dp, { opened = it.name }, {}, {}, {}, {}, {})
            }
        } }
        capture("file-categories")
        compose.onNodeWithTag("file_item_movie.MP4").performClick()
        assertEquals("movie.MP4", opened)
        compose.onNodeWithTag("files_list").performScrollToNode(hasTestTag("file_item_link.zip"))
        capture("file-categories-more")
        compose.onNodeWithContentDescription("Tindakan untuk link.zip").performClick()
        compose.onNodeWithTag("action_menu").assertIsDisplayed()
    }

    @Test fun browserShowsCurrentFolderAndPreservesPathSegments() {
        val entries = listOf("backups", "data", "logs", "compose.yaml", "README.md", "server.conf", "start.sh")
            .mapIndexed { i, name -> RemoteFileItem(name, "/srv/apps/demo/$name", i < 3, 2048, "", 1735689600) }
        val path = mutableStateOf("/srv/apps/demo")
        var navigated = ""
        val query = mutableStateOf("")
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            Frame(AppTab.FILES) {
                Column {
                    FileBrowserBar("demo.example.org", path.value, query.value, "name", false, {}, {}, {}, {},
                        { navigated = it }, { query.value = it }, {}, {})
                    FileItemsList(entries, emptySet(), false, 0.dp, {}, {}, {}, {}, {}, {})
                }
                Box(Modifier.fillMaxSize()) { UploadButton(0.dp) {} }
            }
        } }
        compose.onNodeWithTag("file_item_compose.yaml").assertIsDisplayed()
        capture("files")
        compose.runOnIdle { path.value = "/srv/projects/one/two/three/really-long-folder-name/current" }
        compose.onNodeWithTag("files_crumb_6").assertIsDisplayed().performClick()
        assertEquals(path.value, navigated)
        compose.onNodeWithTag("files_search").performTextInput("readme")
        assertEquals("readme", query.value)
        compose.onNodeWithContentDescription("Hapus pencarian").performClick()
        assertEquals("", query.value)
        compose.onNodeWithTag("files_sort").performClick()
        capture("sort-menu", compose.onNodeWithTag("action_menu"))
        compose.onNodeWithText(org.robolectric.RuntimeEnvironment.getApplication().getString(R.string.sort_name)).performClick()
        compose.onNodeWithTag("files_actions").performClick()
        capture("files-menu", compose.onNodeWithTag("action_menu"))
        compose.onNodeWithTag("new_folder_button").assertIsDisplayed()
        compose.onNodeWithTag("new_file_button").assertIsDisplayed()
    }

    @Test fun historySearchAndDeleteNeedAnExplicitChoice() {
        val sessions = listOf(HermesChatSession(title = "Kapasitas disk"), HermesChatSession(title = "Layanan Docker"))
        var deleted: String? = null
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            ChatHistory(sessions.map { it.historyItem() }, sessions.first().id, true, {}, {}, "Provider", {}, { deleted = it.id })
        } }
        compose.onNodeWithTag("chat_history_search").performTextInput("DISK")
        compose.onNodeWithText("Layanan Docker").assertDoesNotExist()
        compose.onNodeWithTag("delete_chat_${sessions.first().id}").performClick()
        assertNull(deleted)
        compose.onNodeWithTag("confirm_delete_chat").performClick()
        assertEquals(sessions.first().id, deleted)
    }
}
