package com.example.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.alerts.ServerAlerts
import com.example.data.web.*
import com.example.ui.i18n.tr
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun checkedAt(value: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(value))

@Composable
internal fun WebPanel() = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val context = LocalContext.current
    val store = remember(context) { WebWatchStore(context) }
    val alerts = remember(context) { ServerAlerts(context) }
    var limit by remember { mutableIntStateOf(store.errorLimit) }
    GuardNote(tr("Hanya membaca, lewat sesi SSH yang sedang terbuka. Tidak ada layanan atau container yang dijalankan atau dihentikan.",
        "Reads only, over the SSH session that is open. No service or container is started or stopped."))

    ConnectedServer { server, session ->
        val scope = rememberCoroutineScope()
        var running by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var nginx by remember { mutableStateOf(store.nginx(server)) }
        var containers by remember { mutableStateOf(store.containers(server)) }
        GuardCard("web_watch") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    GuardTitle(tr("Awasi Nginx", "Watch Nginx"))
                    GuardNote(tr("Diperiksa sekitar tiap 5 menit selama tersambung.", "Checked about every 5 minutes while connected."))
                }
                Switch(nginx, { store.setNginx(server, it, alerts); nginx = it }, Modifier.testTag("web_nginx_switch"))
            }
            if ((nginx || containers.isNotEmpty()) && !alerts.enabled) GuardNote(
                tr("Peringatan server mati, jadi tidak ada notifikasi.", "Server alerts are off, so nothing is notified."),
                MaterialTheme.colorScheme.error)
            Button({
                running = true
                failed = false
                scope.launch {
                    try {
                        WebResults.byServer[server] = session.webStatus()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        failed = true
                    } finally { running = false }
                }
            }, enabled = !running, modifier = Modifier.fillMaxWidth().testTag("web_check")) {
                Text(if (running) tr("Memeriksa…", "Checking…") else tr("Periksa sekarang", "Check now"))
            }
            if (failed) GuardNote(tr("Pemeriksaan tidak selesai. Hasil lama, jika ada, tetap tampil dengan waktunya.",
                "The check did not finish. An earlier result, if any, is still shown with its time."), MaterialTheme.colorScheme.error)
        }
        WebResults.byServer[server]?.let { report ->
            WebReportView(report, limit, containers) { name, watch ->
                if (watch) store.watch(server, name) else store.unwatch(server, name, alerts)
                containers = store.containers(server)
            }
        }
    }

    GuardCard("web_settings") {
        GuardTitle(tr("Ambang galat 5xx", "5xx error limit"))
        GuardNote(tr("Jumlah dalam $NGINX_WINDOW_MINUTES menit.", "Count within $NGINX_WINDOW_MINUTES minutes."))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in listOf(1, 10, 50, 200)) FilterChip(choice == limit, { store.errorLimit = choice; limit = choice }, { Text("$choice") },
                Modifier.testTag("web_limit_$choice"))
        }
    }
    GuardNote(tr("Peringatan Telegram saat aplikasi ditutup memakai layanan di VPS. Baca docs/security-guard.md, termasuk soal akses Docker.",
        "Telegram alerts while the app is closed use the VPS service. Read docs/security-guard.md, including about Docker access."))
}

@Composable
internal fun WebReportView(report: WebReport, limit: Int, watched: List<String>, onWatch: (String, Boolean) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val colors = MaterialTheme.colorScheme
        GuardNote(tr("Diperiksa ${checkedAt(report.time)} (jam server). Disimpan di memori saja.",
            "Checked ${checkedAt(report.time)} (server clock). Kept in memory only."))

        GuardCard("web_nginx") {
            val nginx = report.nginx
            val bad = nginx.installed && (nginx.down == true || nginx.errors >= limit)
            GuardTitle("Nginx", if (bad) colors.error else colors.onSurface)
            GuardNote(tr("Sumber: systemctl dan /var/log/nginx/access.log", "Source: systemctl and /var/log/nginx/access.log"))
            if (!nginx.installed) Text(tr("Tidak terpasang sebagai program di server ini", "Not installed as a program on this server"))
            else {
                Text(when (nginx.down) {
                    false -> tr("Berjalan", "Running")
                    true -> tr("Tidak berjalan (${nginx.state})", "Not running (${nginx.state})")
                    null -> tr("Status tidak diketahui", "State unknown")
                })
                when {
                    !nginx.logReadable -> GuardNote(tr("Galat tidak diketahui: access log tidak bisa dibaca (perlu root atau grup adm).",
                        "Errors unknown: the access log is not readable (needs root or the adm group)."), colors.error)
                    !nginx.formatKnown -> GuardNote(tr("Galat tidak diketahui: format access log tidak dikenali.",
                        "Errors unknown: the access log format is not recognised."), colors.error)
                    else -> {
                        Text(tr("$NGINX_WINDOW_MINUTES menit terakhir: ${nginx.requests} permintaan · ${nginx.errors} galat 5xx",
                            "Last $NGINX_WINDOW_MINUTES minutes: ${nginx.requests} requests · ${nginx.errors} 5xx errors"),
                            color = if (nginx.errors >= limit) colors.error else colors.onSurface)
                        if (nginx.truncated) GuardNote(tr("Hanya 5000 baris terakhir yang dibaca; jumlah sebenarnya lebih banyak.",
                            "Only the last 5000 lines were read; there are more."), colors.error)
                    }
                }
            }
        }

        GuardCard("web_docker") {
            val down = report.containers.count { it.down }
            GuardTitle("Docker")
            GuardNote(tr("Sumber: docker ps", "Source: docker ps"))
            when (report.docker) {
                DockerAccess.MISSING -> Text(tr("Docker tidak terpasang", "Docker is not installed"))
                DockerAccess.DENIED -> Text(tr("Tidak diketahui: akun ini tidak boleh membaca Docker, atau daemon tidak berjalan.",
                    "Unknown: this account may not read Docker, or the daemon is not running."), color = colors.error)
                DockerAccess.OK -> {
                    Text(tr("${report.containers.size} container · $down berhenti atau tidak sehat",
                        "${report.containers.size} containers · $down stopped or unhealthy"))
                    GuardNote(tr("Nyalakan sakelar untuk diberi tahu. Paling banyak ${WebWatchStore.MAX_CONTAINERS}.",
                        "Turn a switch on to be notified. At most ${WebWatchStore.MAX_CONTAINERS}."))
                    val gone = watched.filter { name -> report.containers.none { it.name == name } }
                        .map { Container(it, "missing", "") }
                    for (container in gone + report.containers) Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(container.name, color = if (container.down) colors.error else colors.onSurface)
                            GuardNote(if (container.state == "missing") tr("Tidak ditemukan", "Not found") else container.status)
                        }
                        Switch(container.name in watched, { onWatch(container.name, it) }, Modifier.testTag("web_watch_${container.name}"))
                    }
                }
            }
        }
    }
