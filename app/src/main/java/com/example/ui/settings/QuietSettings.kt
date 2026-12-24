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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.alerts.ServerAlerts
import com.example.data.fleet.serverId
import com.example.data.security.EncryptedStorage
import com.example.ui.i18n.tr
import java.text.DateFormat
import java.util.Date

/** Quiet hours and muted servers. They hold back notifications only; checks and history go on. */
@Composable
internal fun QuietSettings(alerts: ServerAlerts) {
    val context = LocalContext.current
    val servers = remember(context) {
        EncryptedStorage(context).loadProfiles().filter { it.config.isSshConfigured }.distinctBy { it.config.serverId }
    }
    var quiet by remember { mutableStateOf(alerts.quietHours) }
    var revision by remember { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    fun change(hours: ServerAlerts.QuietHours) { alerts.quietHours = hours; quiet = hours }
    SettingsGroup(tr("Jeda notifikasi", "Pause notifications")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(tr("Jam tenang", "Quiet hours"), fontWeight = FontWeight.SemiBold)
                    Text(tr("Tanpa notifikasi, termasuk untuk masalah berat. Riwayat tetap dicatat, dan masalah yang belum pulih dirangkum satu kali setelahnya.",
                        "No notifications, not even for serious problems. History is still recorded, and problems that have not recovered are summed up once afterwards."),
                        style = small, color = colors.onSurfaceVariant)
                }
                Switch(quiet.on, { change(quiet.copy(on = it)) }, Modifier.testTag("quiet_on"))
            }
            if (quiet.on) {
                Hours(tr("Mulai", "From"), listOf(20, 21, 22, 23, 0), quiet.from, "quiet_from") { change(quiet.copy(from = it)) }
                Hours(tr("Selesai", "Until"), listOf(5, 6, 7, 8, 9), quiet.to, "quiet_to") { change(quiet.copy(to = it)) }
            }
            if (servers.isNotEmpty()) Text(tr("Bisukan server", "Mute a server"), fontWeight = FontWeight.SemiBold)
            for (profile in servers) key(profile.id, revision) {
                val server = profile.config.serverId
                val until = alerts.mutedUntil(server)
                Column {
                    Text(profile.name + when (until) {
                        null -> ""
                        Long.MAX_VALUE -> tr(" · dibisukan", " · muted")
                        else -> tr(" · dibisukan sampai ", " · muted until ") +
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(until))
                    }, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (until != null) FilterChip(false, { alerts.unmute(server); revision++ }, { Text(tr("Bunyikan lagi", "Unmute")) },
                            Modifier.testTag("unmute_${profile.id}"))
                        else {
                            for (hours in listOf(1, 8, 24)) FilterChip(false, { alerts.mute(server, hours); revision++ },
                                { Text(tr("$hours jam", if (hours == 1) "1 hour" else "$hours hours")) }, Modifier.testTag("mute_${profile.id}_$hours"))
                            FilterChip(false, { alerts.mute(server, null); revision++ }, { Text(tr("Sampai dibunyikan", "Until unmuted")) },
                                Modifier.testTag("mute_${profile.id}_always"))
                        }
                    }
                }
            }
            if (servers.isNotEmpty()) Text(tr("URL dan sertifikat tidak terikat ke server, jadi tidak ikut dibisukan. Agen Telegram di VPS juga tidak.",
                "URLs and certificates do not belong to a server, so they are not muted. Neither is the Telegram agent on a VPS."),
                style = small, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun Hours(label: String, choices: List<Int>, selected: Int, tag: String, onSelect: (Int) -> Unit) = Column(Modifier.testTag(tag)) {
    Text(label, style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (hour in choices) FilterChip(hour == selected, { onSelect(hour) }, { Text("%02d.00".format(hour)) }, Modifier.testTag("${tag}_$hour"))
    }
}
