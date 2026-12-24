package com.example.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import com.example.data.alerts.describe
import com.example.data.ssh.SshNotifications
import com.example.ui.components.*
import com.example.ui.i18n.tr
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

private val thresholdChoices = listOf(0, 70, 80, 90, 95)

@Composable
internal fun AlertsPanel(active: Boolean) {
    val context = LocalContext.current
    val alerts = remember(context) { ServerAlerts(context) }
    val colors = MaterialTheme.colorScheme
    var enabled by remember { mutableStateOf(alerts.enabled) }
    var closed by remember { mutableStateOf(alerts.checkWhenClosed) }
    var cpu by remember { mutableIntStateOf(alerts.threshold(AlertKind.CPU)) }
    var memory by remember { mutableIntStateOf(alerts.threshold(AlertKind.MEMORY)) }
    var disk by remember { mutableIntStateOf(alerts.threshold(AlertKind.DISK)) }
    var history by remember { mutableStateOf(alerts.history()) }
    var allowed by remember { mutableStateOf(SshNotifications.appAllowed(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = SshNotifications.appAllowed(context)
    }
    LaunchedEffect(active) {
        while (active) {
            history = alerts.history()
            delay(5_000)
        }
    }
    val english = tr("id", "en") == "en"
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        SettingsGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Peringatan server", "Server alerts"), fontWeight = FontWeight.SemiBold)
                        Text(tr("Koneksi, CPU/RAM/disk, layanan, serta URL, sertifikat, dan backup.", "Connections, CPU/RAM/disk, services, and URLs, certificates and backups."),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Switch(enabled, {
                        alerts.enabled = it
                        enabled = it
                        if (it && Build.VERSION.SDK_INT >= 33 && !allowed) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }, modifier = Modifier.testTag("alerts_enabled"))
                }
                if (enabled && !allowed) Text(tr("Notifikasi Android belum diizinkan. Riwayat tetap dicatat.",
                    "Android notifications are not allowed. History is still recorded."), color = colors.error,
                    style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Cek saat aplikasi ditutup", "Check while the app is closed"), style = MaterialTheme.typography.bodyMedium)
                        Text(tr("Sekitar tiap jam: apakah port SSH profil aktif menjawab.", "About hourly: does the active profile's SSH port answer."),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Switch(closed, { alerts.checkWhenClosed = it; closed = it }, enabled = enabled, modifier = Modifier.testTag("alerts_when_closed"))
                }
                ThresholdRow("CPU", cpu, "alert_cpu") { alerts.setThreshold(AlertKind.CPU, it); cpu = it }
                ThresholdRow("RAM", memory, "alert_ram") { alerts.setThreshold(AlertKind.MEMORY, it); memory = it }
                ThresholdRow("Disk /", disk, "alert_disk") { alerts.setThreshold(AlertKind.DISK, it); disk = it }
            }
        }
        Text(tr("Koneksi dan CPU/RAM/disk hanya dipantau pada sesi SSH yang terbuka, selama proses aplikasi hidup: sekitar tiap 30 detik, " +
                "dan ambang harus terlewati dua kali. Saat aplikasi ditutup hanya port SSH profil aktif yang dicek, dan Android dapat menundanya. " +
                "Untuk pemantauan rutin pasang agen di VPS (docs/server-agent.md).",
            "Connections and CPU/RAM/disk are watched only on open SSH sessions while the app process is alive: about every 30 seconds, " +
                "crossing the limit twice. While the app is closed only the active profile's SSH port is checked, and Android may delay it. " +
                "For regular monitoring install the VPS agent (docs/server-agent.md)."),
            modifier = Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (enabled) QuietSettings(alerts)
        SettingsGroup {
            Column(Modifier.fillMaxWidth().padding(16.dp).testTag("alert_history"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("Riwayat peringatan", "Alert history"), fontWeight = FontWeight.SemiBold)
                if (history.isEmpty()) Text(tr("Belum ada peringatan.", "No alerts yet."),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                for (event in history) Column {
                    Text("${event.name} · ${describe(event, english)}",
                        color = if (event.raised) colors.error else colors.primary, style = MaterialTheme.typography.bodyMedium)
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(event.time)),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (history.isNotEmpty()) TextButton({ alerts.clearHistory(); history = emptyList() },
                    Modifier.testTag("alert_history_clear")) { Text(tr("Hapus riwayat", "Delete history"), color = colors.error) }
            }
        }
    }
}

@Composable
private fun ThresholdRow(label: String, value: Int, tag: String, onSelect: (Int) -> Unit) {
    Column {
        Text(tr("Ambang $label", "$label limit"), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in thresholdChoices) FilterChip(selected = choice == value, onClick = { onSelect(choice) },
                label = { Text(if (choice == 0) tr("Mati", "Off") else "$choice%") },
                modifier = Modifier.testTag("${tag}_$choice"))
        }
    }
}
