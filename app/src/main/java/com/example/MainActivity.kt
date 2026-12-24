package com.example

import com.example.ui.components.*
import androidx.compose.foundation.layout.aspectRatio
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.ssh.SshBackgroundPolicy
import com.example.data.ssh.SshTerminalManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import com.example.ui.home.HomeScreen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.example.data.model.ConnectionProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Forum
import androidx.activity.SystemBarStyle
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import com.example.data.hermes.ChatMessage
import com.example.data.hermes.HermesApiClient
import com.example.data.security.BiometricAuthHelper
import com.example.data.security.EncryptedStorage
import com.example.data.sftp.SftpManager
import com.example.data.ssh.SshNotifications
import com.example.data.ssh.SshSessionHost
import com.example.data.ssh.TerminalConnectionState
import com.example.data.ssh.terminalStatus
import com.example.data.worker.ServerHealthWorker
import com.example.ui.files.FilesScreen
import com.example.ui.hermes.HermesChatScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.UpdateOfferDialog
import com.example.ui.terminal.TerminalScreen
import com.example.ui.theme.BurntOrange
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.NavyDarkBackground
import com.example.ui.theme.TerminalGreen
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.IsDarkAppearance
import com.example.ui.theme.obsidianBackdrop
import com.example.R
import com.example.ui.theme.resolveDarkAppearance
import kotlinx.coroutines.launch
import com.example.ui.i18n.tr
import com.example.ui.navigation.LiquidGlassBottomNav
import com.example.ui.navigation.navigationPage
import com.example.ui.navigation.rememberNavigationAnimationsEnabled
import com.example.ui.navigation.navigationContentPadding

enum class AppTab(val title: String, val icon: ImageVector, val tag: String) {
    TERMINAL("Terminal", Icons.Default.Terminal, "tab_terminal"),
    FILES("Files", Icons.Default.FolderOpen, "tab_files"),
    HOME("Home", Icons.Default.Home, "tab_home"),
    HERMES("Hermes", Icons.Default.Forum, "tab_hermes"),
    SETTINGS("Settings", Icons.Default.Settings, "tab_settings")
}

class MainActivity : androidx.appcompat.app.AppCompatActivity() {
    internal var reviewUpdate by mutableStateOf(false)
    internal var openChat by mutableStateOf(false)
    internal var terminalAction by mutableStateOf<String?>(null)

    private fun acceptTerminalAction(action: String?) {
        terminalAction = action?.takeIf { it == SshNotifications.OPEN || it == SshNotifications.CONFIRM_DISCONNECT }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pending_terminal_action", terminalAction)
        outState.putBoolean("pending_chat", openChat)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        SshSessionHost.activityStarted()
        com.example.data.hermes.ChatReplies.shared.foreground()
    }

    override fun onResume() {
        super.onResume()
        SshSessionHost.refreshOwner(applicationContext)
    }

    override fun onStop() {
        if (SshSessionHost.activityStopped(applicationContext, isChangingConfigurations)) {
            com.example.data.hermes.ChatReplies.shared.background(applicationContext)
        }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeMode = getSharedPreferences("hermes_app_preferences", MODE_PRIVATE).getString("theme_mode", "system") ?: "system"
        delegate.localNightMode = when (themeMode) {
            "light" -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        super.onCreate(savedInstanceState)
        reviewUpdate = savedInstanceState == null && intent.action == com.example.data.update.UpdateStatus.ACTION
        openChat = savedInstanceState?.getBoolean("pending_chat") ?: (intent.action == com.example.data.hermes.ChatReplyService.OPEN)
        acceptTerminalAction(if (savedInstanceState == null) intent.action else savedInstanceState.getString("pending_terminal_action"))
        val language = getSharedPreferences("hermes_app_preferences", MODE_PRIVATE).getString("app_language", "id") ?: "id"
        val wanted = androidx.core.os.LocaleListCompat.forLanguageTags(if (language == "system") "" else language)
        if (androidx.appcompat.app.AppCompatDelegate.getApplicationLocales() != wanted) androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(wanted)
        com.example.data.transfer.TransferNavigation.accept(intent, this)
        com.example.data.security.SshTrust.initialize(applicationContext)
        com.example.data.transfer.UploadCoordinator.observe(applicationContext)
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        val dark = resolveDarkAppearance(themeMode, resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        val barStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, 0xff101722.toInt())
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        requestHighestSupportedRefreshRate()

        val preferences = com.example.data.preferences.AppPreferencesStore(applicationContext)
        applyScreenshotPolicy(preferences.state.value.blockScreenshots)
        screenshotPolicy = preferences
        lifecycleScope.launch { preferences.state.collect { applyScreenshotPolicy(it.blockScreenshots) } }
        com.example.data.security.EncryptedStorage(applicationContext).purgeOrphanedCredentials()

        // Hourly reachability check, part of Server alerts and idle while those are off.
        ServerHealthWorker.schedulePeriodicCheck(applicationContext)

        setContent {
            MyApplicationTheme {
                TailHarnessApp(activity = this)
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openChat = intent.action == com.example.data.hermes.ChatReplyService.OPEN
        acceptTerminalAction(intent.action)
        if (intent.action == com.example.data.update.UpdateStatus.ACTION) reviewUpdate = true
        else if (terminalAction != null || openChat) reviewUpdate = false
        setIntent(intent)
        com.example.data.transfer.TransferNavigation.accept(intent, this)
    }

    private var screenshotPolicy: com.example.data.preferences.AppPreferencesStore? = null

    private fun applyScreenshotPolicy(block: Boolean) {
        val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
        if (block) window.addFlags(flag) else window.clearFlags(flag)
    }

    override fun onDestroy() {
        screenshotPolicy?.close()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun requestHighestSupportedRefreshRate() {
        val currentDisplay = if (android.os.Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
        val currentMode = currentDisplay?.mode ?: return
        val preferredMode = currentDisplay.supportedModes
            .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        if (preferredMode.refreshRate <= 60f) return
        window.attributes = window.attributes.apply {
            preferredDisplayModeId = preferredMode.modeId
            preferredRefreshRate = preferredMode.refreshRate
        }
    }
}

@Composable
fun TailHarnessApp(activity: androidx.fragment.app.FragmentActivity? = null) {
    val context = LocalContext.current
    var isVaultUnlocked by remember { mutableStateOf(false) }
    var backgroundAt by remember { mutableStateOf(0L) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) backgroundAt = android.os.SystemClock.elapsedRealtime()
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START && backgroundAt > 0L &&
                android.os.SystemClock.elapsedRealtime() - backgroundAt >= 60_000L) isVaultUnlocked = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var returnToChat by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (isVaultUnlocked) MainContentScreen(returnToChat) { returnToChat = it } else VaultLockScreen {
            if (activity == null) isVaultUnlocked = true
            else BiometricAuthHelper.showBiometricPrompt(
                activity,
                onSuccess = { isVaultUnlocked = true },
                onError = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
            )
    }
}

@Composable
fun VaultLockScreen(onUnlockRequested: () -> Unit) {
    val context = LocalContext.current
    val dark = IsDarkAppearance
    DisposableEffect(context, dark) {
        val barStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, 0xff101722.toInt())
        (context as? androidx.activity.ComponentActivity)?.enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        onDispose { }
    }
    BoxWithConstraints(Modifier.fillMaxSize().obsidianBackdrop().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        val titleSize = if (maxWidth < 360.dp) 32.sp else 36.sp
        val minimumHeight = maxHeight
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).heightIn(min = minimumHeight)
                .padding(horizontal = 26.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1.3f))
            var greeting by remember { mutableStateOf(0) }
            CompanionArt(Pal.Guard, Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(320f / 264f)
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClickLabel = tr("Sapa Hermes", "Greet Hermes")) { greeting++ }, greeting)
            Spacer(Modifier.height(12.dp))
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.gz_shield), null, Modifier.size(56.dp))
            Spacer(Modifier.height(10.dp))
            Text(buildAnnotatedString {
                append("Security ")
                withStyle(SpanStyle(color = BurntOrange)) { append("GenZxID") }
            }, color = TextPrimary, fontSize = titleSize,
                fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(tr("Server pribadi, dalam genggaman.", "Your server, in your hand."),
                color = TextSecondary, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Security, null, tint = TerminalGreen, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(tr("Profil koneksi terenkripsi", "Encrypted connection profiles"), color = TextPrimary,
                    fontSize = 15.sp, modifier = Modifier.weight(1f, fill = false), textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(32.dp))
            Spacer(Modifier.weight(1f))
            Text(tr("Buka dengan sidik jari atau PIN perangkat.", "Unlock with your fingerprint or device PIN."),
                color = TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onUnlockRequested, modifier = Modifier.fillMaxWidth().springPress().heightIn(min = 56.dp).testTag("unlock_vault_button"),
                shape = RoundedCornerShape(20.dp), colors = ButtonDefaults.buttonColors(containerColor = BurntOrange, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Icon(Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
                Text(tr("Buka Security GenZxID", "Open Security GenZxID"), fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(14.dp))
            Text(tr("Akses lewat jaringan privat", "Access over a private network"), color = TextSecondary,
                fontSize = 12.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun MainContentScreen(returnToChat: Boolean = false, onChatVisible: (Boolean) -> Unit = {}) {
    val trustRequest by com.example.data.security.SshTrust.pending.collectAsState()
    trustRequest?.let { request ->
        AlertDialog(
            onDismissRequest = { request.answer.complete(false) },
            title = { Text(tr("Verifikasi identitas server", "Verify server identity")) },
            text = { Text(request.message + tr("\n\nCocokkan fingerprint ini dengan server kamu sebelum mempercayainya.", "\n\nCheck this fingerprint against your server before trusting it.")) },
            confirmButton = { TextButton(onClick = { request.answer.complete(true) }) { Text(tr("Percayai server", "Trust server")) } },
            dismissButton = { TextButton(onClick = { request.answer.complete(false) }) { Text(tr("Batal", "Cancel")) } }
        )
    }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val encryptedStorage = remember { EncryptedStorage(context) }
    val preferencesStore = remember { com.example.data.preferences.AppPreferencesStore(context) }
    val preferences by preferencesStore.state.collectAsState()
    DisposableEffect(preferencesStore) { onDispose { preferencesStore.close() } }
    // Share the first vault read with the host picker. Never mount a fake, unconfigured
    // workspace while migration or decryption is still running.
    var profiles by remember { mutableStateOf<List<ConnectionProfile>?>(null) }
    var profileRevision by remember { mutableStateOf(0) }
    LaunchedEffect(encryptedStorage, profileRevision) {
        profiles = withContext(Dispatchers.IO) { encryptedStorage.loadProfiles() }
    }
    val initial = profiles
    if (initial == null) {
        Box(Modifier.fillMaxSize().background(NavyDarkBackground), contentAlignment = Alignment.Center) {
            Text(tr("Membuka profil…", "Opening profiles…"), color = TextSecondary)
        }
        return
    }
    var serverConfig by remember {
        mutableStateOf((initial.find { it.id == encryptedStorage.getActiveProfileId() } ?: initial.first()).config)
    }

    val terminalManager = remember { com.example.data.ssh.SshSessionHost.manager(context) }
    val hermesClient by remember { lazy { HermesApiClient(context = context.applicationContext) } }
    val hermesMessages = remember { mutableStateListOf<ChatMessage>() }

    var selectedTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(if (returnToChat) AppTab.HERMES else AppTab.TERMINAL) }
    LaunchedEffect(selectedTab) { onChatVisible(selectedTab == AppTab.HERMES) }
    val navigationAnimations = rememberNavigationAnimationsEnabled()
    var commandToReview by remember { mutableStateOf<com.example.data.model.CustomSnippet?>(null) }
    var settingsSection by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("app") }
    var settingsOrigin by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<AppTab?>(null) }
    var providerToConfigure by remember { mutableStateOf<com.example.data.model.LlmProvider?>(null) }
    var settingsEntry by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("app") }
    fun openSettingsDetail(section: String) {
        settingsEntry = section
        settingsOrigin = selectedTab
        settingsSection = section
        selectedTab = AppTab.SETTINGS
    }
    val hostActivity = context as? MainActivity
    val reviewUpdate = hostActivity?.reviewUpdate == true
    val updates = com.example.data.update.UpdateStatus
    // Never cover a running terminal mid-command. Offer a new version once on unlock.
    var offer by remember { mutableStateOf(updates.cached(context)?.takeIf { updates.unseen(context) }) }
    LaunchedEffect(reviewUpdate) {
        if (reviewUpdate) {
            hostActivity?.reviewUpdate = false
            offer = null
            openSettingsDetail("updates")
        }
    }
    LaunchedEffect(hostActivity?.openChat) {
        if (hostActivity?.openChat == true) {
            hostActivity.openChat = false
            offer = null
            selectedTab = AppTab.HERMES
        }
    }
    val terminalAction = hostActivity?.terminalAction
    offer?.takeUnless { reviewUpdate || terminalAction != null || hostActivity?.openChat == true }?.let { release ->
        // Count the offer when it is shown, even if Android closes the app before either button is tapped.
        LaunchedEffect(release.code) { updates.reviewed(context, release) }
        fun dismiss() { offer = null }
        UpdateOfferDialog(release, onDismiss = ::dismiss, onViewUpdate = {
            dismiss()
            openSettingsDetail("updates")
        })
    }
    val transferDestination by com.example.data.transfer.TransferNavigation.destination.collectAsState()
    LaunchedEffect(transferDestination) { if (transferDestination != null) selectedTab = AppTab.FILES }
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val keyboardVisible by remember(density) {
        androidx.compose.runtime.derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    val terminalActive = selectedTab == AppTab.TERMINAL
    if (hostActivity != null && (terminalActive || selectedTab == AppTab.HERMES) && terminalAction == null && trustRequest == null && offer == null) {
        RequestConnectionNotifications(terminalManager, terminalActive)
    }
    var terminalExpanded by remember { mutableStateOf(false) }
    var openTerminal by remember { mutableStateOf(0) }
    // MainContentScreen only exists after the vault has been unlocked. An intent alone
    // never disconnects anything, even when sent directly to the exported activity.
    LaunchedEffect(terminalAction) {
        if (terminalAction != null) {
            offer = null
            selectedTab = AppTab.TERMINAL
            terminalManager.selectRunningTerminal()
            openTerminal++
            if (terminalAction == SshNotifications.OPEN || !terminalManager.sessions.value.terminalStatus().hasSsh) {
                hostActivity?.terminalAction = null
            }
        }
    }
    if (terminalAction == SshNotifications.CONFIRM_DISCONNECT) {
        fun dismissDisconnect() { hostActivity?.terminalAction = null }
        com.example.ui.terminal.DisconnectSshDialog(::dismissDisconnect) {
            dismissDisconnect()
            terminalManager.disconnectRemoteSessions()
        }
    }
    val darkAppearance = IsDarkAppearance
    var navigationHeight by remember { mutableStateOf(84.dp) }
    val activity = context as? androidx.activity.ComponentActivity
    val shellVisible = terminalActive && terminalExpanded
    DisposableEffect(shellVisible, darkAppearance) {
        activity?.enableEdgeToEdge(
            statusBarStyle = if (shellVisible || darkAppearance) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, 0xff101722.toInt()),
            navigationBarStyle = if (shellVisible || darkAppearance) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, 0xff101722.toInt())
        )
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            activity?.window?.isNavigationBarContrastEnforced = false
        }
        onDispose { }
    }

    // Cross-Integration Handler: Execute CLI command from Hermes directly in Terminal
    val handleExecuteInTerminal: (String) -> Unit = send@{ command ->
        val active = terminalManager.ensureActiveSession()
        openTerminal++
        selectedTab = AppTab.TERMINAL
        if (active.isLocal || active.usesTmux) {
            // A tmux pane can be running an interactive program. Always open the editor.
            commandToReview = com.example.data.model.CustomSnippet(name = "Hermes", command = command)
            return@send
        }
        coroutineScope.launch {
            if (active.connectionState.value !is TerminalConnectionState.Connected) {
                val target = active.lastConfig ?: serverConfig
                if (target.isSshConfigured) active.connect(target) else return@launch
            }
            val sent = withTimeoutOrNull(20_000) { active.sendWhenConnected(command) }
            if (sent == true) {
                Toast.makeText(context, "Perintah dikirim ke Terminal", Toast.LENGTH_SHORT).show()
            } else Toast.makeText(context, "Perintah belum dikirim. Periksa koneksi terminal.", Toast.LENGTH_LONG).show()
        }
    }

    // Keep the preview in memory until the user reviews the destination and presses Send.
    val currentProfile = remember(profileRevision) { encryptedStorage.getActiveProfileId() }
    var requestedFolder by remember(currentProfile, serverConfig) { mutableStateOf<String?>(null) }
    var chatFile by remember(currentProfile, serverConfig.sshHost, serverConfig.sshUser, serverConfig.sshPort) { mutableStateOf<Pair<String, String>?>(null) }
    val handleAskHermesAboutFile: (String, String) -> Unit = { name, content ->
        chatFile = name to content
        selectedTab = AppTab.HERMES
    }

    // If user is on another tab and at root navigation, Back button returns to Terminal tab before exiting app
    BackHandler(enabled = selectedTab != AppTab.TERMINAL &&
        (selectedTab != AppTab.SETTINGS || settingsSection == "app")) {
        selectedTab = AppTab.TERMINAL
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = if (shellVisible) com.example.ui.terminal.ShellCanvas else NavyDarkBackground,
        contentWindowInsets = WindowInsets.statusBars
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Box(Modifier.fillMaxSize()) {
            if (rememberVisited(AppTab.HOME, selectedTab)) CompanionPage(navigationAnimations && selectedTab == AppTab.HOME, Modifier.fillMaxSize()
                .navigationPage(AppTab.HOME, selectedTab)
                .navigationContentPadding(navigationHeight, WindowInsets.ime)) {
                HomeScreen(terminalManager, serverConfig, encryptedStorage, selectedTab == AppTab.HOME,
                    onSettings = { openSettingsDetail("connection") },
                    onAlerts = { openSettingsDetail("alerts") },
                    onTerminal = { command -> commandToReview = command; openTerminal++; selectedTab = AppTab.TERMINAL },
                    onSelectProfile = { profile ->
                        encryptedStorage.setActiveProfileId(profile.id)
                        serverConfig = profile.config
                        profileRevision++
                    })
            }
            // Keep Terminal alive: SSH session, PTY buffer, and scroll NEVER disconnect on tab change
            CompanionPage(navigationAnimations && selectedTab == AppTab.TERMINAL,
                modifier = Modifier
                    .fillMaxSize()
                    .navigationPage(AppTab.TERMINAL, selectedTab)
                    .background(if (terminalExpanded) com.example.ui.terminal.ShellCanvas else NavyDarkBackground)
                    .then(if (terminalExpanded) Modifier.windowInsetsPadding(WindowInsets.ime).navigationBarsPadding()
                          else Modifier.navigationContentPadding(navigationHeight, WindowInsets.ime))
            ) {
                TerminalScreen(
                    savedProfiles = initial,
                    onExpanded = { terminalExpanded = it },
                    openRequest = openTerminal,
                    onOpenFiles = { selectedTab = AppTab.FILES },
                    terminalManager = terminalManager,
                    serverConfig = serverConfig,
                    encryptedStorage = encryptedStorage,
                    preferences = preferences,
                    onPreferencesChange = preferencesStore::update,
                    onOpenConnections = { openSettingsDetail(if (serverConfig.isSshConfigured) "add_host" else "ssh") },
                    commandToReview = commandToReview,
                    onCommandOpened = { commandToReview = null },
                    isTabActive = terminalActive
                )
            }

            if (rememberVisited(AppTab.FILES, selectedTab)) CompanionPage(navigationAnimations && selectedTab == AppTab.FILES,
                modifier = Modifier
                    .fillMaxSize()
                    .navigationPage(AppTab.FILES, selectedTab)
                    .background(NavyDarkBackground)
                    .windowInsetsPadding(WindowInsets.ime)
            ) {
                val sftpManager = remember { SftpManager() }
                DisposableEffect(sftpManager) { onDispose { sftpManager.close() } }
                FilesScreen(
                    sftpManager = sftpManager,
                    serverConfig = serverConfig,
                    onAskHermesAboutFile = handleAskHermesAboutFile,
                    onWorkingFolder = { path -> requestedFolder = path; selectedTab = AppTab.HERMES },
                    onOpenSettings = { openSettingsDetail("ssh") },
                    isTabActive = (selectedTab == AppTab.FILES),
                    preferencesStore = preferencesStore,
                    bottomOverlayInset = if (keyboardVisible) 0.dp else navigationHeight,
                    transferDestination = transferDestination,
                    onTransferDestinationHandled = { com.example.data.transfer.TransferNavigation.consumed() },
                    onSelectTransferProfile = { profileId ->
                        encryptedStorage.loadProfiles().firstOrNull { it.id == profileId }?.let { profile ->
                            encryptedStorage.setActiveProfileId(profile.id)
                            serverConfig = profile.config
                            profileRevision++
                            profile.config
                        }
                    }
                )
            }

            if (rememberVisited(AppTab.HERMES, selectedTab)) CompanionPage(navigationAnimations && selectedTab == AppTab.HERMES,
                modifier = Modifier
                    .fillMaxSize()
                    .navigationPage(AppTab.HERMES, selectedTab)
                    .background(NavyDarkBackground)
                    .navigationContentPadding(navigationHeight, WindowInsets.ime)
            ) {
                HermesChatScreen(
                    profileId = currentProfile,
                    profileRevision = profileRevision,
                    hermesClient = hermesClient,
                    serverConfig = serverConfig,
                    sshTerminalManager = terminalManager,
                    encryptedStorage = encryptedStorage,
                    onConfigUpdated = { updatedConfig ->
                        serverConfig = updatedConfig
                        profileRevision++
                    },
                    onExecuteInTerminal = handleExecuteInTerminal,
                    messages = hermesMessages,
                    attachment = chatFile,
                    folderRequest = requestedFolder,
                    onFolderHandled = { requestedFolder = null },
                    onRemoveAttachment = { chatFile = null },
                    isTabActive = selectedTab == AppTab.HERMES,
                    preferences = preferences,
                    onOpenSettings = { openSettingsDetail("chat") },
                    onUsage = { openSettingsDetail("usage") },
                    onOpenServerProfiles = { openSettingsDetail(if (serverConfig.isSshConfigured) "connection" else "ssh") },
                    onOpenConnectionSettings = { openSettingsDetail("provider") },
                    onConfigureProvider = { providerToConfigure = it; openSettingsDetail("provider") },
                    onPreferencesUpdated = preferencesStore::update
                )
            }

            if (rememberVisited(AppTab.SETTINGS, selectedTab)) CompanionPage(navigationAnimations && selectedTab == AppTab.SETTINGS,
                modifier = Modifier
                    .fillMaxSize()
                    .navigationPage(AppTab.SETTINGS, selectedTab)
                    .background(NavyDarkBackground)
                    .windowInsetsPadding(WindowInsets.ime)
            ) {
                SettingsScreen(
                    encryptedStorage = encryptedStorage,
                    hermesClient = hermesClient,
                    preferencesStore = preferencesStore,
                    bottomOverlayInset = if (keyboardVisible) 0.dp else navigationHeight,
                    section = settingsSection,
                    isTabActive = selectedTab == AppTab.SETTINGS,
                    onSectionChange = { settingsSection = it },
                    sectionEntry = settingsEntry,
                    onExitDetail = settingsOrigin?.let { origin ->
                        { selectedTab = origin; settingsOrigin = null; settingsSection = "app" }
                    },
                    externalConfig = serverConfig,
                    requestedProvider = providerToConfigure,
                    onProviderHandled = { providerToConfigure = null },
                    onConfigUpdated = { updatedConfig ->
                        serverConfig = updatedConfig
                        profileRevision++
                    }
                )
            }
            }
            if (!keyboardVisible && !(terminalActive && terminalExpanded)) TailHarnessBottomNav(
                selectedTab = selectedTab,
                onTabSelected = {
                    settingsOrigin = null
                    if (it == AppTab.SETTINGS) settingsSection = "app"
                    selectedTab = it
                },
                animationsEnabled = navigationAnimations,
                modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { size ->
                    navigationHeight = with(density) { size.height.toDp() }
                }
            )
        }
    }
}

// Only ask once, after a user-started connection or chat transfer while unlocked.
@Composable
private fun RequestConnectionNotifications(manager: SshTerminalManager, terminal: Boolean) {
    if (android.os.Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) SshSessionHost.refreshOwner(context)
    }
    LaunchedEffect(manager, lifecycle, terminal) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!SshNotifications.needsPermission(context) || SshBackgroundPolicy.askedForNotifications(context)) {
                return@repeatOnLifecycle
            }
            if (!terminal) com.example.data.hermes.ChatReplies.shared.running.first { turn ->
                turn != null && (turn.agentId == null || SshBackgroundPolicy.keepConnected(context))
            } else manager.connectionState.first { state ->
                state is TerminalConnectionState.Connected && !manager.activeSession.value.isLocal &&
                    manager.activeSession.value.connectionState.value == state && SshBackgroundPolicy.keepConnected(context)
            }
            if (SshNotifications.needsPermission(context) && !SshBackgroundPolicy.askedForNotifications(context)) {
                SshBackgroundPolicy.markNotificationsAsked(context)
                launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

// Defer each page until its first visit, then keep its view state and running work.
@Composable
internal fun rememberVisited(page: AppTab, selected: AppTab): Boolean {
    var visited by remember(page) { mutableStateOf(false) }
    if (!visited && page == selected) androidx.compose.runtime.SideEffect { visited = true }
    return visited || page == selected
}

@Composable
fun TailHarnessBottomNav(
    selectedTab: AppTab,
    onTabSelected: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
    animationsEnabled: Boolean = rememberNavigationAnimationsEnabled()
) {
    LiquidGlassBottomNav(selectedTab, onTabSelected, modifier, animationsEnabled = animationsEnabled)
}

// Retained for test suite compatibility
@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(text = "Hello $name!", modifier = modifier)
}
