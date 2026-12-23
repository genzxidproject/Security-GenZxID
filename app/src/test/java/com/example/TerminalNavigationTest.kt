package com.example

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ConnectionProfile
import com.example.data.model.ServerConfig
import com.example.data.ssh.SshSessionHost
import com.example.data.ssh.SshTerminalManager
import com.example.ui.navigation.LiquidGlassBottomNav
import com.example.ui.navigation.navigationPage
import com.example.ui.terminal.TerminalScreen
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [28], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalNavigationTest {
    // Queue profile-load continuations instead of recomposing on the IO worker.
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createComposeRule(kotlinx.coroutines.test.StandardTestDispatcher())

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) = compose.onRoot().captureRoboImage(
        filePath = "build/outputs/workspace/$name.png",
        roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
    )

    @Test fun mainNavigationReturnsAfterLeavingTheCanvas() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = context.getSharedPreferences("homeserver_encrypted_vault", Context.MODE_PRIVATE)
        vault.edit().putString("saved_profile_ids", "local").putString("active_profile_id", "local")
            .putString("profile_local_name", "Test").commit()
        try {
            SshSessionHost.manager(context).withTestPty()
            lateinit var back: androidx.activity.OnBackPressedDispatcher
            compose.setContent {
                back = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                MyApplicationTheme { MainContentScreen() }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("host_library").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("tab_terminal").assertIsSelected()
            compose.onNodeWithTag("terminal_canvas").assertDoesNotExist()
            compose.onNodeWithContentDescription("Pengaturan terminal").performClick()
            compose.onNodeWithTag("terminal_preferences_sheet").assertIsDisplayed()
            compose.onNodeWithTag("tab_terminal").assertIsSelected()
            compose.onNodeWithTag("close_terminal_preferences").performClick()
            compose.onNodeWithTag("configure_terminal_host").performClick()
            compose.onNodeWithTag("choose_host_mascot").assertIsDisplayed()
            compose.onNodeWithTag("settings_test_ssh").assertIsDisplayed()
            compose.runOnIdle { back.onBackPressed() }
            compose.onNodeWithTag("tab_terminal").assertIsSelected()
            compose.onNodeWithTag("tab_home").performClick()
            compose.onNodeWithTag("home_profiles").performClick()
            compose.onNodeWithTag("edit_profile_ssh").performScrollTo().performClick()
            compose.onNodeWithTag("settings_back").performClick()
            compose.onNodeWithTag("edit_profile_ssh").assertIsDisplayed()
            compose.runOnIdle { back.onBackPressed() }
            compose.onNodeWithTag("tab_home").assertIsSelected()
            compose.onNodeWithTag("tab_terminal").performClick()
            compose.onNodeWithTag("local_session").performClick()
            compose.onNodeWithTag("terminal_canvas").assertIsDisplayed()
            compose.onNodeWithTag("liquid_bottom_nav").assertDoesNotExist()
            compose.onNodeWithTag("terminal_back").performClick()
            compose.onNodeWithTag("tab_terminal").assertIsSelected()
            capture("return-to-app")
            compose.onNodeWithTag("tab_settings").performClick()
            compose.onNodeWithTag("settings_terminal").assertIsDisplayed()
            compose.onNodeWithTag("tab_terminal").performClick()
            compose.onNodeWithTag("resume_terminal").performClick()
            compose.onNodeWithTag("terminal_session_picker").assertIsDisplayed()
            compose.onNodeWithTag("liquid_bottom_nav").assertDoesNotExist()
        } finally { SshSessionHost.close() }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Test fun imeResizeKeepsBothRowsInsideAvailableArea() {
        val manager = SshTerminalManager().withTestPty()
        val ime = MutableWindowInsets(WindowInsets(0, 0, 0, 0))
        try {
            manager.openTestPty()
            compose.setContent { MyApplicationTheme {
                Box(Modifier.size(320.dp, 560.dp).windowInsetsPadding(ime)) { TerminalScreen(manager, ServerConfig()) }
            } }
            fun canvas() = compose.onNodeWithTag("terminal_canvas").fetchSemanticsNode().boundsInRoot.height
            val before = canvas()
            compose.runOnIdle { ime.insets = WindowInsets(bottom = 260.dp) }
            assertEquals(before - 260f, canvas(), 1f)
            compose.onNodeWithTag("terminal_keypad").assertIsDisplayed()
            val strip = compose.onNodeWithContentDescription("Cari output").fetchSemanticsNode().boundsInRoot
            assertTrue(strip.bottom <= 300f)
            compose.onNodeWithText("→").performScrollTo().assertIsDisplayed()
            compose.runOnIdle { ime.insets = WindowInsets(0, 0, 0, 0) }
            assertEquals(before, canvas(), 1f)
        } finally { manager.destroy() }
    }

    @Test fun recentShowsTypedPhoneCommandsAndReviewedHomeShortcutsOnlyInTheirSession() {
        val manager = SshTerminalManager().withTestPty()
        val shortcut = com.example.data.model.CustomSnippet.getDefaultSnippets().first()
        val draft = mutableStateOf<com.example.data.model.CustomSnippet?>(null)
        try {
            manager.openTestPty()
            val first = manager.activeSession.value
            compose.setContent {
                MyApplicationTheme {
                    TerminalScreen(manager, ServerConfig(), commandToReview = draft.value, onCommandOpened = { draft.value = null })
                }
            }
            manager.sendRawBytes("ls".toByteArray())
            manager.sendKeyEnter()
            compose.waitUntil(5000) {
                synchronized(first.engine.lock) { first.engine.emulator.screen.transcriptText.contains("fixture.txt") }
            }
            compose.runOnIdle { draft.value = shortcut }
            compose.onNodeWithTag("terminal_command_draft").assertTextContains(shortcut.command)
            compose.onNodeWithText("Sisipkan ke terminal").performClick()
            fun openHistory() {
                compose.onNodeWithTag("terminal_keypad").performClick()
                compose.onNodeWithTag("tool_history").performClick()
            }
            openHistory()
            compose.waitUntil(5000) { compose.onAllNodesWithText("ls").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(shortcut.name).assertIsDisplayed()
            compose.onNodeWithText("ls").assertIsDisplayed()
            capture("recent-commands")
            compose.onNodeWithTag("new_terminal_session").performClick()
            compose.onNodeWithTag("new_local_session").performClick()
            openHistory()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("recent_empty").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(shortcut.name).assertDoesNotExist()
            compose.onNodeWithText("ls").assertDoesNotExist()
        } finally { manager.destroy() }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun tmuxPickerOffersOnlyThisAccountsBookmarksWithoutConnecting() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val policy = com.example.data.ssh.SshBackgroundPolicy
        val store = com.example.data.ssh.TmuxStore(context)
        val manager = SshTerminalManager()
        val active = ServerConfig("fixture.invalid", 22, "fixture", "fixture")
        policy.setTmuxEnabled(context, true)
        try {
            val mine = requireNotNull(store.reserve(active, "verified"))
            val other = requireNotNull(store.reserve(active.copy(sshUser = "different"), "verified"))
            compose.setContent { MyApplicationTheme { TerminalScreen(manager, active) } }
            compose.onNodeWithTag("host_options").performScrollTo().performClick()
            compose.onNodeWithTag("host_manage_tmux").performClick()
            compose.onNodeWithTag("tmux_resume_${mine.name}").assertExists()
            compose.onNodeWithTag("tmux_picker").captureRoboImage(filePath = "build/outputs/workspace/tmux-picker.png",
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            compose.onNodeWithTag("tmux_end_${mine.name}").performScrollTo().performClick()
            compose.onNodeWithText("Akhiri sesi di server?").assertExists()
            compose.onNodeWithText("Batal").performClick()
            assertEquals(listOf(mine), store.saved(active))
            compose.onNodeWithTag("tmux_forget_${mine.name}").performScrollTo().performClick()
            compose.onNodeWithText("Hapus catatan di HP?").assertExists()
            compose.onNodeWithText("Batal").performClick()
            compose.onNodeWithTag("tmux_resume_${other.name}").assertDoesNotExist()
            compose.onNodeWithTag("tmux_new").assertExists()
            compose.onNodeWithTag("tmux_plain").assertExists()
            compose.onNodeWithText("Batal").performClick()
            compose.onNodeWithTag("tmux_new").assertDoesNotExist()
            assertTrue(manager.activeSession.value.isNewSession)
        } finally {
            policy.reset(context)
            manager.destroy()
        }
    }

    @Test fun everyHostTapRequiresAChoiceAndExplicitResumeReusesTheTab() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val policy = com.example.data.ssh.SshBackgroundPolicy
        val store = com.example.data.ssh.TmuxStore(context)
        val manager = SshTerminalManager()
        val tab = manager.activeSession.value
        val host = ServerConfig("fixture.invalid", 22, "fixture", "fixture")
        tab.sshFactory = { throw SecurityException("Test transport blocked") }
        policy.setTmuxEnabled(context, true)
        try {
            val first = requireNotNull(store.reserve(host, "verified"))
            compose.setContent { MyApplicationTheme { TerminalScreen(manager, host) } }
            compose.onNodeWithTag("connect_ssh_button").performScrollTo().performClick()
            compose.onNodeWithTag("new_connection_popup").assertDoesNotExist()
            compose.onNodeWithTag("tmux_plain").assertIsEnabled()
            compose.onNodeWithTag("tmux_new").assertIsEnabled()
            compose.onNodeWithTag("tmux_resume_${first.name}").performScrollTo().performClick()
            compose.waitUntil(5000) { tab.connectionState.value is com.example.data.ssh.TerminalConnectionState.Error }
            assertEquals(first, tab.tmuxTarget)
            compose.onNodeWithTag("new_terminal_session").performClick()
            compose.onNodeWithTag("host_active").performScrollTo().performClick()
            compose.onNodeWithTag("new_connection_popup").assertDoesNotExist()
            compose.onNodeWithTag("tmux_plain").assertIsEnabled()
            compose.onNodeWithTag("tmux_new").assertIsEnabled()
            compose.onNodeWithTag("tmux_resume_${first.name}").performScrollTo().performClick()
            compose.waitUntil(5000) { tab.connectionState.value is com.example.data.ssh.TerminalConnectionState.Error }
            assertSame(tab, manager.sessions.value.single())
            val second = requireNotNull(store.reserve(host, "verified"))
            compose.onNodeWithTag("new_terminal_session").performClick()
            compose.onNodeWithTag("host_active").performScrollTo().performClick()
            compose.onNodeWithTag("tmux_resume_${first.name}").assertExists()
            compose.onNodeWithTag("tmux_resume_${second.name}").assertExists()
            assertSame(tab, manager.sessions.value.single())
        } finally { policy.reset(context); manager.destroy() }
    }

    @Test fun switchingProfileWhileTerminalIsHiddenKeepsBothHostRowsLive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val policy = com.example.data.ssh.SshBackgroundPolicy
        val manager = SshTerminalManager()
        val tab = manager.activeSession.value
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        tab.sshFactory = { attempts.incrementAndGet(); throw SecurityException("Fixture transport") }
        val profiles = listOf("first", "second").map { id ->
            ConnectionProfile(id, id, ServerConfig("$id.invalid", 22, "fixture", "fixture"))
        }
        val selected = mutableStateOf(profiles.first())
        val active = mutableStateOf(AppTab.TERMINAL)
        policy.setTmuxEnabled(context, true)
        try {
            compose.setContent { MyApplicationTheme {
                Box(Modifier.fillMaxSize().navigationPage(AppTab.TERMINAL, active.value)) {
                    TerminalScreen(manager, selected.value.config, savedProfiles = profiles,
                        isTabActive = active.value == AppTab.TERMINAL)
                }
            } }
            compose.onNodeWithTag("connect_ssh_button").assertTextContains("first")
            for (profile in profiles.reversed()) {
                compose.runOnIdle { active.value = AppTab.SETTINGS }
                compose.runOnIdle { selected.value = profile }
                compose.runOnIdle { active.value = AppTab.TERMINAL }
                val other = profiles.single { it != profile }
                for (target in listOf(profile, other)) {
                    val tag = if (target == profile) "connect_ssh_button" else "host_${target.id}"
                    compose.onNodeWithTag(tag).assertTextContains(target.name).performScrollTo().performTouchInput { click() }
                    compose.waitUntil(3000) { compose.onAllNodesWithTag("tmux_plain").fetchSemanticsNodes().isNotEmpty() }
                    compose.onNodeWithTag("tmux_plain").assertIsEnabled()
                    assertEquals(0, attempts.get())
                    if (profile == profiles.first() && target == other) {
                        compose.onNodeWithTag("tmux_plain").performTouchInput { click() }
                        compose.waitUntil(5000) { tab.connectionState.value is com.example.data.ssh.TerminalConnectionState.Error }
                        assertEquals(target.config, tab.lastConfig)
                        assertEquals(1, attempts.get())
                    } else compose.onNodeWithText("Batal").performClick()
                }
            }
        } finally { policy.reset(context); manager.destroy() }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun disconnectAllRequiresExplicitConfirmation() {
        var cancelled = 0
        var stopped = 0
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            com.example.ui.terminal.DisconnectSshDialog({ cancelled++ }, { stopped++ })
        } }
        compose.onNodeWithTag("disconnect_panel").captureRoboImage(filePath = "build/outputs/workspace/disconnect.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val policy = com.example.data.ssh.SshBackgroundPolicy
        compose.onNodeWithTag("disconnect_remember").performClick()
        compose.onNodeWithText("Batal").performClick()
        assertFalse(policy.quickDisconnect(context))
        assertEquals(1, cancelled)
        assertEquals(0, stopped)
        compose.onNodeWithTag("confirm_disconnect_ssh").performClick()
        assertEquals(1, stopped)
        assertTrue(policy.quickDisconnect(context))
        policy.reset(context)
    }

    @Test fun rapidReversalsLeaveTheHostTouchableAndStartExactlyOneTransport() = checkRapidTaps(true)

    @Test fun rapidReversalsAlsoStartPlainSshWithoutTmux() = checkRapidTaps(false)

    private fun checkRapidTaps(tmux: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val policy = com.example.data.ssh.SshBackgroundPolicy
        val manager = SshTerminalManager()
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val tab = manager.activeSession.value
        tab.sshFactory = { attempts.incrementAndGet(); throw SecurityException("Fixture transport") }
        val current = mutableStateOf(AppTab.TERMINAL)
        val changes = mutableListOf<AppTab>()
        val host = ServerConfig("fixture.invalid", 22, "fixture", "fixture")
        policy.setTmuxEnabled(context, tmux)
        try {
            compose.setContent { MyApplicationTheme {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        Box(Modifier.fillMaxSize().navigationPage(AppTab.TERMINAL, current.value)) {
                            TerminalScreen(manager, host, isTabActive = current.value == AppTab.TERMINAL)
                        }
                        Box(Modifier.fillMaxSize().navigationPage(AppTab.HERMES, current.value)
                            .clickable { fail("Outgoing page consumed the host tap") })
                    }
                    LiquidGlassBottomNav(current.value, { changes.add(it); current.value = it }, animationsEnabled = true)
                }
            } }
            compose.onNodeWithTag("connect_ssh_button").performScrollTo()
            val bar = compose.onNodeWithTag("liquid_bottom_nav")
            bar.performTouchInput {
                repeat(4) {
                    click(androidx.compose.ui.geometry.Offset(width * .7f, center.y))
                    click(androidx.compose.ui.geometry.Offset(width * .1f, center.y))
                }
            }
            assertEquals(List(8) { if (it % 2 == 0) AppTab.HERMES else AppTab.TERMINAL }, changes)
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("tab_hermes").performTouchInput { click() }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("tab_hermes").assertIsSelected()
            compose.onNodeWithTag("tab_terminal").performTouchInput { click() }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("tab_terminal").assertIsSelected()
            compose.onNodeWithTag("connect_ssh_button").assertIsDisplayed().performTouchInput { click() }
            compose.mainClock.autoAdvance = true
            if (tmux) {
                compose.waitUntil(5000) { compose.onAllNodesWithTag("tmux_plain").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(0, attempts.get())
                compose.onNodeWithTag("tmux_plain").assertIsEnabled().performTouchInput { click() }
            } else compose.onNodeWithTag("tmux_plain").assertDoesNotExist()
            compose.waitUntil(5000) { tab.connectionState.value is com.example.data.ssh.TerminalConnectionState.Error }
            assertEquals(1, attempts.get())
            assertFalse(tab.usesTmux)
        } finally { compose.mainClock.autoAdvance = true; policy.reset(context); manager.destroy() }
    }

    @Test fun noBookmarksCanStillChoosePlainShellWithoutTmux() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val policy = com.example.data.ssh.SshBackgroundPolicy
        val manager = SshTerminalManager()
        val tab = manager.activeSession.value
        tab.sshFactory = { throw SecurityException("Test transport blocked") }
        policy.setTmuxEnabled(context, true)
        try {
            compose.setContent { MyApplicationTheme { TerminalScreen(manager, ServerConfig("fixture.invalid", 22, "fixture", "fixture")) } }
            compose.onNodeWithTag("connect_ssh_button").performScrollTo().performClick()
            compose.onNodeWithTag("tmux_new").assertIsEnabled()
            assertTrue(tab.isNewSession)
            compose.onNodeWithTag("tmux_plain").performClick()
            compose.waitUntil(5000) { tab.connectionState.value is com.example.data.ssh.TerminalConnectionState.Error }
            assertFalse(tab.usesTmux)
        } finally { policy.reset(context); manager.destroy() }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun tmuxHistoryLoadsOnlyOncePerRequestAndReturnsToTerminal() {
        var calls = 0
        val open = mutableStateOf(true)
        compose.setContent { MyApplicationTheme {
            if (open.value) com.example.ui.terminal.TmuxHistory(com.example.data.preferences.AppPreferences(), 4, {
                if (++calls == 1) error("offline")
                List(1000) { "[worker]  task ${1000 - it}    completed" }
            }) { open.value = false }
        } }
        compose.onNodeWithText("Coba lagi").performClick()
        compose.onNodeWithTag("tmux_lines").performScrollToIndex(300)
        compose.onNodeWithText("[worker]  task 700    completed").assertIsDisplayed()
        compose.onNodeWithTag("tmux_history").captureRoboImage(filePath = "build/outputs/workspace/tmux-history.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        compose.onNodeWithTag("tmux_history_close").performClick()
        compose.onNodeWithTag("tmux_history").assertDoesNotExist()
        assertEquals(2, calls)
    }

    @Test fun connectionOptionsOpenSftpOnlyForTheConfiguredProfile() {
        val manager = SshTerminalManager().withTestPty()
        val active = ServerConfig(sshHost = "one.example.org", sshUser = "demo", sshPassword = "fixture")
        val profiles = listOf(ConnectionProfile("one", "Studio", active), ConnectionProfile("two", "Build", active.copy(sshHost = "two.example.org")))
        val files = mutableStateOf(false)
        try {
            compose.setContent { MyApplicationTheme {
                TerminalScreen(manager, active, savedProfiles = profiles, onOpenFiles = { files.value = true })
            } }
            compose.onNodeWithContentDescription("Urutkan A–Z").performClick()
            val build = compose.onNodeWithText("Build").fetchSemanticsNode().boundsInRoot
            assertTrue(build.top < compose.onNodeWithText("Studio").fetchSemanticsNode().boundsInRoot.top)
            capture("connection-library")
            compose.onNodeWithTag("open_sftp").assertDoesNotExist()
            compose.onNodeWithTag("host_options").performClick()
            compose.onNodeWithText("Hubungkan SSH").assertIsDisplayed()
            compose.onNodeWithTag("host_open_sftp").assertIsDisplayed().performClick()
            assertTrue(files.value)
            assertTrue(manager.activeSession.value.isNewSession)
        } finally { manager.destroy() }
    }
}
