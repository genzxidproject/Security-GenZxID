package com.example.ui.home

import com.example.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import com.example.data.metrics.MetricSample
import com.example.ui.components.*
import androidx.compose.ui.graphics.Color
import com.example.ui.theme.CpuAccent
import com.example.ui.theme.MemoryAccent
import com.example.ui.theme.glassBorder
import com.example.ui.theme.obsidianBackdrop
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ssh.Capacity
import com.example.data.ssh.ServerMetrics
import com.example.ui.i18n.tr
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
internal fun HomeLayout(host: String, onSettings: () -> Unit, onRefresh: (() -> Unit)?, loading: Boolean,
                       content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().testTag("home_screen").obsidianBackdrop().padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onSettings, Modifier.testTag("home_profiles")) {
                RoundIcon(Icons.Outlined.Dns, tr("Profil server", "Server profiles"))
            }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Image(painterResource(R.drawable.brand_logo_small), null, Modifier.size(24.dp))
                    Text("Security GenZxID", color = colors.primary, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(tr("Dasbor", "Dashboard"), color = colors.onBackground, fontSize = 20.sp, lineHeight = 25.sp,
                    letterSpacing = (-.5).sp, fontWeight = FontWeight.Bold)
                Text(host, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onRefresh != null) IconButton(onRefresh, enabled = !loading, modifier = Modifier.testTag("refresh_server")) {
                RoundIcon(Icons.Outlined.Refresh, tr("Muat ulang", "Refresh"))
            } else Spacer(Modifier.size(48.dp))
        }
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, description: String? = null, tint: Color = MaterialTheme.colorScheme.primary) {
    Box(Modifier.size(34.dp).background(tint.copy(alpha = .12f), RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, description, Modifier.size(20.dp), tint = tint)
    }
}

@Composable
private fun Modifier.heroSurface(): Modifier {
    val edge = glassBorder()
    return clip(RoundedCornerShape(23.dp)).background(MaterialTheme.colorScheme.surface)
        .then(if (edge == null) Modifier else Modifier.border(edge, RoundedCornerShape(23.dp)))
}

@Composable
internal fun ConnectionHero(title: String, detail: String, action: String, connecting: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().heroSurface().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Outlined.Dns, null, Modifier.size(44.dp), tint = colors.primary)
        Text(title, color = colors.onSurface, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
        Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (connecting) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary)
        else Button(onClick, modifier = Modifier.springPress().testTag("home_connect"),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)) { Text(action) }
    }
}

@Composable
internal fun ServerOverview(metrics: ServerMetrics?, updated: Long, failed: Boolean, onRefresh: () -> Unit,
                            onTerminal: () -> Unit, history: List<MetricSample>? = null,
                            chart: HistoryControls = HistoryControls(), docker: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("server_overview"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(23.dp), color = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer, border = glassBorder()) {
            Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.Shield, null, Modifier.size(36.dp), tint = colors.primary)
                    Column(Modifier.weight(1f)) {
                        Text(tr("SSH aktif", "SSH connected"), fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 23.sp)
                        Text(when {
                            failed -> tr("Metrik Linux tidak tersedia.", "Linux metrics unavailable.")
                            metrics == null -> tr("Membaca data server…", "Reading server metrics…")
                            else -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(updated))
                                .let { tr("Diperbarui $it", "Updated $it") }
                        }, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    IconButton(onClick = onTerminal, modifier = Modifier.springPress().testTag("home_terminal")) {
                        Icon(Icons.Default.NorthEast, tr("Buka Terminal", "Open Terminal"), Modifier.size(22.dp))
                    }
                }
                if (failed) TextButton(onClick = onRefresh, modifier = Modifier.testTag("metrics_retry")) {
                    Text(tr("Coba lagi", "Retry"), color = colors.onPrimaryContainer)
                } else if (metrics == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp, end = 6.dp))
            }
        }
        val seconds = metrics?.uptimeSeconds
        val days = seconds?.div(86400) ?: 0
        val clock = seconds?.let { "%02d:%02d:%02d".format(it / 3600 % 24, it / 60 % 60, it % 60) } ?: "—"
        var details by remember { mutableStateOf<String?>(null) }
        val ram = metrics?.memory
        val disk = metrics?.root
        val dayText = tr("$days hari", if (days == 1L) "1 day" else "$days days")
        val uptime = if (days > 0) dayText else seconds?.let { tr("${it / 3600} jam", "${it / 3600} h") } ?: "—"
        val cpuColor = CpuAccent
        val ramColor = MemoryAccent
        TilePair(first = {
            MetricTile(Icons.Outlined.Memory, "CPU", percent(metrics?.cpu), tr("Penggunaan CPU", "CPU usage"), "home_cpu",
                null, cpuColor) { Sparkline(history.orEmpty(), cpuColor, chart.range.bucket * 3 / 2) { it.cpu } }
        }, second = {
            MetricTile(Icons.Outlined.DeveloperBoard, "RAM", percent(ram?.fraction), capacityText(ram), "home_ram",
                if (ram != null) ({ details = "RAM" }) else null, ramColor) { Sparkline(history.orEmpty(), ramColor, chart.range.bucket * 3 / 2) { it.memory } }
        })
        if (history != null) UsageChart(history, cpuColor, ramColor, colors.primary, chart)
        TilePair(first = {
            MetricTile(Icons.Outlined.Storage, "Disk /", percent(disk?.fraction), capacityText(disk), "home_disk",
                if (disk != null) ({ details = "Disk /" }) else null) { Meter(disk?.fraction) }
        }, second = {
            MetricTile(Icons.Outlined.Schedule, "Uptime", uptime, clock, "home_uptime",
                if (seconds != null) ({ details = "Uptime" }) else null) { }
        })
        docker()
        val label = details
        if (label != null) {
            val capacity = if (label == "RAM") ram else disk
            val close = { details = null }
            FormDialog(onDismissRequest = close, modifier = Modifier.testTag("metric_detail"),
                title = {
                    PanelTitle(Icons.Default.Dns, label, pal = when (label) {
                        "Disk /" -> Pal.Folder
                        "Uptime" -> Pal.House
                        else -> Pal.Server
                    })
                }, text = {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (label == "Uptime") {
                            Text(tr("Waktu sejak server menyala", "Time since server started"), color = colors.onSurfaceVariant)
                            Column(Modifier.fillMaxWidth().background(colors.background, FieldShape).padding(18.dp)) {
                                Text(if (seconds == null) "—" else dayText, style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold, color = colors.onSurface)
                                Text(clock, style = MaterialTheme.typography.headlineSmall, color = colors.primary,
                                    fontFamily = com.example.ui.theme.TerminalFont)
                                Text(tr("Jam · Menit · Detik", "Hours · Minutes · Seconds"),
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                        } else if (capacity != null) {
                            Row(Modifier.fillMaxWidth().background(colors.background, FieldShape).padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                Meter(capacity.fraction, large = true, color = if (label == "RAM") MemoryAccent else CpuAccent)
                                Column(Modifier.weight(1f)) {
                                    Text(percent(capacity.fraction), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                    Text(tr("Terpakai dari ", "Used out of ") + amount(capacity.totalKiB),
                                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Outlined.DataUsage, null, Modifier.size(22.dp), tint = colors.primary)
                                Text(tr("Terpakai", "Used") + ": " + amount(capacity.usedKiB))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Outlined.CheckCircle, null, Modifier.size(22.dp), tint = colors.primary)
                                Text(tr("Tersedia", "Available") + ": " + amount(capacity.totalKiB - capacity.usedKiB), fontWeight = FontWeight.Bold)
                            }
                        } else Text("—")
                    }
                }, confirmButton = {
                    FilledTonalButton(close, Modifier.fillMaxWidth().springPress(), shape = FieldShape) { Text(tr("Tutup", "Close")) }
                }, dismissButton = {})
        }
    }
}

@Composable
private fun TilePair(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 276.dp * LocalDensity.current.fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { first(); second() }
        } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight(), propagateMinConstraints = true) { first() }
            Box(Modifier.weight(1f).fillMaxHeight(), propagateMinConstraints = true) { second() }
        }
    }
}

@Composable
internal fun MetricTile(icon: ImageVector, title: String, value: String, caption: String, tag: String,
                        action: (() -> Unit)?, accent: Color = MaterialTheme.colorScheme.primary,
                        mark: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(23.dp), color = colors.surface, border = glassBorder()) {
        Column(Modifier.then(if (action == null) Modifier else Modifier.springPress().clickable(onClick = action))
            .padding(horizontal = 13.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                RoundIcon(icon, tint = accent)
                Text(title, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                if (action != null) Icon(Icons.Default.ChevronRight, null, Modifier.size(14.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(value, Modifier.weight(1f), fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.35).sp)
                mark()
            }
            Text(caption, color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun Meter(fraction: Float?, large: Boolean = false, color: Color = CpuAccent) {
    if (fraction == null) return
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(Modifier.size(if (large) 70.dp else 29.dp)) {
        val stroke = Stroke((if (large) 6.dp else 4.dp).toPx(), cap = StrokeCap.Round)
        val inset = Offset(stroke.width / 2, stroke.width / 2)
        val bounds = Size(size.width - stroke.width, size.height - stroke.width)
        drawArc(track, -90f, 360f, false, inset, bounds, style = stroke)
        if (fraction > 0) drawArc(color, -90f, 360f * fraction, false, inset, bounds, style = stroke)
    }
}

@Composable
internal fun ServicesHeader(count: Int, failed: Boolean, enabled: Boolean, onAdd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(23.dp), border = glassBorder()) {
        Row(Modifier.springPress().clickable(enabled = enabled, onClick = onAdd).testTag("home_add_service")
            .padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RoundIcon(Icons.Outlined.Language)
            Column(Modifier.weight(1f)) {
                Text(tr("Layanan web", "Web services"), fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
                Text(when {
                    failed -> tr("Pintasan tidak bisa dibaca.", "Unable to read shortcuts.")
                    count == 0 -> tr("Tambah pintasan untuk membuka panel server di browser HP.", "Add a shortcut to open a server dashboard in your browser.")
                    else -> tr("$count pintasan · Ketuk panel untuk buka di browser", "$count shortcuts · Tap a panel to open in your browser")
                }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Box(Modifier.size(39.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Add, tr("Tambah layanan", "Add service"), tint = colors.primary)
            }
        }
    }
}

private fun percent(value: Float?) = value?.let { "${(it * 100).roundToInt()}%" } ?: "—"
private fun amount(kib: Long) = if (kib >= 1048576) "%.1f GiB".format(kib / 1048576.0) else "%.1f MiB".format(kib / 1024.0)
private fun capacityText(value: Capacity?): String {
    if (value == null) return "—"
    val divisor = if (value.totalKiB >= 1048576) 1048576.0 else 1024.0
    val unit = if (value.totalKiB >= 1048576) "GiB" else "MiB"
    val format = if (value.totalKiB / divisor >= 1000) "%.0f / %.0f %s" else "%.1f / %.1f %s"
    return format.format(value.usedKiB / divisor, value.totalKiB / divisor, unit)
}
