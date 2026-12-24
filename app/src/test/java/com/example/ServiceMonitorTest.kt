package com.example

import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import com.example.data.monitor.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ServiceMonitorTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = 1_800_000_000_000L
    private lateinit var store: MonitorStore
    private lateinit var alerts: ServerAlerts

    @Before fun fresh() {
        context.getSharedPreferences("server_alerts", 0).edit().clear().commit()
        context.getSharedPreferences("service_monitor", 0).edit().clear().commit()
        store = MonitorStore(context)
        alerts = ServerAlerts(context) { now }.apply { enabled = true }
    }

    @Test fun addressesThatCouldHoldSecretsAreRefused() {
        assertEquals("https://a.example/health", normalizeMonitorUrl(" https://a.example/health "))
        listOf("https://u:p@a.example", "https://a.example/?key=1", "https://a.example/#t", "ftp://a.example", "a.example")
            .forEach { assertNull(it, normalizeMonitorUrl(it)) }
        repeat(MonitorStore.MAX_URLS) { assertTrue(store.addUrl("https://a.example/$it")) }
        assertFalse(store.addUrl("https://a.example/more"))
    }

    @Test fun aRealResponseGivesStatusAndTimeWithoutFollowingRedirects() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/next"))
            val failed = checkUrl(server.url("/").toString())
            assertEquals(503, failed.code)
            assertFalse(failed.ok)
            assertNotNull(failed.millis)
            assertNull(failed.certExpiresAt)
            assertEquals(302, checkUrl(server.url("/").toString()).code)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun failuresAndExpiringCertificatesAlertOnce() = runBlocking {
        store.addUrl("https://a.example/health")
        var result = UrlResult(now, 500, 20, now + 3 * DAY_MILLIS, null)
        val checker = ServiceChecker(context, alerts, store, { now }) { result }
        assertEquals(listOf(AlertKind.SSL), checker.urls().map { it.kind })
        assertEquals(listOf(AlertKind.HTTP), checker.urls().map { it.kind })
        assertTrue(checker.urls().isEmpty())
        result = UrlResult(now, 200, 15, now + 90 * DAY_MILLIS, null)
        assertEquals(listOf(false), checker.urls().map { it.raised })
        assertEquals(listOf(AlertKind.HTTP), checker.urls().map { it.kind })
        assertEquals(200, store.urlResult("https://a.example/health")!!.code)
    }

    @Test fun backupStatusIsNeverAssumedGood() {
        fun state(status: String, ageHours: Int) = parseBackupStatus(
            """{"status":"$status","finished_at":${now / 1000 - ageHours * 3600}}""", 26, now).state
        assertEquals(BackupState.OK, state("success", 1))
        assertEquals(BackupState.STALE, state("success", 27))
        assertEquals(BackupState.STALE, state("running", 27))
        assertEquals(BackupState.RUNNING, state("running", 1))
        assertEquals(BackupState.FAILED, state("failed", 1))
        assertEquals(BackupState.UNREADABLE, state("done", 1))
        assertEquals(BackupState.UNREADABLE, parseBackupStatus("", 26, now).state)
        assertEquals(BackupState.UNREADABLE, parseBackupStatus("""{"status":"success"}""", 26, now).state)
    }

    @Test fun backupAlertsAndPathsAreChecked() {
        val checker = ServiceChecker(context, alerts, store, { now })
        fun see(state: BackupState) = checker.record("a", BackupResult(now, state, now)) { "Web" }
        assertNull(see(BackupState.UNREADABLE))
        assertTrue(see(BackupState.UNREADABLE)!!.raised)
        assertNull(see(BackupState.FAILED))
        assertNull(see(BackupState.RUNNING))
        assertFalse(see(BackupState.OK)!!.raised)
        assertTrue(see(BackupState.STALE)!!.raised)

        assertNull(store.backupTarget("p"))
        listOf("relative", "/tmp/a b", "/tmp/a';id;'", "/tmp/../x").forEach { assertFalse(it, store.setBackupTarget("p", it, 26)) }
        assertTrue(store.setBackupTarget("p", "/var/lib/genzxid-backup/status.json", 50))
        assertEquals("head -c 4096 -- '/var/lib/genzxid-backup/status.json'", backupStatusCommand(store.backupTarget("p")!!.path))
        store.removeProfile("p")
        assertNull(store.backupTarget("p"))
    }
}
