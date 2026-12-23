package com.example.ui.home

import com.example.ui.components.*
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import com.example.R
import com.example.ui.theme.IsDarkAppearance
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
        Row(Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onSettings, Modifier.testTag("home_profiles")) {
                RoundIcon(Icons.Default.Dns, tr("Profil server", "Server profiles"))
            }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("Dasbor", "Dashboard"), color = colors.onBackground, fontSize = 20.sp, lineHeight = 25.sp,
                    letterSpacing = (-.5).sp, fontWeight = FontWeight.Bold)
                Text(host, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onRefresh != null) IconButton(onRefresh, enabled = !loading, modifier = Modifier.testTag("refresh_server")) {
                RoundIcon(Icons.Default.Refresh, tr("Muat ulang", "Refresh"))
            } else Spacer(Modifier.size(48.dp))
        }
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, description: String? = null) {
    val colors = MaterialTheme.colorScheme
    if (description == null) {
        MiniArt(when (icon) {
            Icons.Default.Memory -> R.drawable.pal_server_mini
            Icons.Default.Language -> R.drawable.pal_world
            Icons.Default.Storage -> R.drawable.pal_folder_mini
            Icons.Default.Schedule -> R.drawable.pal_house
            Icons.Default.ViewInAr -> R.drawable.pal_container
            else -> R.drawable.pal_terminal
        }, size = 28)
        return
    }
    Box(Modifier.size(38.dp).background(colors.surface, CircleShape)
        .border(1.dp, colors.outlineVariant, CircleShape), contentAlignment = Alignment.Center) {
        MiniArt(if (icon == Icons.Default.Dns) R.drawable.pal_server_mini else R.drawable.pal_refresh, description, 26)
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
        CompanionArt(Pal.Server, Modifier.size(102.dp), connecting)
        Text(title, color = colors.onSurface, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
        Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (connecting) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary)
        else Button(onClick, modifier = Modifier.springPress().testTag("home_connect"),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)) { Text(action) }
    }
}

@Composable
internal fun ServerOverview(metrics: ServerMetrics?, updated: Long, failed: Boolean, onRefresh: () -> Unit,
                            onTerminal: () -> Unit, docker: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("server_overview"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        val dark = IsDarkAppearance
        val ink = colors.onPrimaryContainer
        BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(23.dp))
            .background(colors.primaryContainer)) {
            val compact = maxWidth < 330.dp || LocalDensity.current.fontScale > 1.2f
            Image(painterResource(if (dark) R.drawable.sky_night else R.drawable.sky_day), null,
                Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, alpha = if (dark) .28f else .4f)
            CompanionArt(Pal.Server, Modifier.align(Alignment.BottomEnd)
                .padding(end = if (compact) 8.dp else 34.dp, bottom = 14.dp)
                .size(if (compact) 82.dp else 124.dp), updated)
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MiniArt(R.drawable.pal_terminal, size = 40)
                    Column(Modifier.weight(1f)) {
                        Text(tr("SSH aktif", "SSH connected"), color = ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        if (metrics != null) {
                            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(updated))
                            Text(tr("Diperbarui $time", "Updated $time"), color = ink, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                    }
                    IconButton(onClick = onTerminal, modifier = Modifier.springPress().testTag("home_terminal")) {
                        Icon(Icons.Default.NorthEast, tr("Buka Terminal", "Open Terminal"), Modifier.size(22.dp), tint = ink)
                    }
                }
                Spacer(Modifier.height(20.dp))
                Column(Modifier.fillMaxWidth(if (compact) .65f else .55f)) {
                    when {
                        failed -> {
                            Text(tr("Metrik Linux tidak tersedia.", "Linux metrics unavailable."), color = ink, fontWeight = FontWeight.Bold)
                            TextButton(onClick = onRefresh, modifier = Modifier.testTag("metrics_retry")) { Text(tr("Coba lagi", "Retry"), color = ink) }
                        }
                        metrics == null -> {
                            Text(tr("Membaca data server…", "Reading server metrics…"), color = ink)
                            Spacer(Modifier.height(14.dp))
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = ink)
                        }
                        else -> {
                            Text(tr("Penggunaan CPU", "CPU usage"), color = ink, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                            Text(percent(metrics.cpu), color = ink, fontSize = if (compact) 34.sp else 43.sp,
                                letterSpacing = (-1.5).sp, lineHeight = 51.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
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
        TilePair(first = {
            MetricTile(Icons.Default.Memory, "RAM", percent(ram?.fraction), capacityText(ram), "home_ram",
                if (ram != null) ({ details = "RAM" }) else null) { Meter(ram?.fraction, ring = false) }
        }, second = {
            MetricTile(Icons.Default.Storage, "Disk /", percent(disk?.fraction), capacityText(disk), "home_disk",
                if (disk != null) ({ details = "Disk /" }) else null) { Meter(disk?.fraction, ring = true) }
        })
        TilePair(first = {
            MetricTile(Icons.Default.Schedule, "Uptime", uptime, clock, "home_uptime",
                if (seconds != null) ({ details = "Uptime" }) else null) { }
        }, second = docker)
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
                                Meter(capacity.fraction, ring = label == "Disk /", large = true)
                                Column(Modifier.weight(1f)) {
                                    Text(percent(capacity.fraction), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                    Text(tr("Terpakai dari ", "Used out of ") + amount(capacity.totalKiB),
                                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MiniArt(R.drawable.pal_used, size = 24)
                                Text(tr("Terpakai", "Used") + ": " + amount(capacity.usedKiB))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MiniArt(R.drawable.pal_tick, size = 24)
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
                        action: (() -> Unit)?, mark: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(23.dp), color = colors.surface, border = glassBorder()) {
        Column(Modifier.then(if (action == null) Modifier else Modifier.springPress().clickable(onClick = action))
            .padding(horizontal = 13.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                RoundIcon(icon)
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
private fun Meter(fraction: Float?, ring: Boolean, large: Boolean = false) {
    if (fraction == null) return
    // Bars show RAM, the ring shows disk.
    val mark = if (ring) MaterialTheme.colorScheme.tertiary else MemoryAccent
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(if (large) Modifier.size(70.dp) else Modifier.size(if (ring) 29.dp else 42.dp, 29.dp)) {
        if (ring) {
            val stroke = Stroke((if (large) 6.dp else 4.dp).toPx(), cap = StrokeCap.Round)
            val inset = Offset(stroke.width / 2, stroke.width / 2)
            val bounds = Size(size.width - stroke.width, size.height - stroke.width)
            drawArc(track, -90f, 360f, false, inset, bounds, style = stroke)
            if (fraction > 0) drawArc(mark, -90f, 360f * fraction, false, inset, bounds, style = stroke)
        } else {
            val step = size.width / 7
            repeat(7) { i ->
                val x = step * (i + .5f)
                val height = size.height * (.15f + i * .115f)
                val bottom = Offset(x, size.height - step / 2)
                val top = Offset(x, bottom.y - height)
                drawLine(track, bottom, top, step * .64f, StrokeCap.Round)
                val portion = (fraction * 7 - i).coerceIn(0f, 1f)
                if (portion > 0f) drawLine(mark, bottom, Offset(x, bottom.y - height * portion), step * .64f, StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun ServicesHeader(count: Int, failed: Boolean, enabled: Boolean, onAdd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(23.dp), border = glassBorder()) {
        Row(Modifier.springPress().clickable(enabled = enabled, onClick = onAdd).testTag("home_add_service")
            .padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RoundIcon(Icons.Default.Language)
            Column(Modifier.weight(1f)) {
                Text(tr("Layanan web", "Web services"), fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
                Text(when {
                    failed -> tr("Pintasan tidak bisa dibaca.", "Unable to read shortcuts.")
                    count == 0 -> tr("Tambah pintasan untuk membuka panel server di browser HP.", "Add a shortcut to open a server dashboard in your browser.")
                    else -> tr("$count pintasan · Ketuk panel untuk buka di browser", "$count shortcuts · Tap a panel to open in your browser")
                }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Box(Modifier.size(39.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                MiniArt(R.drawable.pal_plus, tr("Tambah layanan", "Add service"), 24)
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
