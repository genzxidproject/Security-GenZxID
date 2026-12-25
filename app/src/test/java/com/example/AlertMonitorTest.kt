package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.alerts.*
import com.example.data.fleet.serverId
import com.example.data.metrics.*
import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.example.data.ssh.*
import kotlinx.coroutines.*
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class AlertMonitorTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun server(reply: String) = server { reply }

    private fun server(reply: (String) -> String) = SshServer.setUpDefaultServer().apply {
        host = "127.0.0.1"
        port = 0
        keyPairProvider = SimpleGeneratorHostKeyProvider().apply { algorithm = "RSA"; keySize = 2048 }
        setPasswordAuthenticator { user, password, _ -> user == "test" && password == "test-password" }
        setShellFactory { EchoShell() }
        setCommandFactory { _, command -> EchoShell(reply(command)) }
        start()
    }

    @Test fun everyConnectedServerIsRecordedAndCheckedNotOnlyTheActiveOne() = runBlocking {
        SshTrust.initialize(context)
        val servers = listOf(server("disk 1000 250\n"), server("disk 1000 950\n"), server("not linux\n"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = SshTerminalManager(scope)
        val alerts = ServerAlerts(context).apply { enabled = true }
        val recording = MetricRecording(context)
        val store = MetricHistoryStore(context).apply { clear(null) }
        val monitor = AlertMonitor(context, manager, alerts, recording = recording, history = store)
        val configs = servers.map { ServerConfig("127.0.0.1", it.port, "test", "test-password") }
        fun latest(config: ServerConfig) = store.query(config.serverId, HistoryRange.HOUR, System.currentTimeMillis()).lastOrNull()
        try {
            configs.forEach { config ->
                val tab = manager.createSession()
                tab.connect(config)
                withTimeout(15_000) { while (tab.connectionState.value !is TerminalConnectionState.Connected) delay(20) }
            }
            monitor.sample()
            assertEquals(.25f, latest(configs[0])!!.disk!!, .001f)
            assertEquals(.95f, latest(configs[1])!!.disk!!, .001f)
            // What the server did not report is not made up.
            assertNull(latest(configs[1])!!.cpu)
            assertNull(latest(configs[2]))

            fun rows() = store.readableDatabase.rawQuery("SELECT COUNT(*) FROM samples", null).use { it.moveToFirst(); it.getInt(0) }
            assertEquals(2, rows())
            monitor.sample()
            assertEquals("a reading seconds ago is enough", 2, rows())
            val problem = alerts.problems().single()
            assertEquals(AlertKind.DISK to ServerAlerts.id(configs[1].serverId), problem.kind to problem.server)

            store.clear(null)
            recording.everyServer = false
            monitor.sample()
            assertEquals(0, rows())
        } finally {
            recording.everyServer = true
            alerts.enabled = false
            manager.destroy()
            trust.cancel()
            scope.cancel()
            store.close()
            servers.forEach { it.stop(true) }
        }
    }

    @Test fun aWatchedServiceAlertsOnceWhenItStopsAndOnceWhenItReturns() = runBlocking {
        SshTrust.initialize(context)
        var state = "ActiveState=active\nSubState=running\n"
        val commands = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = server { command ->
            commands += command
            if ("systemctl show" in command) state else "disk 1000 250\n"
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = SshTerminalManager(scope)
        val alerts = ServerAlerts(context).apply { enabled = true }
        val watched = com.example.data.monitor.ServiceWatchStore(context)
        val history = MetricHistoryStore(context)
        val monitor = AlertMonitor(context, manager, alerts, history = history)
        val config = ServerConfig("127.0.0.1", server.port, "test", "test-password")
        fun service() = alerts.history().filter { it.kind == AlertKind.SERVICE }.map { it.raised }
        try {
            val tab = manager.createSession()
            tab.connect(config)
            withTimeout(15_000) { while (tab.connectionState.value !is TerminalConnectionState.Connected) delay(20) }
            monitor.sample()
            assertTrue("nothing starred, nothing asked", commands.none { "systemctl" in it })

            assertTrue(watched.add(config.serverId, "web.service"))
            monitor.sample()
            assertEquals(emptyList<Boolean>(), service())
            state = "ActiveState=failed\nSubState=failed\n"
            repeat(4) { monitor.sample() }
            assertEquals("one alert for one problem", listOf(true), service())
            assertTrue(alerts.problems().single().name.endsWith("· web"))
            state = "Failed to connect to bus"
            repeat(3) { monitor.sample() }
            assertEquals("unknown is neither down nor recovered", listOf(true), service())
            state = "ActiveState=active\nSubState=running\n"
            repeat(3) { monitor.sample() }
            assertEquals(setOf(true, false), service().toSet())
            assertEquals(2, service().size)
            assertTrue(alerts.problems().isEmpty())
        } finally {
            watched.clear(config.serverId, alerts)
            alerts.enabled = false
            manager.destroy()
            trust.cancel()
            scope.cancel()
            history.close()
            server.stop(true)
        }
    }

    @Test fun guardReadsOnlyWatchedServersAndAlertsOnce() = runBlocking {
        SshTrust.initialize(context)
        val commands = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = server { command ->
            commands += command
            "now 1735000000\njournal yes\n" + (1..6).joinToString("") {
                "log 1734999900.0 vps sshd[$it]: Failed password for root from 198.51.100.9 port $it ssh2\n"
            } + "guard done\n"
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = SshTerminalManager(scope)
        val alerts = ServerAlerts(context).apply { enabled = true }
        val store = com.example.data.guard.GuardStore(context)
        val history = MetricHistoryStore(context)
        val monitor = AlertMonitor(context, manager, alerts, history = history)
        val config = ServerConfig("127.0.0.1", server.port, "test", "test-password")
        try {
            val tab = manager.createSession()
            tab.connect(config)
            withTimeout(15_000) { while (tab.connectionState.value !is TerminalConnectionState.Connected) delay(20) }
            monitor.guard()
            assertTrue("not watched, nothing asked", commands.none { "guard done" in it })
            store.setWatched(config.serverId, true, alerts)
            repeat(3) { monitor.guard() }
            assertEquals(listOf(AlertKind.LOGIN_FAILURES), alerts.history().map { it.kind })
            assertEquals(6, alerts.history().single().percent)
        } finally {
            store.setWatched(config.serverId, false, alerts)
            alerts.enabled = false
            manager.destroy()
            trust.cancel()
            scope.cancel()
            history.close()
            server.stop(true)
        }
    }

    @Test fun webIsReadOnlyWhereSomethingIsWatched() = runBlocking {
        SshTrust.initialize(context)
        val commands = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = server { command ->
            commands += command
            "now 1735000000\nnginx failed\ndocker missing\nweb done\n"
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = SshTerminalManager(scope)
        val alerts = ServerAlerts(context).apply { enabled = true }
        val store = com.example.data.web.WebWatchStore(context)
        val history = MetricHistoryStore(context)
        val monitor = AlertMonitor(context, manager, alerts, history = history)
        val config = ServerConfig("127.0.0.1", server.port, "test", "test-password")
        try {
            val tab = manager.createSession()
            tab.connect(config)
            withTimeout(15_000) { while (tab.connectionState.value !is TerminalConnectionState.Connected) delay(20) }
            monitor.web()
            assertTrue("nothing watched, nothing asked", commands.none { "web done" in it })
            store.setNginx(config.serverId, true, alerts)
            repeat(4) { monitor.web() }
            assertEquals(listOf(AlertKind.NGINX_DOWN), alerts.history().map { it.kind })
        } finally {
            store.setNginx(config.serverId, false, alerts)
            alerts.enabled = false
            manager.destroy()
            trust.cancel()
            scope.cancel()
            history.close()
            server.stop(true)
        }
    }
}
