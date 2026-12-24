package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.core.app.ApplicationProvider
import com.example.data.alerts.ServerAlerts
import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.example.data.ssh.SshTerminalManager
import com.example.ui.home.ProblemSummary
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.*
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectionStatusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theDashboardCardNoticesAConnectionMadeAfterItAppeared() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        SshTrust.initialize(context)
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider().apply { algorithm = "RSA"; keySize = 2048 }
            setPasswordAuthenticator { user, password, _ -> user == "test" && password == "test-password" }
            setShellFactory { EchoShell() }
            start()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = SshTerminalManager(scope)
        val alerts = ServerAlerts(context).apply { enabled = true }
        try {
            compose.setContent { MyApplicationTheme(darkTheme = true) { ProblemSummary(manager, false) {} } }
            compose.onNodeWithText("Tidak ada server tersambung", substring = true).assertIsDisplayed()
            // The tab had no server yet when the card first read it.
            manager.activeSession.value.connect(ServerConfig("127.0.0.1", server.port, "test", "test-password"))
            compose.waitUntil(20_000) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                compose.onAllNodesWithText("dibaca dari 1 server tersambung", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            alerts.enabled = false
            manager.destroy()
            trust.cancel()
            scope.cancel()
            server.stop(true)
        }
    }
}
