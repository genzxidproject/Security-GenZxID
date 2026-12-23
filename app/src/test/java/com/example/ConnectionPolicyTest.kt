package com.example

import com.example.data.ssh.SshConnectionPolicy
import com.jcraft.jsch.JSch
import org.junit.Assert.*
import org.junit.Test

class ConnectionPolicyTest {
    @Test fun keepAliveRetainsTheSocketTimer() {
        val session = JSch().getSession("fixture", "localhost", 22)
        SshConnectionPolicy.configure(session)
        assertEquals(20_000, session.serverAliveInterval)
        assertEquals(20_000, session.timeout)
        assertEquals(3, session.serverAliveCountMax)
    }

    @Test fun interactiveShellProbesTheTransportAndAllowsBriefMobileHandoffs() {
        val session = JSch().getSession("fixture", "localhost", 22)
        SshConnectionPolicy.configureTerminal(session)
        assertEquals(15_000, session.serverAliveInterval)
        assertEquals(session.serverAliveInterval, session.timeout)
        assertEquals(6, session.serverAliveCountMax)
    }

    @Test fun shortLivedShellsCannotLoopForeverAtAttemptOne() {
        var attempt = 0
        repeat(6) {
            attempt = SshConnectionPolicy.nextRetryAfterDrop(attempt, 1_000)
            assertEquals(it + 1, attempt)
            assertNotNull(SshConnectionPolicy.retryDelay(attempt))
        }
        assertNull(SshConnectionPolicy.retryDelay(SshConnectionPolicy.nextRetryAfterDrop(attempt, 29_999)))
        assertEquals(1, SshConnectionPolicy.nextRetryAfterDrop(attempt, 30_000))
    }

    @Test fun retryHasABoundAndExcludesTrustAndCredentials() {
        assertEquals(listOf(2000L, 4000L, 8000L, 16000L, 30000L, 30000L), (1..6).map { SshConnectionPolicy.retryDelay(it) })
        assertNull(SshConnectionPolicy.retryDelay(7))
        listOf("Auth fail", "Authentication failed", "reject HostKey", "Host key has changed", "Permission denied").forEach {
            assertFalse(it, SshConnectionPolicy.canRetry(Exception(it)))
        }
        assertFalse(SshConnectionPolicy.canRetry(Exception("connection failed", Exception("reject HostKey"))))
        assertFalse(SshConnectionPolicy.canRetry(Exception("transport", java.util.concurrent.CancellationException())))
        assertFalse(SshConnectionPolicy.canRetry(SecurityException()))
        assertTrue(SshConnectionPolicy.canRetry(java.net.SocketException("Connection reset")))
    }
}
