package com.example

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import com.example.data.model.ServerConfig
import com.example.data.ssh.*
import com.example.data.update.UpdateStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class SshBackgroundPolicyTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val policy = SshBackgroundPolicy
    private val config = ServerConfig("fixture.invalid", 22, "fixture-user", "fixture-password")

    @Test fun settingsAreIndependentAndResetToThePreviousConnectionBehavior() {
        val updates = UpdateStatus.enabled(context)
        assertTrue(policy.keepConnected(context))
        assertFalse(policy.notifyLoss(context))
        policy.setKeepConnected(context, false)
        policy.setNotifyLoss(context, true)
        assertFalse(policy.keepConnected(context.applicationContext))
        assertTrue(policy.notifyLoss(context.applicationContext))
        policy.reset(context)
        assertTrue(policy.keepConnected(context))
        assertFalse(policy.notifyLoss(context))
        assertEquals(updates, UpdateStatus.enabled(context))
    }

    @Test fun onlyTheLastVisibleActivityStoppingDisconnectsRemoteSessions() = runBlocking {
        val manager = SshSessionHost.manager(context).withTestPty()
        val ssh = manager.activeSession.value
        ssh.sshFactory = { throw IOException("offline") }
        try {
            ssh.connect(config)
            withTimeout(5000) { ssh.reconnectAttempt.first { it > 0 } }
            SshSessionHost.activityStarted()
            SshSessionHost.activityStopped(context, changingConfiguration = false)
            assertTrue(ssh.isRunning)
            policy.setKeepConnected(context, false)
            SshSessionHost.activityStarted()
            SshSessionHost.activityStopped(context, changingConfiguration = true)
            assertTrue(ssh.isRunning)
            SshSessionHost.activityStarted()
            SshSessionHost.activityStarted()
            SshSessionHost.activityStopped(context, changingConfiguration = false)
            assertTrue(ssh.isRunning)
            val phone = manager.createSession()
            manager.openTestPty()
            assertEquals(TerminalStatus(0, 1, true), manager.sessions.value.terminalStatus())
            manager.selectRunningTerminal()
            assertSame(ssh, manager.activeSession.value)
            SshSessionHost.activityStopped(context, changingConfiguration = false)
            assertEquals(TerminalConnectionState.Disconnected, ssh.connectionState.value)
            assertEquals(0, ssh.reconnectAttempt.value)
            assertEquals(SshStop.BACKGROUND, ssh.lastStop)
            assertEquals(TerminalStatus(0, 0, true), manager.sessions.value.terminalStatus())
            assertTrue(phone.connectionState.value is TerminalConnectionState.Connected)
        } finally {
            SshSessionHost.close()
        }
    }

    @Test fun explicitDisconnectCancelsBackoffAndInitialFailuresDoNotReportLoss() = runBlocking {
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val attempts = AtomicInteger()
        val losses = AtomicInteger()
        val manager = SshTerminalManager(scope, onUnexpectedLoss = { losses.incrementAndGet() })
        val ssh = manager.activeSession.value
        ssh.sshFactory = { attempts.incrementAndGet(); throw IOException("offline") }
        try {
            ssh.connect(config)
            withTimeout(5000) { ssh.reconnectAttempt.first { it == 1 } }
            val pendingCommand = async(start = CoroutineStart.UNDISPATCHED) { ssh.sendWhenConnected("fixture") }
            manager.disconnectRemoteSessions()
            assertFalse(withTimeout(5000) { pendingCommand.await() })
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, attempts.get())
            assertEquals(0, losses.get())
            assertEquals(0, ssh.reconnectAttempt.value)
            assertEquals(TerminalConnectionState.Disconnected, ssh.connectionState.value)
        } finally {
            manager.destroy()
            scope.cancel()
        }
    }

    @Test fun automaticRetryReusesOwnerAndStopsOnWrappedTrustFailure() = runBlocking {
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val starts = AtomicInteger()
        val attempts = AtomicInteger()
        val ssh = SshTerminalSession(coroutineScope = scope, onConnectionRequested = { starts.incrementAndGet() })
        ssh.sshFactory = {
            if (attempts.incrementAndGet() == 1) throw IOException("offline")
            throw IOException("connection failed", IOException("reject HostKey"))
        }
        try {
            ssh.connect(config)
            withTimeout(5000) { ssh.reconnectAttempt.first { it == 1 } }
            synchronized(ssh) { assertTrue(ssh.isRunning) } // Wait for the backoff job to be enqueued.
            dispatcher.scheduler.advanceUntilIdle()
            withTimeout(5000) { ssh.connectionState.first { it is TerminalConnectionState.Error } }
            assertEquals(2, attempts.get())
            assertEquals(1, starts.get())
            assertEquals(0, ssh.reconnectAttempt.value)
        } finally {
            ssh.destroy()
            scope.cancel()
        }
    }

    @Test fun offlineDoesNotConsumeRetryBudgetAndDisconnectCancelsTheWait() = runBlocking {
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val manager = SshTerminalManager(scope)
        val ssh = manager.activeSession.value
        val attempts = AtomicInteger()
        ssh.sshFactory = { attempts.incrementAndGet(); throw IOException("offline") }
        try {
            manager.network.lost()
            ssh.connect(config)
            withTimeout(5000) { ssh.reconnectAttempt.first { it == 1 } }
            synchronized(ssh) { assertTrue(ssh.isRunning) }
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, attempts.get())
            manager.network.available()
            dispatcher.scheduler.runCurrent()
            withTimeout(5000) { ssh.reconnectAttempt.first { it == 2 } }
            synchronized(ssh) { assertTrue(ssh.isRunning) }
            assertEquals(2, attempts.get())
            manager.network.lost()
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(2, attempts.get())
            ssh.disconnect()
            manager.network.available()
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(2, attempts.get())
            assertEquals(TerminalConnectionState.Disconnected, ssh.connectionState.value)
        } finally { manager.destroy(); scope.cancel() }
    }

    @Test fun keepingSshAfterSwipeRequiresExplicitOptInAndRespectsDisconnectMode() = runBlocking {
        val manager = SshSessionHost.manager(context)
        val ssh = manager.activeSession.value
        ssh.sshFactory = { throw IOException("offline") }
        val controller = org.robolectric.Robolectric.buildService(SshConnectionService::class.java)
        try {
            assertFalse(policy.keepAfterSwipe(context))
            ssh.connect(config)
            withTimeout(5000) { ssh.reconnectAttempt.first { it == 1 } }
            val service = controller.create().get()
            service.onStartCommand(null, 0, 1)
            policy.setKeepAfterSwipe(context, true)
            service.onTaskRemoved(null)
            assertTrue(ssh.isRunning)
            assertSame(ssh, manager.activeSession.value)
            policy.setKeepConnected(context, false)
            assertFalse(policy.keepAfterSwipe(context))
            service.onTaskRemoved(null)
            assertEquals(TerminalConnectionState.Disconnected, ssh.connectionState.value)
            assertEquals(SshStop.REMOVED, ssh.lastStop)
            policy.setKeepConnected(context, true)
            assertFalse(policy.keepAfterSwipe(context))
        } finally { controller.destroy(); policy.reset(context); SshSessionHost.close() }
    }

    @Test fun grantingPermissionRepostsStatusWithoutOpeningAnotherSession() {
        val manager = SshSessionHost.manager(context).withTestPty()
        val notifications = context.getSystemService(NotificationManager::class.java)
        val controller = org.robolectric.Robolectric.buildService(SshConnectionService::class.java)
        try {
            shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            manager.openTestPty()
            val original = manager.activeSession.value
            val service = controller.create().get()
            service.onStartCommand(null, 0, 1)
            notifications.cancel(SshNotifications.STATUS_ID)
            shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            service.onStartCommand(null, 0, 2)
            val status = notifications.activeNotifications.single { it.id == SshNotifications.STATUS_ID }.notification
            assertEquals(SshNotifications.STATUS_CHANNEL, status.channelId)
            assertEquals(Notification.CATEGORY_SERVICE, status.category)
            assertTrue(status.actions.isNullOrEmpty())
            assertSame(original, manager.activeSession.value)
            assertTrue(original.isRunning)
        } finally {
            controller.destroy()
            SshSessionHost.close()
        }
    }

    @Test fun oneTapDisconnectIsOptInAndOnlyStopsCurrentRemoteSessions() = runBlocking {
        val manager = SshSessionHost.manager(context).withTestPty()
        val main = shadowOf(android.os.Looper.getMainLooper())
        val notifications = context.getSystemService(NotificationManager::class.java)
        val keyguard = shadowOf(context.getSystemService(android.app.KeyguardManager::class.java))
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val controller = org.robolectric.Robolectric.buildService(SshConnectionService::class.java)
        fun action(): android.app.PendingIntent {
            main.idle()
            return notifications.activeNotifications.single { it.id == SshNotifications.STATUS_ID }.notification.actions.single().actionIntent
        }
        val ssh = manager.activeSession.value
        ssh.sshFactory = { throw IOException("offline") }
        manager.network.lost()
        ssh.connect(config)
        withTimeout(5000) { ssh.reconnectAttempt.first { it > 0 } }
        val phone = manager.createSession()
        manager.openTestPty()
        val service = controller.create().get()
        try {
            service.onStartCommand(null, 0, 1)
            assertTrue(action().isActivity)
            policy.setQuickDisconnect(context, true)
            val old = action()
            assertTrue(old.isBroadcast)
            assertEquals(DisconnectSshReceiver::class.java.name, shadowOf(old).savedIntent.component?.className)
            assertTrue(old.isImmutable)
            keyguard.setKeyguardLocked(true)
            old.send()
            main.idle()
            assertTrue(ssh.isRunning)
            keyguard.setKeyguardLocked(false)
            policy.setQuickDisconnect(context, false)
            assertTrue(action().isActivity)
            policy.setQuickDisconnect(context, true)
            context.sendBroadcast(shadowOf(old).savedIntent)
            main.idle()
            assertTrue(ssh.isRunning)
            val previous = action()
            val second = manager.createSession()
            second.sshFactory = { throw IOException("offline") }
            second.connect(config)
            withTimeout(5000) { second.reconnectAttempt.first { it > 0 } }
            context.sendBroadcast(shadowOf(previous).savedIntent)
            main.idle()
            assertTrue(second.isRunning && ssh.isRunning)
            action().send()
            main.idle()
            manager.network.available()
            for (remote in listOf(ssh, second)) {
                assertEquals(SshStop.MANUAL, remote.lastStop)
                assertEquals(0, remote.reconnectAttempt.value)
                assertFalse(remote.isRunning)
            }
            assertTrue(phone.isRunning)
            assertTrue(notifications.activeNotifications.single { it.id == SshNotifications.STATUS_ID }.notification.actions.isNullOrEmpty())
        } finally {
            controller.destroy()
            SshSessionHost.close()
            policy.reset(context)
            assertFalse(policy.quickDisconnect(context))
        }
    }

    @Test fun notificationOnlyNavigatesAndNeverOffersToDisconnectLocalShells() {
        val local = SshNotifications.ongoing(context, TerminalStatus(0, 0, true))
        assertTrue(local.actions.isNullOrEmpty())
        val ongoing = SshNotifications.ongoing(context, TerminalStatus(1, 2, true))
        assertEquals(Notification.VISIBILITY_PRIVATE, ongoing.visibility)
        assertTrue(ongoing.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(SshNotifications.OPEN, shadowOf(ongoing.contentIntent).savedIntent.action)
        val disconnect = ongoing.actions.single().actionIntent
        assertTrue(disconnect.isActivity)
        val intent = shadowOf(disconnect).savedIntent
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(SshNotifications.CONFIRM_DISCONNECT, intent.action)
        assertTrue(intent.extras?.isEmpty != false)
    }

    @Test fun deniedPermissionSuppressesAlertsWithoutChangingThePolicy() {
        val notifications = context.getSystemService(NotificationManager::class.java)
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        policy.setNotifyLoss(context, true)
        assertFalse(SshNotifications.allowed(context))
        SshNotifications.update(context, TerminalStatus(1, 0, false))
        SshNotifications.unexpectedLoss(context)
        assertTrue(notifications.activeNotifications.isEmpty())
        assertTrue(policy.keepConnected(context))
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SshNotifications.unexpectedLoss(context)
        assertEquals(1, notifications.activeNotifications.size)
        policy.setNotifyLoss(context, false)
        SshNotifications.unexpectedLoss(context)
        assertTrue(notifications.activeNotifications.isEmpty())
    }
}
