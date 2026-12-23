package com.example.ui.hermes

import com.example.ui.components.MiniArt
import com.example.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.agent.*
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr

@Composable
internal fun RetryLine(retry: com.example.data.hermes.RetryNotice?, offline: Boolean, agent: Boolean) {
    val label = when {
        offline && retry == null -> tr("Jaringan terputus", "Network disconnected")
        offline -> tr("Menunggu jaringan", "Waiting for network")
        agent -> tr("Menyambung ulang agent", "Reconnecting to agent")
        else -> tr("Menyambung otomatis", "Reconnecting automatically")
    }
    Row(Modifier.fillMaxWidth().testTag("chat_retry_status").padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (offline) Icons.Default.WifiOff else Icons.Default.Refresh, null, Modifier.size(18.dp),
            tint = com.example.ui.components.Gold)
        Text(if (retry == null) label else "$label (${retry.attempt}/${retry.limit})", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun Work.label() = when (this) {
    Work.METRICS -> tr("Cek kondisi server", "Server health check")
    Work.DOCKER -> tr("Cek Docker", "Docker check")
    Work.SKILL -> tr("Membaca skill", "Reading skill")
    Work.TERMINAL -> tr("Menjalankan terminal", "Running terminal")
    Work.READ -> tr("Membaca berkas", "Reading a file")
    Work.WRITE -> tr("Mengedit berkas", "Editing a file")
    Work.SEARCH -> tr("Mencari informasi", "Searching")
    Work.WEB -> tr("Mengakses web", "Browsing the web")
    Work.FOLDER -> tr("Membuka folder", "Browsing a folder")
    Work.DELEGATE -> tr("Menjalankan subagent", "Running a subagent")
    Work.IMAGE -> tr("Memeriksa gambar", "Inspecting an image")
    Work.TOOL -> tr("Menggunakan alat", "Using a tool")
}

@Composable internal fun RunState.headline() = when {
    phase == RunPhase.RECONNECTING -> tr("Menyambung kembali…", "Reconnecting…")
    phase == RunPhase.CHECKING -> tr("Memeriksa koneksi…", "Checking connection…")
    phase == RunPhase.SUBMITTING -> tr("Mengirim tugas…", "Sending task…")
    phase == RunPhase.DECIDING -> tr("Mengirim keputusan…", "Sending decision…")
    phase == RunPhase.STOPPING -> tr("Menghentikan tugas…", "Stopping task…")
    question != null -> tr("Menunggu jawaban", "Waiting for your answer")
    approval != null -> tr("Menunggu izin", "Awaiting approval")
    needsReview -> tr("Periksa tugas di server", "Check task on server")
    else -> steps.lastOrNull { it.result == Outcome.ACTIVE }?.work?.label() ?: tr("Hermes bekerja…", "Hermes is working…")
}

@Composable internal fun ActivityList(steps: List<RunStep>, live: Boolean = false) {
    if (steps.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val counts = remember(steps) { steps.groupingBy { it.work }.eachCount() }
    val summary = counts.entries.take(2).map { (work, n) ->
        when (work) {
            Work.TERMINAL -> tr("$n perintah", "$n command${if (n == 1) "" else "s"}")
            Work.READ -> tr("$n pembacaan berkas", "$n file read${if (n == 1) "" else "s"}")
            Work.WRITE -> tr("$n edit berkas", "$n file edit${if (n == 1) "" else "s"}")
            Work.WEB -> tr("$n pencarian web", "$n web search${if (n == 1) "" else "es"}")
            else -> "$n × ${work.label()}"
        }
    }.joinToString(" · ")
    val other = counts.values.drop(2).sum()
    val failed = steps.count { it.result == Outcome.FAILED }
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp).testTag("agent_activity")) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { expanded = !expanded }
            .testTag("toggle_activity").heightIn(min = 44.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (live && steps.any { it.result == Outcome.ACTIVE }) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else MiniArt(R.drawable.pal_check_tool, size = 23)
            Text(summary + if (other > 0) " · +$other" else "", Modifier.weight(1f), maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (failed > 0) Text(tr("$failed gagal", "$failed failed"), style = MaterialTheme.typography.labelMedium, color = colors.error)
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                tr("Detail aktivitas", "Activity details"), tint = com.example.ui.components.Lilac)
        }
        if (expanded) {
            steps.forEach { step ->
                Row(Modifier.fillMaxWidth().padding(start = 15.dp, end = 14.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val icon = when (step.work) {
                        Work.TERMINAL -> Icons.Default.Terminal
                        Work.SKILL -> Icons.AutoMirrored.Filled.MenuBook
                        Work.IMAGE -> Icons.Default.Photo
                        Work.READ -> Icons.Default.Description
                        Work.WRITE -> Icons.Default.Edit
                        Work.WEB -> Icons.Default.Language
                        Work.SEARCH -> Icons.Default.Search
                        Work.FOLDER -> Icons.Default.Folder
                        else -> Icons.Default.AutoAwesome
                    }
                    val tint = when (step.work) {
                        Work.TERMINAL, Work.WRITE -> com.example.ui.components.Mint
                        Work.SKILL, Work.WEB -> com.example.ui.components.Lilac
                        Work.FOLDER, Work.SEARCH -> com.example.ui.components.Gold
                        else -> colors.primary
                    }
                    Icon(icon, null, Modifier.size(18.dp), tint = tint)
                    Column(Modifier.weight(1f)) {
                        Text(step.work.label(), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                        if (step.detail.isNotEmpty()) Text(step.detail, fontFamily = FontFamily.Monospace,
                            color = colors.onSurfaceVariant, fontSize = 12.sp)
                    }
                    when (step.result) {
                        Outcome.ACTIVE -> CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                        Outcome.DONE -> Icon(Icons.Default.Check, tr("Selesai", "Done"), Modifier.size(18.dp), tint = colors.primary)
                        Outcome.FAILED -> Icon(Icons.Default.ErrorOutline, tr("Gagal", "Failed"), Modifier.size(18.dp), tint = colors.error)
                        Outcome.UNKNOWN -> Text(tr("Tak diketahui", "Unknown"), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable internal fun RunControls(state: RunState, review: (RunApproval) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val prompt = state.approval
    if (prompt != null) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainerHigh)
            .padding(14.dp).testTag("run_approval"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CompanionArt(Pal.Shield, Modifier.size(32.dp))
                Spacer(Modifier.width(8.dp))
                Text(tr("Hermes meminta izin", "Hermes needs approval"), fontWeight = FontWeight.Bold)
            }
            Text(tr("Tinjau perintah sebelum memberi izin satu kali.", "Review the command before allowing it once."),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            FilledTonalButton({ review(prompt) }, Modifier.fillMaxWidth().testTag("review_action")) { Text(tr("Tinjau permintaan", "Review request")) }
        }
    } else if (state.needsReview && state.question == null) Text(tr("Kontrol ini belum bisa ditampilkan. Periksa langsung di server.",
        "This request can't be shown here. Check the server."), style = MaterialTheme.typography.bodySmall)
}

@Composable internal fun ReviewApproval(prompt: RunApproval, close: () -> Unit, allowOnce: Boolean = true, decide: (Boolean) -> Unit) {
    ChatReview(Pal.Shield, tr("Izinkan tindakan?", "Allow this action?"),
        tr("Hermes akan menjalankan perintah dengan izin agent di server.", "Hermes will run this with its server permissions."),
        close, tr("Izinkan sekali", "Allow once"), { decide(true) }, enabled = allowOnce && prompt.once && prompt.command != null,
        secondary = tr("Tolak", "Deny"), decline = { decide(false) }, tag = "approve_once", cancelTag = "deny_once") {
        prompt.command?.let { CommandText(it) }
        if (!prompt.once || prompt.command == null) Text(tr("Periksa permintaan ini di server.", "Check this request on the server."))
    }
}

@Composable internal fun CompactReview(draft: CompactDraft, close: () -> Unit, apply: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(tr("Ringkas konteks chat?", "Compact chat context?")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("${draft.count} pesan → 1 ringkasan · ${draft.before} → ${draft.excerpt.length} karakter",
                    "${draft.count} messages → 1 summary · ${draft.before} → ${draft.excerpt.length} characters"), fontWeight = FontWeight.SemiBold)
                Text(tr("HP mengambil cuplikan awal dan akhir pesan untuk konteks berikutnya. Detail bisa terlewat. Riwayat asli tetap ada dan belum ada pesan yang dikirim.",
                    "Your phone keeps excerpts from the beginning and end of messages for future context. Details can be lost. Your history stays intact. Nothing has been sent."))
                Text(draft.excerpt, style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { Button(apply, Modifier.testTag("compact_apply")) { Text(tr("Pakai ringkasan", "Use summary")) } },
        dismissButton = { TextButton(close) { Text(tr("Batal", "Cancel")) } })
}
