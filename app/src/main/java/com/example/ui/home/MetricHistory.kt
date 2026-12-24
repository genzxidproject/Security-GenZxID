package com.example.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.metrics.HistoryRange
import com.example.data.metrics.MetricHistoryStore
import com.example.data.metrics.MetricSample
import com.example.ui.i18n.tr
import com.example.ui.theme.glassBorder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Sampling runs every 10 seconds. A longer hole means nothing was measured, so no line crosses it.
private const val MAX_SAMPLE_GAP_MS = 25_000L

/** Which stored range is on screen and what the user may do with it. */
internal class HistoryControls(
    val range: HistoryRange = HistoryRange.HOUR,
    val now: Long? = null,
    val onRange: (HistoryRange) -> Unit = {},
    /** Whether servers other than the one shown are recorded too; the switch is hidden without a handler. */
    val everyServer: Boolean = true,
    val onEveryServer: ((Boolean) -> Unit)? = null,
    /** Deletes this server's history, or every server's when the argument is true. */
    val onClear: (Boolean) -> Unit = {}
)

/** Runs of consecutive readings as (time, value). Missing values and pauses split the runs. */
internal fun sampleRuns(samples: List<MetricSample>, maxGap: Long = MAX_SAMPLE_GAP_MS,
                        value: (MetricSample) -> Float?): List<List<Pair<Long, Float>>> {
    val runs = mutableListOf<MutableList<Pair<Long, Float>>>()
    var previous: Long? = null
    for (sample in samples) {
        val reading = value(sample)
        if (reading == null) { previous = null; continue }
        val last = previous
        if (last == null || sample.time - last > maxGap) runs += mutableListOf<Pair<Long, Float>>()
        runs.last() += sample.time to reading
        previous = sample.time
    }
    return runs
}

/** Draws [start]..[end] across the canvas, so time without readings stays empty. */
private fun DrawScope.plot(samples: List<MetricSample>, start: Long, end: Long, maxGap: Long, color: Color, fill: Boolean,
                           value: (MetricSample) -> Float?) {
    val span = (end - start).coerceAtLeast(1L).toFloat()
    val line = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (run in sampleRuns(samples, maxGap, value)) {
        val points = run.map { (time, reading) ->
            Offset(((time - start) / span).coerceIn(0f, 1f) * size.width, size.height * (1f - reading.coerceIn(0f, 1f)))
        }
        if (points.size == 1) { drawCircle(color, 2.dp.toPx(), points[0]); continue }
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        if (fill) drawPath(Path().apply {
            addPath(path)
            lineTo(points.last().x, size.height)
            lineTo(points[0].x, size.height)
            close()
        }, Brush.verticalGradient(listOf(color.copy(alpha = .22f), Color.Transparent)))
        drawPath(path, color, style = line)
    }
}

@Composable
internal fun Sparkline(samples: List<MetricSample>, color: Color, maxGap: Long, value: (MetricSample) -> Float?) {
    if (samples.count { value(it) != null } < 2) return
    Canvas(Modifier.size(52.dp, 28.dp)) {
        plot(samples, samples.first().time, samples.last().time, maxGap, color, fill = true, value = value)
    }
}

@Composable
private fun rangeName(range: HistoryRange) = when (range) {
    HistoryRange.HOUR -> tr("1 jam", "1 hour")
    HistoryRange.DAY -> tr("24 jam", "24 hours")
    HistoryRange.WEEK -> tr("7 hari", "7 days")
}

@Composable
internal fun UsageChart(samples: List<MetricSample>, cpuColor: Color, memoryColor: Color, diskColor: Color,
                        controls: HistoryControls) {
    val colors = MaterialTheme.colorScheme
    val range = controls.range
    var confirmClear by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().testTag("usage_chart"), shape = RoundedCornerShape(23.dp), color = colors.surface,
        border = glassBorder()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Histori penggunaan", "Usage history"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in HistoryRange.entries) FilterChip(selected = option == range, onClick = { controls.onRange(option) },
                    label = { Text(rangeName(option)) }, modifier = Modifier.testTag("history_${option.name.lowercase()}"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("● CPU", color = cpuColor, fontSize = 12.sp)
                Text("● RAM", color = memoryColor, fontSize = 12.sp)
                Text("● Disk /", color = diskColor, fontSize = 12.sp)
            }
            if (samples.isEmpty()) Text(tr("Belum ada sampel pada rentang ini.", "No readings in this range yet."),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            else {
                val grid = colors.outlineVariant
                val end = controls.now ?: samples.last().time
                val start = end - range.millis
                val maxGap = range.bucket * 3 / 2
                Row(Modifier.height(120.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                        listOf("100", "50", "0").forEach { Text(it, color = colors.onSurfaceVariant, fontSize = 9.sp, lineHeight = 10.sp) }
                    }
                    Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 4.dp)) {
                        for (step in 0..4) {
                            val y = size.height * step / 4
                            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f)
                        }
                        plot(samples, start, end, maxGap, diskColor, fill = false) { it.disk }
                        plot(samples, start, end, maxGap, memoryColor, fill = true) { it.memory }
                        plot(samples, start, end, maxGap, cpuColor, fill = true) { it.cpu }
                    }
                }
                val format = SimpleDateFormat(if (range == HistoryRange.WEEK) "d/M HH:mm" else "HH:mm", Locale.getDefault())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(format.format(Date(start)), color = colors.onSurfaceVariant, fontSize = 10.sp)
                    Text(format.format(Date(end)), color = colors.onSurfaceVariant, fontSize = 10.sp)
                }
            }
            val average = when (range) {
                HistoryRange.HOUR -> tr("1 menit", "1 minute")
                HistoryRange.DAY -> tr("5 menit", "5 minutes")
                HistoryRange.WEEK -> tr("30 menit", "30 minutes")
            }
            controls.onEveryServer?.let { change ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Rekam semua server yang tersambung", "Record every connected server"), Modifier.weight(1f), fontSize = 13.sp)
                    Switch(controls.everyServer, change, Modifier.testTag("history_every_server"))
                }
            }
            val days = MetricHistoryStore.RETENTION_DAYS
            Text(if (controls.everyServer) tr("Rata-rata per $average. Direkam selama aplikasi berjalan dan SSH tersambung; waktu lain kosong. " +
                    "Disimpan di perangkat ini maksimal $days hari.",
                "Averaged per $average. Recorded while the app is running and SSH is connected; other time is blank. " +
                    "Kept on this device for at most $days days.")
                else tr("Rata-rata per $average. Direkam hanya untuk server ini saat Dasbor terbuka dan SSH tersambung; waktu lain kosong. " +
                    "Disimpan di perangkat ini maksimal $days hari.",
                "Averaged per $average. Recorded only for this server while the Dashboard is open and SSH is connected; other time is blank. " +
                    "Kept on this device for at most $days days."),
                color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp)
            TextButton({ confirmClear = true }, Modifier.testTag("history_clear")) {
                Text(tr("Hapus histori", "Delete history"), color = colors.error)
            }
        }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text(tr("Hapus histori?", "Delete history?")) },
        text = { Text(tr("Data grafik yang tersimpan akan dihapus permanen.", "Stored chart data will be permanently deleted.")) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton({ confirmClear = false; controls.onClear(false) }, Modifier.testTag("history_clear_server")) {
                    Text(tr("Server ini", "This server"), color = colors.error)
                }
                TextButton({ confirmClear = false; controls.onClear(true) }, Modifier.testTag("history_clear_all")) {
                    Text(tr("Semua server", "All servers"), color = colors.error)
                }
            }
        },
        dismissButton = { TextButton({ confirmClear = false }) { Text(tr("Batal", "Cancel")) } })
}
