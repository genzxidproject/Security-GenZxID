package com.example.ui.settings

import com.example.ui.components.MiniArt
import com.example.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.hermes.*
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class UsageFilter {
    var service by mutableStateOf<String?>(null)
}

@Composable
internal fun UsageFilterButton(filter: UsageFilter) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, Modifier.testTag("usage_filter")) {
            MiniArt(if (filter.service == null) R.drawable.pal_filter else R.drawable.pal_filter_active,
                tr("Filter layanan", "Filter services"))
        }
        DropdownMenu(open, { open = false }) {
            (listOf<String?>(null) + ChatUsage.labels.filterNot { it == com.example.data.agent.AgentKind.CODE.label }).forEach { service ->
                DropdownMenuItem(text = { Text(service ?: tr("Semua layanan", "All services")) },
                    trailingIcon = { if (service == filter.service) MiniArt(R.drawable.pal_tick, tr("Dipilih", "Selected"), 22) },
                    onClick = { filter.service = service; open = false })
            }
        }
    }
}

@Composable
private fun Selector(items: List<String>, selected: Int, tag: String, change: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup().background(colors.surfaceContainerHigh, CircleShape).padding(3.dp)) {
        items.forEachIndexed { index, label ->
            val active = selected == index
            Box(Modifier.weight(1f).heightIn(min = if (tag == "metric") 40.dp else 36.dp).clip(CircleShape)
                .background(if (active) colors.primary else colors.surfaceContainerHigh)
                .testTag("usage_${tag}_$index").selectable(active, role = Role.Tab) { change(index) }.padding(vertical = 6.dp),
                contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) colors.onPrimary else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ChatUsagePanel(filter: UsageFilter = remember { UsageFilter() }) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by ChatUsage.revision.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    var metric by rememberSaveable { mutableIntStateOf(1) }
    var period by rememberSaveable { mutableStateOf(UsagePeriod.MONTH) }
    var failed by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<List<UsageSample>?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(revision, refresh, period) {
        val end = System.currentTimeMillis()
        failed = false
        try {
            data = withContext(Dispatchers.IO) { ChatUsage.samples(context, period.starts(end).first(), end) }
            now = end
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    Column(Modifier.fillMaxWidth().testTag("usage_panel"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Selector(listOf(tr("Biaya", "Cost"), tr("Token", "Tokens")), metric, "metric") { metric = it }
        Selector(listOf(tr("24 jam", "24h"), tr("7 hari", "7d"), tr("30 hari", "30d"), tr("90 hari", "90d")),
            period.ordinal, "period") { period = UsagePeriod.entries[it] }
        filter.service?.let { label ->
            InputChip(true, { filter.service = null }, { Text(label) }, trailingIcon = { Text(tr("Hapus filter", "Clear filter")) })
        }
        val rows = remember(data, filter.service, period, now) {
            val start = period.starts(now).first()
            data?.filter { it.at >= start && (filter.service == null || it.service == filter.service) }
        }
        when {
            failed -> TextButton({ refresh++ }) { Text(tr("Catatan tidak bisa diakses. Coba lagi", "Could not access usage. Retry")) }
            rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            rows.isEmpty() -> UsageCard {
                Text(tr("Belum ada balasan", "No replies yet"), style = MaterialTheme.typography.titleMedium)
                Note(tr("Coba periode atau layanan lain. Pemakaian mulai tercatat saat chat berhasil dibalas di HP ini.",
                    "Try another period or service. Tracking starts with a successful reply on this phone."))
            }
            else -> key(metric, period, filter.service) { UsageReport(rows, period, now, cost = metric == 0) }
        }
        Note(tr("Semua profil di HP ini. Catatan lebih dari 90 hari dihapus saat ada pemakaian baru.",
            "All profiles on this phone. New activity clears records older than 90 days."))
        if (!data.isNullOrEmpty()) TextButton({ confirm = true }) {
            Text(tr("Hapus catatan pemakaian", "Clear usage records"), color = MaterialTheme.colorScheme.error)
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(tr("Hapus semua catatan pemakaian?", "Clear all usage records?")) },
        text = { Text(tr("Semua periode dan layanan di HP ini akan dikosongkan. Obrolan dan tagihan tetap ada.",
            "This clears every period and service on this phone. Your chats and bills stay unchanged.")) },
        confirmButton = { TextButton({
            confirm = false
            scope.launch {
                try { withContext(Dispatchers.IO) { ChatUsage.clear(context) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
            }
        }) { Text(tr("Hapus", "Clear")) } }, dismissButton = { TextButton({ confirm = false }) { Text(tr("Batal", "Cancel")) } })
}
