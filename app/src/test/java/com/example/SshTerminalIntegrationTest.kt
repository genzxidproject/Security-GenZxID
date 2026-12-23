package com.example

import android.content.Context
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.example.data.hermes.*
import com.example.data.preferences.AppPreferences
import com.example.data.ssh.SshBackgroundPolicy
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalConnectionState
import com.example.ui.terminal.TerminalView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class SshTerminalIntegrationTest {
    @Test fun nativeImeTypingResizeAndReconnectKeepSshUsable() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        SshTrust.initialize(context)
        val shell = java.util.concurrent.atomic.AtomicReference<EchoShell>()
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider().apply { algorithm = "RSA"; keySize = 2048 }
            setPasswordAuthenticator { user, password, _ -> user == "test" && password == "test-password" }
            setShellFactory { EchoShell().also { shell.set(it) } }
            setCommandFactory { _, command ->
                when (command) {
                    com.example.data.ssh.METRICS_COMMAND -> EchoShell("uptime 123.4\ndisk 1000 250\n")
                    com.example.data.ssh.DOCKER_COMMAND -> EchoShell("worker|worker:v2|exited\ncache|redis:7|running\n")
                    com.example.data.ssh.dockerDetailCommand("cache") -> EchoShell("running|2026-12-19T01:02:03.5Z|0|1|always|80/tcp 443/tcp \n")
                    com.example.data.ssh.dockerLogsCommand("cache") -> EchoShell("2026-12-19T01:00:00Z ready\n")
                    com.example.data.ssh.dockerActionCommand("cache", com.example.data.ssh.DockerAction.RESTART) -> EchoShell("cache\n")
                    else -> error("Unexpected exec command")
                }
            }
            start()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val terminal = SshTerminalSession(coroutineScope = scope)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val config = ServerConfig("127.0.0.1", server.port, "test", "test-password")
        fun output() = synchronized(terminal.engine.lock) { terminal.engine.emulator.screen.transcriptText }
        suspend fun awaitOutput(text: String) = withTimeout(10_000) {
            while (!output().contains(text)) delay(20)
        }
        try {
            terminal.connect(config)
            waitConnected(terminal)
            awaitOutput("ready>")
            val metrics = terminal.metrics()
            assertEquals(123L, metrics.uptimeSeconds)
            assertEquals(.25f, metrics.root!!.fraction, .001f)
            val containers = terminal.containers()
            assertEquals(listOf("cache", "worker"), containers.map { it.name })
            assertEquals(listOf("running", "exited"), containers.map { it.state })
            val detail = terminal.containerDetail("cache")
            assertEquals("running", detail.status)
            assertEquals(listOf("80/tcp", "443/tcp"), detail.ports)
            assertEquals("2026-12-19T01:00:00Z ready", terminal.containerLogs("cache"))
            terminal.containerAction("cache", com.example.data.ssh.DockerAction.RESTART)
            assertTrue(runCatching { terminal.containerAction("cache; reboot", com.example.data.ssh.DockerAction.STOP) }.isFailure)
            val system = org.json.JSONObject(com.example.data.hermes.ProviderCheck.SYSTEM.inspect(config) {})
            assertEquals(123L, system.getLong("uptime_seconds"))
            assertEquals(250L, system.getLong("root_used_kib"))
            val counts = org.json.JSONObject(com.example.data.hermes.ProviderCheck.DOCKER.inspect(config) {})
            assertEquals(2, counts.length())
            assertEquals(1, counts.getInt("running"))
            assertEquals(2, counts.getInt("total"))
            assertFalse(output().contains("redis:7"))
            assertFalse(output().contains("disk 1000"))
            assertTrue(shell.get().receivedText().isEmpty())
            val view = TerminalView(context).apply { session = terminal; layout(0, 0, 720, 1000) }
            val input = view.onCreateInputConnection(EditorInfo())
            input.setComposingText("l", 1)
            input.setComposingText("ls", 1)
            input.commitText("ls", 1)
            input.performEditorAction(EditorInfo.IME_ACTION_NONE)
            awaitOutput("ls\nACK")
            view.onKeyDown(KeyEvent.KEYCODE_C, KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_C, 0, KeyEvent.META_CTRL_ON))
            input.commitText("z", 1)
            view.alt = true
            input.commitText("x", 1)
            withTimeout(10_000) { while (!shell.get().receivedText().contains("\u0003z\u001bx")) delay(20) }
            assertFalse(view.ctrl)
            assertFalse(view.alt)
            // Repeated keyboard-sized resizes while traffic is flowing.
            repeat(20) { i ->
                terminal.resize(60, if (i % 2 == 0) 10 else 24)
                input.commitText("x", 1)
                delay(25)
            }
            delay(300)
            assertTrue(terminal.connectionState.value is TerminalConnectionState.Connected)
            input.commitText("héllo界", 1)
            input.performEditorAction(EditorInfo.IME_ACTION_NONE)
            awaitOutput("héllo界")
            assertFalse(output().contains("lls"))
            // Keep the same transport during a route handoff. Then simulate an actual
            // unexpected drop and ensure no PTY input crosses into the replacement shell.
            val original = shell.get()
            terminal.network.available()
            terminal.network.lost()
            terminal.network.available()
            terminal.sendRawBytes("still-here\r".toByteArray())
            awaitOutput("still-here")
            assertSame(original, shell.get())
            terminal.network.lost()
            server.activeSessions.single().close(true)
            withTimeout(10_000) { terminal.reconnectAttempt.first { it > 0 } }
            terminal.sendRawBytes("must-not-replay\r".toByteArray())
            delay(2200)
            assertSame(original, shell.get())
            terminal.network.available()
            waitConnected(terminal)
            assertNotSame(original, shell.get())
            terminal.sendRawBytes("restored\r".toByteArray())
            awaitOutput("restored")
            assertFalse(shell.get().receivedText().contains("must-not-replay"))
            assertFalse(shell.get().receivedText().contains("still-here"))
            terminal.disconnect()
            terminal.connect(config)
            waitConnected(terminal)
            terminal.sendRawBytes("after-reconnect\r".toByteArray())
            awaitOutput("after-reconnect")
            assertTrue(terminal.connectionState.value is TerminalConnectionState.Connected)
        } finally {
            terminal.destroy()
            trust.cancel()
            scope.cancel()
            server.stop(true)
            Dispatchers.resetMain()
        }
    }

    @Test fun notificationClosesLiveSshTransportWithoutOpeningActivity() = runBlocking {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        SshTrust.initialize(context)
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider().apply { algorithm = "RSA"; keySize = 2048 }
            setPasswordAuthenticator { user, value, _ -> user == "test" && value == "fixture" }
            setShellFactory { EchoShell() }
            start()
        }
        val trust = launch(Dispatchers.IO) { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = com.example.data.ssh.SshSessionHost.manager(context)
        val controller = org.robolectric.Robolectric.buildService(com.example.data.ssh.SshConnectionService::class.java)
        try {
            SshBackgroundPolicy.setQuickDisconnect(context, true)
            val terminal = manager.activeSession.value
            terminal.connect(ServerConfig("127.0.0.1", server.port, "test", "fixture"))
            waitConnected(terminal)
            assertEquals(1, server.activeSessions.size)
            controller.create().get().onStartCommand(null, 0, 1)
            main.idle()
            val notifications = context.getSystemService(android.app.NotificationManager::class.java)
            val status = notifications.activeNotifications.single { it.id == com.example.data.ssh.SshNotifications.STATUS_ID }
            status.notification.actions.single().actionIntent.send()
            main.idle()
            assertFalse(terminal.isRunning)
            assertNull(org.robolectric.Shadows.shadowOf(context).nextStartedActivity)
            withTimeout(5000) { while (server.activeSessions.isNotEmpty()) delay(20) }
            assertEquals(0, terminal.reconnectAttempt.value)
        } finally {
            controller.destroy()
            com.example.data.ssh.SshSessionHost.close()
            SshBackgroundPolicy.reset(context)
            trust.cancel()
            server.stop(true)
        }
    }

    @Test fun providerCanFinishAnApprovedSshCheckAfterLeavingTheApp() = backgroundProbe(keep = true)
    @Test fun disconnectPolicyCancelsOnlyAnActiveSshCheck() = backgroundProbe(keep = false)

    @Test fun lostProviderAnswerKeepsLocalSnapshotWithoutRepeatingSsh() = backgroundProbe(keep = true, loseAnswer = true)

    private fun backgroundProbe(keep: Boolean, loseAnswer: Boolean = false) = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        SshTrust.initialize(context)
        val commands = java.util.concurrent.atomic.AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider().apply { algorithm = "RSA"; keySize = 2048 }
            setPasswordAuthenticator { user, pass, _ -> user == "demo" && pass == "fixture" }
            setCommandFactory { _, command ->
                check(command == com.example.data.ssh.METRICS_COMMAND)
                commands.incrementAndGet()
                started.complete(Unit)
                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                EchoShell("uptime 123.4\ndisk 1000 250\n")
            }
            start()
        }
        val trust = launch(Dispatchers.IO) { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val oldPolicy = SshBackgroundPolicy.keepConnected(context)
        try {
            SshBackgroundPolicy.setKeepConnected(context, keep)
            withContext(Dispatchers.IO) {
                val ssh = com.jcraft.jsch.JSch()
                val info = SshTrust.configure(ssh, coroutineContext[Job])
                val session = ssh.getSession("demo", "127.0.0.1", server.port)
                try {
                    session.setPassword("fixture")
                    session.userInfo = info
                    session.setConfig("StrictHostKeyChecking", "ask")
                    session.connect(5000)
                } finally { session.disconnect() }
            }
            trust.cancelAndJoin()
            MockWebServer().use { http ->
                val target = ServerConfig("127.0.0.1", server.port, "demo", "fixture", hermesBaseUrl = http.url("/v1").toString(), hermesModel = "example/chat")
                http.enqueue(MockResponse().setBody("""{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","tool_calls":[{"type":"function","id":"request1","function":{"name":"server_metrics","arguments":"{}"}}]}}]}"""))
                http.enqueue(if (loseAnswer) MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    else MockResponse().setBody("""{"choices":[{"message":{"content":"Healthy"}}]}"""))
                val owner = ChatReplies(CoroutineScope(currentCoroutineContext()))
                val prompt = ChatMessage(role = "user", content = "Check health")
                owner.start(context, null, ChatRequest("session", "profile", target, null, HermesApiClient(), AppPreferences(),
                    emptyList(), prompt, null, null, null, emptyMap(), "stop", "photo"))
                val turn = checkNotNull(owner.running.value)
                val checks = checkNotNull(turn.checks)
                val tab = Any()
                checks.attach(tab)
                withTimeout(15000) {
                    val review = checkNotNull(checks.review.first { it != null })
                    assertEquals(0, commands.get())
                    assertTrue(checks.decide(review, tab, true))
                    started.await()
                    checks.detach(tab)
                    owner.background(context)
                    release.countDown()
                    turn.job.join()
                }
                assertNull(owner.running.value)
                val answer = checkNotNull(owner.result.value)
                assertEquals(prompt.id, answer.promptId)
                if (!keep) {
                    assertTrue(answer.message.isError)
                    assertEquals(1, commands.get())
                    assertEquals(1, http.requestCount)
                    return@use
                }
                if (loseAnswer) {
                    assertTrue(answer.message.isError && answer.message.isServerOutput)
                    assertEquals("check_snapshot", answer.message.actionType)
                    assertTrue(answer.message.content.contains("Uptime: 0 h 2 min"))
                    assertFalse(answer.message.content.contains("fixture"))
                } else assertEquals("Healthy", answer.message.content)
                assertEquals(listOf("METRICS/DONE"), answer.message.activityCodes)
                owner.foreground()
                assertEquals(1, commands.get())
                assertEquals(2, http.requestCount)
                http.takeRequest()
                val messages = org.json.JSONObject(http.takeRequest().body.readUtf8()).getJSONArray("messages")
                val result = messages.getJSONObject(messages.length() - 1)
                assertEquals("request1", result.getString("tool_call_id"))
                assertEquals(123L, org.json.JSONObject(result.getString("content")).getLong("uptime_seconds"))
            }
        } finally {
            release.countDown()
            trust.cancelAndJoin()
            server.stop(true)
            SshBackgroundPolicy.setKeepConnected(context, oldPolicy)
        }
    }

    private suspend fun waitConnected(terminal: SshTerminalSession) = withTimeout(15_000) {
        while (terminal.connectionState.value !is TerminalConnectionState.Connected) delay(20)
    }
}
