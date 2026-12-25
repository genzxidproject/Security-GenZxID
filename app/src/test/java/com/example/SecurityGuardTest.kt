package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.alerts.*
import com.example.data.guard.*
import com.example.data.monitor.AuditLevel
import com.example.ui.settings.GuardReportView
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import java.io.IOException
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
class SecurityGuardTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    // The same journal lines the VPS service is tested with.
    private val journal = File("../scripts/testdata/sshd-journal.txt").readLines().joinToString("\n") { "log $it" }

    private fun reply(extra: String = "", log: String = "journal yes\n$journal") =
        "now $NOW\nuid 0\nclient 203.0.113.7\n$extra\n$log\nguard done\n"

    private val protectedServer = """
        ufw yes
        unit firewalld inactive
        f2b installed active
        f2b-status Status for the jail: sshd
        f2b-status |  |- Currently banned:	1
        f2b-status    |- Total banned:	4
        f2b-status    `- Banned IP list:	198.51.100.9
        f2b-ignore These IP addresses/networks are ignored:
        f2b-ignore |- 127.0.0.0/8
        f2b-ignore `- 203.0.113.0/24
    """.trimIndent()

    @Test fun readsTheLogWithoutLettingAUserNameForgeAnAddress() {
        val report = parseGuard(reply(protectedServer))
        assertEquals(9, report.events.size)
        assertEquals(setOf("203.0.113.7", "198.51.100.9"), report.events.filter { it.kind == LoginKind.ACCEPTED }.map { it.address }.toSet())
        val attacker = report.attackers(5, GUARD_WINDOW_MINUTES, emptyList()).single()
        assertEquals("198.51.100.9" to 5, attacker.address to attacker.attempts)
        assertTrue(attacker.succeeded)
        assertTrue(report.attackers(5, 10, listOf("198.51.100.0/24")).single().exempt)
        assertEquals(4, report.fail2ban.totalBanned)
        assertEquals(listOf("198.51.100.9"), report.fail2ban.banned)
        assertEquals(listOf("127.0.0.0/8", "203.0.113.0/24"), report.fail2ban.ignored)
        assertEquals(AuditLevel.OK, report.firewall.level)
    }

    @Test fun missingFactsStayUnknownAndCutRepliesAreRefused() {
        val report = parseGuard(reply("f2b missing", log = ""))
        assertFalse(report.logReadable)
        assertFalse(report.fail2ban.installed)
        assertNull(report.fail2ban.ignored)
        assertEquals(AuditLevel.UNKNOWN, report.firewall.level)
        for (cut in listOf("", "now $NOW\njournal yes", "guard done")) assertThrows(IOException::class.java) { parseGuard(cut) }
    }

    @Test fun administratorEntriesAreValidated() {
        for (good in listOf("203.0.113.7", "10.0.0.0/8", "2001:db8::1")) assertTrue(good, isAddressEntry(good))
        for (bad in listOf("", "0.0.0.0/0", "1.2.3", "300.1.1.1", "host.example", "1.2.3.4; reboot", "1.2.3.4/33")) assertFalse(bad, isAddressEntry(bad))
        assertTrue(isExempt("10.9.8.7", listOf("10.0.0.0/8")))
        assertFalse(isExempt("11.0.0.1", listOf("10.0.0.0/8")))
    }

    @Test fun commandOnlyReads() {
        assertFalse(Regex("""\b(sudo|rm|mv|tee|banip|unbanip|reload|set sshd|add rule|flush|systemctl (start|stop|restart|enable|disable))\b|ufw (enable|allow|deny)|iptables -[AIDF]""")
            .containsMatchIn(GUARD_COMMAND))
        assertTrue(Regex(""">\s*(\S+)""").findAll(GUARD_COMMAND).all { it.groupValues[1].startsWith("/dev/null") || it.groupValues[1].startsWith("&") })
    }

    @Test fun oneAlertPerProblemAndUnknownChangesNothing() {
        val alerts = ServerAlerts(context).apply { enabled = true }
        val store = GuardStore(context).apply { adminAddresses = emptyList() }
        fun check(text: String) = guardAlerts(parseGuard(text), SERVER, store, alerts) { "vps" }.map { it.kind to it.raised }
        try {
            assertEquals(listOf(AlertKind.LOGIN_FAILURES to true, AlertKind.LOGIN_BREACH to true), check(reply(protectedServer)))
            assertEquals(emptyList<Any>(), check(reply(protectedServer)))
            assertEquals(emptyList<Any>(), check(reply(log = "")))
            assertEquals(2, alerts.problems().size)
            val down = reply("ufw no\nunit firewalld inactive\nrules 0 0\nf2b installed inactive", log = "journal yes")
            assertEquals(listOf(AlertKind.LOGIN_FAILURES to false, AlertKind.LOGIN_BREACH to false), check(down))
            assertEquals(listOf(AlertKind.FAIL2BAN to true, AlertKind.FIREWALL to true), check(down))
            assertEquals(emptyList<Any>(), check(down))
            store.setWatched(SERVER, false, alerts)
            assertTrue(alerts.problems().isEmpty())
        } finally { alerts.enabled = false }
    }

    @Test fun exemptAdministratorRaisesNoAlert() {
        val alerts = ServerAlerts(context).apply { enabled = true }
        val store = GuardStore(context).apply { adminAddresses = listOf("198.51.100.9") }
        try {
            assertTrue(guardAlerts(parseGuard(reply()), SERVER, store, alerts) { "vps" }.isEmpty())
        } finally {
            store.adminAddresses = emptyList()
            alerts.enabled = false
        }
    }

    @Test fun reportShowsSourceTimeAndTheOutcome() {
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                GuardReportView(parseGuard(reply(protectedServer)), 5, emptyList())
            }
        } }
        compose.onNodeWithText("Sumber: journald, proses sshd").assertExists()
        compose.onNodeWithText("Diperiksa", substring = true).assertExists()
        compose.onNodeWithText("KEMUDIAN BERHASIL LOGIN", substring = true).assertExists()
        compose.onNodeWithTag("guard_fail2ban").performScrollTo()
        compose.onNodeWithText("Alamat ini dikecualikan oleh Fail2Ban.").assertExists()
        compose.onNodeWithTag("guard_firewall").performScrollTo().assertIsDisplayed()
    }
}
