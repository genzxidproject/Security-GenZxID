package com.example.ui.terminal

import com.example.ui.components.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.ConnectionProfile
import com.example.data.model.CustomSnippet
import com.example.data.model.ServerConfig
import com.example.data.preferences.AppPreferences
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshBackgroundPolicy
import com.example.data.ssh.tmuxTab
import com.example.data.ssh.SshStop
import com.example.data.ssh.SshTerminalManager
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalConnectionState
import com.example.data.ssh.TmuxStore
import com.example.data.ssh.TmuxTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.ui.i18n.tr
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collect

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
    terminalManager: SshTerminalManager,
    serverConfig: ServerConfig,
    encryptedStorage: EncryptedStorage? = null,
    modifier: Modifier = Modifier,
    preferences: AppPreferences = AppPreferences(),
    onPreferencesChange: (AppPreferences) -> Unit = {},
    onOpenConnections: () -> Unit = {},
    isTabActive: Boolean = true,
    commandToReview: CustomSnippet? = null,
    onCommandOpened: () -> Unit = {},
    savedProfiles: List<ConnectionProfile> = emptyList(),
    onOpenFiles: (() -> Unit)? = null,
    onExpanded: (Boolean) -> Unit = {},
    openRequest: Int = 0
) {
    val appColors = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = ShellTheme, typography = MaterialTheme.typography) {
    val context = LocalContext.current
    val session by terminalManager.activeSession.collectAsState()
    val sessions by terminalManager.sessions.collectAsState()
    val phoneHome = remember(context) { context.filesDir.resolve("home") }
    val localTitle = tr("HP", "Device")
    val state by session.connectionState.collectAsState()
    val reconnectAttempt by session.reconnectAttempt.collectAsState()
    val route by terminalManager.network.state.collectAsState()
    var view by remember { mutableStateOf<TerminalView?>(null) }
    var ctrl by remember(session.id) { mutableStateOf(false) }
    var alt by remember(session.id) { mutableStateOf(false) }
    var scrolled by remember(session.id) { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<TerminalSheet?>(null) }
    val shortcutStore = remember(context) { TerminalShortcutStore(context) }
    var shortcuts by remember(shortcutStore) { mutableStateOf(shortcutStore.read()) }
    var showHosts by remember { mutableStateOf(false) }
    val launcher = sessions.isNotEmpty() && state is TerminalConnectionState.Disconnected && session.isNewSession
    val ime = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var browsing by remember(session.id, openRequest) { mutableStateOf(false) }
    val working = !launcher && sessions.isNotEmpty() && !browsing
    SideEffect { onExpanded(working || showHosts) }
    var recentHosts by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(session.id, state, savedProfiles) {
        if (state is TerminalConnectionState.Connected && session.lastConfig != null) {
            val id = savedProfiles.find { it.config == session.lastConfig }?.id ?: return@LaunchedEffect
            recentHosts = (listOf(id) + recentHosts.filterNot { it == id }).take(4)
        }
    }
    var tool by remember(session.id, isTabActive, working) { mutableStateOf<Tool?>(null) }
    fun dismissInput() {
        focus.clearFocus()
        ime?.hide()
        view?.hideKeyboard()
        ctrl = false
        alt = false
    }
    fun openTools(next: Tool) {
        dismissInput()
        tool = next
    }
    fun typeInTerminal() {
        focus.clearFocus()
        tool = null
        view?.showKeyboard()
    }
    LaunchedEffect(isTabActive, working, preferences.extraKeys) {
        if (!isTabActive || !working || !preferences.extraKeys) { ctrl = false; alt = false }
    }
    var clearOutput by remember { mutableStateOf(false) }
    var snippets by remember(encryptedStorage) { mutableStateOf<List<CustomSnippet>?>(null) }
    var showPreferences by remember { mutableStateOf(false) }
    var draftSnippet by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tool, encryptedStorage) {
        if ((tool == Tool.SNIPPETS || tool == Tool.HISTORY) && snippets == null) {
            snippets = if (encryptedStorage == null) CustomSnippet.getDefaultSnippets()
                else withContext(Dispatchers.IO) { encryptedStorage.loadCustomSnippets() }
        }
    }
    var editingSnippet by remember { mutableStateOf<CustomSnippet?>(null) }
    var editSnippet by remember { mutableStateOf(false) }
    var snippetName by remember { mutableStateOf("") }
    var snippetCommand by remember { mutableStateOf("") }
    var draftTarget by remember { mutableStateOf<SshTerminalSession?>(null) }
    var draft by remember { mutableStateOf("") }
    var pasteDraft by remember { mutableStateOf(false) }
    var search by remember(session.id) { mutableStateOf(false) }
    var query by remember(session.id) { mutableStateOf("") }
    var matches by remember(session.id) { mutableStateOf(emptyList<TerminalMatch>()) }
    var matchIndex by remember(session.id) { mutableStateOf(0) }
    var refreshSearch by remember { mutableIntStateOf(0) }

    var selectionAnchor by remember(session.id) { mutableStateOf<SelectionAnchor?>(null) }
    var selecting by remember(session.id) { mutableStateOf(false) }
    fun closeSearch() {
        search = false
        query = ""
        view?.highlight(null)
        dismissInput()
    }
    fun browse() {
        closeSearch()
        view?.cancelSelection()
        browsing = true
    }
    BackHandler(enabled = isTabActive && (working || showHosts)) {
        when {
            showHosts -> { dismissInput(); showHosts = false }
            selecting -> view?.cancelSelection()
            tool != null -> { dismissInput(); tool = null }
            search -> closeSearch()
            else -> browse()
        }
    }
    LaunchedEffect(commandToReview, isTabActive) {
        if (isTabActive && commandToReview != null) {
            draftTarget = session
            draftSnippet = commandToReview.id
            draft = commandToReview.command
            pasteDraft = false
            onCommandOpened()
        }
    }
    val copied = tr("Disalin", "Copied")
    fun copy(text: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Terminal", text))
        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
    }
    fun paste(text: String) {
        if (state !is TerminalConnectionState.Connected) {
            Toast.makeText(context, "Hubungkan sesi sebelum menempel teks", Toast.LENGTH_SHORT).show()
        } else if (preferences.previewPaste || text.contains('\n') || text.contains('\r')) {
            draftSnippet = null; draftTarget = session; draft = text; pasteDraft = true
        } else { view?.scrollToLatest(); session.engine.paste(text) }
    }
    fun review(snippet: CustomSnippet) {
        dismissInput()
        draftSnippet = snippet.id
        draftTarget = session
        draft = snippet.command
        pasteDraft = false
        tool = null
    }
    fun newSession() {
        closeSearch()
        view?.cancelSelection()
        showHosts = true
    }
    val tmuxStore = remember(context) { TmuxStore(context) }
    var tmuxEnabled by remember(tmuxStore) { mutableStateOf(tmuxStore.enabled) }
    DisposableEffect(tmuxStore) {
        val prefs = SshBackgroundPolicy.preferences(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> tmuxEnabled = tmuxStore.enabled }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // A retained LazyColumn can move the same two profile IDs while Terminal is hidden.
    // Never replace the click destination when the active profile changes.
    var pendingHost by remember { mutableStateOf<ConnectionProfile?>(null) }
    DisposableEffect(session.id, serverConfig, savedProfiles, tmuxEnabled, isTabActive) {
        onDispose { pendingHost = null }
    }
    var endTab by remember(isTabActive, tmuxEnabled) { mutableStateOf<SshTerminalSession?>(null) }
    fun removeTmuxTab(target: TmuxTarget) {
        val index = terminalManager.sessions.value.indexOfFirst { it.tmuxTarget == target }
        if (index >= 0) terminalManager.closeSession(index)
    }
    fun returnToTab(host: ConnectionProfile, tab: SshTerminalSession) {
        val index = terminalManager.sessions.value.indexOf(tab)
        if (index < 0) return
        pendingHost = null
        terminalManager.selectSession(index)
        if (!tab.isRunning) tab.connect(host.config)
        browsing = false
        showHosts = false
    }
    fun startHost(host: ConnectionProfile, persistent: Boolean, saved: TmuxTarget? = null) {
        val tabs = terminalManager.sessions.value
        if (persistent) {
            if (!tmuxStore.enabled) return
            tabs.tmuxTab(host.config, saved)?.let { return returnToTab(host, it) }
        }
        val empty = tabs.firstOrNull { it.isNewSession && !it.isRunning }
        if (empty == null && tabs.size >= 5) { pendingHost = host; return }
        pendingHost = null
        val tab = if (empty == null) terminalManager.createSession(title = host.name) else empty.also {
            terminalManager.selectSession(tabs.indexOf(it))
            it.setTitle(host.name)
        }
        if (persistent) tab.connectTmux(host.config, tmuxStore, saved) else tab.connect(host.config)
        browsing = false
        showHosts = false
    }
    val chooseHost by rememberUpdatedState<(ConnectionProfile) -> Unit> { host ->
        if (isTabActive && pendingHost == null) {
            dismissInput()
            if (tmuxStore.enabled) pendingHost = host else startHost(host, persistent = false)
        }
    }
    fun sendKey(code: Int, extra: Int = 0) {
        val modifiers = extra or (if (ctrl) com.termux.terminal.KeyHandler.KEYMOD_CTRL else 0) or
            (if (alt) com.termux.terminal.KeyHandler.KEYMOD_ALT else 0)
        view?.scrollToLatest()
        session.engine.key(code, modifiers)
        ctrl = false
        alt = false
    }
    fun reverseTab() = sendKey(KeyEvent.KEYCODE_TAB, com.termux.terminal.KeyHandler.KEYMOD_SHIFT)
    fun interrupt() { ctrl = false; alt = false; session.sendKeyCtrlC() }
    LaunchedEffect(query, session.id, refreshSearch, isTabActive, search) {
        if (!isTabActive || !search || query.isEmpty()) {
            matches = emptyList()
            view?.highlight(null)
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(100)
        matches = withContext(Dispatchers.Default) { TerminalTextSearch.find(session.engine, query) }
        matchIndex = 0
        view?.highlight(matches.firstOrNull())
    }
    val status = when (val connection = state) {
        is TerminalConnectionState.Connected -> if (session.isLocal) tr("Terminal HP", "Device terminal") else "${connection.user}@${connection.host}"
        is TerminalConnectionState.Connecting -> when {
            reconnectAttempt > 0 && route?.online == false -> tr("Menunggu jaringan ($reconnectAttempt/6)", "Waiting for network ($reconnectAttempt/6)")
            reconnectAttempt > 0 -> tr("Menyambung ulang SSH ($reconnectAttempt/6)", "Retrying SSH ($reconnectAttempt/6)")
            session.usesTmux -> tr("Memeriksa SSH dan tmux…", "Checking SSH and tmux…")
            else -> tr("Menghubungkan…", "Connecting…")
        }
        is TerminalConnectionState.Error -> tr("Koneksi gagal", "Connection failed")
        else -> when {
            session.isLocal -> tr("Shell HP ditutup", "Device shell closed")
            session.lastStop == SshStop.EXIT && session.usesTmux -> tr("tmux dilepas atau sesi selesai.", "tmux detached or the session ended.")
            else -> {
                val reason = when (session.lastStop) {
                    SshStop.BACKGROUND -> tr("SSH putus otomatis di latar belakang.", "SSH disconnected automatically in the background.")
                    SshStop.REMOVED -> tr("SSH diputus saat aplikasi disapu.", "SSH disconnected when the app was swiped away.")
                    SshStop.EXIT -> tr("Shell selesai.", "Shell exited.")
                    else -> tr("SSH terputus.", "SSH disconnected.")
                }
                reason + " " + if (session.tmuxName != null) tr("Lanjutkan jika sesi masih ada.", "Resume if the session still exists.")
                    else tr("Sambung ulang membuka shell baru.", "Reconnecting opens a new shell.")
            }
        }
    }
    val connected = state is TerminalConnectionState.Connected
    var historyRows by remember(session.id, state, isTabActive, working) { mutableIntStateOf(0) }
    fun openHistory(rows: Int) {
        if (connected && session.tmuxTarget != null && historyRows == 0 && isTabActive && working && !showHosts) {
            dismissInput()
            tool = null
            historyRows = rows
        }
    }
    if (historyRows > 0) TmuxHistory(preferences, historyRows, session::tmuxHistory) { historyRows = 0 }
    Box(modifier.fillMaxSize().background(ShellCanvas)) {
    Column(Modifier.fillMaxSize()) {
        if (sessions.isEmpty() && !showHosts) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CompanionArt(Pal.Terminal, Modifier.size(100.dp))
                Text(tr("Belum ada sesi terminal", "No terminal sessions"), color = ShellInk, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 16.dp))
                Button(onClick = ::newSession, modifier = Modifier.testTag("open_terminal_session")) { Text(tr("Buka sesi", "Open session")) }
            }
        } else {
            if (working && search) {
                TerminalSearch(query, { query = it }, matchIndex, matches.size,
                    onMove = { delta ->
                        matchIndex = (matchIndex + delta + matches.size) % matches.size
                        view?.highlight(matches[matchIndex])
                    }, onClose = ::closeSearch)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (!launcher && sessions.isNotEmpty()) TerminalCanvas(session, preferences, isTabActive && working && !showHosts && historyRows == 0, ctrl, alt,
                    onModifiersUsed = { ctrl = false; alt = false }, onView = { view = it },
                    onSelection = { selecting = it }, onAnchor = { selectionAnchor = it }, onScrolled = { scrolled = it },
                    onFontSize = { onPreferencesChange(preferences.copy(terminalFontSize = it)) },
                    onPaste = ::paste, onTap = { tool = null }, onHistory = ::openHistory, modifier = if (working) Modifier.fillMaxSize() else Modifier.size(0.dp))
                if (selecting && working) selectionAnchor?.let { anchor ->
                    SelectionActions(anchor, onCopy = {
                        view?.copySelection()
                        if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                    }, onPaste = { view?.cancelSelection(); view?.requestPaste() }, onAll = { view?.selectAll() })
                }
                if ((!working || showHosts) && (pendingHost == null || !showHosts)) {
                    val resume = if (browsing && !showHosts && sessions.isNotEmpty()) session else null
                    MaterialTheme(colorScheme = appColors) {
                        HostLibrary(savedProfiles, serverConfig, showHosts, resume, sessions.size < 5, recentHosts,
                            onResume = { browsing = false }, onDismiss = { dismissInput(); showHosts = false },
                            onConnect = { chooseHost(it) },
                            onTmux = if (tmuxEnabled) { host -> chooseHost(host) } else null,
                            onConfigure = {
                                if (resume != null) newSession() else { dismissInput(); showHosts = false; onOpenConnections() }
                            }, onLocal = {
                                dismissInput()
                                if (!showHosts || sessions.size < 5) {
                                    val titles = sessions.map { it.title.value }
                                    val number = (1..5).first { "$localTitle $it" !in titles }
                                    if (showHosts) terminalManager.createSession(title = "$localTitle $number")
                                    else session.setTitle("$localTitle $number")
                                    terminalManager.startLocal(phoneHome)
                                }
                                browsing = false
                                showHosts = false
                            }, onSettings = { dismissInput(); showPreferences = true },
                            onFiles = onOpenFiles?.let { open -> { dismissInput(); showHosts = false; open() } })
                    }
                } else if (scrolled && !selecting) {
                    FilledTonalButton(onClick = { view?.scrollToLatest() }, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).testTag("terminal_latest")) {
                        Icon(Icons.Default.KeyboardArrowDown, null)
                        Text(tr("Terbaru", "Latest"))
                    }
                }
            }
            if (working) {
                val tmuxError = session.usesTmux && state is TerminalConnectionState.Error
                val missing = tmuxError && session.tmuxUnavailable
                var showHelp by remember(session.id, state) { mutableStateOf(missing) }
                if (missing && showHelp && isTabActive) session.lastConfig?.let { host ->
                    MaterialTheme(colorScheme = appColors) {
                        TmuxHelp(host, onDismiss = { showHelp = false },
                            onPlain = { showHelp = false; session.openPlainShell() },
                            onRetry = { showHelp = false; session.connect(host) })
                    }
                }
                if (tmuxError) Text((state as TerminalConnectionState.Error).message,
                    Modifier.fillMaxWidth().background(ShellPanel).padding(horizontal = 12.dp, vertical = 4.dp),
                    color = ShellMuted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (!connected) Row(Modifier.fillMaxWidth().background(ShellPanel).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (reconnectAttempt > 0 && state is TerminalConnectionState.Connecting) {
                        Icon(if (route?.online == false) Icons.Default.WifiOff else Icons.Default.Refresh,
                            null, Modifier.size(18.dp), tint = Gold)
                        Spacer(Modifier.width(8.dp))
                    }
                    if (tmuxError) {
                        TextButton(onClick = { session.openPlainShell() }, Modifier.testTag("tmux_plain_fallback")) {
                            Text(tr("SSH biasa", "Plain SSH"))
                        }
                        if (missing) TextButton({ showHelp = true }, Modifier.testTag("tmux_help")) {
                            Text(tr("Panduan", "Guide"))
                        }
                        Spacer(Modifier.weight(1f))
                    } else Text((state as? TerminalConnectionState.Error)?.message ?: status, color = ShellMuted, fontSize = 12.sp,
                        lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (state is TerminalConnectionState.Connecting) {
                        TextButton(onClick = { session.disconnect() }) { Text(tr("Batal", "Cancel")) }
                    } else TextButton(onClick = {
                        val target = session.lastConfig
                        if (target != null) session.connect(target) else if (session.isLocal) terminalManager.startLocal(phoneHome)
                    }, modifier = Modifier.testTag(if (session.isLocal) "reopen_local_session" else "connect_ssh_button")) {
                        Text(when {
                            session.isLocal -> tr("Buka lagi", "Reopen")
                            missing -> tr("Cek lagi", "Retry")
                            session.tmuxName != null -> tr("Lanjutkan tmux", "Resume tmux")
                            else -> tr("Sambung ulang", "Reconnect")
                        })
                    }
                }
                SessionRail(sessions, session, onBack = ::browse, onPick = { dismissInput(); sheet = TerminalSheet.Sessions },
                    onSelect = terminalManager::selectSession, onClose = { dismissInput(); sheet = TerminalSheet.Action(session.id, close = true) }, onNew = ::newSession,
                    tools = tool != null, onToggle = {
                        if (tool != null) typeInTerminal() else {
                            if (search) closeSearch()
                            openTools(if (preferences.extraKeys) Tool.KEYS else Tool.SNIPPETS)
                        }
                    })
                Column(Modifier.fillMaxWidth().background(ShellPanel, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))) {
                    val page = tool
                    if (page != null) ToolTray(page, ::openTools, ::typeInTerminal, onEdit = { sheet = TerminalSheet.Shortcuts }) {
                        when (page) {
                            Tool.KEYS -> KeyGrid(ctrl, alt, { ctrl = !ctrl }, { alt = !alt }, { sendKey(it) }, ::reverseTab, ::interrupt)
                            Tool.APPEARANCE -> TerminalAppearance(preferences, onPreferencesChange)
                            Tool.SNIPPETS -> snippets?.let { list ->
                                SnippetTray(list, ::review, onEdit = { snippet ->
                                    dismissInput()
                                    editingSnippet = snippet
                                    snippetName = snippet?.name.orEmpty()
                                    snippetCommand = snippet?.command.orEmpty()
                                    editSnippet = true
                                }, onDelete = { snippet ->
                                    val updated = list.filterNot { it.id == snippet.id }
                                    encryptedStorage?.saveAllSnippets(updated)
                                    snippets = updated
                                })
                            } ?: Text(tr("Memuat…", "Loading…"), color = ShellMuted, modifier = Modifier.padding(16.dp))
                            Tool.HISTORY -> snippets?.let { list ->
                                TerminalHistory(session, list, ::review,
                                    onPrevious = { sendKey(KeyEvent.KEYCODE_DPAD_UP) },
                                    onNext = { sendKey(KeyEvent.KEYCODE_DPAD_DOWN) },
                                    onBrowse = { openTools(Tool.SNIPPETS) })
                            } ?: Text(tr("Memuat…", "Loading…"), color = ShellMuted, modifier = Modifier.padding(16.dp))
                        }
                    } else ShortcutStrip(shortcuts, preferences.extraKeys, ctrl, alt, { ctrl = !ctrl }, { alt = !alt },
                        { sendKey(it) }, ::reverseTab, ::interrupt, menu = { dismissInput(); sheet = TerminalSheet.Menu },
                        compose = { draftSnippet = null; draftTarget = session; draft = ""; pasteDraft = false },
                        paste = { view?.requestPaste() }, search = { if (search) refreshSearch++ else search = true },
                        searching = search, snippets = { openTools(Tool.SNIPPETS) })
                }
            }
        }
    }
    }
    if (isTabActive) pendingHost?.let { host ->
        MaterialTheme(colorScheme = appColors) {
            TmuxPicker(host.config, tmuxStore, sessions, onDismiss = { pendingHost = null },
                onSelect = { tab -> returnToTab(host, tab) },
                onStart = { startHost(host, persistent = true, saved = it) },
                onPlain = { startHost(host, persistent = false) },
                onRemoved = ::removeTmuxTab)
        }
    }
    endTab?.let { tab ->
        val target = tab.tmuxTarget
        val host = tab.lastConfig
        if (target != null && host != null && tab in sessions) MaterialTheme(colorScheme = appColors) {
            val tabTitle by tab.title.collectAsState()
            val removal = TmuxRemoval(target, "$tabTitle · ${target.name.takeLast(6)}", localOnly = false)
            ConfirmRemoval(removal, host, tmuxStore, onCancel = { endTab = null }, onDone = {
                endTab = null
                removeTmuxTab(target)
            })
        }
    }
    if (showPreferences && isTabActive) MaterialTheme(colorScheme = appColors) {
        ModalBottomSheet(onDismissRequest = { showPreferences = false },
            containerColor = appColors.background, contentColor = appColors.onSurface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
                .padding(bottom = 18.dp).testTag("terminal_preferences_sheet")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Pengaturan terminal", "Terminal settings"), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    IconButton({ showPreferences = false }, Modifier.testTag("close_terminal_preferences")) {
                        Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = ShellTheme.error)
                    }
                }
                val pickHost: () -> Unit = {
                    showPreferences = false
                    if (working) browse() else if (sessions.isEmpty()) newSession()
                }
                CompositionLocalProvider(com.example.ui.settings.LocalChooseTmuxHost provides pickHost) {
                    com.example.ui.settings.TerminalPreferences(preferences, onPreferencesChange)
                }
            }
        }
    }
    sheet?.let { page ->
        ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = ShellPanel,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            when (page) {
                TerminalSheet.Menu -> {
                    val name by session.title.collectAsState()
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 14.dp)
                        .testTag("terminal_menu"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CompanionArt(Pal.Terminal, Modifier.size(62.dp), session.id)
                            Column(Modifier.weight(1f)) {
                                Text(name, fontWeight = FontWeight.Bold, color = ShellInk, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(when {
                                    session.isLocal -> tr("Terminal HP · Shell Android", "Device terminal · Android shell")
                                    session.usesTmux -> "SSH · tmux"
                                    else -> tr("Sesi terminal SSH", "SSH terminal session")
                                }, color = ShellMuted, fontSize = 13.sp)
                            }
                        }
                        TerminalMenuRow(Icons.Default.Terminal, tr("Kelola sesi", "Manage sessions")) { sheet = TerminalSheet.Sessions }
                        TerminalMenuRow(Icons.Default.Edit, tr("Ganti nama sesi", "Rename session")) { sheet = TerminalSheet.Action(session.id, close = false) }
                        TerminalMenuRow(Icons.Default.Tune, tr("Pengaturan terminal", "Terminal settings")) { sheet = null; showPreferences = true }
                        Spacer(Modifier.height(2.dp))
                        TerminalMenuRow(Icons.Default.ContentCopy, tr("Salin seluruh output", "Copy all output")) {
                            sheet = null
                            copy(synchronized(session.engine.lock) { session.engine.emulator.screen.transcriptText })
                        }
                        TerminalMenuRow(Icons.Default.ClearAll, tr("Bersihkan output", "Clear output")) { sheet = null; clearOutput = true }
                        Spacer(Modifier.height(2.dp))
                        if (tmuxEnabled) session.lastConfig?.let { host ->
                            TerminalMenuRow(Icons.Default.Terminal, tr("Kelola tmux", "Manage tmux"), Modifier.testTag("manage_tmux")) {
                                sheet = null
                                pendingHost = savedProfiles.find { it.config == host } ?: ConnectionProfile("tab", host.sshHost, host)
                            }
                        }
                        session.tmuxName?.let { id ->
                            if (connected) TerminalMenuRow(Icons.Default.History, tr("Riwayat tmux", "tmux history"), Modifier.testTag("tmux_history_menu")) {
                                sheet = null
                                openHistory(5)
                            }
                            TerminalMenuRow(Icons.Default.ContentCopy, tr("Salin ID tmux", "Copy tmux ID")) { copy(id) }
                        }
                        if (connected || state is TerminalConnectionState.Connecting) {
                            TerminalMenuRow(Icons.Default.LinkOff, when {
                                session.isLocal -> tr("Hentikan shell", "Stop shell")
                                !connected -> tr("Batalkan koneksi", "Cancel connection")
                                session.usesTmux -> tr("Lepas tmux dan putuskan SSH", "Detach tmux and disconnect SSH")
                                else -> tr("Putuskan koneksi", "Disconnect")
                            }, danger = true) { sheet = null; session.disconnect() }
                        }
                        TerminalMenuRow(Icons.Default.Close, if (session.usesTmux) tr("Tutup tab", "Close tab") else tr("Tutup sesi", "Close session"), Modifier.testTag("close_terminal_session"), danger = true) {
                            sheet = TerminalSheet.Action(session.id, close = true)
                        }
                    }
                }
                TerminalSheet.Shortcuts -> ShortcutPanel(shortcuts, preferences.extraKeys,
                    onSave = { order -> shortcutStore.save(order); shortcuts = order; tool = null; sheet = null },
                    onCancel = { sheet = null })
                TerminalSheet.Sessions -> SessionPanel(sessions, session,
                    onSelect = { id ->
                        terminalManager.selectSession(terminalManager.sessions.value.indexOfFirst { it.id == id })
                        sheet = null
                    },
                    onAction = { sheet = it }, onAdd = { sheet = null; newSession() },
                    onEndTmux = if (tmuxEnabled) { tab -> sheet = null; endTab = tab } else null)
                is TerminalSheet.Action -> {
                    val target = sessions.find { it.id == page.sessionId }
                    fun finish() { sheet = if (page.fromPanel) TerminalSheet.Sessions else null }
                    if (target == null) {
                        LaunchedEffect(page) { sheet = null }
                    } else SessionActionPanel(target, page.close, onCancel = ::finish,
                        onRename = { name -> target.setTitle(name); finish() },
                        onClose = {
                            val index = terminalManager.sessions.value.indexOfFirst { it.id == page.sessionId }
                            if (index >= 0) terminalManager.closeSession(index)
                            sheet = null
                        })
                }
            }
        }
    }
    if (clearOutput) AlertDialog(onDismissRequest = { clearOutput = false }, title = { Text(tr("Bersihkan output sesi?", "Clear session output?")) }, text = { Text(tr("Riwayat tampilan terminal ini akan dihapus. Proses yang sedang berjalan tidak akan dihentikan.", "The terminal display history will be cleared. Running processes will continue.")) },
        confirmButton = { TextButton(onClick = { session.clearBuffer(); view?.scrollToLatest(); clearOutput = false }) { Text(tr("Bersihkan", "Clear")) } }, dismissButton = { TextButton(onClick = { clearOutput = false }) { Text(tr("Batal", "Cancel")) } })
    draftTarget?.let { target ->
        val targetTitle by target.title.collectAsState()
        val targetState by target.connectionState.collectAsState()
        fun dismissDraft() { draftTarget = null; draft = ""; draftSnippet = null }
        TerminalEditor(
            title = if (pasteDraft) tr("Tinjau teks clipboard", "Review clipboard text") else tr("Susun perintah", "Compose command"),
            action = tr("Sisipkan ke terminal", "Insert into terminal"), enabled = draft.isNotEmpty() && targetState is TerminalConnectionState.Connected,
            onCancel = ::dismissDraft, onConfirm = {
                target.engine.paste(draft)
                draftSnippet?.let(target::rememberSnippet)
                dismissDraft()
                typeInTerminal()
            }
        ) {
            Row(Modifier.background(ShellSelected, FieldShape).padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (target.isLocal) Icons.Default.PhoneAndroid else Icons.Default.Dns, null, Modifier.size(16.dp), tint = ShellAccent)
                Text(if (target.isLocal) tr("Terminal HP · $targetTitle", "Device terminal · $targetTitle") else tr("Sesi: $targetTitle", "Session: $targetTitle"),
                    color = ShellAccent, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
            OutlinedTextField(draft, { draft = it }, label = { Text(tr("Perintah atau teks", "Command or text")) },
                minLines = 3, maxLines = 8, shape = FieldShape,
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = ShellCanvas, unfocusedContainerColor = ShellCanvas,
                    unfocusedBorderColor = ShellKey, focusedTextColor = ShellInk, unfocusedTextColor = ShellInk),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = com.example.ui.theme.TerminalFont),
                modifier = Modifier.fillMaxWidth().testTag("terminal_command_draft"))
            val multiline = draft.contains('\n') || draft.contains('\r')
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (multiline) Icons.Default.Warning else Icons.AutoMirrored.Filled.KeyboardReturn, null, Modifier.size(20.dp),
                    tint = if (multiline) MaterialTheme.colorScheme.error else ShellAccent)
                Text(if (multiline) tr("Teks berisi beberapa baris. Shell dapat menjalankan baris tersebut saat ditempel.",
                "This text contains multiple lines. The shell may execute them when pasted.") else
                tr("Tekan Enter di terminal untuk menjalankan perintah.", "Press Enter in the terminal to run the command."),
                color = if (multiline) MaterialTheme.colorScheme.error else ShellMuted, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
    if (editSnippet) TerminalEditor(
        title = if (editingSnippet == null) tr("Tambah perintah", "Add command") else tr("Ubah perintah", "Edit command"),
        action = tr("Simpan", "Save"), enabled = snippetName.isNotBlank() && snippetCommand.isNotBlank(),
        onCancel = { editSnippet = false }, onConfirm = {
            val next = (editingSnippet ?: CustomSnippet(name = snippetName, command = snippetCommand))
                .copy(name = snippetName.trim(), command = snippetCommand)
            val updated = listOf(next) + snippets.orEmpty().filterNot { it.id == next.id }
            encryptedStorage?.saveAllSnippets(updated)
            snippets = updated
            editSnippet = false
        }
    ) {
        OutlinedTextField(snippetName, { snippetName = it }, shape = FieldShape, label = { Text(tr("Nama perintah", "Command name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(snippetCommand, { snippetCommand = it }, shape = FieldShape, label = { Text(tr("Isi perintah", "Command text")) }, minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth())
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TerminalEditor(title: String, action: String, enabled: Boolean, onCancel: () -> Unit,
                           onConfirm: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onCancel, containerColor = ShellPanel,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 14.dp)
            .testTag("terminal_editor"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PanelTitle(Icons.Default.Terminal, title, pal = Pal.Terminal)
            content()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onCancel) { Text(tr("Batal", "Cancel")) }
                Spacer(Modifier.width(8.dp))
                Button(onConfirm, Modifier.weight(1f).springPress(), shape = FieldShape, enabled = enabled) { Text(action) }
            }
        }
    }
}

@Composable
private fun TerminalCanvas(session: SshTerminalSession, preferences: AppPreferences, active: Boolean, ctrl: Boolean, alt: Boolean,
    onModifiersUsed: () -> Unit, onView: (TerminalView) -> Unit, onSelection: (Boolean) -> Unit, onAnchor: (SelectionAnchor?) -> Unit, onScrolled: (Boolean) -> Unit,
    onFontSize: (Int) -> Unit, onPaste: (String) -> Unit, onTap: () -> Unit, onHistory: (Int) -> Unit, modifier: Modifier) {
    var terminalView by remember { mutableStateOf<TerminalView?>(null) }
    val owner = LocalLifecycleOwner.current
    val currentView = terminalView
    LaunchedEffect(session, active, currentView, owner) {
        if (!active || currentView == null) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            session.revision.collect { revision -> currentView.invalidateForRevision(revision) }
        }
    }
    AndroidView(factory = { TerminalView(it).also { created -> terminalView = created; onView(created) } }, modifier = modifier.testTag("terminal_canvas"), update = {
        it.onSelectionChanged = onSelection
        it.onSelectionAnchor = onAnchor
        it.onKeyboardRequested = onTap
        it.onTmuxHistory = if (active) onHistory else null
        it.session = session; it.ctrl = ctrl; it.alt = alt
        it.onModifiersUsed = onModifiersUsed; it.onViewportChanged = onScrolled
        it.onFontSizeChanged = onFontSize; it.onPasteRequested = onPaste
        it.applyPreferences(preferences, active)
    })
}
