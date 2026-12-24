package com.example

import com.example.data.alerts.*
import com.example.data.ssh.SshStop
import com.example.data.ssh.TerminalConnectionState
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ServerAlertsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var alerts: ServerAlerts
    private val connected = TerminalConnectionState.Connected("h", "u")
    private val failed = TerminalConnectionState.Error("lost")

    @Before fun fresh() {
        context.getSharedPreferences("server_alerts", 0).edit().clear().commit()
        alerts = ServerAlerts(context) { 1_000L }.apply { enabled = true }
    }

    private fun cpu(value: Float) = alerts.reading("a", value, null) { "Web" }

    @Test fun nothingIsRecordedWhileDisabled() {
        alerts.enabled = false
        assertNull(alerts.connectionLost("a") { "Web" })
        repeat(3) { assertTrue(cpu(.99f).isEmpty()) }
        assertTrue(alerts.history().isEmpty())
    }

    @Test fun aThresholdAlertsOnceAndRecoversOnce() {
        assertTrue(cpu(.95f).isEmpty())
        assertEquals(95, cpu(.95f).single().percent)
        repeat(3) { assertTrue(cpu(.99f).isEmpty()) }
        // Just under the limit is not a recovery yet.
        repeat(3) { assertTrue(cpu(.87f).isEmpty()) }
        assertTrue(cpu(.50f).isEmpty())
        assertFalse(cpu(.50f).single().raised)
        assertEquals(listOf(false, true), alerts.history().map { it.raised })
    }

    @Test fun anActiveProblemIsNotRepeatedAfterRestart() {
        cpu(.95f); cpu(.95f)
        alerts = ServerAlerts(context)
        repeat(3) { assertTrue(cpu(.95f).isEmpty()) }
        assertEquals(1, alerts.history().size)
    }

    @Test fun thresholdsAreAdjustableAndCanBeOff() {
        alerts.setThreshold(AlertKind.CPU, 70)
        cpu(.75f)
        assertEquals(1, cpu(.75f).size)
        alerts.setThreshold(AlertKind.MEMORY, 0)
        repeat(3) { assertTrue(alerts.reading("a", null, .99f) { "Web" }.isEmpty()) }
    }

    @Test fun onlyAnUnexpectedDropOfAConnectedSessionAlerts() {
        val watch = ConnectionWatch(alerts)
        fun see(state: TerminalConnectionState, stop: SshStop? = null, tab: String = "1") =
            watch.observe(tab, "a", state, stop) { "Web" }
        // A first attempt that fails was never connected.
        assertNull(see(failed))
        assertNull(see(connected))
        assertNull(see(TerminalConnectionState.Disconnected, SshStop.MANUAL))
        see(connected)
        assertTrue(see(TerminalConnectionState.Connecting)!!.raised)
        assertNull(see(failed))
        assertFalse(see(connected)!!.raised)
        assertNull(see(connected))
        assertEquals(2, alerts.history().size)
    }

    @Test fun anotherLiveTabMeansTheServerIsStillReachable() {
        val watch = ConnectionWatch(alerts)
        watch.observe("1", "a", connected, null) { "Web" }
        watch.observe("2", "a", connected, null) { "Web" }
        assertNull(watch.observe("1", "a", failed, null) { "Web" })
    }

    @Test fun historyIsBoundedAndHoldsNoAddress() {
        repeat(ServerAlerts.MAX_HISTORY) {
            alerts.connectionLost("root@192.0.2.1:22") { "Web" }
            alerts.connectionRestored("root@192.0.2.1:22") { "Web" }
        }
        assertEquals(ServerAlerts.MAX_HISTORY, alerts.history().size)
        assertFalse(context.getSharedPreferences("server_alerts", 0).all.toString().contains("192.0.2.1"))
        alerts.clearHistory()
        assertTrue(alerts.history().isEmpty())
    }

    @Test fun theHourlyCheckReportsAnOutageOnceAcrossRuns() = kotlinx.coroutines.runBlocking {
        val profile = com.example.data.model.ConnectionProfile("p", "Web",
            com.example.data.model.ServerConfig("192.0.2.1", 22, "root", "x"))
        var probes = 0
        suspend fun run(up: Boolean) = com.example.data.worker.checkReachability(ServerAlerts(context), profile, wait = 0) { probes++; up }
        assertTrue(run(false)!!.raised)
        assertEquals(3, probes)
        repeat(3) { assertNull(run(false)) }
        assertFalse(run(true)!!.raised)
        assertNull(run(true))
        assertEquals(listOf(AlertKind.REACHABLE, AlertKind.REACHABLE), alerts.history().map { it.kind })
        alerts.enabled = false
        assertNull(run(false))
    }
}
