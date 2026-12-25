package com.example.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.alerts.ServerAlerts
import com.example.data.guard.*
import com.example.data.monitor.AuditLevel
import com.example.ui.i18n.tr
import com.example.ui.theme.glassBorder
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun time(value: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(value))

@Composable
internal fun GuardCard(tag: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
        border = glassBorder()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun GuardTitle(text: String, color: Color = MaterialTheme.colorScheme.onSurface) =
    Text(text, fontWeight = FontWeight.SemiBold, color = color)

@Composable
internal fun GuardNote(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
internal fun GuardPanel() = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val context = LocalContext.current
    val store = remember(context) { GuardStore(context) }
    val alerts = remember(context) { ServerAlerts(context) }
    var limit by remember { mutableIntStateOf(store.limit) }
    var admins by remember { mutableStateOf(store.adminAddresses) }
    var entry by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf(false) }
    GuardNote(tr("Hanya membaca, lewat sesi SSH yang sedang terbuka. Aplikasi tidak memblokir alamat apa pun dan tidak mengubah server.",
        "Reads only, over the SSH session that is open. The app blocks no address and changes nothing on the server."))

    ConnectedServer { server, session ->
        val scope = rememberCoroutineScope()
        var running by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var watched by remember { mutableStateOf(store.watched(server)) }
        GuardCard("guard_watch") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    GuardTitle(tr("Awasi server ini", "Guard this server"))
                    GuardNote(tr("Diperiksa sekitar tiap 5 menit selama tersambung. Notifikasi butuh Peringatan server aktif.",
                        "Checked about every 5 minutes while connected. Notifications need Server alerts on."))
                }
                Switch(watched, { store.setWatched(server, it, alerts); watched = it }, Modifier.testTag("guard_watch_switch"))
            }
            if (watched && !alerts.enabled) GuardNote(tr("Peringatan server mati, jadi tidak ada notifikasi.", "Server alerts are off, so nothing is notified."),
                MaterialTheme.colorScheme.error)
            Button({
                running = true
                failed = false
                scope.launch {
                    try {
                        GuardResults.byServer[server] = session.securityGuard()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        failed = true
                    } finally { running = false }
                }
            }, enabled = !running, modifier = Modifier.fillMaxWidth().testTag("guard_check")) {
                Text(if (running) tr("Memeriksa…", "Checking…") else tr("Periksa sekarang", "Check now"))
            }
            if (failed) GuardNote(tr("Pemeriksaan tidak selesai. Hasil lama, jika ada, tetap tampil dengan waktunya.",
                "The check did not finish. An earlier result, if any, is still shown with its time."), MaterialTheme.colorScheme.error)
        }
        GuardResults.byServer[server]?.let { GuardReportView(it, limit, admins) }
    }

    GuardCard("guard_settings") {
        GuardTitle(tr("Ambang login gagal", "Failed login limit"))
        GuardNote(tr("Dari satu alamat dalam $GUARD_WINDOW_MINUTES menit.", "From one address within $GUARD_WINDOW_MINUTES minutes."))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in listOf(3, 5, 10, 20)) FilterChip(choice == limit, { store.limit = choice; limit = choice }, { Text("$choice") },
                Modifier.testTag("guard_limit_$choice"))
        }
        GuardTitle(tr("Alamat administrator", "Administrator addresses"))
        GuardNote(tr("Tidak memicu peringatan di aplikasi ini. Ini tidak mengubah Fail2Ban di server.",
            "They raise no alert in this app. This does not change Fail2Ban on the server."))
        for (address in admins) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(address, Modifier.weight(1f))
            TextButton({ store.adminAddresses = admins - address; admins = store.adminAddresses }) { Text(tr("Hapus", "Remove")) }
        }
        OutlinedTextField(entry, { entry = it.trim().take(45); refused = false }, Modifier.fillMaxWidth().testTag("guard_admin_input"),
            singleLine = true, isError = refused, label = { Text(tr("IP atau rentang, mis. 203.0.113.7", "IP or range, e.g. 203.0.113.7")) })
        if (refused) GuardNote(tr("Bukan alamat IP yang valid.", "Not a valid IP address."), MaterialTheme.colorScheme.error)
        TextButton({
            if (isAddressEntry(entry)) { store.adminAddresses = (admins + entry).distinct(); admins = store.adminAddresses; entry = "" }
            else refused = true
        }, Modifier.testTag("guard_admin_add")) { Text(tr("Tambah alamat", "Add address")) }
    }
    GuardNote(tr("Peringatan Telegram saat aplikasi ditutup memakai layanan di VPS, dan pemblokiran memakai Fail2Ban. Baca docs/security-guard.md, termasuk prosedur pemulihan, sebelum memasangnya.",
        "Telegram alerts while the app is closed use a service on the VPS, and blocking uses Fail2Ban. Read docs/security-guard.md, including recovery, before installing them."))
}

@Composable
internal fun GuardReportView(report: GuardReport, limit: Int, admins: List<String>) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val colors = MaterialTheme.colorScheme
    GuardNote(tr("Diperiksa ${time(report.time)} (jam server). Disimpan di memori saja.", "Checked ${time(report.time)} (server clock). Kept in memory only."))

    GuardCard("guard_logins") {
        val attackers = report.attackers(limit, 0, admins)
        val failures = report.events.count { it.kind == LoginKind.FAILED }
        val successes = report.events.count { it.kind == LoginKind.ACCEPTED }
        GuardTitle(tr("Login SSH · 24 jam", "SSH logins · 24 hours"), if (attackers.any { !it.exempt }) colors.error else colors.onSurface)
        GuardNote(tr("Sumber: journald, proses sshd", "Source: journald, sshd process"))
        if (!report.logReadable) GuardNote(tr("Tidak diketahui: log sshd tidak bisa dibaca dengan akun ini (perlu root atau grup systemd-journal).",
            "Unknown: the sshd log cannot be read with this account (needs root or the systemd-journal group)."), colors.error)
        else {
            Text(tr("$failures gagal · $successes berhasil", "$failures failed · $successes accepted"))
            if (report.truncated) GuardNote(tr("Hanya 2000 entri terbaru yang dibaca; jumlah sebenarnya lebih banyak.",
                "Only the newest 2000 entries were read; there are more."), colors.error)
            for (attacker in attackers.take(10)) Column {
                Text("${attacker.address} · " + tr("${attacker.attempts} percobaan", "${attacker.attempts} attempts"),
                    color = if (attacker.exempt) colors.onSurfaceVariant else colors.error)
                GuardNote(listOfNotNull(tr("Terakhir ${time(attacker.last)}", "Last ${time(attacker.last)}"),
                    tr("alamat administrator", "administrator address").takeIf { attacker.exempt },
                    tr("KEMUDIAN BERHASIL LOGIN", "THEN SIGNED IN").takeIf { attacker.succeeded }).joinToString(" · "))
            }
            if (attackers.isEmpty()) GuardNote(tr("Tidak ada alamat dengan $limit percobaan gagal atau lebih.", "No address with $limit or more failed attempts."))
        }
    }
    if (report.logReadable) GuardCard("guard_history") {
        GuardTitle(tr("Riwayat login", "Login history"))
        val rows = report.events.filter { it.kind != LoginKind.INVALID_USER }.take(30)
        if (rows.isEmpty()) GuardNote(tr("Tidak ada catatan dalam 24 jam.", "No entries in 24 hours."))
        for (event in rows) Column {
            val ok = event.kind == LoginKind.ACCEPTED
            Text((if (ok) tr("Berhasil", "Accepted") else tr("Gagal", "Failed")) + " · ${event.user} · ${event.address}",
                color = if (ok) colors.primary else colors.error, style = MaterialTheme.typography.bodyMedium)
            GuardNote("${time(event.time)} · ${event.method}")
        }
    }
    GuardCard("guard_fail2ban") {
        val f2b = report.fail2ban
        val active = f2b.state == "active"
        GuardTitle("Fail2Ban", if (f2b.installed && !active) colors.error else colors.onSurface)
        GuardNote(tr("Sumber: systemctl dan fail2ban-client (jail sshd)", "Source: systemctl and fail2ban-client (sshd jail)"))
        Text(when {
            !f2b.installed -> tr("Tidak terpasang", "Not installed")
            active -> tr("Aktif", "Active")
            f2b.state == null -> tr("Status tidak diketahui", "State unknown")
            else -> tr("Tidak aktif (${f2b.state})", "Not active (${f2b.state})")
        })
        if (f2b.currentlyBanned != null) {
            Text(tr("Diblokir sekarang: ${f2b.currentlyBanned} · total ${f2b.totalBanned ?: "?"}", "Banned now: ${f2b.currentlyBanned} · total ${f2b.totalBanned ?: "?"}"))
            if (f2b.banned.isNotEmpty()) GuardNote(f2b.banned.take(20).joinToString(", "))
        } else if (f2b.installed) GuardNote(tr("Rincian jail tidak bisa dibaca (perlu root).", "Jail details are not readable (needs root)."))
        if (report.client.isNotEmpty()) {
            GuardNote(tr("Alamat Anda saat ini menurut server: ${report.client}", "Your address as the server sees it: ${report.client}"))
            f2b.ignored?.let { ignored ->
                if (!isExempt(report.client, ignored)) GuardNote(tr("Alamat ini TIDAK ada di ignoreip Fail2Ban, jadi bisa ikut terblokir.",
                    "This address is NOT in Fail2Ban's ignoreip, so it can get banned."), colors.error)
                else GuardNote(tr("Alamat ini dikecualikan oleh Fail2Ban.", "Fail2Ban ignores this address."), colors.primary)
            }
        }
    }
    GuardCard("guard_firewall") {
        val bad = report.firewall.level == AuditLevel.WARNING
        GuardTitle("Firewall", if (bad) colors.error else colors.onSurface)
        GuardNote(tr("Sumber: ufw, firewalld, dan aturan paket (rinci hanya sebagai root)", "Source: ufw, firewalld and packet rules (details only as root)"))
        Text(tr(report.firewall.id, report.firewall.en))
    }
}
