package com.example

import com.example.data.fleet.*
import com.example.data.model.ConnectionProfile
import com.example.data.model.ServerConfig
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshTerminalManager
import com.example.data.ssh.TerminalConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [28])
class ServerFleetTest {
    private fun config(host: String, password: String = "secret") =
        ServerConfig(sshHost = host, sshUser = "root", sshPassword = password)

    private fun server(id: String, name: String, favorite: Boolean = false, group: ServerGroup = ServerGroup.NONE) =
        FleetServer(ConnectionProfile(id, name, config("$id.example.org")), favorite, group,
            FleetStatus.DISCONNECTED, null, false)

    @Test fun connectedIsOnlyReportedForALiveSessionOfThatServer() {
        val web = config("web.example.org")
        val connected = TerminalConnectionState.Connected("web.example.org", "root")
        assertEquals(FleetStatus.DISCONNECTED, fleetStatus(web, emptyList()))
        assertEquals(FleetStatus.DISCONNECTED, fleetStatus(web, listOf(SessionSnapshot("root@other:22", connected))))
        assertEquals(FleetStatus.DISCONNECTED,
            fleetStatus(web, listOf(SessionSnapshot(web.serverId, TerminalConnectionState.Disconnected))))
        assertEquals(FleetStatus.CONNECTING,
            fleetStatus(web, listOf(SessionSnapshot(web.serverId, TerminalConnectionState.Connecting))))
        assertEquals(FleetStatus.FAILED,
            fleetStatus(web, listOf(SessionSnapshot(web.serverId, TerminalConnectionState.Error("x")))))
        assertEquals(FleetStatus.CONNECTED, fleetStatus(web, listOf(SessionSnapshot(web.serverId, connected))))
        assertEquals(FleetStatus.NOT_CONFIGURED,
            fleetStatus(config("web.example.org", password = ""), listOf(SessionSnapshot(web.serverId, connected))))
    }

    @Test fun searchAndGroupsPutFavoritesFirst() {
        val all = listOf(server("a", "Web", group = ServerGroup.PRODUCTION), server("b", "Database", favorite = true),
            server("c", "Uji", group = ServerGroup.STAGING))
        fun ids(query: String, filter: FleetFilter) = filterFleet(all, query, filter).map { it.profile.id }
        assertEquals(listOf("b", "a", "c"), ids("", FleetFilter.ALL))
        assertEquals(listOf("b"), ids("", FleetFilter.FAVORITE))
        assertEquals(listOf("a"), ids("", FleetFilter.PRODUCTION))
        assertEquals(listOf("c"), ids("", FleetFilter.STAGING))
        assertEquals(listOf("b"), ids(" data ", FleetFilter.ALL))
        assertEquals(listOf("c"), ids("c.example", FleetFilter.ALL))
        assertTrue(ids("web", FleetFilter.STAGING).isEmpty())
    }

    @Test fun labelsPersistAndLeaveWithTheirProfile() {
        val context = RuntimeEnvironment.getApplication()
        val vault = EncryptedStorage(context)
        val profile = ConnectionProfile("fleet_test", "Web", config("web.example.org"))
        vault.saveProfile(profile)
        vault.saveProfileIds(vault.loadProfiles().map { it.id } + profile.id)
        ServerLabels(context).apply { setFavorite(profile.id, true); setGroup(profile.id, ServerGroup.STAGING) }
        assertTrue(ServerLabels(context).favorite(profile.id))
        assertEquals(ServerGroup.STAGING, ServerLabels(context).group(profile.id))
        vault.deleteProfile(profile.id)
        assertFalse(ServerLabels(context).favorite(profile.id))
        assertEquals(ServerGroup.NONE, ServerLabels(context).group(profile.id))
    }

    @Test fun choosingAnotherServerNeverTouchesARunningSession() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val manager = SshTerminalManager(scope)
        try {
            val first = manager.activeSession.value
            assertTrue(manager.focusServer(config("a.invalid")))
            assertSame(first, manager.activeSession.value)
            // Unroutable address: the attempt stays pending for the length of this test.
            manager.connect(config("10.255.255.1"))
            assertTrue(first.isRunning)
            assertTrue(manager.focusServer(config("b.invalid")))
            assertNotSame(first, manager.activeSession.value)
            assertNull(manager.activeSession.value.lastConfig)
            assertTrue(first.isRunning)
            assertEquals(2, manager.sessions.value.size)
            assertTrue(manager.focusServer(config("10.255.255.1")))
            assertSame(first, manager.activeSession.value)
        } finally {
            manager.destroy()
            scope.cancel()
        }
    }
}
