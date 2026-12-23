package com.example.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.codex.CodexAuthClient
import com.example.data.codex.CodexAuthStore
import com.example.data.codex.CodexBrowserLogin
import com.example.data.codex.CodexCallbackServer
import com.example.data.codex.CodexResponsesClient
import com.example.ui.components.*
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Browser sign-in like the Codex CLI and 9Router: OpenAI redirects to localhost:1455 on this phone.
 * The app catches it automatically; if it cannot (port busy, app paused), the user pastes the URL.
 * Only an opaque local reference reaches the provider configuration.
 */
@Composable
internal fun ChatGptSignInPanel(state: SettingsUiState, viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CodexAuthStore(context.applicationContext) }
    val auth = remember { CodexAuthClient() }
    val profile = state.activeProfileId
    var revision by remember(profile) { mutableIntStateOf(0) }
    val account = remember(profile, state.hermesKey, revision) { store.load(state.hermesKey) }
    var visible by remember(profile) { mutableStateOf(false) }
    var login by remember(profile) { mutableStateOf<CodexBrowserLogin?>(null) }
    var listening by remember(profile) { mutableStateOf(false) }
    var exchanging by remember(profile) { mutableStateOf(false) }
    var pasted by remember(profile) { mutableStateOf("") }
    var error by remember(profile) { mutableStateOf<String?>(null) }
    var waiter by remember(profile) { mutableStateOf<Job?>(null) }
    var exchange by remember(profile) { mutableStateOf<Job?>(null) }
    var confirmLogout by remember { mutableStateOf(false) }
    val latestState by rememberUpdatedState(state)
    val browserError = tr("Browser tidak bisa dibuka. Salin link login lalu buka di browser.", "Unable to open a browser. Copy the sign-in link and open it in a browser.")
    val failedText = tr("Login belum berhasil", "Sign-in did not complete")

    fun stop() {
        waiter?.cancel(); waiter = null
        exchange?.cancel(); exchange = null
        listening = false
        exchanging = false
    }
    fun cancel() {
        stop()
        login = null
        pasted = ""
        visible = false
    }
    // Closing settings or switching profile invalidates this attempt, including a late success.
    DisposableEffect(profile) { onDispose { waiter?.cancel(); exchange?.cancel() } }
    LaunchedEffect(profile) {
        if (latestState.hermesKey.isBlank()) store.reference(profile)?.let { viewModel.useChatGptSession(it) }
    }

    fun openBrowser(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { error = browserError }
    }

    fun finish(callback: String) {
        val attempt = login ?: return
        if (exchanging) return
        exchanging = true
        error = null
        waiter?.cancel(); waiter = null
        listening = false
        exchange = scope.launch {
            var savedReference: String? = null
            try {
                val credentials = auth.finishBrowserLogin(attempt, callback)
                ensureActive()
                if (latestState.activeProfileId != profile || latestState.hermesProvider != "chatgpt") return@launch
                val reference = store.save(profile, credentials)
                savedReference = reference
                ensureActive()
                if (latestState.activeProfileId != profile || latestState.hermesProvider != "chatgpt") {
                    store.clear(reference)
                    return@launch
                }
                viewModel.useChatGptSession(reference)
                revision++
                savedReference = null
                visible = false
                login = null
                pasted = ""
                // Model discovery is read-only. A failure still leaves the account connected for a manual choice.
                val models = CodexResponsesClient(store, auth).listModels(reference).getOrNull().orEmpty()
                ensureActive()
                viewModel.useChatGptModels(profile, reference, models)
            } catch (cancelled: CancellationException) {
                savedReference?.let(store::clear)
                throw cancelled
            } catch (e: Exception) {
                savedReference?.let(store::clear)
                // The code is single-use: a failed exchange needs a fresh attempt.
                login = null
                error = "$failedText: ${e.message.orEmpty().take(200)}"
            } finally {
                exchanging = false
            }
        }
    }

    fun start() {
        stop()
        error = null
        pasted = ""
        val attempt = auth.beginBrowserLogin()
        login = attempt
        visible = true
        val server = CodexCallbackServer()
        val listenFailure = runCatching { server.open() }.exceptionOrNull()
        if (listenFailure == null) {
            listening = true
            waiter = scope.launch {
                try { finish(server.await()) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { listening = false }
            }
        } else error = listenFailure.message
        openBrowser(attempt.authorizeUrl)
    }

    // ---------- Account card ----------
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("chatgpt_sign_in_panel")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MiniArt(R.drawable.logo_openai, size = 40)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("ChatGPT · Codex", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(account?.displayName?.ifBlank { null } ?: tr("Pakai kuota Codex dari langganan ChatGPT", "Use Codex quota from your ChatGPT plan"),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            StatusPill(if (account != null) tr("Tersambung", "Connected") else tr("Belum login", "Signed out"),
                if (account != null) Mint else colors.onSurfaceVariant)
        }
        if (account != null) {
            if (account.planType.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill(tr("Paket ", "Plan ") + account.planType.replaceFirstChar { it.uppercase() }, Lilac)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = ::start, modifier = Modifier.weight(1f).testTag("chatgpt_switch_account"), shape = FieldShape) {
                    Text(tr("Ganti akun", "Switch account"))
                }
                OutlinedButton(onClick = { confirmLogout = true }, modifier = Modifier.weight(1f).testTag("chatgpt_sign_out"), shape = FieldShape) {
                    Text(tr("Keluar", "Sign out"), color = colors.error)
                }
            }
        } else Button(onClick = ::start, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("chatgpt_sign_in"), shape = FieldShape) {
            Text(tr("Login dengan ChatGPT", "Sign in with ChatGPT"), fontWeight = FontWeight.SemiBold)
        }
        Text(tr("Login lewat browser OpenAI, tanpa API key. Sesi terenkripsi di HP ini. Untuk sekarang: chat dan file teks.",
            "Sign in through OpenAI's browser page, no API key. The session is encrypted on this phone. For now: chat and text files."),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }

    if (confirmLogout) AlertDialog(onDismissRequest = { confirmLogout = false },
        title = { Text(tr("Keluar dari ChatGPT?", "Sign out of ChatGPT?")) },
        text = { Text(tr("Sesi akun untuk profil ini dihapus dari HP. Login lagi untuk memakainya.",
            "The account session for this profile is removed from this phone. Sign in again to use it.")) },
        confirmButton = { TextButton(onClick = {
            cancel()
            store.clearProfile(profile)
            viewModel.useChatGptSession("")
            revision++
            confirmLogout = false
        }, modifier = Modifier.testTag("chatgpt_sign_out_confirm")) { Text(tr("Keluar", "Sign out")) } },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(tr("Batal", "Cancel")) } })

    // ---------- Sign-in dialog ----------
    if (visible) FormDialog(onDismissRequest = ::cancel, modifier = Modifier.testTag("chatgpt_sign_in_dialog"),
        title = { PanelTitle(Icons.Default.Dns, tr("Hubungkan ChatGPT", "Connect ChatGPT"), pal = Pal.Chat) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val attempt = login
                Row(Modifier.fillMaxWidth().background(colors.background, FieldShape).padding(14.dp).testTag("chatgpt_login_status"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        exchanging -> { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Coral)
                            Text(tr("Menyambungkan akun…", "Connecting your account…")) }
                        attempt == null -> { MiniArt(R.drawable.pal_refresh, size = 24)
                            Text(tr("Mulai login lagi untuk mencoba ulang.", "Start sign-in again to retry.")) }
                        listening -> { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Coral)
                            Text(tr("Menunggu login di browser…", "Waiting for sign-in in your browser…")) }
                        else -> { MiniArt(R.drawable.pal_paper, size = 24)
                            Text(tr("Tempel URL callback di bawah.", "Paste the callback URL below.")) }
                    }
                }
                if (attempt != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { openBrowser(attempt.authorizeUrl) }, Modifier.weight(1f).testTag("chatgpt_open_browser"), shape = FieldShape) {
                            Text(tr("Buka login", "Open sign-in"))
                        }
                        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(attempt.authorizeUrl)) }, Modifier.testTag("chatgpt_copy_link"), shape = FieldShape) {
                            Text(tr("Salin link", "Copy link"))
                        }
                    }
                    Text(tr("ATAU TEMPEL URL CALLBACK", "OR PASTE THE CALLBACK URL"), style = MaterialTheme.typography.labelMedium,
                        color = Coral, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text(tr("Kalau browser berhenti di halaman localhost:1455, salin URL lengkap dari address bar lalu tempel di sini.",
                        "If the browser stops at a localhost:1455 page, copy the full URL from the address bar and paste it here."),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    OutlinedTextField(pasted, { pasted = it.trim().take(8192) }, Modifier.fillMaxWidth().testTag("chatgpt_callback_input"),
                        singleLine = true, shape = FieldShape, enabled = !exchanging,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        placeholder = { Text("http://localhost:1455/auth/callback?code=…", fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1) },
                        trailingIcon = {
                            IconButton({ clipboard.getText()?.text?.let { pasted = it.trim().take(8192) } }, Modifier.testTag("chatgpt_paste")) {
                                Icon(Icons.Default.ContentPaste, tr("Tempel", "Paste"), tint = Lilac)
                            }
                        })
                }
                error?.let { Text(it, Modifier.testTag("chatgpt_login_error"), color = colors.error, style = MaterialTheme.typography.bodySmall) }
            }
        }, confirmButton = {
            if (login == null) Button(onClick = ::start, shape = FieldShape, modifier = Modifier.testTag("chatgpt_retry")) { Text(tr("Mulai lagi", "Start again")) }
            else Button(onClick = { finish(pasted) }, enabled = pasted.isNotBlank() && !exchanging, shape = FieldShape,
                modifier = Modifier.testTag("chatgpt_connect")) { Text(tr("Hubungkan", "Connect")) }
        }, dismissButton = { TextButton(onClick = ::cancel) { Text(tr("Batal", "Cancel")) } })
}

@Composable
internal fun StatusPill(label: String, tint: Color, modifier: Modifier = Modifier) {
    Row(modifier.background(tint.copy(alpha = .14f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(6.dp).background(tint, RoundedCornerShape(50)))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}
