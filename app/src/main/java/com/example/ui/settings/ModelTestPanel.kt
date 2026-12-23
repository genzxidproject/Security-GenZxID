package com.example.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.hermes.HermesApiClient
import com.example.data.model.ServerConfig
import com.example.ui.components.*
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val MODEL_TEST_PROMPT = "Reply with the single word OK."
private const val BOARD_LIMIT = 40

/** One finished test. [detail] is a short single-line sample of the reply, or the reason it failed. */
internal data class ModelTestResult(val provider: String, val model: String, val ok: Boolean, val millis: Long, val detail: String)

/** Results of this app session only: never written to disk, so they vanish with the process. */
internal object ModelTestBoard {
    val results = mutableStateListOf<ModelTestResult>()

    fun add(result: ModelTestResult) {
        results.removeAll { it.provider == result.provider && it.model == result.model }
        results.add(0, result)
        while (results.size > BOARD_LIMIT) results.removeAt(results.lastIndex)
    }

    fun clear() = results.clear()
}

internal fun formatLatency(millis: Long): String = "${millis / 1000}.${(millis % 1000) / 100} s"

/** Fastest successes first, then failures; ties keep the most recent first. */
internal fun rankedResults(results: List<ModelTestResult>): List<ModelTestResult> =
    results.sortedWith(compareBy<ModelTestResult> { !it.ok }.thenBy { if (it.ok) it.millis else 0L })

internal fun testSummary(results: List<ModelTestResult>): String = buildString {
    append("Hermes Home · model test\n")
    rankedResults(results).forEach {
        append(if (it.ok) "OK    " else "GAGAL ")
        append(it.provider).append(" · ").append(it.model)
        if (it.ok) append(" · ").append(formatLatency(it.millis)) else append(" · ").append(it.detail.take(80))
        append('\n')
    }
}.trimEnd()

private fun oneLine(text: String, max: Int) = text.replace(Regex("\\s+"), " ").trim().take(max)

/**
 * Sends exactly one short message and times it. There is no retry and no fallback: a failure is
 * reported as it is, because every attempt can use the provider's quota.
 */
internal suspend fun runModelTest(
    client: HermesApiClient, config: ServerConfig, model: String,
    clock: () -> Long = { System.nanoTime() / 1_000_000 }
): ModelTestResult {
    val provider = config.providerLabel()
    val started = clock()
    val outcome = try {
        client.sendMessage(MODEL_TEST_PROMPT, emptyList(), config.copy(hermesModel = model), focused = false)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (e: Exception) {
        Result.failure(e)
    }
    val millis = (clock() - started).coerceAtLeast(0)
    return outcome.fold(
        { reply -> ModelTestResult(provider, model, reply.isNotBlank(), millis, oneLine(reply, 120).ifBlank { "Respons kosong" }) },
        { error -> ModelTestResult(provider, model, false, millis, oneLine(error.message.orEmpty(), 160).ifBlank { "Gagal tanpa pesan" }) }
    )
}

@Composable
internal fun ModelTestDialog(client: HermesApiClient, config: ServerConfig, onUse: ((String) -> Unit)? = null, onDismiss: () -> Unit) {
    FixedListDialog(onDismiss = onDismiss) { ModelTestPanel(client, config, onUse, onDismiss) }
}

/** The dialog's content, kept separate so tests can drive it without a platform dialog window. */
@Composable
internal fun ModelTestPanel(client: HermesApiClient, config: ServerConfig, onUse: ((String) -> Unit)? = null, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var models by remember { mutableStateOf<List<String>?>(null) }
    var listError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var current by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    val fresh = remember { mutableStateMapOf<String, ModelTestResult>() }
    var job by remember { mutableStateOf<Job?>(null) }
    var confirmAll by remember { mutableStateOf<List<String>?>(null) }
    var queued by remember { mutableStateOf<List<String>>(emptyList()) }
    val provider = config.providerLabel()
    val chosen = config.hermesModel.trim()

    LaunchedEffect(config.hermesProvider, config.hermesBaseUrl) {
        client.fetchAvailableModels(config).fold(
            { found -> models = (listOfNotNull(chosen.ifBlank { null }) + found).distinct() },
            { error ->
                models = listOfNotNull(chosen.ifBlank { null })
                listError = oneLine(error.message.orEmpty(), 160).ifBlank { "Daftar model tidak bisa dibaca." }
            })
    }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    // One tap on Test is the explicit choice to send one short message: nothing else ever runs a test.
    fun run(model: String) {
        if (current != null) return
        current = model
        expanded = null
        job = scope.launch {
            try {
                val result = runModelTest(client, config, model)
                fresh[model] = result
                ModelTestBoard.add(result)
            } finally {
                current = null
            }
        }
    }

    // Runs the confirmed list one by one. Stop cancels the current request and drops the rest.
    fun runAll(list: List<String>) {
        if (current != null || list.isEmpty()) return
        queued = list
        expanded = null
        job = scope.launch {
            try {
                for (model in list) {
                    current = model
                    val result = runModelTest(client, config, model)
                    fresh[model] = result
                    ModelTestBoard.add(result)
                    queued = queued - model
                }
            } finally {
                current = null
                queued = emptyList()
            }
        }
    }

    run {
        Column(Modifier.fillMaxWidth().testTag("model_test_dialog")) {
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                MiniArt(R.drawable.pal_spark, size = 44)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 12.dp)) {
                    Text(tr("Tes model", "Model test"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(provider, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                }
                IconButton(onDismiss) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = Coral) }
            }
            val visible = models.orEmpty().filter { query.isBlank() || it.contains(query.trim(), ignoreCase = true) }
            val board = rankedResults(ModelTestBoard.results)
            val passed = fresh.values.count { it.ok }
            val failed = fresh.values.count { !it.ok }
            val fastest = fresh.values.filter { it.ok }.minByOrNull { it.millis }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("model_test_list"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item("summary") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(tr("Lolos", "Passed"), passed.toString(), Mint, Modifier.weight(1f))
                        StatTile(tr("Gagal", "Failed"), failed.toString(), if (failed > 0) colors.error else colors.onSurfaceVariant, Modifier.weight(1f))
                        StatTile(tr("Tercepat", "Fastest"), fastest?.let { formatLatency(it.millis) } ?: "—", Lilac, Modifier.weight(1f))
                    }
                }
                item("notice") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniArt(R.drawable.pal_bell, size = 20)
                        Text(tr("Satu ketukan Tes = satu pesan pendek. Memakai kuota provider.", "One tap on Test = one short message. Uses provider quota."),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                listError?.let { item("error") { Text(tr("Daftar model gagal dimuat. Model terpilih tetap bisa dites.",
                    "Could not load the model list. The chosen model can still be tested."), Modifier.testTag("model_test_list_error"),
                    style = MaterialTheme.typography.bodySmall, color = colors.error) } }
                if (models == null) item("loading") {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(tr("Memuat daftar model…", "Loading models…"), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    if ((models?.size ?: 0) > 8) item("search") {
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("model_test_search"), singleLine = true, shape = FieldShape,
                            placeholder = { Text(tr("Cari model", "Search models")) }, leadingIcon = { MiniArt(R.drawable.pal_search, size = 24) })
                    }
                    items(visible, key = { "m:$it" }) { model ->
                        ModelRow(model, model == chosen, fresh[model], current == model, current == null, expanded == model, model in queued,
                            onUse = onUse?.takeIf { model != chosen && fresh[model]?.ok == true }?.let { use -> { use(model) } },
                            onToggle = { expanded = if (expanded == model) null else model }, onRun = { run(model) }, onStop = { job?.cancel() })
                    }
                }
                if (board.size > 1) {
                    item("board_title") {
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiniArt(R.drawable.pal_sort, size = 22)
                            Text(tr("Perbandingan", "Comparison"), fontWeight = FontWeight.Bold)
                        }
                    }
                    val slowest = board.filter { it.ok }.maxOfOrNull { it.millis }?.coerceAtLeast(1) ?: 1
                    items(board.take(8), key = { "b:${it.provider}:${it.model}" }) { r -> CompareRow(r, slowest) }
                }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (current != null && queued.isNotEmpty()) Button({ job?.cancel() }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("model_test_stop_all"),
                    shape = FieldShape, colors = ButtonDefaults.buttonColors(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer)) {
                    Text(tr("Hentikan · sisa ${queued.size}", "Stop · ${queued.size} left"), fontWeight = FontWeight.SemiBold)
                } else Button({ confirmAll = visible }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("model_test_all"),
                    enabled = current == null && visible.isNotEmpty(), shape = FieldShape) {
                    Text(tr("Tes semua (${visible.size})", "Test all (${visible.size})"), fontWeight = FontWeight.SemiBold)
                }
            }
            if (board.isNotEmpty()) Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ clipboard.setText(AnnotatedString(testSummary(ModelTestBoard.results.toList()))) }, Modifier.testTag("model_test_copy")) {
                    Text(tr("Salin ringkasan", "Copy summary"))
                }
                TextButton({ ModelTestBoard.clear(); fresh.clear() }, enabled = current == null, modifier = Modifier.testTag("model_test_clear")) {
                    Text(tr("Hapus hasil", "Clear results"))
                }
            }
        }
    }
    confirmAll?.let { list ->
        AlertDialog(onDismissRequest = { confirmAll = null }, modifier = Modifier.testTag("model_test_all_dialog"), shape = PanelShape,
            icon = { MiniArt(R.drawable.pal_spark, size = 48) },
            title = { Text(tr("Tes ${list.size} model?", "Test ${list.size} models?"), fontWeight = FontWeight.Bold) },
            text = { Text(tr("Tiap model menerima satu pesan pendek lewat $provider, satu per satu. Totalnya ${list.size} pesan dan memakai kuota. Bisa dihentikan kapan saja.",
                "Each model gets one short message through $provider, one at a time: ${list.size} messages in total, using quota. You can stop anytime.")) },
            confirmButton = { Button({ confirmAll = null; runAll(list) }, shape = FieldShape, modifier = Modifier.testTag("model_test_all_confirm")) {
                Text(tr("Mulai tes", "Start tests")) } },
            dismissButton = { TextButton({ confirmAll = null }) { Text(tr("Batal", "Cancel")) } })
    }
}

@Composable
private fun StatTile(label: String, value: String, tint: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Column(modifier.background(MaterialTheme.colorScheme.background, FieldShape).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = tint, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun ModelRow(model: String, inUse: Boolean, result: ModelTestResult?, busy: Boolean, idle: Boolean, open: Boolean, waiting: Boolean,
    onUse: (() -> Unit)? = null, onToggle: () -> Unit, onRun: () -> Unit, onStop: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.background, FieldShape)
        .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp).testTag("model_test_row_$model")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(model, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                    if (inUse) StatusPill(tr("dipakai", "in use"), Lilac)
                }
                when {
                    busy -> Text(tr("Mengirim pesan tes…", "Sending test message…"), style = MaterialTheme.typography.bodySmall, color = Coral)
                    waiting -> Text(tr("Menunggu giliran", "Queued"), style = MaterialTheme.typography.bodySmall, color = Lilac)
                    result != null -> Row(Modifier.clickable(role = Role.Button, onClickLabel = tr("Lihat detail", "Show details"), onClick = onToggle),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(if (result.ok) Icons.Default.CheckCircle else Icons.Default.Error,
                            if (result.ok) tr("Berhasil", "Passed") else tr("Gagal", "Failed"),
                            Modifier.size(15.dp).testTag(if (result.ok) "model_test_ok_$model" else "model_test_fail_$model"),
                            tint = if (result.ok) Mint else colors.error)
                        Text(if (result.ok) formatLatency(result.millis) else tr("Gagal", "Failed"), style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold, color = if (result.ok) Mint else colors.error)
                        if (!open) Text(result.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    else -> Text(tr("Belum dites", "Not tested"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (onUse != null) TextButton(onUse, Modifier.heightIn(min = 36.dp).testTag("model_test_use_$model"),
                    contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(tr("Pakai model ini", "Use this model"), fontWeight = FontWeight.SemiBold, color = Mint)
                }
            }
            if (busy) TextButton(onStop, Modifier.testTag("model_test_stop")) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Coral)
                Spacer(Modifier.width(8.dp))
                Text(tr("Henti", "Stop"))
            } else FilledTonalButton(onRun, Modifier.heightIn(min = 40.dp).testTag("model_test_run_$model"),
                enabled = idle, shape = FieldShape, contentPadding = PaddingValues(horizontal = 16.dp)) {
                Text(if (result == null) tr("Tes", "Test") else tr("Ulang", "Again"))
            }
        }
        if (open && result != null) Text(result.detail, Modifier.padding(top = 6.dp, end = 6.dp), style = MaterialTheme.typography.bodySmall,
            color = if (result.ok) colors.onSurface else colors.error)
    }
}

@Composable
private fun CompareRow(r: ModelTestResult, slowest: Long) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp).testTag("model_test_board_${r.provider}_${r.model}"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.model, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (r.ok) formatLatency(r.millis) else tr("Gagal", "Failed"), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                color = if (r.ok) colors.onSurface else colors.error)
        }
        Box(Modifier.fillMaxWidth().height(6.dp).background(colors.surfaceContainerHighest, FieldShape)) {
            if (r.ok) Box(Modifier.fillMaxWidth((r.millis.toFloat() / slowest).coerceIn(.06f, 1f)).fillMaxHeight().background(Mint, FieldShape))
        }
        Text(r.provider, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
    }
}
