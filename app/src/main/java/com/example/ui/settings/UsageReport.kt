package com.example.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.hermes.*
import com.example.ui.i18n.tr
import com.example.ui.theme.IsDarkAppearance
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun exact(n: Long) = NumberFormat.getIntegerInstance().format(n)
private fun short(n: Long): String {
    val scale = when {
        n >= 1_000_000_000 -> 1_000_000_000 to "B"
        n >= 1_000_000 -> 1_000_000 to "M"
        n >= 1_000 -> 1_000 to "K"
        else -> return n.toString()
    }
    return NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(n.toDouble() / scale.first) + scale.second
}
private fun money(usd: Double) = when {
    usd > 0 && usd < .0001 -> "< $0.0001"
    usd > 0 && usd < .01 -> String.format(Locale.US, "$%.4f", usd)
    else -> String.format(Locale.US, "$%,.2f", usd)
}
private fun UsageCount.value(cost: Boolean) = if (cost) usd else total.toDouble()
private fun UsageCount.display(cost: Boolean, full: Boolean = false) = when {
    cost && priced > 0 -> money(usd)
    !cost && measured > 0 -> if (full) exact(total) else short(total)
    else -> "—"
}
private fun share(value: Double, sum: Double) = if (sum <= 0) "—" else String.format(Locale.getDefault(), "%.1f%%", value / sum * 100)

@Composable
internal fun UsageCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier,
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Dot(color: Color) = Box(Modifier.size(9.dp).background(color, CircleShape))

@Composable
private fun Metric(label: String, value: String, caption: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Note(label)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp)
        if (caption.isNotBlank()) Note(caption)
    }
}

private data class Breakdown(val label: String, val detail: String, val main: String, val other: String, val color: Color)

@Composable
private fun ValueRow(row: Breakdown) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Dot(row.color)
        Column(Modifier.weight(1f)) {
            Text(row.label, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            Note(row.detail)
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(max = 112.dp)) {
            Text(row.main, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Note(row.other)
        }
    }
}

// Three server agents and a single stack for direct providers. Filtering never changes the palette.
private fun series(service: String) = ChatUsage.labels.indexOf(service).let { if (it in 0..2) it else 3 }
private val night = listOf(Color(0xFFF0905E), Color(0xFF61AFEB), Color(0xFF64E5AB), Color(0xFFA16AEA))
private val day = listOf(Color(0xFFAA4719), Color(0xFF196AB8), Color(0xFF05A177), Color(0xFF581D99))

@Composable
internal fun UsageReport(rows: List<UsageSample>, period: UsagePeriod, now: Long, cost: Boolean) {
    val colors = if (IsDarkAppearance) night else day
    val sum = remember(rows) { rows.totalUsage() }
    val services = remember(rows, cost) { rows.groupBy { it.service }.entries.sortedByDescending { it.value.totalUsage().value(cost) } }
    val models = remember(rows, cost) { rows.groupBy { it.service to it.model }.entries.sortedByDescending { it.value.totalUsage().value(cost) } }
    val missing = sum.replies - if (cost) sum.priced else sum.measured
    val sessions = remember(rows) { rows.sessionCount() }
    val tokenLabel = tr("token", "tokens")
    val unpriced = tr("Tanpa harga", "Unpriced")
    val sessionLabel = tr("sesi", "sessions")
    fun other(count: UsageCount) = when {
        !cost -> if (count.priced == 0L) unpriced else money(count.usd)
        count.measured == 0L -> "—"
        else -> "${short(count.total)} $tokenLabel"
    }
    UsageCard {
        Column {
            Text(sum.display(cost), Modifier.testTag("usage_total"), fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
            Note("$sessions $sessionLabel · " + if (cost) tr("biaya yang dilaporkan (USD)", "reported cost (USD)") else tr("${sum.replies} balasan", "${sum.replies} replies"))
        }
        if (sum.value(cost) > 0) UsageChart(rows, period, now, cost, colors)
        if (missing > 0) Note(if (cost) tr("$missing balasan tanpa harga tidak masuk total biaya.", "$missing unpriced replies are excluded from cost.")
            else tr("Data token tidak tersedia untuk $missing balasan.", "Token data unavailable for $missing replies."))
        if (services.count { series(it.key) == 3 } > 1) Note(tr("Ungu menggabungkan semua provider langsung.", "Purple combines all direct providers."))
        services.forEach { (name, samples) ->
            val count = samples.totalUsage()
            val pct = if (count.display(cost) == "—") "—" else share(count.value(cost), sum.value(cost))
            ValueRow(Breakdown(name, "$pct · ${samples.sessionCount()} $sessionLabel", count.display(cost), other(count), colors[series(name)]))
        }
    }
    Note(tr("Total", "Totals"), Modifier.padding(start = 14.dp, top = 6.dp))
    UsageCard {
        val active = remember(rows) {
            val date = SimpleDateFormat("yyyyMMdd", Locale.US)
            rows.distinctBy { date.format(Date(it.at)) }.size
        }
        val items = listOf(
            Triple(tr("Token diproses", "Processed tokens"), sum.display(false), if (sum.measured > 0) short(sum.total / active) + tr(" / hari aktif", " / active day") else ""),
            Triple(tr("Biaya tercatat", "Reported cost"), sum.display(true), tr("${sum.priced} dari ${sum.replies} balasan", "${sum.priced} of ${sum.replies} replies")),
            Triple(tr("Input dari cache", "Cached input"), if (sum.cacheReports > 0) short(sum.cached) else "—",
                if (sum.cacheReports == sum.measured && sum.measured > 0 && sum.input > 0) share(sum.cached.toDouble(), sum.input.toDouble()) + tr(" dari input", " of input") else tr("Laporan terbatas", "Limited data")),
            Triple(tr("Input total", "Total input"), if (sum.measured > 0) short(sum.input) else "—",
                if (sum.written > 0) short(sum.written) + tr(" ditulis ke cache", " cache writes") else ""),
            Triple("Output", if (sum.measured > 0) short(sum.output) else "—", if (sum.reasoningReports > 0) "${short(sum.reasoning)} reasoning" else ""),
            Triple(unpriced, share((sum.replies - sum.priced).toDouble(), sum.replies.toDouble()), tr("dari semua balasan", "of all replies"))
        )
        val columns = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
        items.chunked(columns).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEach { (title, value, subtitle) -> Metric(title, value, subtitle, Modifier.weight(1f)) }
            }
        }
    }
    if (sum.measured > 0) {
        Note(tr("Jenis token", "Token types"), Modifier.padding(start = 14.dp, top = 6.dp))
        UsageCard {
            val parts = listOf(tr("Input lainnya", "Other input") to sum.input - sum.cached,
                tr("Baca cache", "Cache read") to sum.cached, "Reasoning" to sum.reasoning,
                tr("Output lainnya", "Other output") to sum.output - sum.reasoning)
            Row(Modifier.fillMaxWidth().height(9.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                parts.forEachIndexed { i, (_, n) -> if (n > 0) Box(Modifier.weight(n.toFloat()).fillMaxHeight().background(colors[i], CircleShape)) }
            }
            parts.forEachIndexed { i, (name, n) ->
                val absent = i == 1 && sum.cacheReports == 0L || i == 2 && sum.reasoningReports == 0L
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Dot(colors[i]); Note(name, Modifier.weight(1f)); Text(if (absent) "—" else exact(n), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (sum.cacheReports < sum.measured || sum.reasoningReports < sum.measured)
                Note(tr("Tanpa rincian dari layanan, token tetap masuk ke input atau output lainnya.", "Tokens with no breakdown stay in other input or output."))
        }
    }
    Note(tr("Per model", "By model"), Modifier.padding(start = 14.dp, top = 6.dp))
    UsageCard {
        var showAll by remember { mutableStateOf(false) }
        models.take(if (showAll) models.size else 8).forEach { (key, samples) ->
            val count = samples.totalUsage()
            val pct = if (count.display(cost) == "—") "—" else share(count.value(cost), sum.value(cost))
            ValueRow(Breakdown(key.second.ifBlank { tr("Model tidak tersedia", "Model unavailable") }, "$pct · ${key.first}",
                count.display(cost), other(count), colors[series(key.first)]))
        }
        if (models.size > 8) TextButton({ showAll = !showAll }) { Text(if (showAll) tr("Ringkas", "Show less") else tr("Lihat semua model", "Show all models")) }
    }
}

@Composable
private fun UsageChart(rows: List<UsageSample>, period: UsagePeriod, now: Long, cost: Boolean, colors: List<Color>) {
    val starts = remember(period, now) { period.starts(now) }
    val buckets = remember(rows, starts) {
        val result = List(starts.size) { mutableListOf<UsageSample>() }
        rows.forEach { item ->
            val index = starts.binarySearch(item.at).let { if (it >= 0) it else -it - 2 }
            if (index in result.indices && item.at <= now) result[index].add(item)
        }
        result
    }
    val bars = remember(buckets, cost) { buckets.map { group ->
        DoubleArray(colors.size).apply { group.forEach { this[series(it.service)] += it.count.value(cost) } }
    } }
    val peak = bars.maxOf { it.sum() }
    val format = SimpleDateFormat(if (period == UsagePeriod.HOURS) "HH:mm" else "d MMM", Locale.getDefault())
    fun label(i: Int) = format.format(Date(starts[i])) + if (period == UsagePeriod.HOURS) "–" + format.format(Date(starts[i] + 3_600_000L)) else ""
    var picked by remember(bars) { mutableIntStateOf(-1) }
    var table by remember { mutableStateOf(false) }
    val chartName = if (cost) tr("Biaya dalam USD", "Cost in USD") else tr("Token diproses", "Processed tokens")
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.fillMaxWidth().height(164.dp).testTag("usage_chart").semantics { contentDescription = chartName }
        .pointerInput(bars) { detectTapGestures { point ->
            val index = (point.x / size.width * bars.size).toInt().coerceIn(bars.indices)
            picked = if (picked == index) -1 else index
        } }) {
        val step = size.width / bars.size
        val width = minOf(20.dp.toPx(), step - minOf(2.dp.toPx(), step * .3f))
        bars.forEachIndexed { i, values ->
            val x = (i + .5f) * step
            if (i == picked) drawLine(ink, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            var bottom = size.height
            values.forEachIndexed { j, value ->
                if (value > 0 && peak > 0) {
                    val height = (size.height * value / peak).toFloat()
                    val gap = if (bottom < size.height) minOf(2.dp.toPx(), height * .25f) else 0f
                    val radius = minOf(4.dp.toPx(), width / 2f, height / 2f)
                    drawRoundRect(colors[j], Offset(x - width / 2, bottom - height), Size(width, height - gap), CornerRadius(radius, radius))
                    bottom -= height
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Note(format.format(Date(starts.first())))
        TextButton({ table = !table }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.testTag("usage_table")) {
            Text(if (table) tr("Tutup tabel", "Hide table") else tr("Lihat tabel", "View table"), style = MaterialTheme.typography.labelMedium)
        }
        Note(format.format(Date(now)))
    }
    if (table || picked in buckets.indices) {
        buckets.indices.reversed().filter { if (table) buckets[it].isNotEmpty() else it == picked }.forEach { i ->
            val group = buckets[i]
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(label(i) + "  ·  " + group.totalUsage().display(cost, true), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (group.isEmpty()) Note(tr("Tidak ada balasan", "No replies"))
            group.groupBy { it.service }.forEach { (name, samples) -> Note("$name   ${samples.totalUsage().display(cost, true)}") }
        }
    }
}
