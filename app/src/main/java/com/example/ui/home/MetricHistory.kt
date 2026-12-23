package com.example.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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
import com.example.ui.i18n.tr
import com.example.ui.theme.glassBorder
import java.text.DateFormat
import java.util.Date

/** One measured reading. Kept in memory only, never filled in or persisted. */
internal data class MetricSample(val time: Long, val cpu: Float?, val memory: Float?)

internal const val MAX_METRIC_SAMPLES = 360
// Sampling runs every 10 seconds. A longer hole means nothing was measured, so no line crosses it.
private const val MAX_SAMPLE_GAP_MS = 25_000L

/** Runs of consecutive readings as (time, value). Missing values and pauses split the runs. */
internal fun sampleRuns(samples: List<MetricSample>, value: (MetricSample) -> Float?): List<List<Pair<Long, Float>>> {
    val runs = mutableListOf<MutableList<Pair<Long, Float>>>()
    var previous: Long? = null
    for (sample in samples) {
        val reading = value(sample)
        if (reading == null) { previous = null; continue }
        val last = previous
        if (last == null || sample.time - last > MAX_SAMPLE_GAP_MS) runs += mutableListOf<Pair<Long, Float>>()
        runs.last() += sample.time to reading
        previous = sample.time
    }
    return runs
}

private fun DrawScope.plot(samples: List<MetricSample>, color: Color, fill: Boolean, value: (MetricSample) -> Float?) {
    if (samples.isEmpty()) return
    val start = samples.first().time
    val span = (samples.last().time - start).coerceAtLeast(1L).toFloat()
    val line = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (run in sampleRuns(samples, value)) {
        val points = run.map { (time, reading) ->
            Offset((time - start) / span * size.width, size.height * (1f - reading.coerceIn(0f, 1f)))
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
        }, Brush.verticalGradient(listOf(color.copy(alpha = .28f), Color.Transparent)))
        drawPath(path, color, style = line)
    }
}

@Composable
internal fun Sparkline(samples: List<MetricSample>, color: Color, value: (MetricSample) -> Float?) {
    if (samples.count { value(it) != null } < 2) return
    Canvas(Modifier.size(52.dp, 28.dp)) { plot(samples, color, fill = true, value = value) }
}

@Composable
internal fun UsageChart(samples: List<MetricSample>, cpuColor: Color, memoryColor: Color) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag("usage_chart"), shape = RoundedCornerShape(23.dp), color = colors.surface,
        border = glassBorder()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("Penggunaan sistem", "System usage"), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("● CPU", color = cpuColor, fontSize = 12.sp)
                Text("● RAM", color = memoryColor, fontSize = 12.sp)
            }
            if (samples.size < 2) Text(tr("Mengumpulkan sampel…", "Collecting samples…"), color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
            else {
                val grid = colors.outlineVariant
                Row(Modifier.height(110.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                        listOf("100", "50", "0").forEach { Text(it, color = colors.onSurfaceVariant, fontSize = 9.sp, lineHeight = 10.sp) }
                    }
                    Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 4.dp)) {
                        for (step in 0..4) {
                            val y = size.height * step / 4
                            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f)
                        }
                        plot(samples, memoryColor, fill = true) { it.memory }
                        plot(samples, cpuColor, fill = true) { it.cpu }
                    }
                }
                val clock = DateFormat.getTimeInstance(DateFormat.MEDIUM)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(clock.format(Date(samples.first().time)), color = colors.onSurfaceVariant, fontSize = 10.sp)
                    Text(clock.format(Date(samples.last().time)), color = colors.onSurfaceVariant, fontSize = 10.sp)
                }
            }
            Text(tr("Sampel asli sejak sesi ini dipantau. Tidak disimpan.", "Real samples since this session was first watched. Not saved."),
                color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}
