package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.alerts.*
import com.example.data.web.*
import com.example.ui.settings.WebReportView
import com.example.ui.theme.MyApplicationTheme
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val NOW = 1735000000L
private const val SERVER = "me@host:22"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebMonitorTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun hit(status: Int, secondsAgo: Long = 60) =
        "hit $status " + SimpleDateFormat("dd/MMM/yyyy:HH:mm:ss Z", Locale.US).format(Date((NOW - secondsAgo) * 1000))

    private fun reply(nginx: String = "active", log: List<String> = listOf(hit(200), hit(502), hit(500), hit(503, 3600)),
                      docker: String = "docker yes\ncontainer web|running|Up 2 hours (healthy)\ncontainer db|exited|Exited (1) 2 minutes ago") =
        "now $NOW\nnginx $nginx\naccess ${log.size}\n${log.joinToString("\n")}\n$docker\nweb done\n"

    @Test fun countsRecentServerErrorsAndSortsBrokenContainersFirst() {
        val report = parseWeb(reply())
        assertEquals(false, report.nginx.down)
        assertEquals(3 to 2, report.nginx.requests to report.nginx.errors)
        assertEquals(listOf("db" to true, "web" to false), report.containers.map { it.name to it.down })
    }

    @Test fun whatWasNotReadStaysUnknown() {
        val bare = parseWeb("now $NOW\nnginx missing\ndocker denied\nweb done")
        assertFalse(bare.nginx.installed)
        assertFalse(bare.nginx.logReadable)
        assertEquals(DockerAccess.DENIED, bare.docker)
        assertFalse(parseWeb("now $NOW\nnginx active\naccess 3\ndocker missing\nweb done").nginx.formatKnown)
        assertNull(parseWeb("now $NOW\nnginx \ndocker missing\nweb done").nginx.down)
        for (cut in listOf("", "now $NOW\ndocker yes", "now $NOW\nweb done")) assertThrows(IOException::class.java) { parseWeb(cut) }
    }

    @Test fun commandOnlyReads() {
        assertFalse(Regex("""\b(sudo|rm|mv|tee|docker (run|start|stop|restart|rm|exec|kill)|nginx -s|systemctl (start|stop|restart|reload|enable|disable))\b""")
            .containsMatchIn(WEB_COMMAND))
        assertTrue(Regex(""">\s*(\S+)""").findAll(WEB_COMMAND).all { it.groupValues[1].startsWith("/dev/null") })
    }

    @Test fun onlyWatchedThingsAlertAndOnlyOnce() {
        val alerts = ServerAlerts(context).apply { enabled = true }
        val store = WebWatchStore(context)
        fun check(text: String) = webAlerts(parseWeb(text), SERVER, store, alerts) { "vps" }.map { it.kind to it.raised }
        try {
            store.errorLimit = 2
            repeat(3) { assertEquals(emptyList<Any>(), check(reply(nginx = "failed"))) }
            store.setNginx(SERVER, true, alerts)
            assertTrue(store.watch(SERVER, "db"))
            assertFalse(store.watch(SERVER, "x; reboot"))
            val raised = (1..4).flatMap { check(reply(nginx = "failed")) }
            assertEquals(listOf(AlertKind.NGINX_ERRORS, AlertKind.NGINX_DOWN, AlertKind.CONTAINER), raised.map { it.first })
            // Unreadable answers neither repeat nor end a problem.
            repeat(3) { assertEquals(emptyList<Any>(), check("now $NOW\nnginx \ndocker denied\nweb done")) }
            assertEquals(3, alerts.problems().size)
            val fine = reply(log = listOf(hit(200)), docker = "docker yes\ncontainer db|running|Up 1 second")
            assertEquals(3, (1..3).flatMap { check(fine) }.count { !it.second })
            // A watched container that disappeared is down.
            val gone = reply(log = listOf(hit(200)), docker = "docker yes")
            assertEquals(listOf(AlertKind.CONTAINER to true), (1..2).flatMap { check(gone) })
            store.clear(SERVER, alerts)
            assertTrue(alerts.problems().isEmpty())
            assertFalse(store.watchesAnything(SERVER))
        } finally {
            store.errorLimit = 10
            alerts.enabled = false
        }
    }

    @Test fun reportShowsSourcesAndLetsAContainerBeWatched() {
        val asked = mutableListOf<Pair<String, Boolean>>()
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                WebReportView(parseWeb(reply()), 10, listOf("old")) { name, on -> asked += name to on }
            }
        } }
        compose.onNodeWithText("Sumber: systemctl dan /var/log/nginx/access.log").assertExists()
        compose.onNodeWithText("2 galat 5xx", substring = true).assertExists()
        compose.onNodeWithText("Tidak ditemukan").assertExists()
        compose.onNodeWithTag("web_watch_db").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("db" to true), asked) }
    }
}
