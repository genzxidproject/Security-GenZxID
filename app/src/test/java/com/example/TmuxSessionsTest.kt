package com.example

import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.example.data.ssh.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class TmuxSessionsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val config = ServerConfig("Host.example", 22, "User", "fixture")
    private val text: (String, String) -> String = { _, en -> en }

    @Test fun bookmarksArePerTabAndBoundToExactAccountAndVerifiedKey() {
        val store = TmuxStore(app)
        assertFalse(store.enabled)
        SshBackgroundPolicy.setTmuxEnabled(app, true)
        val a = TmuxTab(store, null)
        val b = TmuxTab(store, null)
        val first = a.prepare(config, "verified", text)
        b.prepare(config, "verified", text)
        val saved = requireNotNull(a.target)
        assertTrue(first.matches(Regex("tmux new-session -s hh_[a-f0-9]{32}")))
        assertNotEquals(saved, b.target)
        assertEquals(setOf(saved, b.target), TmuxStore(app).saved(config).toSet())
        assertEquals("tmux attach-session -t '=${saved.name}'", a.prepare(config.copy(sshPassword = "rotated"), "verified", text))
        for (other in listOf(config.copy(sshPort = 2222), config.copy(sshUser = "user"), config.copy(sshHost = "host.example"))) {
            assertTrue(store.saved(other).isEmpty())
            assertThrows(TmuxFailure::class.java) { a.prepare(other, "verified", text) }
        }
        assertThrows(TmuxFailure::class.java) { a.prepare(config, "different-key", text) }
        assertThrows(IllegalArgumentException::class.java) { saved.copy(name = "${saved.name}; id") }
        val prefs = app.getSharedPreferences("ssh_tmux_sessions", 0)
        prefs.edit().putString("${saved.name}*", prefs.getString(saved.name, null)).apply()
        assertEquals(2, store.saved(config).size)
        SshBackgroundPolicy.setKeepConnected(app, false)
        assertTrue(store.enabled)
        SshBackgroundPolicy.reset(app)
        assertFalse(store.enabled)
        assertThrows(TmuxFailure::class.java) { a.prepare(config, "verified", text) }
        SshBackgroundPolicy.setTmuxEnabled(app, true)
        assertEquals(2, store.saved(config).size)
        store.forget(saved)
        assertEquals(listOf(b.target), store.saved(config))
        assertThrows(TmuxFailure::class.java) { a.prepare(config, "verified", text) }
    }

    @Test fun scrollbackUsesOneReadOnlyChannelOnTheVerifiedTransport() = runBlocking {
        val commands = CopyOnWriteArrayList<String>()
        val live = EchoShell()
        withServer(command = { cmd ->
            commands.add(cmd)
            when {
                cmd == "tmux -V" -> EchoShell("tmux 3.4\n")
                cmd.startsWith("tmux capture-pane") -> EchoShell("older\nlatest\n")
                else -> live
            }
        }) { server, scope, store, host ->
            val ssh = SshTerminalSession(coroutineScope = scope)
            ssh.connectTmux(host, store, null)
            ssh.awaitConnected()
            val name = store.saved(host).single().name
            assertEquals(2, commands.size)
            assertEquals(listOf("latest", "older"), ssh.tmuxHistory())
            assertEquals("tmux capture-pane -p -S -1000 -t '=$name:'", commands.last())
            assertEquals(1, server.activeSessions.size)
            assertEquals("", live.receivedText())
            ssh.disconnectIfRemote()
            assertTrue(runCatching { ssh.tmuxHistory() }.isFailure)
            assertEquals(3, commands.size)
        }
    }

    @Test fun droppingAndReopeningUseOnlyExactExecAttachAndNeverReplayInput() = runBlocking {
        val commands = CopyOnWriteArrayList<String>()
        val clients = CopyOnWriteArrayList<EchoShell>()
        withServer(command = { cmd ->
            commands.add(cmd)
            when {
                cmd == "tmux -V" -> EchoShell("tmux 3.4\n")
                clients.size == 3 -> EchoShell("[detached]\n")
                else -> EchoShell().also { clients.add(it) }
            }
        }) { server, scope, store, host ->
            val ssh = SshTerminalSession(coroutineScope = scope, initialTitle = "not a command; id")
            ssh.connectTmux(host, store, null)
            ssh.awaitConnected()
            val saved = store.saved(host).single()
            assertEquals(listOf("tmux -V", "tmux new-session -s ${saved.name}"), commands.toList())
            assertFalse(ssh.sendWhenConnected("not-for-an-existing-pane"))
            ssh.sendRawBytes("hello\r".toByteArray())
            withTimeout(5_000) { while (clients.single().receivedText() != "hello\r") delay(20) }
            ssh.network.lost()
            server.activeSessions.single().close(true)
            withTimeout(10_000) { ssh.reconnectAttempt.first { it > 0 } }
            ssh.sendRawBytes("stale".toByteArray())
            ssh.network.available()
            ssh.awaitConnected()
            val attach = "tmux attach-session -t '=${saved.name}'"
            assertEquals(attach, commands.last())
            assertEquals("", clients[1].receivedText())
            ssh.disconnectIfRemote()
            assertEquals(TerminalConnectionState.Disconnected, ssh.connectionState.value)
            assertEquals(0, ssh.reconnectAttempt.value)
            ssh.connect(host.copy(sshUser = "different"))
            assertEquals(host, ssh.lastConfig)
            assertFalse(ssh.isRunning)
            ssh.destroy()

            val fresh = SshTerminalSession(coroutineScope = scope)
            fresh.connectTmux(host, TmuxStore(app), saved)
            fresh.awaitConnected()
            assertEquals(attach, commands.last())
            fresh.disconnect()
            fresh.connect(host)
            withTimeout(10_000) { fresh.connectionState.first { it is TerminalConnectionState.Disconnected } }
            assertEquals(SshStop.EXIT, fresh.lastStop)
            assertEquals(0, fresh.reconnectAttempt.value)
            assertEquals(listOf(saved), store.saved(host))
            assertEquals(3, commands.count { it == attach })
            assertEquals(1, commands.count { it.startsWith("tmux new-session") })
            fresh.destroy()
        }
    }

    @Test fun confirmedEndOnlyTargetsOneVerifiedBookmarkAndDoesNotReplayAfterLoss() = runBlocking {
        val commands = CopyOnWriteArrayList<String>()
        val ends = AtomicInteger()
        withServer(command = { cmd ->
            commands.add(cmd)
            when {
                cmd == "tmux -V" -> EchoShell("tmux 3.4\n")
                cmd.startsWith("tmux kill-session") && ends.incrementAndGet() > 1 -> EchoShell("ok\n")
                else -> EchoShell()
            }
        }) { server, scope, store, host ->
            val ssh = SshTerminalSession(coroutineScope = scope)
            ssh.connectTmux(host, store, null)
            ssh.awaitConnected()
            val target = store.saved(host).single()
            val other = requireNotNull(store.reserve(host, "previous-key"))
            assertSame(ssh, listOf(ssh).tmuxTab(host.copy(sshPassword = "rotated"), target))
            assertNull(listOf(ssh).tmuxTab(host.copy(sshUser = "another"), target))
            ssh.disconnect()
            assertSame(ssh, listOf(ssh).tmuxTab(host, target))
            assertTrue(runCatching { store.endConfirmed(host, other) }.isFailure)
            assertTrue(runCatching { store.endConfirmed(host.copy(sshUser = "another"), target) }.isFailure)
            SshBackgroundPolicy.setTmuxEnabled(app, false)
            assertTrue(runCatching { store.endConfirmed(host, target) }.isFailure)
            SshBackgroundPolicy.setTmuxEnabled(app, true)
            assertEquals(0, ends.get())
            val first = scope.async { runCatching { store.endConfirmed(host, target) } }
            withTimeout(10_000) { while (ends.get() == 0) delay(20) }
            server.activeSessions.forEach { it.close(true) }
            assertTrue(withTimeout(10_000) { first.await() }.isFailure)
            assertEquals(setOf(target, other), store.saved(host).toSet())
            assertEquals(1, ends.get())
            store.endConfirmed(host, target)
            assertEquals(listOf(other), store.saved(host))
            assertTrue(runCatching { store.endConfirmed(host, target) }.isFailure)
            assertEquals(listOf("tmux -V", target.command(false), "tmux kill-session -t '=${target.name}'",
                "tmux kill-session -t '=${target.name}'"), commands.toList())
            ssh.destroy()
        }
    }

    @Test fun differentVerifiedKeyStopsBeforeAnyRemoteCommand() = runBlocking {
        val commands = CopyOnWriteArrayList<String>()
        withServer(command = { commands.add(it); EchoShell("tmux 3.4\n") }) { _, scope, store, host ->
            val saved = requireNotNull(store.reserve(host, "previous-key"))
            val ssh = SshTerminalSession(coroutineScope = scope, terminalText = text)
            ssh.connectTmux(host, store, saved)
            val error = withTimeout(10_000) { ssh.connectionState.first { it is TerminalConnectionState.Error } }
            assertTrue((error as TerminalConnectionState.Error).message.contains("host key mismatch"))
            assertEquals(0, ssh.reconnectAttempt.value)
            assertTrue(commands.isEmpty())
            assertEquals(listOf(saved), store.saved(host))
            ssh.destroy()
        }
    }

    @Test fun missingTmuxRequiresExplicitPlainFallbackAndDisabledModeNeverProbes() = runBlocking {
        val commands = CopyOnWriteArrayList<String>()
        val shells = AtomicInteger()
        withServer(command = { commands.add(it); EchoShell("unsupported\n") }, shell = {
            shells.incrementAndGet(); EchoShell()
        }) { _, scope, store, host ->
            val ssh = SshTerminalSession(coroutineScope = scope, terminalText = text)
            SshBackgroundPolicy.setTmuxEnabled(app, false)
            ssh.connectTmux(host, store, null)
            assertFalse(ssh.isRunning)
            assertTrue(commands.isEmpty())
            SshBackgroundPolicy.setTmuxEnabled(app, true)
            ssh.connectTmux(host, store, null)
            val error = withTimeout(10_000) { ssh.connectionState.first { it is TerminalConnectionState.Error } }
            assertTrue((error as TerminalConnectionState.Error).message.contains("tmux unavailable"))
            assertTrue(ssh.tmuxUnavailable)
            assertTrue(store.saved(host).isEmpty())
            assertEquals(0, ssh.reconnectAttempt.value)
            assertEquals(0, shells.get())
            ssh.openPlainShell()
            ssh.awaitConnected()
            assertFalse(ssh.usesTmux)
            assertEquals(1, shells.get())
            assertEquals(listOf("tmux -V"), commands.toList())
            ssh.destroy()
        }
    }

    private suspend fun SshTerminalSession.awaitConnected() {
        withTimeout(15_000) { connectionState.first { it is TerminalConnectionState.Connected } }
    }

    private suspend fun withServer(command: (String) -> EchoShell, shell: () -> EchoShell = { error("Unexpected shell") },
        test: suspend (SshServer, CoroutineScope, TmuxStore, ServerConfig) -> Unit) {
        SshTrust.initialize(app)
        SshBackgroundPolicy.setTmuxEnabled(app, true)
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider().apply { algorithm = "RSA"; keySize = 2048 }
            setPasswordAuthenticator { user, pass, _ -> user == "User" && pass == "fixture" }
            setShellFactory { shell() }
            setCommandFactory { _, cmd -> command(cmd) }
            start()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        try {
            test(server, scope, TmuxStore(app), config.copy(sshHost = "127.0.0.1", sshPort = server.port))
        } finally {
            scope.cancel()
            server.stop(true)
            SshBackgroundPolicy.reset(app)
        }
    }
}
