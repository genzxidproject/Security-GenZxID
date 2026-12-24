package com.example.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import com.example.data.alerts.postAlert
import com.example.data.fleet.serverId
import com.example.data.monitor.*
import com.example.data.security.ConnectionProfile
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshSessionHost
import com.example.ui.components.*
import com.example.ui.i18n.tr
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun time(value: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(value))

@Composable
internal fun MonitoringPanel(active: Boolean) {
    val context = LocalContext.current
    val store = remember(context) { MonitorStore(context) }
    val alerts = remember(context) { ServerAlerts(context) }
    val profiles = remember(context) { EncryptedStorage(context).loadProfiles() }
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var checking by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf(false) }
    var warnDays by remember { mutableIntStateOf(store.certWarnDays) }
    val urls = remember(revision) { store.urls() }
    // Results also arrive from the background loop.
    LaunchedEffect(active) {
        while (active) {
            delay(5_000)
            revision++
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Button({
            checking = true
            scope.launch {
                try {
                    val checker = ServiceChecker(context, alerts, store)
                    (checker.urls() + checker.backups(SshSessionHost.manager(context), profiles)).forEach { postAlert(context, it) }
                } finally {
                    checking = false
                    revision++
                }
            }
        }, enabled = !checking, modifier = Modifier.fillMaxWidth().testTag("monitor_check_now")) {
            Text(if (checking) tr("Memeriksa…", "Checking…") else tr("Periksa sekarang", "Check now"))
        }
        if (!alerts.enabled) Text(tr("Pemeriksaan otomatis dan notifikasi mati. Nyalakan di Peringatan server.",
            "Automatic checks and notifications are off. Turn on Server alerts."),
            style = MaterialTheme.typography.bodySmall, color = colors.error)

        SettingsGroup("URL · HTTP · SSL") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (urls.isEmpty()) Text(tr("Belum dikonfigurasi.", "Not configured."), color = colors.onSurfaceVariant,
                    modifier = Modifier.testTag("monitor_no_urls"))
                for (url in urls) key(url) {
                    val result = remember(revision) { store.urlResult(url) }
                    Column {
                        Text(url, fontWeight = FontWeight.SemiBold)
                        UrlStatus(result, warnDays)
                        TextButton({
                            store.removeUrl(url)
                            alerts.forget(url, AlertKind.HTTP, AlertKind.SSL)
                            revision++
                        }) { Text(tr("Hapus", "Remove"), color = colors.error) }
                    }
                }
                OutlinedTextField(input, { input = it.take(300); refused = false }, singleLine = true,
                    label = { Text("https://…") }, isError = refused,
                    modifier = Modifier.fillMaxWidth().testTag("monitor_url_input"))
                if (refused) Text(tr("Ditolak. Pakai alamat http/https tanpa kata sandi, tanpa ?parameter, maksimal 10.",
                    "Refused. Use an http/https address without password or ?query, at most 10."),
                    color = colors.error, style = MaterialTheme.typography.bodySmall)
                TextButton({
                    if (store.addUrl(input)) { input = ""; revision++ } else refused = true
                }, modifier = Modifier.testTag("monitor_url_add")) { Text(tr("Tambah URL", "Add URL")) }
                Text(tr("Peringatkan saat sertifikat tersisa", "Warn when a certificate has left"),
                    style = MaterialTheme.typography.bodyMedium)
                Choices(listOf(7, 14, 30), warnDays, "cert_days", { tr("$it hari", "$it days") }) {
                    store.certWarnDays = it
                    warnDays = it
                }
            }
        }

        SettingsGroup(tr("Status backup", "Backup status")) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (profiles.isEmpty()) Text(tr("Belum dikonfigurasi: simpan profil SSH dahulu.",
                    "Not configured: save an SSH profile first."), color = colors.onSurfaceVariant)
                for (profile in profiles) key(profile.id) { BackupRow(store, alerts, profile, revision) { revision++ } }
            }
        }
        Text(tr("URL diperiksa dari ponsel ini. Backup dibaca dari file status di server lewat sesi SSH yang terbuka. " +
                "Keduanya otomatis tiap 5 menit hanya selama proses aplikasi hidup. Panduan: docs/monitoring.md.",
            "URLs are checked from this phone. Backups are read from a status file on the server over an open SSH session. " +
                "Both run every 5 minutes only while the app process is alive. Guide: docs/monitoring.md."),
            modifier = Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun UrlStatus(result: UrlResult?, warnDays: Int) {
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    if (result == null) {
        Text(tr("Belum diperiksa", "Not checked yet"), style = small, color = colors.onSurfaceVariant)
        return
    }
    val status = result.code?.let { "HTTP $it · ${result.millis} ms" } ?: when (result.error) {
        UrlError.DNS -> tr("Gagal: nama host tidak ditemukan", "Failed: host not found")
        UrlError.TIMEOUT -> tr("Gagal: waktu habis", "Failed: timed out")
        UrlError.TLS -> tr("Gagal: TLS atau sertifikat tidak valid", "Failed: invalid TLS or certificate")
        else -> tr("Gagal: tidak bisa tersambung", "Failed: could not connect")
    }
    Text(status, style = small, color = if (result.ok) colors.primary else colors.error)
    result.certDaysLeft()?.let { days ->
        Text(tr("Sertifikat: $days hari lagi (${time(result.certExpiresAt!!)})",
            "Certificate: $days days left (${time(result.certExpiresAt!!)})"), style = small,
            color = if (days <= warnDays) colors.error else colors.onSurfaceVariant)
    }
    Text(tr("Diperiksa ${time(result.checkedAt)}", "Checked ${time(result.checkedAt)}"), style = small, color = colors.onSurfaceVariant)
}

@Composable
private fun BackupRow(store: MonitorStore, alerts: ServerAlerts, profile: ConnectionProfile, revision: Int, changed: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    val target = remember(revision) { store.backupTarget(profile.id) }
    val result = remember(revision) { store.backupResult(profile.id) }
    var path by remember { mutableStateOf(store.backupTarget(profile.id)?.path.orEmpty()) }
    var refused by remember { mutableStateOf(false) }
    val age = target?.maxAgeHours ?: MonitorStore.DEFAULT_MAX_AGE_HOURS
    fun save(hours: Int) {
        refused = !store.setBackupTarget(profile.id, path, hours)
        if (!refused) {
            if (path.isBlank() || path.trim() != target?.path) alerts.forget(profile.config.serverId, AlertKind.BACKUP)
            changed()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(profile.name, fontWeight = FontWeight.SemiBold)
        val status = when {
            target == null -> tr("Belum dikonfigurasi", "Not configured")
            result == null -> tr("Belum diperiksa. Sambungkan SSH server ini.", "Not checked yet. Connect SSH to this server.")
            else -> when (result.state) {
                BackupState.OK -> tr("Berhasil", "Succeeded")
                BackupState.RUNNING -> tr("Sedang berjalan", "Running")
                BackupState.FAILED -> tr("Gagal", "Failed")
                BackupState.STALE -> tr("Usang: melewati batas umur", "Stale: older than the limit")
                BackupState.UNREADABLE -> tr("File status tidak terbaca atau formatnya salah", "Status file unreadable or malformed")
            } + (result.finishedAt?.let { " · ${time(it)}" } ?: "") + tr("\nDiperiksa ", "\nChecked ") + time(result.checkedAt)
        }
        Text(status, style = small, modifier = Modifier.testTag("backup_status_${profile.id}"), color = when (result?.state) {
            BackupState.OK -> colors.primary
            BackupState.FAILED, BackupState.STALE, BackupState.UNREADABLE -> colors.error
            else -> colors.onSurfaceVariant
        })
        OutlinedTextField(path, { path = it.take(201); refused = false }, singleLine = true, isError = refused,
            label = { Text(tr("Path file status di server", "Status file path on the server")) },
            placeholder = { Text("/var/lib/genzxid-backup/status.json") },
            modifier = Modifier.fillMaxWidth().testTag("backup_path_${profile.id}"))
        if (refused) Text(tr("Ditolak. Pakai path absolut tanpa spasi atau tanda kutip.",
            "Refused. Use an absolute path without spaces or quotes."), color = colors.error, style = small)
        Choices(listOf(26, 50, 170), age, "backup_age", {
            when (it) { 26 -> tr("Harian", "Daily"); 50 -> tr("2 hari", "2 days"); else -> tr("Mingguan", "Weekly") }
        }) { save(it) }
        TextButton({ save(age) }, Modifier.testTag("backup_save_${profile.id}")) {
            Text(tr("Simpan path (kosong = mati)", "Save path (empty = off)"))
        }
    }
}

@Composable
private fun Choices(values: List<Int>, selected: Int, tag: String, label: @Composable (Int) -> String, onSelect: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (value in values) FilterChip(selected = value == selected, onClick = { onSelect(value) },
            label = { Text(label(value)) }, modifier = Modifier.testTag("${tag}_$value"))
    }
}
