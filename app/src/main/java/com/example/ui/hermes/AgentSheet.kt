package com.example.ui.hermes

import com.example.R
import com.example.ui.components.MiniArt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.agent.*
import com.example.data.agent.AgentError.Reason
import com.example.data.model.ServerConfig
import com.example.data.security.EncryptedStorage
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr
import kotlinx.coroutines.*

@Composable
internal fun agentError(reason: Reason) = when (reason) {
    Reason.AUTH -> tr("Periksa token atau sandi layanan agent.", "Check the agent service token or password.")
    Reason.SSH -> tr("SSH gagal. Cek profil dan sidik jari server.", "SSH failed. Check the profile and host fingerprint.")
    Reason.RETRY_SSH -> tr("Sambungan SSH belum tersedia. Periksa jaringan ke server.", "SSH is unavailable. Check your network to the server.")
    Reason.STOPPED -> tr("Hermes mengonfirmasi tugas dihentikan.", "Hermes confirmed the task stopped.")
    Reason.INTERRUPTED -> tr("Koneksi terputus saat menunggu balasan. Periksa hasil di server sebelum mengirim ulang.", "Connection lost while waiting. Check the server before sending again.")
    Reason.UNAVAILABLE -> tr("Belum tersambung ke API agent lewat SSH. Cek jaringan dan layanan agent.", "Can't reach the agent API over SSH. Check your network and agent service.")
    Reason.CHANGED -> tr("Tujuan atau obrolan berubah. Pesan antrean tidak dikirim.", "Chat or destination changed. Queued message not sent.")
    Reason.PAYLOAD -> tr("Pesan terlalu besar untuk server ini. Kurangi lampiran atau gunakan File apa saja.", "This request exceeds the server limit. Use fewer attachments or Any file.")
    Reason.BUSY -> tr("Agent sedang sibuk atau mencapai batas. Coba lagi nanti.", "Agent busy or rate limited. Try again later.")
    Reason.INCOMPATIBLE -> tr("API tidak cocok. Periksa versi dan dukungan chat.", "Incompatible API. Check version and chat support.")
    Reason.TIMEOUT -> tr("Waktu tunggu habis. Agent mungkin masih bekerja.", "Timed out. The agent may still be working.")
    Reason.PHOTO -> tr("Gunakan teks atau Markdown untuk OpenCode.", "Use text or Markdown for OpenCode.")
    Reason.TOO_LARGE -> tr("Respons melebihi 2 MB.", "Response exceeds 2 MB.")
    Reason.FAILED -> tr("Agent belum memberi jawaban. Periksa sesi di server sebelum mencoba lagi.", "No reply. Check the server session before retrying.")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSheet(config: ServerConfig, profile: String, storage: EncryptedStorage?, active: AgentConnection?,
    onSetup: () -> Unit, onDismiss: () -> Unit, onUse: (AgentConnection?) -> Unit,
    checkService: suspend (ServerConfig, AgentTarget) -> Discovery = AgentClient::discover,
    connect: suspend (ServerConfig, AgentTarget, String, AgentConnection?) -> AgentConnection = AgentClient::connect) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var kind by remember { mutableStateOf(active?.target?.kind?.takeUnless { it == AgentKind.CODE } ?: AgentKind.HERMES) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var help by remember(kind) { mutableStateOf(false) }
    val saved = remember(kind, revision) { storage?.loadAgent(profile, config, kind) ?: active?.takeIf { it.target.kind == kind } }
    var editPort by remember(kind, revision) { mutableStateOf(false) }
    var port by remember(kind, revision) { mutableStateOf((saved?.target?.port ?: kind.port).toString()) }
    val target = port.toIntOrNull()?.takeIf { it in 1..65535 }?.let { AgentTarget(kind, it) }
    val reusable = saved?.takeIf { it.target == target }
    var secret by remember(kind, port, revision) { mutableStateOf("") }
    var checked by remember(kind, port, revision) { mutableStateOf<Discovery?>(null) }
    var error by remember(kind, port, revision) { mutableStateOf<Reason?>(null) }
    val needsKey = (error ?: checked?.problem) == Reason.AUTH
    val ready = checked?.let { it.problem == null || it.problem == Reason.AUTH } ?: (reusable != null)
    val canConnect = ready && (error == null || error == Reason.AUTH)
    val showKey = needsKey || (canConnect && ((reusable != null && editPort) || secret.isNotEmpty()))
    val access = if (kind == AgentKind.CODE) secret else secret.trim().replaceFirst(Regex("(?i)^Bearer\\s+"), "").trim()
    val useStored = reusable != null && reusable.secret.isNotEmpty() && secret.isEmpty() && error != Reason.AUTH
    val problem = error ?: checked?.problem
    fun submit(endpoint: AgentTarget) {
        if (busy) return
        val connecting = canConnect
        val key = if (useStored) reusable?.secret.orEmpty() else access
        busy = true
        error = null
        scope.launch {
            try {
                if (!connecting) {
                    checked = null
                    checked = checkService(config, endpoint)
                } else {
                    val connection = connect(config, endpoint, key, reusable)
                    currentCoroutineContext().ensureActive()
                    storage?.saveAgent(profile, config, connection)
                    onUse(connection)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: AgentError) {
                error = e.reason
                if (e.reason == Reason.AUTH) {
                    checked = Discovery(endpoint.kind, false, Reason.AUTH)
                    secret = ""
                }
            } catch (_: Exception) { error = Reason.FAILED }
            finally { busy = false }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surface) {
        Column(Modifier.fillMaxWidth().testTag("agent_setup").verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Pilih agent", "Choose agent"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                IconButton(onDismiss) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = com.example.ui.components.Coral) }
            }
            Row(Modifier.fillMaxWidth().selectableGroup().testTag("choose_agent"), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(AgentKind.HERMES, AgentKind.CLAW).forEach { option ->
                    val selected = option == kind
                    val shape = RoundedCornerShape(18.dp)
                    Surface(Modifier.weight(1f).clip(shape).testTag("agent_${option.name}")
                        .selectable(selected, enabled = !busy, role = Role.RadioButton) { kind = option },
                        color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
                        shape = shape, border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, colors.primary) else null) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                CompanionArt(if (option == AgentKind.HERMES) Pal.Chat else Pal.Cloud, Modifier.size(38.dp), selected)
                                if (selected) Icon(Icons.Default.CheckCircle, null, Modifier.size(20.dp), tint = colors.primary)
                            }
                            Text(option.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                            Text(when {
                                option == active?.target?.kind -> tr("Sedang dipakai", "In use")
                                option == AgentKind.HERMES -> tr("Model dan skill", "Models and skills")
                                else -> tr("Lewat gateway", "Via gateway")
                            }, style = MaterialTheme.typography.bodySmall, color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
                        }
                    }
                }
            }
            if (!config.isSshConfigured) {
                Text(tr("Tambahkan server tempat ${kind.label} berjalan. Kalau sudah punya profil SSH, pilih profil itu dulu.",
                    "Add the server running ${kind.label}. If you already have an SSH profile, select it first."))
                Button(onSetup, Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("setup_agent_ssh")) {
                    Text(tr("Atur profil SSH", "Set up SSH profile"))
                }
            } else {
                Surface(color = colors.surfaceContainerHigh, shape = RoundedCornerShape(18.dp)) {
                    Column {
                        Row(Modifier.fillMaxWidth().testTag("agent_server").clickable(enabled = !busy, onClick = onSetup).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MiniArt(R.drawable.pal_server_mini, size = 28)
                            Column(Modifier.weight(1f)) {
                                Text(tr("Server SSH", "SSH server"), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                                Text("${config.sshUser}@${config.sshHost}", fontWeight = FontWeight.SemiBold)
                            }
                            Text(tr("Ganti", "Change"), color = colors.primary)
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
                        Row(Modifier.fillMaxWidth().testTag("agent_port_toggle").clickable(enabled = !busy) { editPort = !editPort }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MiniArt(R.drawable.pal_tune, size = 28)
                            Text(tr("Port API", "API port"), Modifier.weight(1f))
                            Text(port, fontWeight = FontWeight.SemiBold)
                            Icon(if (editPort) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = com.example.ui.components.Lilac)
                        }
                    }
                }
                if (editPort) OutlinedTextField(port, { port = it.filter { c -> c in '0'..'9' }.take(5) },
                    Modifier.fillMaxWidth().testTag("agent_port"), enabled = !busy, isError = target == null,
                    label = { Text(tr("Port API di server", "Server API port")) }, prefix = { Text("127.0.0.1:") }, singleLine = true,
                    supportingText = { Text(if (target == null) tr("Isi angka 1 hingga 65535.", "Enter a number from 1 to 65535.")
                        else tr("Gunakan port API. Port bawaan ${kind.label} adalah ${kind.port}.", "Use the API port. ${kind.label} defaults to ${kind.port}.")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(16.dp))
                val inUse = active?.target == target && target != null && !editPort && secret.isEmpty() && problem == null
                val status = when {
                    busy -> tr("Menghubungi ${kind.label} lewat SSH…", "Contacting ${kind.label} over SSH…")
                    error == Reason.AUTH -> tr("Akses ditolak. Periksa port dan masukkan ulang kunci layanan.", "Access denied. Check the port and re-enter your service credential.")
                    needsKey -> tr("Layanan meminta akses. Pastikan port ini milik ${kind.label}.", "Access required. Verify that this port belongs to ${kind.label}.")
                    problem == Reason.INCOMPATIBLE && kind == AgentKind.HERMES -> tr("Port ini tidak memberi respons API Hermes. Cek apakah ini port dashboard. Coba port API 8642 jika belum diubah.", "This port did not return the Hermes API. Check for a dashboard port. Try 8642 if unchanged.")
                    problem == Reason.UNAVAILABLE && checked?.installed == true -> tr("${kind.label} terpasang. Cek apakah API aktif di port $port dan SSH mengizinkan forwarding.", "${kind.label} is installed. Check the API on port $port and SSH forwarding.")
                    problem == Reason.FAILED || problem == Reason.TIMEOUT -> tr("Belum bisa tersambung. Cek jaringan dan status API, lalu coba lagi.", "Could not connect. Check the network and API status, then retry.")
                    problem != null -> agentError(problem)
                    checked != null -> tr("API ${kind.label} siap digunakan.", "${kind.label} API is ready.")
                    reusable != null -> tr("Koneksi tersimpan di profil ini.", "Connection saved in this profile.")
                    else -> tr("Cek API lokal lewat SSH. Aplikasi tidak mengubah server atau mengirim pesan.", "Check the local API over SSH. No server changes or chat messages.")
                }
                if (!inUse || busy) Text(status, Modifier.testTag("agent_status"), style = MaterialTheme.typography.bodyMedium,
                    color = if (!busy && (error != null || (problem != null && !needsKey))) colors.error else if (checked != null) colors.primary else colors.onSurfaceVariant)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (showKey) {
                    OutlinedTextField(secret, { secret = it.take(4096) }, Modifier.fillMaxWidth().testTag("agent_secret"), enabled = !busy,
                        label = { Text(when (kind) {
                            AgentKind.HERMES -> tr("Kunci Hermes · API_SERVER_KEY", "Hermes key · API_SERVER_KEY")
                            AgentKind.CODE -> tr("Sandi OpenCode", "OpenCode password")
                            AgentKind.CLAW -> tr("Token gateway", "Gateway token")
                        }) },
                        supportingText = { Text(when {
                            useStored -> tr("Kosongkan untuk memakai akses tersimpan.", "Leave blank to reuse saved access.")
                            kind == AgentKind.HERMES -> tr("Gunakan kunci API server Hermes. Simpan kunci provider AI di setelan provider.", "Use the Hermes server key. Keep AI provider keys in provider settings.")
                            kind == AgentKind.CODE -> tr("Gunakan sandi akun opencode.", "Use the password for the opencode account.")
                            else -> tr("Token gateway dapat memberi akses operator.", "A gateway token may grant operator access.")
                        }) }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true, shape = RoundedCornerShape(16.dp))
                }
                if (canConnect && !inUse) Text(tr("Agent dapat memakai alat sesuai izin di server. Akses disimpan terenkripsi untuk profil ini.",
                    "The agent can run tools with its server permissions. Access is encrypted for this profile."),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                if (inUse) Button(onDismiss, Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("return_to_chat"), enabled = !busy) {
                    Text(tr("Kembali ke chat", "Back to chat"))
                } else Button({ target?.let { submit(it) } }, Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag(if (canConnect) "connect_agent" else "find_agents"),
                    enabled = !busy && target != null && (!needsKey || useStored || access.isNotBlank())) {
                    Text(when {
                        canConnect -> tr("Hubungkan ${kind.label}", "Connect ${kind.label}")
                        problem != null -> tr("Coba lagi", "Try again")
                        else -> tr("Cek koneksi", "Check connection")
                    })
                }
            }
            Row(Modifier.fillMaxWidth().testTag("agent_guide").clickable { help = !help }.padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                MiniArt(R.drawable.pal_book, size = 28)
                Text(tr("Cara menghubungkan agent", "How to connect an agent"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Icon(if (help) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = com.example.ui.components.Lilac)
            }
            if (help) ConnectionGuide(kind, target?.port ?: kind.port)
            if (saved != null && (help || editPort)) TextButton({
                storage?.clearAgent(profile, kind)
                if (active?.target?.kind == kind) onUse(null) else revision++
            }, enabled = !busy) { Text(tr("Lupakan akses ${kind.label}", "Forget ${kind.label} access"), color = colors.error) }
        }
    }
}

@Composable
private fun ConnectionGuide(kind: AgentKind, port: Int) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("agent_guide_steps").padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("1   " + tr("Cek profil SSH", "Check the SSH profile"), fontWeight = FontWeight.Bold)
        Text(tr("Pastikan Terminal SSH bisa masuk ke server agent. Pencarian hanya memeriksa aplikasi dan API lokal, tanpa memasang atau menyalakan layanan.",
            "Check that SSH Terminal reaches your agent host. Discovery checks local apps and APIs without installing or starting anything."), style = MaterialTheme.typography.bodyMedium)
        Text("2   " + tr("Siapkan", "Prepare") + " ${kind.label}", fontWeight = FontWeight.Bold)
        when (kind) {
            AgentKind.HERMES -> {
                Text(tr("Di Terminal SSH, cek API, bukan port dashboard. Perintah ini hanya membaca status.",
                    "Check the API in SSH Terminal, not the dashboard port. This command only reads status."), style = MaterialTheme.typography.bodyMedium)
                Surface(color = colors.background, shape = RoundedCornerShape(14.dp)) {
                    SelectionContainer { Text("curl -sS --max-time 5 http://127.0.0.1:$port/health", Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                }
                Text(tr("Jika gagal, cek hermes gateway status dan port. Untuk instalasi native, atur API_SERVER_KEY di profil Hermes, aktifkan API_SERVER_ENABLED, lalu mulai ulang gateway saat aman. Untuk Docker, pastikan port API tersedia di localhost host SSH.",
                    "If unreachable, check hermes gateway status and the port. For native installs set API_SERVER_KEY in your Hermes profile, enable API_SERVER_ENABLED and restart the gateway when safe. With Docker, expose the API to the SSH host’s loopback only."), style = MaterialTheme.typography.bodyMedium)
            }
            AgentKind.CODE -> Text(tr("Pastikan API OpenCode v2 berjalan di localhost:$port. Jika login aktif, gunakan sandi server untuk akun opencode.",
                "Check that the OpenCode v2 API is running on localhost:$port. For authentication use the server password for opencode."))
            AgentKind.CLAW -> Text(tr("Aktifkan Chat Completions di gateway OpenClaw. Periksa port $port dan token gateway, bukan kunci model.",
                "Enable Chat Completions on the OpenClaw gateway. Check port $port and use its gateway token, not a model key."))
        }
        Text("3   " + tr("Cek koneksi, lalu hubungkan", "Check the connection, then connect"), fontWeight = FontWeight.Bold)
        Text(tr("Pilih layanan dan cek port. Jika diminta, isi token layanan tanpa awalan Bearer atau sandi layanan. Jangan masukkan kunci provider AI. Ketuk Hubungkan dan coba kirim pesan.",
            "Select the service and verify its port. When prompted, enter its token without Bearer or its password, not your AI provider key. Tap Connect and try sending a message."), style = MaterialTheme.typography.bodyMedium)
    }
}
