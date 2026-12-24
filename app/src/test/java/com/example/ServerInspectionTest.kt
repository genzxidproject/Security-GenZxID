package com.example

import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import com.example.data.monitor.*
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ServerInspectionTest {
    private fun levels(output: String) = parseAudit(output).associate { it.check to it.level }

    @Test fun auditWarnsAboutWhatItRead() {
        val findings = parseAudit("""
            uid 0
            sshd permitrootlogin yes
            sshd passwordauthentication yes
            ufw no
            unit firewalld inactive
            unit fail2ban inactive
            unit crowdsec inactive
            unit sshguard inactive
            rules 0 0
            updates 12 3
            lists 1
            auto 1 enabled
            reboot yes
            root root
            root toor
            ports yes
            listen 0.0.0.0:22
            listen [::]:6379
            listen 127.0.0.1:5432
            listen 127.0.0.53%lo:53
            listen 10.0.0.4:3306
            audit done
        """)
        val level = findings.associate { it.check to it.level }
        assertEquals(AuditCheck.entries.toSet(), level.keys)
        assertEquals(AuditCheck.entries.toSet() - AuditCheck.AUTO_UPDATES, level.filterValues { it == AuditLevel.WARNING }.keys)
        val ports = findings.single { it.check == AuditCheck.PORTS }.id
        assertTrue(ports, "6379 (Redis)" in ports)
        assertFalse("loopback and private addresses are not exposed: $ports", "5432" in ports || "3306" in ports)
        assertTrue("3 pembaruan keamanan" in findings.single { it.check == AuditCheck.UPDATES }.id)
    }

    @Test fun auditNeverTurnsMissingFactsIntoGoodOnes() {
        val restricted = levels("uid 1000\nufw no\nunit firewalld\nunit fail2ban\nunit crowdsec\nunit sshguard\naudit done")
        assertEquals(setOf(AuditLevel.UNKNOWN), restricted.values.toSet())
        for (cut in listOf("", "uid 0\nupdates 0 0", "sh: syntax error")) {
            assertThrows(IOException::class.java) { parseAudit(cut) }
        }
        // Old package lists cannot prove that nothing is pending.
        assertEquals(AuditLevel.UNKNOWN, levels("updates 0 0\nlists 51\naudit done")[AuditCheck.UPDATES])
        assertEquals(AuditLevel.OK, levels("updates 0 0\nlists 0\naudit done")[AuditCheck.UPDATES])
        // Keyboard-interactive through PAM is a password login too.
        assertEquals(AuditLevel.WARNING, levels("sshd passwordauthentication no\nsshd kbdinteractiveauthentication yes\nsshd usepam yes\naudit done")[AuditCheck.PASSWORD_LOGIN])
        assertEquals(AuditLevel.OK, levels("sshd passwordauthentication no\nsshd kbdinteractiveauthentication no\nsshd usepam yes\naudit done")[AuditCheck.PASSWORD_LOGIN])
        // Some drop rules are not a closed firewall.
        assertEquals(AuditLevel.INFO, levels("rules 0 1\naudit done")[AuditCheck.FIREWALL])
        assertEquals(AuditLevel.OK, levels("rules 1 1\naudit done")[AuditCheck.FIREWALL])
        // Loopback only.
        assertEquals(AuditLevel.OK, levels("ports yes\nlisten [::1]:631\nlisten [::ffff:127.0.0.1]:9000\naudit done")[AuditCheck.PORTS])
    }

    @Test fun auditCommandHasNoCommandThatChangesTheServer() {
        assertFalse(Regex("""\b(sudo|rm|mv|tee|install|upgrade -y|apt-get update|systemctl (start|stop|restart|enable|disable))\b""").containsMatchIn(AUDIT_COMMAND))
        assertTrue("apt-get -s " in AUDIT_COMMAND)
        // Output goes nowhere but the app.
        assertTrue(Regex(""">\s*(\S+)""").findAll(AUDIT_COMMAND).all { it.groupValues[1].startsWith("/dev/null") })
    }

    @Test fun servicesAreParsedWithFailedOnesFirst() {
        val units = parseServices("""
            ssh.service loaded active running OpenBSD Secure Shell server
            ● backup.service loaded failed failed Nightly backup
            old.service not-found inactive dead old.service
            dev-sda.device loaded active plugged Disk
            garbage
        """)
        assertEquals(listOf("backup.service", "ssh.service", "old.service"), units.map { it.name })
        assertEquals("OpenBSD Secure Shell server", units[1].description)
        assertEquals(listOf(true, false, true, null, true), listOf(serviceDown("failed", "failed"), serviceDown("active", "running"),
            serviceDown("inactive", "dead"), serviceDown("activating", "start"), serviceDown("activating", "auto-restart")))
    }

    @Test fun onlyPlainUnitNamesReachTheShell() {
        for (bad in listOf("a.service; reboot", "a'b.service", "-x.service", "\$(id).service", "a b.service", "nginx", "a\\x2db.service")) {
            assertFalse(bad, isPlainUnit(bad))
            assertThrows(IllegalArgumentException::class.java) { serviceStatesCommand(listOf(bad)) }
            assertThrows(IllegalArgumentException::class.java) { serviceDetailCommand(bad) }
            assertThrows(IllegalArgumentException::class.java) { serviceLogsCommand(bad) }
        }
        assertTrue(serviceStatesCommand(listOf("nginx.service", "getty@tty1.service")).endsWith("-- 'nginx.service' 'getty@tty1.service'"))
    }

    @Test fun statesFollowTheRequestedOrderAndOddRepliesAreRefused() {
        val names = listOf("mysql.service", "web.service")
        val reply = "ActiveState=active\nSubState=running\n\nActiveState=failed\nSubState=failed\n"
        assertEquals(mapOf("mysql.service" to false, "web.service" to true), parseServiceStates(names, reply))
        assertThrows(IOException::class.java) { parseServiceStates(names, "ActiveState=active\nSubState=running\n") }
        assertThrows(IOException::class.java) { parseServiceStates(names, "") }
        val detail = parseServiceDetail("Result=exit-code\nNRestarts=4\nExecMainStatus=1\nActiveState=failed\nSubState=failed\nUnitFileState=enabled\nActiveEnterTimestamp=\n")
        assertEquals(ServiceDetail("failed (failed)", "enabled", "", "exit-code", 1, 4), detail)
    }

    @Test fun watchListIsBoundedAndForgetsItsProblems() {
        val context = RuntimeEnvironment.getApplication()
        val store = ServiceWatchStore(context)
        val alerts = ServerAlerts(context).apply { enabled = true }
        repeat(ServiceWatchStore.MAX_UNITS) { assertTrue(store.add("me@host:22", "unit$it.service")) }
        assertFalse(store.add("me@host:22", "extra.service"))
        assertTrue("already there", store.add("me@host:22", "unit0.service"))
        assertEquals(emptyList<String>(), store.units("me@other:22"))
        val target = ServiceWatchStore.target("me@host:22", "unit0.service")
        repeat(ServerAlerts.REPEATS) { alerts.check(target, AlertKind.SERVICE, true, null, ServerAlerts.REPEATS) { "host · unit0" } }
        assertEquals(1, alerts.problems().size)
        store.remove("me@host:22", "unit0.service", alerts)
        assertEquals(0, alerts.problems().size)
        assertEquals(ServiceWatchStore.MAX_UNITS - 1, store.units("me@host:22").size)
        store.clear("me@host:22", alerts)
        assertEquals(emptyList<String>(), store.units("me@host:22"))
        alerts.enabled = false
    }
}
