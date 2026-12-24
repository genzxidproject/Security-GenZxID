package com.example

import com.example.ui.components.*
import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.hermes.HermesApiClient
import com.example.data.hermes.ChatUsage
import com.example.data.hermes.UsageCount
import com.example.data.model.ServerConfig
import com.example.data.model.HostMascot
import com.example.data.preferences.AppPreferences
import com.example.data.preferences.AppPreferencesStore
import com.example.data.preferences.TerminalPalette
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshTerminalManager
import com.example.data.update.AppUpdate
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.UpdateOfferDialog
import com.example.ui.terminal.TerminalScreen
import com.example.ui.terminal.TerminalShortcut
import com.example.ui.terminal.TerminalShortcutStore
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [28], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkspaceDesignTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var back: OnBackPressedDispatcher

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) = compose.onRoot().captureRoboImage(
        filePath = "build/outputs/workspace/$name.png",
        roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
    )

    @Test fun compactLauncherKeypadAndSearch() {
        val manager = SshTerminalManager().withTestPty()
        var opened = ""
        try {
            compose.setContent {
                back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                MyApplicationTheme(darkTheme = false) {
                    Box(Modifier.size(320.dp, 560.dp)) {
                        TerminalScreen(manager, ServerConfig(), onOpenConnections = { opened = "ssh" })
                    }
                }
            }
            capture("setup")
            compose.onNodeWithTag("configure_terminal_host").performClick()
            assertEquals("ssh", opened)
            compose.onNodeWithContentDescription("Pengaturan terminal").performClick()
            compose.onNodeWithTag("terminal_preferences_sheet").assertIsDisplayed()
            compose.onNodeWithTag("terminal_font_increase").performScrollTo().assertIsDisplayed()
            capturePanel("terminal_preferences_sheet")
            compose.onNodeWithTag("close_terminal_preferences").performScrollTo().performClick()
            compose.onNodeWithTag("host_library").assertIsDisplayed()
            compose.onNodeWithTag("local_session").performClick()
            compose.onNodeWithTag("terminal_keypad").performClick()
            compose.onNodeWithText("F12").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("→").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Ctrl").performScrollTo().performClick().assertIsSelected()
            capture("keys-small")
            compose.runOnIdle { back.onBackPressed() }
            compose.onNodeWithText("F12").assertDoesNotExist()
            compose.onNodeWithContentDescription("Cari output").performClick()
            compose.onNodeWithTag("terminal_search").performTextInput("GenZxID")
            compose.waitUntil(5000) { compose.onAllNodesWithText("1/1").fetchSemanticsNodes().isNotEmpty() }
            capture("search-small")
            compose.runOnIdle { back.onBackPressed() }
            compose.onNodeWithTag("terminal_search").assertDoesNotExist()
        } finally { manager.destroy() }
    }

    @Test fun exitingAndReopeningKeepsTheSamePhoneTab() {
        val manager = SshTerminalManager()
        val first = TestPty()
        val second = TestPty()
        val opened = listOf(first, second).iterator()
        manager.localFactory = { _, _, _ -> opened.next() }
        try {
            compose.setContent { MyApplicationTheme { TerminalScreen(manager, ServerConfig()) } }
            compose.onNodeWithTag("local_session").performClick()
            val tab = manager.activeSession.value
            compose.waitUntil(5000) { first.size.first > 0 }
            first.output.close()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("reopen_local_session").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Shell HP ditutup").assertIsDisplayed()
            compose.onNodeWithTag("connect_ssh_button").assertDoesNotExist()
            compose.onNodeWithTag("reopen_local_session").performClick()
            compose.waitUntil(5000) { second.size.first > 0 }
            compose.onNodeWithTag("reopen_local_session").assertDoesNotExist()
            assertEquals(listOf(tab), manager.sessions.value)
            assertEquals(1, first.closes.get())
        } finally { manager.destroy() }
    }

    @Test fun sessionPanelAndTerminalActions() {
        val manager = SshTerminalManager().withTestPty()
        try {
            manager.openTestPty()
            manager.createSession(title = "Development")
            manager.openTestPty()
            compose.setContent {
                MyApplicationTheme(darkTheme = false) { TerminalScreen(manager, ServerConfig()) }
            }
            capture("terminal-two-sessions")
            compose.onNodeWithTag("terminal_session_picker").performClick()
            compose.onNodeWithTag("pick_session_1").assertIsSelected()
            capturePanel("session_panel")
            compose.onNodeWithTag("pick_session_0").performClick()
            assertEquals(manager.sessions.value[0], manager.activeSession.value)
            compose.onNodeWithContentDescription("Menu terminal").performClick()
            capturePanel("terminal_menu")
            compose.onNodeWithTag("close_terminal_session").performClick()
            compose.onNodeWithText("Batal").performClick()
            assertEquals(2, manager.sessions.value.size)
        } finally { manager.destroy() }
    }

    @Test fun renameAndCloseTargetTheChosenTabEvenWhenItsIndexChanges() {
        val manager = SshTerminalManager().withTestPty()
        try {
            manager.openTestPty()
            val other = manager.createSession(title = "Other")
            manager.openTestPty()
            val active = manager.createSession(title = "Active")
            manager.openTestPty()
            compose.setContent { MyApplicationTheme { TerminalScreen(manager, ServerConfig()) } }
            compose.onNodeWithTag("terminal_session_picker").performClick()
            compose.onNodeWithTag("session_options_1").performClick()
            compose.onNodeWithTag("disconnect_ssh_button").assertDoesNotExist()
            compose.onNodeWithTag("rename_session").performClick()
            compose.onNodeWithTag("session_panel").assertDoesNotExist()
            capturePanel("rename_session_panel")
            compose.onNodeWithContentDescription("Kosongkan nama").performClick()
            compose.onNodeWithTag("session_name").performTextReplacement("    ")
            compose.onNodeWithTag("confirm_session_action").assertIsNotEnabled()
            compose.onNodeWithTag("session_name").performTextReplacement("x".repeat(61))
            compose.onNodeWithTag("session_name").assertTextContains("x".repeat(60))
            compose.onNodeWithTag("session_name").performTextReplacement("  Local  ")
            compose.onNodeWithTag("confirm_session_action").performClick()
            compose.onNodeWithTag("pick_session_2").assertIsSelected()
            assertEquals("Local", other.title.value)
            assertEquals("Active", active.title.value)
            compose.onNodeWithTag("session_options_1").performClick()
            compose.onNodeWithTag("close_session").performClick()
            compose.onNodeWithText("Tutup sesi “Local”?").assertIsDisplayed()
            capturePanel("close_session_panel")
            compose.runOnIdle { manager.closeSession(0) }
            compose.onNodeWithTag("confirm_session_action").performClick()
            assertEquals(listOf(active), manager.sessions.value)
            assertEquals(active, manager.activeSession.value)
            compose.onNodeWithContentDescription("Menu terminal").performClick()
            compose.onNodeWithText("Ganti nama sesi").performClick()
            compose.onNodeWithTag("session_name").performTextReplacement("Discard")
            compose.onNodeWithText("Batal").performClick()
            compose.onNodeWithTag("terminal_session_picker").assertTextContains("Active")
        } finally { manager.destroy() }
    }

    @Test fun shortcutGridDragsAndSavesWithoutTypingIntoTheTerminal() {
        val pty = TestPty()
        val manager = SshTerminalManager().apply { localFactory = { _, _, _ -> pty } }
        val extra = androidx.compose.runtime.mutableStateOf(true)
        lateinit var context: Context
        fun edit() {
            if (compose.onAllNodesWithTag("terminal_tray").fetchSemanticsNodes().isEmpty()) compose.onNodeWithTag("terminal_keypad").performClick()
            compose.onNodeWithTag("edit_shortcuts_tab").assertIsDisplayed().performClick()
        }
        fun left(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left
        try {
            manager.openTestPty()
            compose.setContent {
                context = LocalContext.current
                MyApplicationTheme { TerminalScreen(manager, ServerConfig(), preferences = AppPreferences(extraKeys = extra.value)) }
            }
            org.junit.Assert.assertTrue(left("shortcut_ctrl_c") < left("shortcut_menu"))
            edit()
            compose.onNodeWithTag("shortcut_grid").assertIsDisplayed()
            compose.waitForIdle()
            capturePanel("shortcut_panel", "shortcuts")
            compose.onNodeWithTag("edit_shortcut_snippets").performClick()
            compose.onNodeWithTag("shortcut_first").performClick().assertIsNotEnabled()
            compose.onNodeWithTag("shortcut_move_right").performClick()
            compose.onNodeWithTag("shortcut_move_left").performClick()
            compose.onNodeWithText("Batal").performClick()
            assertEquals(TerminalShortcut.entries, TerminalShortcutStore(context).read())
            edit()
            val menu = compose.onNodeWithTag("edit_shortcut_menu")
            val delta = left("edit_shortcut_ctrl_c") - left("edit_shortcut_menu")
            menu.performTouchInput {
                down(center)
                moveTo(androidx.compose.ui.geometry.Offset(center.x + delta, center.y), delayMillis = 220)
                up()
            }
            menu.assertIsSelected()
            compose.onNodeWithTag("shortcut_first").assertIsNotEnabled()
            compose.onNodeWithTag("confirm_session_action").performClick()
            org.junit.Assert.assertTrue(left("shortcut_menu") < left("shortcut_ctrl_c"))
            assertEquals(TerminalShortcut.MENU, TerminalShortcutStore(context).read().first())
            compose.runOnIdle { extra.value = false }
            compose.onNodeWithTag("shortcut_ctrl").assertDoesNotExist()
            compose.onNodeWithTag("shortcut_ctrl_c").assertIsDisplayed()
            edit()
            compose.onNodeWithTag("edit_shortcut_ctrl").assertExists()
            compose.onNodeWithTag("reset_shortcuts").performClick()
            compose.onNodeWithTag("confirm_session_action").performClick()
            assertEquals(TerminalShortcut.entries, TerminalShortcutStore(context).read())
            org.junit.Assert.assertTrue(pty.input.tryReceive().isFailure)
            compose.onNodeWithTag("shortcut_ctrl_c").performClick()
            val bytes = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5000) { pty.input.receive() } }
            org.junit.Assert.assertArrayEquals(byteArrayOf(3), bytes)
        } finally { manager.destroy() }
    }

    @Test fun savedHostFilteringAndLocalSession() {
        val manager = SshTerminalManager().withTestPty()
        val config = ServerConfig(sshHost = "lab.example.org", sshUser = "demo", sshPassword = "fixture")
        try {
            compose.setContent { MyApplicationTheme(darkTheme = true) { TerminalScreen(manager, config) } }
            capture("hosts")
            compose.onNodeWithTag("host_search").performTextInput("unknown")
            compose.onNodeWithTag("connect_ssh_button").assertDoesNotExist()
            compose.onNodeWithTag("host_search").performTextReplacement("DEMO")
            compose.onNodeWithTag("connect_ssh_button").assertIsDisplayed()
            compose.onNodeWithTag("local_session").performClick()
            compose.onNodeWithTag("terminal_keypad").performClick()
            compose.onNodeWithText("F12").assertIsDisplayed()
            capture("keys")
        } finally { manager.destroy() }
    }

    @Test fun workspaceOpensToolsAndReturnsWithoutDisconnecting() {
        val manager = SshTerminalManager().withTestPty()
        val prefs = androidx.compose.runtime.mutableStateOf(AppPreferences())
        var expanded = false
        try {
            manager.openTestPty()
            val first = manager.activeSession.value
            compose.setContent {
                back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                MyApplicationTheme { TerminalScreen(manager, ServerConfig(), preferences = prefs.value,
                    onPreferencesChange = { prefs.value = it }, onExpanded = { expanded = it }) }
            }
            compose.onNodeWithTag("terminal_back").assertIsDisplayed()
            assertEquals(true, expanded)
            capture("terminal-full")
            val canvas = compose.onNodeWithTag("terminal_canvas").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue(canvas.height > 680f)
            compose.onNodeWithTag("terminal_keypad").performClick()
            compose.onNodeWithTag("tool_appearance").performClick()
            compose.onNodeWithTag("deck_larger").performClick()
            compose.onNodeWithTag("deck_font").performClick()
            compose.onNodeWithText("Fira Code").performClick()
            compose.onNodeWithTag("palette_ocean").performClick().assertIsSelected()
            capture("terminal-appearance")
            assertEquals(13, prefs.value.terminalFontSize)
            assertEquals("fira", prefs.value.terminalFont)
            assertEquals(TerminalPalette.OCEAN.background, first.engine.emulator.mColors.mCurrentColors[com.termux.terminal.TextStyle.COLOR_INDEX_BACKGROUND])
            compose.onNodeWithTag("tool_snippets").performClick()
            compose.onNodeWithText("Sys Info").assertIsDisplayed()
            capture("terminal-snippets")
            compose.onNodeWithTag("snippet_search").performTextInput("nothing-matches")
            compose.onNodeWithText("Perintah tidak ditemukan").assertIsDisplayed()
            compose.onNodeWithContentDescription("Hapus pencarian").performClick()
            compose.onNodeWithText("Sys Info").performClick()
            compose.onNodeWithTag("terminal_command_draft").assertTextContains("uname -a")
            capturePanel("terminal_editor")
            compose.onNodeWithText("Batal").performClick()
            compose.onNodeWithTag("terminal_keypad").performClick()
            compose.onNodeWithTag("tool_history").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("recent_empty").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("recent_empty").assertIsDisplayed()
            capture("terminal-history-empty")
            compose.onNodeWithTag("tool_snippets").performClick()
            compose.onNodeWithText("Sys Info").performClick()
            compose.onNodeWithText("Sisipkan ke terminal").performClick()
            compose.onNodeWithTag("terminal_keypad").performClick()
            compose.onNodeWithTag("tool_history").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Sys Info").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Sys Info").assertIsDisplayed()
            capture("terminal-history")
            compose.onNodeWithTag("terminal_keyboard").performClick()
            compose.onNodeWithTag("terminal_tray").assertDoesNotExist()
            compose.onNodeWithTag("new_terminal_session").performClick()
            compose.onNodeWithTag("new_connection_popup").assertIsDisplayed()
            compose.onNodeWithTag("terminal_canvas").assertIsDisplayed()
            capturePanel("new_connection_popup")
            compose.onNodeWithContentDescription("Batal").performClick()
            compose.onNodeWithTag("new_connection_popup").assertDoesNotExist()
            assertEquals(first, manager.activeSession.value)
            compose.onNodeWithTag("new_terminal_session").performClick()
            compose.onNodeWithTag("new_local_session").performClick()
            compose.onNodeWithTag("session_${first.id}").performClick()
            assertEquals(first, manager.activeSession.value)
            compose.onNodeWithTag("terminal_keypad").performClick()
            compose.onNodeWithTag("tool_history").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Sys Info").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Sys Info").performClick()
            compose.onNodeWithTag("terminal_command_draft").assertTextContains("uname -a")
            compose.onNodeWithText("Batal").performClick()
            compose.onNodeWithTag("rail_close").performClick()
            compose.onNodeWithText("Batal").performClick()
            compose.runOnIdle { back.onBackPressed() }
            compose.onNodeWithTag("resume_terminal").assertIsDisplayed()
            assertEquals(false, expanded)
            compose.onNodeWithTag("resume_terminal").performClick()
            compose.onNodeWithTag("terminal_session_picker").assertIsSelected()
            assertEquals(2, manager.sessions.value.size)
            org.junit.Assert.assertTrue(first.connectionState.value is com.example.data.ssh.TerminalConnectionState.Connected)
        } finally { manager.destroy() }
    }

    @Test fun greetingReplaysOnReturnAndSessionChangeWithoutRecreatingContent() {
        val active = androidx.compose.runtime.mutableStateOf(true)
        val session = androidx.compose.runtime.mutableStateOf(1)
        var created = 0
        lateinit var lift: () -> Float
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                CompanionPage(active.value) {
                    remember { ++created }
                    val greeting = rememberGreeting(Pal.Terminal, session.value, true)
                    lift = { greeting.value }
                }
            }
            fun checkGreeting() {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                val frames = List(26) { compose.mainClock.advanceTimeByFrame(); lift() }
                org.junit.Assert.assertTrue("Expected a greeting, got $frames", frames.max() > .9f)
                compose.mainClock.advanceTimeBy(1800)
                assertEquals(0f, lift(), .001f)
            }
            checkGreeting()
            compose.runOnIdle { active.value = false; session.value++ }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(350)
            assertEquals(0f, lift(), .001f)
            compose.runOnIdle { active.value = true }
            checkGreeting()
            compose.runOnIdle { session.value++ }
            checkGreeting()
            assertEquals(1, created)
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun firstVisitDefersOtherPagesAndRetainsVisitedState() {
        val selected = androidx.compose.runtime.mutableStateOf(AppTab.TERMINAL)
        val starts = mutableListOf<AppTab>()
        compose.setContent {
            AppTab.entries.forEach { tab ->
                androidx.compose.runtime.key(tab) {
                    if (rememberVisited(tab, selected.value)) {
                        androidx.compose.runtime.DisposableEffect(tab) { starts.add(tab); onDispose {} }
                    }
                }
            }
        }
        compose.runOnIdle { assertEquals(listOf(AppTab.TERMINAL), starts); selected.value = AppTab.FILES }
        compose.runOnIdle { selected.value = AppTab.TERMINAL }
        compose.runOnIdle { selected.value = AppTab.FILES }
        compose.runOnIdle { assertEquals(listOf(AppTab.TERMINAL, AppTab.FILES), starts) }
    }

    @Test fun palettePersistsWithoutChangingAppTheme() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<Context>()
        AppPreferencesStore(context).use { it.update(AppPreferences(terminalPalette = "sand", themeMode = "dark")) }
        AppPreferencesStore(context).use {
            assertEquals("sand", it.state.value.terminalPalette)
            assertEquals("dark", it.state.value.themeMode)
            it.update(it.state.value.copy(terminalPalette = "unknown"))
            assertEquals("hermes", it.state.value.terminalPalette)
        }
    }

    private fun settings(dark: Boolean, compact: Boolean = dark) {
        compose.setContent {
            val context = LocalContext.current
            val storage = remember {
                // Profile metadata only. The JVM has no Android credential keystore.
                context.getSharedPreferences("homeserver_encrypted_vault", Context.MODE_PRIVATE).edit()
                    .putString("saved_profile_ids", "lab,dev")
                    .putString("active_profile_id", "lab")
                    .putString("profile_lab_name", "Home Lab")
                    .putString("profile_dev_name", "Development").commit()
                EncryptedStorage(context)
            }
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            MyApplicationTheme(darkTheme = dark) {
                Box(if (compact) Modifier.size(320.dp, 580.dp) else Modifier.fillMaxSize()) {
                    SettingsScreen(storage, remember { HermesApiClient() }, onConfigUpdated = { error("Unexpected save") },
                        bottomOverlayInset = 84.dp)
                    TailHarnessBottomNav(AppTab.SETTINGS, {}, Modifier.align(Alignment.BottomCenter), animationsEnabled = false)
                }
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capturePanel(tag: String, name: String = tag) = compose.onNodeWithTag(tag).captureRoboImage(
        filePath = "build/outputs/workspace/$name.png",
        roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
    )

    @Test fun nineRouterPresetHasAnEditableUrlAndOptionalKey() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences("homeserver_encrypted_vault", Context.MODE_PRIVATE).edit()
            .putString("saved_profile_ids", "lab").putString("active_profile_id", "lab")
            .putString("profile_lab_name", "Home Lab").commit()
        val storage = EncryptedStorage(context)
        val api = HermesApiClient()
        val vm = com.example.ui.settings.SettingsViewModel(storage, api)
        vm.selectProvider(com.example.data.model.LlmProvider.NINE_ROUTER)
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            SettingsScreen(storage, api, onConfigUpdated = { error("Unexpected save") }, viewModel = vm,
                section = "provider", onSectionChange = {})
        } }
        compose.onNodeWithTag("settings_custom_name_input").assertDoesNotExist()
        compose.onNodeWithTag("chatgpt_sign_in_panel").assertDoesNotExist()
        compose.runOnIdle { assertEquals("http://100.100.100.100:20128/v1", vm.uiState.value.hermesUrl) }
        compose.onNodeWithTag("settings_hermes_url_input").performTextReplacement("https://router.example.invalid/v1")
        compose.onNodeWithText("API key (opsional)").assertExists()
        compose.runOnIdle {
            assertEquals("9router", vm.uiState.value.hermesProvider)
            assertEquals("https://router.example.invalid/v1", vm.uiState.value.hermesUrl)
            assertEquals("", vm.uiState.value.hermesKey)
        }
        capture("9router-settings")
    }

    @Test fun chatGptSetupUsesBrowserLoginAndIgnoresStaleModelDiscovery() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences("homeserver_encrypted_vault", Context.MODE_PRIVATE).edit()
            .putString("saved_profile_ids", "lab").putString("active_profile_id", "lab")
            .putString("profile_lab_name", "Home Lab").commit()
        val storage = EncryptedStorage(context)
        val api = HermesApiClient()
        val vm = com.example.ui.settings.SettingsViewModel(storage, api)
        vm.selectProvider(com.example.data.model.LlmProvider.CHATGPT)
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            SettingsScreen(storage, api, onConfigUpdated = { error("Unexpected save") }, viewModel = vm,
                section = "provider", onSectionChange = {})
        } }
        compose.onNodeWithTag("chatgpt_sign_in").assertIsDisplayed()
        compose.onNodeWithTag("settings_hermes_key_input").assertDoesNotExist()
        compose.onNodeWithTag("settings_hermes_url_input").assertDoesNotExist()
        capture("chatgpt-sign-in")
        compose.onNodeWithTag("chatgpt_sign_in").performClick()
        compose.onNodeWithTag("chatgpt_sign_in_dialog").assertIsDisplayed()
        compose.onNodeWithTag("chatgpt_callback_input").assertExists()
        compose.onNodeWithTag("chatgpt_connect").assertIsNotEnabled()
        capturePanel("chatgpt_sign_in_dialog", "chatgpt-login-dialog")
        compose.onNodeWithText("Batal").performClick()
        compose.onNodeWithTag("chatgpt_sign_in_dialog").assertDoesNotExist()
        compose.runOnIdle {
            val reference = "codex:00000000-0000-0000-0000-000000000001"
            vm.useChatGptSession(reference)
            vm.useChatGptModels("other-profile", reference, listOf("wrong-profile"))
            vm.useChatGptModels("lab", "different-reference", listOf("wrong-login"))
            assertEquals("", vm.uiState.value.hermesModel)
            vm.useChatGptModels("lab", reference, listOf("available-model"))
            assertEquals("available-model", vm.uiState.value.hermesModel)
            vm.updateHermesModel("chosen-model")
            vm.useChatGptModels("lab", reference, listOf("available-model"))
            assertEquals("chosen-model", vm.uiState.value.hermesModel)
            vm.selectProvider(com.example.data.model.LlmProvider.OPENAI)
            vm.useChatGptModels("lab", reference, listOf("late-model"))
            assertEquals("", vm.uiState.value.hermesModel)
            assertEquals("", vm.uiState.value.hermesKey)
        }
        compose.onNodeWithTag("settings_hermes_key_input").assertIsDisplayed()
        compose.onNodeWithTag("chatgpt_sign_in_panel").assertDoesNotExist()
    }

    @Test fun openAiSetupFromChatChecksAccessSeparatelyAndBackRestoresProvider() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            // Metadata-only fixture, as with settings(). Android Keystore is device-only.
            val context = org.robolectric.RuntimeEnvironment.getApplication()
            context.getSharedPreferences("homeserver_encrypted_vault", Context.MODE_PRIVATE).edit()
                .putString("saved_profile_ids", "lab").putString("active_profile_id", "lab")
                .putString("profile_lab_name", "Home Lab").commit()
            val storage = EncryptedStorage(context)
            val api = HermesApiClient()
            val vm = com.example.ui.settings.SettingsViewModel(storage, api)
            vm.updateHost("draft.example")
            vm.updateHermesModel("prior-model")
            val before = vm.uiState.value.buildServerConfig()
            val section = androidx.compose.runtime.mutableStateOf("provider")
            val requested = androidx.compose.runtime.mutableStateOf<com.example.data.model.LlmProvider?>(com.example.data.model.LlmProvider.OPENAI)
            compose.setContent { MyApplicationTheme(darkTheme = true) {
                SettingsScreen(storage, api, onConfigUpdated = { error("Unexpected save") }, viewModel = vm,
                    section = section.value, onSectionChange = { section.value = it }, requestedProvider = requested.value,
                    onProviderHandled = { requested.value = null })
            } }
            compose.runOnIdle {
                assertEquals("https://api.openai.com/v1", vm.uiState.value.hermesUrl)
                vm.updateHermesUrl(server.url("/v1").toString())
                vm.updateHermesKey("preview-test")
                vm.updateHermesModel("gpt-6-sol")
            }
            compose.waitForIdle()
            assertEquals(0, server.requestCount)
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"data":[{"id":"gpt-6-sol"}]}"""))
            val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            compose.onNodeWithTag("check_openai_access").performScrollTo().assertIsDisplayed().performClick()
            compose.waitUntil(10_000) {
                main.idle()
                vm.uiState.value.accessResult != null
            }
            assertEquals(true, vm.uiState.value.accessResult?.first)
            assertEquals("GET", server.takeRequest().method)
            assertEquals(1, server.requestCount)
            capture("openai-access")
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(429).setBody("""{"error":{"code":"insufficient_quota"}}"""))
            compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_test_ai"))
            compose.onNodeWithTag("settings_test_ai").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                main.idle()
                vm.uiState.value.hermesTestResult != null
            }
            assertEquals(false, vm.uiState.value.hermesTestResult?.first)
            assertEquals(true, vm.uiState.value.hermesTestResult?.second?.contains("Kuota API"))
            assertEquals("POST", server.takeRequest().method)
            assertEquals(2, server.requestCount)
            compose.runOnIdle { vm.updateHermesModel("different") }
            assertEquals(null, vm.uiState.value.accessResult)
            assertEquals(null, vm.uiState.value.hermesTestResult)
            compose.onNodeWithTag("settings_back").performClick()
            compose.waitForIdle()
            assertEquals(before, vm.uiState.value.buildServerConfig())
        }
    }

    private val updatePreviewHighlights = listOf(
        "Chat bisa lanjut saat kamu pindah aplikasi selama koneksi tetap aktif. Notifikasi muncul saat balasan siap jika diizinkan.",
        "Ganti provider, model, dan tingkat penalaran dari chat. Lihat pemakaian AI di Setelan.",
        "Hubungkan Hermes Agent atau OpenClaw dan antrekan pesan. Di Hermes Agent, kamu bisa memilih folder kerja.",
        "Tinjau permintaan cek sistem atau Docker di mode Supervised. Analisis hasil perintah langsung dari chat.",
        "Kelola sesi tmux dan pantau transfer SFTP. Jika nama file unggahan sudah ada, pilih Timpa, Simpan keduanya, atau Batal.",
        "Popup update muncul sekali per versi. Buka Setelan untuk melihat daftar lengkap perubahan."
    )

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun updateOfferShowsOnlyFirstHighlightAndKeepsBothActions() {
        val highlights = updatePreviewHighlights
        val candidate = AppUpdate("v1.5.0-beta.2", BuildConfig.VERSION_CODE + 1, 16_000_000, "a".repeat(64),
            highlightsId = highlights, highlightsEn = listOf("Background chat."))
        val showing = mutableStateOf(true)
        var opened = false
        compose.setContent {
            MyApplicationTheme {
                if (showing.value) UpdateOfferDialog(candidate,
                    onDismiss = { showing.value = false },
                    onViewUpdate = { opened = true; showing.value = false })
            }
        }
        compose.onNodeWithText(highlights.first()).assertIsDisplayed()
        compose.onNodeWithText(highlights.last()).assertDoesNotExist()
        compose.onNodeWithText("Background chat.").assertDoesNotExist()
        compose.onNode(isDialog()).captureRoboImage(
            filePath = "build/outputs/workspace/update-offer.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
        )
        compose.onNodeWithText("Nanti").assertIsDisplayed().performClick()
        compose.onNodeWithText("Pembaruan tersedia").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(false, opened)
            showing.value = true
        }
        compose.onNodeWithText("Lihat pembaruan").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(true, opened) }
    }

    @Test fun updateScreenShowsCachedVersionWithoutAutomaticDownload() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val candidate = AppUpdate("v1.5.0-beta.2", BuildConfig.VERSION_CODE + 1, 16_000_000, "a".repeat(64),
            highlightsId = updatePreviewHighlights)
        com.example.data.update.UpdateStatus.record(context, candidate, background = false)
        settings(true, compact = false)
        openDetail("updates")
        compose.onNodeWithTag("update_version").assertTextContains(candidate.tag, substring = true)
        compose.onNodeWithText(updatePreviewHighlights.first()).assertIsDisplayed()
        compose.onNodeWithText(updatePreviewHighlights.last()).assertExists()
        compose.onNodeWithTag("download_update").assertIsEnabled()
        compose.onNodeWithTag("install_update").assertDoesNotExist()
        compose.onNodeWithTag("update_automatic").assertIsOff()
        compose.onNodeWithTag("check_update").assertIsEnabled()
        capture("updates")
        compose.onNodeWithTag("settings_back").performClick()
        compose.onNodeWithTag("update_version").assertDoesNotExist()
    }

    @Test fun updateScreenShowsInstalledReleaseNotesWithoutAnAvailableApk() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        com.example.data.update.UpdateStatus.record(context, null, background = false)
        val notes = checkNotNull(com.example.data.update.installedReleaseNotes(context))
        assertEquals(6, notes.indonesian.size)
        assertEquals(6, notes.english.size)
        settings(true, compact = false)
        openDetail("updates")
        compose.onNodeWithText("Yang baru di versi terpasang").assertIsDisplayed()
        compose.onNodeWithText(notes.indonesian.first()).assertIsDisplayed()
        compose.onNodeWithText(notes.english.first()).assertDoesNotExist()
        compose.onNodeWithTag("download_update").assertDoesNotExist()
        compose.onNodeWithTag("install_update").assertDoesNotExist()
        compose.onNodeWithTag("check_update").assertIsEnabled()
    }

    @Test fun alertsPageIsOffByDefaultAndKeepsTheChosenLimit() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        settings(true, compact = false)
        openDetail("alerts")
        compose.onNodeWithTag("alerts_enabled").assertIsOff()
        compose.onNodeWithTag("alert_cpu_80").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(80, com.example.data.alerts.ServerAlerts(context).threshold(com.example.data.alerts.AlertKind.CPU))
        }
        compose.onNodeWithTag("alert_history").assertExists()
        capture("alerts")
        compose.onNodeWithTag("quiet_on").assertDoesNotExist()
        compose.onNodeWithTag("alerts_enabled").performScrollTo().performClick()
        compose.onNodeWithTag("quiet_on").performScrollTo().assertIsOff().performClick()
        // Scrolling to the chip itself would only move its own sideways row.
        compose.onNodeWithTag("quiet_from").performScrollTo()
        compose.onNodeWithTag("quiet_from_23").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            val alerts = com.example.data.alerts.ServerAlerts(context)
            assertEquals(com.example.data.alerts.ServerAlerts.QuietHours(true, 23, 7), alerts.quietHours)
            alerts.enabled = false
        }
        capture("alerts-quiet")
    }

    @Test fun serverInspectionPagesAskForAConnectionFirst() {
        settings(true, compact = false)
        for (page in listOf("services", "audit")) {
            openDetail(page)
            compose.onNodeWithTag("inspect_not_connected").assertIsDisplayed()
            compose.onNodeWithTag("audit_run").assertDoesNotExist()
            capture("$page-empty")
            compose.onNodeWithTag("settings_back").performClick()
        }
    }

    @Test fun monitoringStartsUnconfiguredAndRefusesAddressesWithSecrets() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences("service_monitor", 0).edit().clear().commit()
        settings(true, compact = false)
        openDetail("monitoring")
        compose.onNodeWithTag("monitor_no_urls").assertExists()
        capture("monitoring-empty")
        val input = compose.onNodeWithTag("monitor_url_input")
        input.performScrollTo().performTextInput("https://a.example/?token=x")
        compose.onNodeWithTag("monitor_url_add").performScrollTo().performClick()
        compose.onNodeWithTag("monitor_no_urls").assertExists()
        input.performScrollTo().performTextReplacement("https://a.example/health")
        compose.onNodeWithTag("monitor_url_add").performScrollTo().performClick()
        compose.onNodeWithTag("monitor_no_urls").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf("https://a.example/health"), com.example.data.monitor.MonitorStore(context).urls())
        }
    }

    @Test fun sshPageCreatesAKeyAndShowsOnlyItsPublicSide() {
        settings(true, compact = false)
        openDetail("ssh")
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("ssh_key_create"))
        compose.onNodeWithTag("ssh_key_none").assertExists()
        compose.onNodeWithTag("ssh_key_create").performScrollTo().performClick()
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("ssh_key_info").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("ssh_key_info").assertTextContains("ssh-ed25519", substring = true)
        compose.onAllNodesWithText("PRIVATE KEY", substring = true).assertCountEquals(0)
        capture("ssh-key")
    }

    @Test fun profilePopupsAndOfflineDocumentsCanBeDismissed() {
        settings(true, compact = false)
        openDetail("connection")
        val list = compose.onNodeWithTag("settings_list")
        for ((entry, dialog) in listOf("profile_export" to "backup_dialog", "profile_import" to "import_dialog")) {
            list.performScrollToNode(hasTestTag(entry))
            compose.onNodeWithTag(entry).performScrollTo().performClick()
            compose.onNodeWithTag(dialog).assertIsDisplayed()
            capturePanel(dialog)
            compose.onNodeWithText("Batal").performClick()
            compose.onNodeWithTag(dialog).assertDoesNotExist()
        }
        compose.onNodeWithTag("settings_back").performClick()
        openDetail("about")
        list.performScrollToNode(hasTestTag("app_notices"))
        capture("documents")
        list.performScrollToNode(hasTestTag("app_license"))
        compose.onNodeWithTag("app_license").performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("document_text").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("document_text").assertTextContains("GNU GENERAL PUBLIC LICENSE", substring = true)
        capturePanel("document_reader")
        compose.onNodeWithTag("document_text").performTouchInput { swipeUp() }
        compose.onNodeWithTag("close_document").assertIsDisplayed().performClick()
        compose.onNodeWithTag("document_reader").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w393dp-h895dp-mdpi")
    fun usageFromSettingsFiltersServicesWithCostAndTokensOnly() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        ChatUsage.clear(context)
        val now = System.currentTimeMillis()
        for (day in listOf(27, 24, 23, 21, 19, 17, 16, 15, 14, 13, 12, 8, 4, 3, 2, 1, 0)) {
            val n = 3000L + day * 1457L % 12000L
            ChatUsage.record(context, "OpenClaw", UsageCount(1, 1, n, 1900, n + 1900, cached = 1800, cacheReports = 1,
                priced = 1, usd = n / 100000.0), now - day * 86400000L, session = "session-$day")
            if (day % 3 != 0) ChatUsage.record(context, "Hermes Agent", UsageCount(1, 1, n * 2, 5600, n * 2 + 5600),
                now - day * 86400000L, session = "hermes-$day")
        }
        settings(dark = true, compact = false)
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_usage"))
        compose.onNodeWithTag("settings_usage").performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("usage_chart").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("usage_period_2").assertIsSelected()
        compose.waitForIdle()
        capture("usage_tokens_demo")
        compose.onNodeWithText("Biaya").performClick()
        compose.onNodeWithTag("usage_total").assertTextContains("$", substring = true)
        capture("usage_cost_demo")
        compose.onNodeWithTag("usage_filter").performClick()
        compose.onAllNodesWithText("OpenClaw").onLast().performClick()
        compose.onNodeWithText("Hermes Agent").assertDoesNotExist()
        compose.onNodeWithText("Batas").assertDoesNotExist()
        compose.onNodeWithTag("usage_metric_0").assertIsSelected()
        compose.onNodeWithText("24 jam").performClick()
        compose.onNodeWithTag("usage_period_0").assertIsSelected()
        compose.onNodeWithText("90 hari").performClick()
        compose.onNodeWithTag("usage_period_3").assertIsSelected()
        compose.onNodeWithTag("settings_back").performClick()
        compose.onNodeWithTag("usage_panel").assertDoesNotExist()
    }

    @Test fun settingsChoiceSheetsShowCurrentOption() {
        settings(true, compact = false)
        for ((tag, id) in listOf("app_theme" to "system", "app_language" to "id")) {
            compose.onNodeWithTag("${tag}_picker").performScrollTo().performClick()
            compose.onNodeWithTag("${tag}_$id").assertIsSelected()
            capturePanel("${tag}_choices")
            compose.onNodeWithTag("${tag}_$id").performClick()
            compose.onNodeWithTag("${tag}_choices").assertDoesNotExist()
        }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_chat"))
        compose.onNodeWithTag("settings_chat").performScrollTo().performClick()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("chat_effort_picker"))
        compose.onNodeWithTag("chat_effort_picker").performScrollTo().performClick()
        compose.onNodeWithTag("chat_effort_high").performClick()
        compose.onNodeWithTag("chat_effort_picker").assertTextContains("Tinggi")
    }

    private fun openDetail(section: String) {
        val nested = section == "ssh" || section == "provider"
        if (nested) {
            compose.onNodeWithTag("settings_$section").assertDoesNotExist()
            compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_connection"))
            compose.onNodeWithTag("settings_connection").performClick()
        }
        val tag = if (nested) "edit_profile_$section" else "settings_$section"
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    private fun returnToIndex(section: String, backAction: () -> Unit) {
        backAction()
        if (section == "ssh" || section == "provider") {
            compose.onNodeWithTag("edit_profile_$section").assertIsDisplayed()
            backAction()
        }
        compose.onNodeWithTag("settings_back").assertDoesNotExist()
    }

    @Test fun darkSettingsWithBottomNavigation() {
        settings(true, compact = false)
        capture("settings-dark")
        for (section in listOf("connection", "terminal", "chat", "ssh", "provider")) {
            openDetail(section)
            capture("settings-$section-dark")
            val list = compose.onNodeWithTag("settings_list").fetchSemanticsNode().boundsInRoot
            val bar = compose.onNodeWithTag("liquid_bottom_nav").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("Settings overlaps navigation on $section", list.bottom <= bar.top)
            compose.onNodeWithTag("save_settings_button").assertDoesNotExist()
            if (section == "provider") {
                compose.onNodeWithTag("llm_provider_picker").performClick()
                capturePanel("llm_provider_choices")
                compose.onNodeWithTag("llm_provider_custom").performClick()
                compose.onNodeWithTag("settings_test_ai").performScrollTo().assertIsDisplayed()
            }
            returnToIndex(section) { compose.onNodeWithTag("settings_back").performClick() }
        }
    }

    @Test fun settingsDetailsAndBack() {
        settings(false)
        capture("settings")
        for (section in listOf("terminal", "chat", "ssh", "provider")) {
            openDetail(section)
            compose.onNodeWithTag("settings_back").assertIsDisplayed()
            if (section == "terminal" || section == "chat") compose.onNodeWithTag("settings_save_top").assertDoesNotExist()
            else compose.onNodeWithTag("settings_save_top").assertIsDisplayed()
            capture("settings-$section")
            returnToIndex(section) { compose.runOnIdle { back.onBackPressed() } }
        }
    }

    @Test fun hostArtIsPerProfileAndUnknownBackupIdsHaveSafeDefaults() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("homeserver_encrypted_vault", Context.MODE_PRIVATE)
        prefs.edit().putString("saved_profile_ids", "lab,dev,old")
            .putString("profile_lab_name", "Lab").putString("profile_lab_mascot", "hermes")
            .putString("profile_dev_name", "Dev").putString("profile_dev_mascot", "future-icon")
            .putString("profile_old_name", "Tailscale").commit()
        val profiles = EncryptedStorage(context).loadProfiles()
        assertEquals(listOf(HostMascot.HERMES, HostMascot.HOUSE, HostMascot.CLOUD), profiles.map { it.mascot })
        assertEquals(HostMascot.entries.size, HostMascot.entries.map { it.art }.distinct().size)
        assertEquals(HostMascot.HERMES, profiles.first().copy(config = ServerConfig()).mascot)
    }

    @Test fun hostMascotCanBeChangedFromTheActiveProfile() {
        settings(false)
        compose.onNodeWithTag("settings_connection").performClick()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("choose_host_mascot"))
        compose.onNodeWithTag("choose_host_mascot").performClick()
        compose.onNodeWithTag("mascot_house").assertIsSelected()
        capturePanel("host_mascot_picker", "host_mascot_picker_light")
        compose.onNodeWithTag("mascot_terminal").performClick()
        compose.onNodeWithTag("host_art_terminal", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("profile_art_lab_terminal", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("profile_art_dev_house", useUnmergedTree = true).assertExists()
        capture("profile-mascot")
    }

    @Test fun compactSettingsAllowsCancelingDestructiveActions() {
        settings(true)
        capture("settings-dark-small")
        compose.onNodeWithTag("settings_connection").performClick()
        capture("profiles-small")
        compose.onNodeWithTag("add_host").performClick()
        compose.onNodeWithText("Nama profil").assertIsDisplayed()
        compose.onNodeWithTag("settings_save_top").assertIsNotEnabled()
        compose.onNodeWithTag("profile_name").performTextInput("Test host")
        compose.onNodeWithTag("choose_host_mascot").performClick()
        compose.onNodeWithTag("mascot_server").assertIsSelected()
        compose.onNodeWithTag("mascot_hermes").performScrollTo().performClick()
        compose.onNodeWithTag("host_art_hermes", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("profile_name").assertTextContains("Test host")
        compose.onNodeWithTag("choose_host_mascot").performClick()
        compose.onNodeWithTag("mascot_hermes").assertIsSelected()
        capturePanel("host_mascot_picker")
        compose.onNode(hasText("Batal") and hasAnyAncestor(hasTestTag("host_mascot_picker"))).performClick()
        compose.onNodeWithTag("host_art_hermes", useUnmergedTree = true).assertIsDisplayed()
        capture("add-host-small")
        compose.onNodeWithText("Batal").performScrollTo().performClick()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("profile_options"))
        compose.onNodeWithTag("profile_options").performScrollTo().performClick()
        compose.onNodeWithTag("clear_profile_fields").performScrollTo().performClick()
        compose.onNodeWithText("Batal").performClick()
        compose.onNodeWithTag("profile_options").performClick()
        compose.onNodeWithTag("delete_profile").performScrollTo().performClick()
        compose.onNodeWithText("Batal").performClick()
        compose.onNodeWithTag("settings_back").performClick()
        compose.onNodeWithText("Home Lab").assertIsDisplayed()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_about"))
        compose.onNodeWithTag("settings_about").performClick()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("reset_app_preferences"))
        compose.onNodeWithTag("reset_app_preferences").performClick()
        compose.onNodeWithTag("confirm_reset").assertIsDisplayed()
        compose.onNodeWithText("Batal").performClick()
        compose.onNodeWithTag("confirm_reset").assertDoesNotExist()
    }
}
