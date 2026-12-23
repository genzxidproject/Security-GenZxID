package com.example

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.hermes.*
import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.example.data.ssh.SshTerminalManager
import com.example.ui.hermes.HermesChatScreen
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.*
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [34], qualifiers = "w439dp-h970dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommandAnalysisTest {
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createComposeRule(kotlinx.coroutines.test.StandardTestDispatcher())

    @OptIn(ExperimentalRoborazziApi::class)
    private fun render(node: SemanticsNodeInteraction, name: String) = node.captureRoboImage(
        filePath = "build/outputs/chat-files/$name.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))

    @Test fun runAndAnalyzeNeedsOneDecisionAndNeverRepeatsSshOnLostAnswer() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        SshTrust.initialize(context)
        val executions = java.util.concurrent.atomic.AtomicInteger()
        val ssh = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"; port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider().apply { algorithm = "RSA"; keySize = 2048 }
            setPasswordAuthenticator { user, pass, _ -> user == "demo" && pass == "fixture" }
            setCommandFactory { _, cmd ->
                check(cmd == "df -h /")
                executions.incrementAndGet()
                EchoShell("disk: 41%\nTOKEN=do-not-forward\nfixture\n")
            }
            start()
        }
        val trust = CoroutineScope(Dispatchers.IO).launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = SshTerminalManager()
        try {
            MockWebServer().use { http ->
                val server = ServerConfig("127.0.0.1", ssh.port, "demo", "fixture", hermesBaseUrl = http.url("/v1").toString(), hermesModel = "example/chat")
                val messages = mutableStateListOf(ChatMessage(role = "user", content = "Cek disk"),
                    ChatMessage(role = "assistant", content = "Lihat pemakaian disk.\n\n```bash\ndf -h /\n```"))
                http.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
                http.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Disk sehat"}}]}"""))
                val client = HermesApiClient()
                compose.setContent { MyApplicationTheme(darkTheme = true) { HermesChatScreen(client, server, manager, messages = messages) } }
                compose.onNodeWithTag("hermes_chat_input").performTextInput("Draf nanti")
                compose.onNodeWithTag("run_on_server_button").performClick()
                compose.onNodeWithTag("analyze_command").assertIsOff().performClick()
                compose.onNodeWithTag("chat_cancel").performClick()
                assertEquals(0, executions.get())
                compose.onNodeWithTag("run_on_server_button").performClick()
                compose.onNodeWithTag("analyze_command").assertIsOff().performClick()
                compose.onNodeWithTag("analyze_command").assertIsOn()
                compose.onNodeWithText("Jalankan & analisis").assertIsDisplayed()
                compose.mainClock.advanceTimeBy(480)
                render(compose.onNodeWithTag("chat_review"), "command-consent")
                compose.onNodeWithTag("chat_confirm").performClick()
                compose.waitUntil(20000) { messages.last().isError }
                assertEquals(1, executions.get()); assertEquals(1, http.requestCount)
                assertTrue(messages[2].isServerOutput)
                assertTrue(messages[2].content.contains("disk: 41%"))
                compose.onNodeWithTag("analyze_saved_output").performClick()
                compose.onNodeWithTag("chat_confirm").performClick()
                compose.waitUntil(10000) { messages.last().content == "Disk sehat" }
                assertEquals(1, executions.get()); assertEquals(2, http.requestCount)
                assertEquals(1, messages.count { it.role == "user" })
                repeat(2) {
                    val body = JSONObject(http.takeRequest().body.readUtf8())
                    assertFalse(body.has("tools"))
                    assertFalse(body.toString().contains("fixture")); assertFalse(body.toString().contains("do-not-forward"))
                    val items = body.getJSONArray("messages")
                    val prompt = items.getJSONObject(items.length() - 1)
                    assertEquals("user", prompt.getString("role")); assertTrue(prompt.getString("content").contains("disk: 41%"))
                }
                compose.mainClock.advanceTimeBy(1200)
                compose.onNodeWithTag("hermes_chat_input").assertTextContains("Draf nanti")
                render(compose.onRoot(), "command-analysis")
            }
        } finally { trust.cancel(); manager.destroy(); ssh.stop(true) }
    }

    @Test fun ordinaryChatCannotForwardUnselectedCommandOutput() = runBlocking {
        MockWebServer().use { http ->
            val result = ChatMessage(role = "assistant", content = "not-for-history", isServerOutput = true)
            val target = ServerConfig(hermesBaseUrl = http.url("/v1").toString(), hermesModel = "example/chat")
            http.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            assertEquals("OK", HermesApiClient().sendMessage("Hello", listOf(result), target).getOrThrow())
            assertFalse(http.takeRequest().body.readUtf8().contains("not-for-history"))
            assertFalse(analysisPrompt(result.copy(content = "-----BEGIN PRIVATE KEY-----\nsecret-value"), target).contains("secret-value"))
            assertFalse(analysisPrompt(result.copy(content = "A ".repeat(7000) + "tail-value"), target).contains("tail-value"))
        }
    }
}
