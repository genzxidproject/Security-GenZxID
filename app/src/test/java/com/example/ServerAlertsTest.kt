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

    @Test fun aFullDiskAlertsOnceAndCanBeOff() {
        fun disk(value: Float) = alerts.reading("a", null, null, value) { "Web" }
        assertTrue(disk(.92f).isEmpty())
        assertEquals(AlertKind.DISK, disk(.92f).single().kind)
        repeat(3) { assertTrue(disk(.93f).isEmpty()) }
        assertTrue(disk(.60f).isEmpty())
        assertFalse(disk(.60f).single().raised)
        alerts.setThreshold(AlertKind.DISK, 0)
        repeat(3) { assertTrue(disk(.99f).isEmpty()) }
        assertEquals("Disk / tinggi: 92%", describe(alerts.history().last(), false))
    }

    @Test fun theSummaryKeepsOnlyUnrecoveredProblems() {
        assertTrue(alerts.problems().isEmpty())
        cpu(.95f); cpu(.95f)
        alerts.connectionLost("b") { "Db" }
        // The details do not depend on the history the user may clear, or on this instance.
        alerts.clearHistory()
        alerts = ServerAlerts(context)
        assertEquals(setOf("Web" to 95, "Db" to null), alerts.problems().map { it.name to it.percent }.toSet())
        alerts.connectionRestored("b") { "Db" }
        val left = alerts.problems().single()
        assertEquals(ServerAlerts.id("a"), left.server)

        alerts.hide(left)
        assertTrue(alerts.problems().isEmpty())
        repeat(3) { assertTrue("hidden is not recovered", cpu(.96f).isEmpty()) }
        cpu(.10f)
        assertFalse(cpu(.10f).single().raised)
        cpu(.97f)
        assertTrue(cpu(.97f).single().raised)
        assertEquals(97, alerts.problems().single().percent)
        alerts.enabled = false
        assertTrue(alerts.problems().isEmpty())
    }

    @Test fun problemsStoredByEarlierVersionsAreStillShownAndNotRepeated() {
        cpu(.95f); cpu(.95f)
        val key = "active_${ServerAlerts.id("a")}_CPU"
        val prefs = context.getSharedPreferences("server_alerts", 0)
        prefs.edit().remove(key).putBoolean(key, true).commit()
        assertEquals("Web" to 95, alerts.problems().single().let { it.name to it.percent })
        repeat(3) { assertTrue(cpu(.95f).isEmpty()) }
        alerts.clearHistory()
        assertEquals(AlertKind.CPU, alerts.problems().single().kind)
        alerts.hide(alerts.problems().single())
        assertTrue(alerts.problems().isEmpty())
        cpu(.10f)
        assertFalse(cpu(.10f).single().raised)
    }

    @Test fun deletingAProfileDropsTheProblemsOfItsServer() {
        val vault = context.getSharedPreferences("homeserver_encrypted_vault", 0)
        vault.edit().clear().putString("saved_profile_ids", "one,two").putString("active_profile_id", "one")
            .putString("profile_one_name", "One").putString("profile_two_name", "Two")
            .putInt("profile_one_ssh_port", 2201).putInt("profile_two_ssh_port", 2202).commit()
        val storage = com.example.data.security.EncryptedStorage(context)
        val servers = storage.loadProfiles().map { with(it.config) { "$sshUser@$sshHost:$sshPort" } }
        assertEquals(2, servers.toSet().size)
        servers.forEach { server -> alerts.connectionLost(server) { server } }
        storage.deleteProfile("two")
        assertEquals(servers.first(), alerts.problems().single().name)
    }

    private var time = 0L
    private fun at(hour: Int, minute: Int = 0, day: Int = 10) {
        time = java.util.GregorianCalendar(2026, 0, day, hour, minute).timeInMillis
    }

    @Test fun quietHoursHoldNotificationsBackAndSumUpOnce() {
        alerts = ServerAlerts(context) { time }
        assertFalse("off by default", alerts.quietHours.on)
        alerts.quietHours = ServerAlerts.QuietHours(true, 22, 7)
        at(21, 59)
        val before = alerts.connectionLost("early") { "Early" }!!
        assertFalse(alerts.silenced(before))
        at(23)
        val web = alerts.connectionLost("web") { "Web" }!!
        val db = alerts.connectionLost("db") { "DB" }!!
        assertTrue(alerts.silenced(web) && alerts.silenced(db))
        assertEquals("still recorded", 3, alerts.history().size)
        at(3, day = 11)
        assertTrue(alerts.silenced(alerts.connectionRestored("db") { "DB" }!!))
        assertTrue("still quiet", alerts.takeHeld().isEmpty())
        at(7, day = 11)
        assertEquals("only what is new and not recovered", listOf("Web"), alerts.takeHeld().map { it.name })
        assertTrue("once", alerts.takeHeld().isEmpty())
        assertFalse(alerts.silenced(web))
    }

    @Test fun aMutedServerCoversItsServicesAndExpires() {
        alerts = ServerAlerts(context) { time }
        at(12)
        alerts.mute("web", 1)
        fun service(owner: String) = List(2) { alerts.check("$owner|x.service", AlertKind.SERVICE, true, null, 2, owner = owner) { owner } }.last()!!
        val muted = service("web")
        assertTrue(alerts.silenced(muted))
        assertEquals("the owner is kept", muted, alerts.problems().single())
        assertFalse(alerts.silenced(service("db")))
        at(13, 1)
        assertNull(alerts.mutedUntil("web"))
        assertFalse(alerts.silenced(muted))
        alerts.mute("web", null)
        at(12, day = 25)
        assertTrue(alerts.silenced(muted))
        alerts.unmute("web")
        assertFalse(alerts.silenced(muted))
    }

    @Test @Config(sdk = [28]) fun silencedEventsMakeNoNotificationButARecoveryClearsTheOldOne() {
        val now = System.currentTimeMillis()
        val shown = org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
        fun event(raised: Boolean) = AlertEvent(now, ServerAlerts.id("web"), "Web", AlertKind.CPU, raised, 95)
        postAlert(context, event(true))
        assertEquals(1, shown.size())
        alerts = ServerAlerts(context).apply { mute("web", null) }
        postAlert(context, event(false))
        assertEquals(0, shown.size())
        postAlert(context, event(true))
        assertEquals(0, shown.size())
        alerts.unmute("web")
    }
}
