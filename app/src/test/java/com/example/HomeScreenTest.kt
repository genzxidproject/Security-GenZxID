package com.example

import androidx.core.view.allViews
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import com.example.ui.home.QuickCommands
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.model.ServerConfig
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.Capacity
import com.example.data.ssh.ServerMetrics
import com.example.data.ssh.SshTerminalManager
import com.example.ui.home.HomeLayout
import com.example.ui.home.ServicesHeader
import com.example.ui.home.HomeScreen
import com.example.ui.home.DockerOverview
import com.example.data.ssh.parseContainers
import com.example.ui.home.ServerOverview
import com.example.ui.terminal.TerminalScreen
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [28], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenTest {
    @get:Rule val compose = createComposeRule()

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) = compose.onRoot().captureRoboImage(
        filePath = "build/outputs/dashboard/$name.png",
        roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
    )

    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureDialog(tag: String, name: String) = compose.onNodeWithTag(tag).captureRoboImage(
        filePath = "build/outputs/dashboard/$name.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))

    @Test fun dockerHeaderStaysPutWhenFlingingPastBothEnds() {
        val rows = parseContainers((1..12).joinToString("\n") {
            "service-$it-long-container-name-for-compact-displays|example/service:stable|running"
        })
        compose.setContent { MyApplicationTheme(darkTheme = true) { DockerOverview(rows, false) {} } }
        compose.onNodeWithTag("docker_all").performClick()
        val header = compose.onNodeWithTag("docker_header")
        val list = compose.onNodeWithTag("docker_rows")
        captureDialog("docker_list", "docker-long")
        val initial = header.assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        list.performScrollToIndex(rows.lastIndex)
        list.performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithText(rows.last().name).assertIsDisplayed()
        assertEquals(initial, header.fetchSemanticsNode().boundsInWindow)
        list.performScrollToIndex(0)
        list.performTouchInput { swipeDown() }
        compose.waitForIdle()
        assertEquals(initial, header.fetchSemanticsNode().boundsInWindow)
        assertTrue(list.fetchSemanticsNode().boundsInWindow.top >= initial.bottom)
        compose.onNodeWithContentDescription("Tutup").assertIsDisplayed().performClick()
        header.assertDoesNotExist()
    }

    @Test fun serverListSearchesFiltersAndNeverClaimsAnUnconnectedServer() {
        fun server(id: String, name: String, group: com.example.data.fleet.ServerGroup) = com.example.data.fleet.FleetServer(
            com.example.data.model.ConnectionProfile(id, name, ServerConfig(sshHost = "$id.example.org", sshUser = "root", sshPassword = "x")),
            false, group, com.example.data.fleet.FleetStatus.DISCONNECTED, null, false)
        var chosen: String? = null
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                com.example.ui.home.ServerFleetList(listOf(server("web", "Web utama", com.example.data.fleet.ServerGroup.PRODUCTION),
                    server("uji", "Server uji", com.example.data.fleet.ServerGroup.STAGING)),
                    {}, { chosen = it.profile.id }, {}, { _, _ -> })
            }
        }
        compose.onNodeWithText("2 profil · 0 tersambung").assertIsDisplayed()
        compose.onNodeWithText("Tersambung", substring = false).assertDoesNotExist()
        capture("server-fleet")
        compose.onNodeWithTag("fleet_filter_staging").performClick()
        compose.onNodeWithTag("fleet_server_web").assertDoesNotExist()
        compose.onNodeWithTag("fleet_filter_all").performClick()
        compose.onNodeWithTag("fleet_search").performTextInput("web")
        compose.onNodeWithTag("fleet_server_uji").assertDoesNotExist()
        compose.onNodeWithText("Web utama").performClick()
        compose.runOnIdle { assertEquals("web", chosen) }
    }

    @Test fun editorAsksBeforeDiscardingAndPermissionsShowTheirResult() {
        val document = com.example.data.sftp.EditableText.decode("/etc/app.conf", "port=1\n".toByteArray())
        val editor = androidx.compose.runtime.mutableStateOf<com.example.ui.files.TextEditor?>(com.example.ui.files.TextEditor("/etc/app.conf",
            com.example.data.model.ServerConfig("web", 22, "me", "x"), document, document.text, busy = false))
        val item = com.example.data.sftp.RemoteFileItem("run.sh", "/srv/run.sh", false, 10, "-rw-r--r--", 0)
        var applied = 0
        var saves = 0
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                val open = editor.value
                if (open == null) com.example.ui.files.PermissionDialog(item, {}) { applied = it }
                else com.example.ui.files.TextEditorDialog(open, { editor.value = open.copy(text = it) }, { saves++ }, { editor.value = null })
            }
        }
        compose.onNodeWithTag("editor_save").assertIsNotEnabled()
        compose.onNodeWithTag("editor_text").performTextReplacement("port=2\n")
        captureDialog("text_editor", "text-editor")
        compose.onNodeWithTag("editor_save").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, saves) }
        compose.onNodeWithContentDescription("Tutup").performClick()
        compose.onNodeWithTag("editor_discard").performClick()
        compose.onNodeWithTag("text_editor").assertDoesNotExist()
        compose.onNodeWithTag("permission_apply").assertIsNotEnabled()
        compose.onNodeWithTag("permission_0_2").performClick()
        compose.onNodeWithText("644 → 744").assertExists()
        captureDialog("permission_dialog", "permissions")
        compose.onNodeWithTag("permission_apply").performClick()
        compose.runOnIdle { assertEquals("744", applied.toString(8)) }
    }

    @Test fun auditReportAndServiceListShowWhatWasRead() {
        val findings = com.example.data.monitor.parseAudit("sshd permitrootlogin yes\nupdates 0 0\nlists 1\nroot root\naudit done")
        val units = com.example.data.monitor.parseServices("web.service loaded failed failed Web app\nssh.service loaded active running SSH\nold.service loaded inactive dead Old job")
        val services = androidx.compose.runtime.mutableStateOf(false)
        val watched = androidx.compose.runtime.mutableStateOf(listOf("gone.service"))
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Column {
                    if (services.value) com.example.ui.settings.ServiceList(units, watched.value, {}) { watched.value += it }
                    else com.example.ui.settings.AuditReport(com.example.data.monitor.AuditResults.Result(1_800_000_000_000L, findings))
                }
            }
        }
        compose.onNodeWithText("1 perlu perhatian", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Login root lewat SSH").assertIsDisplayed()
        capture("audit-report")
        compose.runOnIdle { services.value = true }
        compose.onNodeWithText("1 aktif · 1 gagal · 1 dipantau").assertIsDisplayed()
        compose.onNodeWithText("gone").assertExists()
        compose.onNodeWithText("old").assertDoesNotExist()
        capture("service-list")
        compose.onNodeWithTag("service_watch_web").performClick()
        compose.runOnIdle { assertEquals(listOf("gone.service", "web.service"), watched.value) }
        compose.onNodeWithTag("services_all").performClick()
        compose.onNodeWithText("old").assertExists()
    }

    @Test fun problemSummaryShowsWhatIsKnownAndCanHideOne() {
        fun problem(kind: com.example.data.alerts.AlertKind, server: String, percent: Int? = null) =
            com.example.data.alerts.AlertEvent(1_800_000_000_000L, server, server, kind, true, percent)
        val problems = listOf(problem(com.example.data.alerts.AlertKind.DISK, "web", 93),
            problem(com.example.data.alerts.AlertKind.CPU, "db", 97), problem(com.example.data.alerts.AlertKind.CONNECTION, "mail"),
            problem(com.example.data.alerts.AlertKind.BACKUP, "web"))
        val enabled = androidx.compose.runtime.mutableStateOf(true)
        val shown = androidx.compose.runtime.mutableStateOf(problems)
        var opened = 0
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                com.example.ui.home.ProblemCard(enabled.value, shown.value, setOf("web"), 1, { opened++ }) { shown.value -= it }
            }
        }
        compose.onNodeWithText("4 masalah aktif").assertIsDisplayed()
        compose.onNodeWithText("web · Disk / tinggi: 93%").assertIsDisplayed()
        // Only the CPU of the disconnected server is uncertain.
        compose.onAllNodesWithText("kondisi terakhir", substring = true).assertCountEquals(1)
        compose.onNodeWithText("Backup gagal", substring = true).assertDoesNotExist()
        capture("problem-summary")
        compose.onNodeWithTag("problem_more").performClick()
        compose.onNodeWithText("Backup gagal", substring = true).assertExists()
        compose.onNodeWithTag("problem_hide_disk").performClick()
        compose.onNodeWithText("3 masalah aktif").assertIsDisplayed()
        compose.runOnIdle { shown.value = emptyList() }
        compose.onNodeWithText("Tidak ada masalah tercatat").assertIsDisplayed()
        compose.runOnIdle { enabled.value = false }
        compose.onNodeWithText("Peringatan server mati").assertIsDisplayed()
        compose.onNodeWithText("Tidak ada masalah tercatat").assertDoesNotExist()
        compose.onNodeWithTag("problem_open").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun chartNeverBridgesMissingOrUnmeasuredReadings() {
        fun at(second: Long, cpu: Float?) = com.example.data.metrics.MetricSample(second * 1000, cpu, null)
        val runs = com.example.ui.home.sampleRuns(listOf(at(0, .1f), at(10, .2f), at(20, null), at(30, .3f), at(300, .4f))) { it.cpu }
        assertEquals(listOf(2, 1, 1), runs.map { it.size })
        assertTrue(com.example.ui.home.sampleRuns(listOf(at(0, .1f))) { it.memory }.isEmpty())
    }

    @Test fun obsidianDashboardWithCollectedSamples() {
        val history = (0..30).map {
            com.example.data.metrics.MetricSample(it * 10_000L, .30f + (it % 5) * .04f, .62f + (it % 7) * .01f)
        }
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(androidx.compose.material3.MaterialTheme.colorScheme.background)) {
                    HomeLayout("demo@example.org:22", {}, {}, false) {
                        ServerOverview(ServerMetrics(.32f, Capacity(2_684_354, 4_194_304), Capacity(7_340_032, 52_428_800), 86525),
                            300_000, false, {}, {}, history) {
                            DockerOverview(parseContainers("web|nginx:alpine|running"), false) {}
                        }
                    }
                    TailHarnessBottomNav(AppTab.HOME, {}, Modifier.align(Alignment.BottomCenter), animationsEnabled = false)
                }
            }
        }
        compose.onNodeWithTag("usage_chart").assertExists()
        compose.onNodeWithTag("history_hour").assertExists()
        compose.onNodeWithTag("history_week").assertExists()
        compose.onNodeWithTag("history_clear").assertExists()
        capture("obsidian-dashboard")
    }

    @Test fun snapshotAndRetryHaveSeparateStates() {
        val metrics = ServerMetrics(.25f, Capacity(3_145_728, 4_194_304), Capacity(7_340_032, 52_428_800), 86525)
        var retried = false
        var opened = false
        val error = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                HomeLayout("demo@example.org", {}, {}, false) {
                    ServerOverview(if (error.value) null else metrics, 0, error.value, { retried = true }, { opened = true }) {
                        DockerOverview(emptyList(), false) {}
                    }
                }
            }
        }
        compose.onNodeWithText("25%").assertIsDisplayed()
        compose.onNodeWithText("75%").assertIsDisplayed()
        compose.onNodeWithText("14%").assertIsDisplayed()
        capture("metrics-fixture")
        compose.onNodeWithTag("home_terminal").performClick()
        assertTrue(opened)
        compose.onNodeWithTag("home_ram").performClick()
        compose.onNodeWithText("Tersedia: 1.0 GiB").assertIsDisplayed()
        captureDialog("metric_detail", "ram")
        compose.onNodeWithText("Tutup").performClick()
        compose.onNodeWithTag("home_disk").performClick()
        compose.onNodeWithText("Tersedia: 43.0 GiB").assertIsDisplayed()
        captureDialog("metric_detail", "disk")
        compose.onNodeWithText("Tutup").performClick()
        compose.onNodeWithTag("home_uptime").performClick()
        compose.onNode(hasText("00:02:05") and hasAnyAncestor(hasTestTag("metric_detail"))).assertIsDisplayed()
        captureDialog("metric_detail", "uptime")
        compose.onNodeWithText("Tutup").performClick()
        compose.runOnIdle { error.value = true }
        compose.onNodeWithTag("metrics_retry").performClick()
        assertTrue(retried)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun dockerIncludesStoppedContainersWithAllRowsAndIndependentRetry() {
        val rows = parseContainers("""web|nginx:alpine|running
            |cache|redis:7|running
            |worker|example/worker:1|exited
            |db|postgres:16|paused
            |queue|example/queue:stable|restarting""".trimMargin())
        var retry = false
        val failed = androidx.compose.runtime.mutableStateOf(false)
        val empty = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(androidx.compose.material3.MaterialTheme.colorScheme.background)) {
                    Box(Modifier.fillMaxSize().padding(bottom = 84.dp)) {
                        HomeLayout("demo@example.org:22", {}, {}, false) {
                            ServerOverview(ServerMetrics(.27f, Capacity(3_145_728, 4_194_304), Capacity(7_340_032, 52_428_800), 86525), 0, false, {}, {}) {
                                DockerOverview(if (failed.value) null else if (empty.value) emptyList() else rows, failed.value) { retry = true }
                            }
                            ServicesHeader(0, false, true) {}
                            QuickCommands(com.example.data.model.CustomSnippet.getDefaultSnippets()) {}
                        }
                    }
                    TailHarnessBottomNav(AppTab.HOME, {}, Modifier.align(Alignment.BottomCenter), animationsEnabled = false)
                }
            }
        }
        compose.onNodeWithText("2/5").assertIsDisplayed()
        compose.onNodeWithText("Container aktif").assertIsDisplayed()
        compose.onNodeWithText("worker").assertDoesNotExist()
        capture("home-docker")
        compose.onNodeWithTag("docker_all").performClick()
        compose.onNodeWithText("worker").assertIsDisplayed()
        compose.onNodeWithText("Berhenti").assertIsDisplayed()
        compose.onNodeWithTag("docker_list").captureRoboImage(filePath = "build/outputs/dashboard/container-list.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        compose.onNode(hasText("Dijeda") and hasAnyAncestor(hasTestTag("docker_list"))).assertIsDisplayed()
        compose.onNodeWithContentDescription("Tutup").performClick()
        compose.runOnIdle { failed.value = true }
        compose.onNodeWithTag("docker_retry").performClick()
        assertTrue(retry)
        compose.onNodeWithText("27%").assertIsDisplayed()
        compose.runOnIdle { failed.value = false; empty.value = true }
        compose.onNodeWithText("Belum ada container.").assertIsDisplayed()
        assertTrue(parseContainers("").isEmpty())
        assertTrue(runCatching { parseContainers("unexpected response") }.isFailure)
    }

    @Test fun containerDialogShowsDetailsLogsAndConfirmsEveryAction() {
        val rows = parseContainers("web|nginx:alpine|running\nworker|registry.example.org/workers/background:latest|exited\nweird name|x|running".replace("weird name", "bad,name"))
        val acted = mutableListOf<Pair<String, com.example.data.ssh.DockerAction>>()
        var changed = 0
        val control = com.example.ui.home.DockerControl(
            detail = { com.example.data.ssh.ContainerDetail(if (it == "web") "running" else "exited", "2026-12-19T01:02:03Z", 0, 1, "always", listOf("80/tcp")) },
            logs = { "2026-12-19T01:00:00Z listening" },
            act = { name, action -> acted += name to action })
        compose.setContent { MyApplicationTheme(darkTheme = true) { DockerOverview(rows, false, control, "demo@lab.example.org", { changed++ }) {} } }
        compose.onNodeWithTag("docker_all").performClick()
        compose.onNodeWithTag("docker_row_web").performClick()
        compose.onNodeWithTag("container_dialog").assertIsDisplayed()
        compose.waitUntil(5000) { compose.onAllNodesWithText("80/tcp").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("container_action_start").assertIsNotEnabled()
        compose.onNodeWithTag("container_action_stop").assertIsEnabled()
        captureDialog("container_dialog", "container-detail")
        compose.onNodeWithTag("container_logs_button").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("2026-12-19T01:00:00Z listening").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("container_logs").assertIsDisplayed()
        captureDialog("container_dialog", "container-logs")
        // Nothing runs until the exact command is confirmed.
        compose.onNodeWithTag("container_action_restart").performClick()
        compose.onNodeWithText("docker restart web").assertIsDisplayed()
        assertTrue(acted.isEmpty())
        compose.onNodeWithText("Batal").performClick()
        assertTrue(acted.isEmpty())
        compose.onNodeWithTag("container_action_restart").performClick()
        compose.onNodeWithTag("container_confirm").performClick()
        compose.waitUntil(5000) { acted.isNotEmpty() && compose.onAllNodesWithTag("container_result").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("web" to com.example.data.ssh.DockerAction.RESTART), acted)
        compose.waitUntil(5000) { changed > 0 }
    }

    @Test fun unsupportedContainerNamesAndFailedActionsStayVisibleAndSafe() {
        val rows = parseContainers("bad,name|x|running\nweb|nginx:alpine|exited")
        val acted = mutableListOf<String>()
        val control = com.example.ui.home.DockerControl(
            detail = { com.example.data.ssh.ContainerDetail("exited", "", 137, 0, "no", emptyList()) },
            logs = { error("denied") },
            act = { name, _ -> acted += name; throw java.io.IOException("permission denied while trying to connect to the Docker daemon socket") })
        compose.setContent { MyApplicationTheme(darkTheme = true) { DockerOverview(rows, false, control, "", {}) {} } }
        compose.onNodeWithTag("docker_all").performClick()
        compose.onNodeWithTag("docker_row_bad,name").performClick()
        compose.onNodeWithTag("container_action_start").assertDoesNotExist()
        compose.onNodeWithTag("container_logs_button").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("Tutup").onLast().performClick()
        compose.onNodeWithTag("docker_row_web").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("137").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("container_action_stop").assertIsNotEnabled()
        compose.onNodeWithTag("container_action_start").performClick()
        compose.onNodeWithTag("container_confirm").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithTag("container_result").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("container_result").assertTextContains("permission denied", substring = true)
        assertEquals(listOf("web"), acted)
        compose.onNodeWithTag("container_logs_button").performClick()
        compose.onNodeWithText("Log tidak bisa dibaca.").assertIsDisplayed()
    }

    @Test fun dockerListFiltersByNameAndState() {
        val rows = parseContainers("web|nginx:alpine|running\nworker|queue/runner:1|exited\ndb|postgres:16|running\ncache|redis:7|running\nbackup|restic/restic|exited")
        compose.setContent { MyApplicationTheme(darkTheme = true) { DockerOverview(rows, false) {} } }
        compose.onNodeWithTag("docker_all").performClick()
        compose.onNodeWithTag("docker_filter").assertIsDisplayed()
        compose.onNodeWithTag("docker_filter_stopped").performClick()
        compose.onNodeWithText("worker").assertIsDisplayed()
        compose.onNodeWithText("web").assertDoesNotExist()
        compose.onNodeWithTag("docker_filter_all").performClick()
        compose.onNodeWithTag("docker_search").performTextInput("postgres")
        compose.onNodeWithText("db").assertIsDisplayed()
        compose.onNodeWithText("cache").assertDoesNotExist()
        compose.onNodeWithTag("docker_search").performTextReplacement("zzz")
        compose.onNodeWithTag("docker_no_match").assertIsDisplayed()
        captureDialog("docker_list", "docker-filter")
    }

    @Test fun lightDashboardFitsNarrowPhone() {
        var add = false
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Box(Modifier.size(320.dp, 580.dp)) {
                    HomeLayout("demo@example.org:22", {}, {}, false) {
                        ServerOverview(ServerMetrics(.07f, Capacity(524288, 1048576), Capacity(1048576000, 2097152000), 486525), 0, false, {}, {}) {
                            DockerOverview(parseContainers("web|nginx:alpine|running\nworker|registry.example.org/workers/background:latest|exited"), false) {}
                        }
                        ServicesHeader(0, false, true) { add = true }
                    }
                }
            }
        }
        compose.onNodeWithTag("docker_all").assertIsDisplayed()
        capture("home-docker-light-small")
        compose.onNodeWithTag("home_add_service").performScrollTo().performClick()
        assertTrue(add)
        compose.onNodeWithTag("docker_all").performClick()
        compose.onNodeWithText("Berhenti").assertIsDisplayed()
        captureDialog("docker_list", "docker-light")
        compose.onNodeWithContentDescription("Tutup").performClick()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun servicePopupCanBeReviewedWithoutConnecting() {
        val manager = SshTerminalManager().withTestPty()
        val config = ServerConfig(sshHost = "lab.example.org", sshUser = "demo", sshPassword = "fixture")
        try {
            compose.setContent { MyApplicationTheme(darkTheme = false) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val storage = androidx.compose.runtime.remember { EncryptedStorage(context) }
                HomeScreen(manager, config, storage, true, {}, {})
            } }
            compose.waitUntil(10000) { compose.onAllNodes(hasTestTag("home_add_service") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("home_add_service").performScrollTo().performClick()
            compose.onNodeWithTag("service_dialog").assertIsDisplayed().captureRoboImage(
                filePath = "build/outputs/dashboard/service.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            compose.onNodeWithText("Simpan").assertIsNotEnabled()
            compose.onNodeWithTag("service_name").performTextInput("Monitor")
            compose.onNodeWithTag("service_port").performTextInput("65536")
            compose.onNodeWithText("Simpan").assertIsNotEnabled()
            compose.onNodeWithTag("service_port").performTextReplacement("3000")
            compose.onNodeWithText("https://lab.example.org:3000/").assertIsDisplayed()
            compose.onNodeWithText("HTTP").performClick()
            compose.onNodeWithText("http://lab.example.org:3000/").assertIsDisplayed()
            compose.onNodeWithText("Simpan").assertIsEnabled()
            captureDialog("service_dialog", "service-address")
            compose.onNodeWithText("Batal").performClick()
            compose.onNodeWithTag("service_dialog").assertDoesNotExist()
        } finally { manager.destroy() }
    }

    @Test fun unconfiguredHomeOpensSettingsInsteadOfStartingALocalShell() {
        val manager = SshTerminalManager().withTestPty()
        var settings = false
        try {
            compose.setContent {
                MyApplicationTheme(darkTheme = false) {
                    Box(Modifier.size(320.dp, 600.dp)) {
                        val context = androidx.compose.ui.platform.LocalContext.current
                        HomeScreen(manager, ServerConfig(), EncryptedStorage(context), true, { settings = true }, {})
                    }
                }
            }
            compose.onNodeWithTag("server_overview").assertDoesNotExist()
            capture("setup-small")
            compose.onNodeWithTag("home_connect").performClick()
            assertTrue(settings)
        } finally { manager.destroy() }
    }

    @Test fun terminalCanDismissTheSelectionToolbar() {
        val manager = SshTerminalManager().withTestPty()
        try {
            manager.openTestPty()
            lateinit var root: android.view.View
            lateinit var back: androidx.activity.OnBackPressedDispatcher
            compose.setContent {
                root = androidx.compose.ui.platform.LocalView.current.rootView
                back = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                MyApplicationTheme(darkTheme = false) {
                    Box(Modifier.size(320.dp, 580.dp)) { TerminalScreen(manager, ServerConfig()) }
                }
            }
            // GestureDetector uses the platform looper, not the Compose virtual touch clock.
            fun selectWord() = compose.runOnIdle {
                val view = root.allViews.filterIsInstance<com.example.ui.terminal.TerminalView>().single()
                val down = android.os.SystemClock.uptimeMillis()
                fun touch(action: Int) {
                    val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, 32f, 13f, 0)
                    view.dispatchTouchEvent(event)
                    event.recycle()
                }
                touch(android.view.MotionEvent.ACTION_DOWN)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(800, java.util.concurrent.TimeUnit.MILLISECONDS)
                touch(android.view.MotionEvent.ACTION_UP)
                assertTrue(view.hasSelection)
            }
            selectWord()
            compose.onNodeWithTag("copy_selection").assertIsDisplayed()
            compose.runOnIdle { back.onBackPressed() }
            compose.onNodeWithTag("copy_selection").assertDoesNotExist()
            selectWord()
            compose.onNodeWithTag("copy_selection").assertIsDisplayed()
            capture("terminal-selection")
            val panel = compose.onNodeWithTag("selection_actions").fetchSemanticsNode().boundsInRoot
            val canvas = compose.onNodeWithTag("terminal_canvas").fetchSemanticsNode().boundsInRoot
            assertTrue(panel.top > canvas.top + 24f && panel.bottom < canvas.bottom)
            compose.onNodeWithTag("paste_selection").assertIsDisplayed()
            compose.onNodeWithTag("all_selection").performClick()
            compose.onNodeWithTag("copy_selection").assertIsDisplayed()
            compose.onNodeWithTag("terminal_canvas").performTouchInput { click(center) }
            compose.onNodeWithTag("copy_selection").assertDoesNotExist()
            compose.onNodeWithTag("terminal_keypad").assertIsDisplayed()
            assertTrue(canvas == compose.onNodeWithTag("terminal_canvas").fetchSemanticsNode().boundsInRoot)
            selectWord()
            compose.onNodeWithTag("copy_selection").performClick()
            compose.onNodeWithTag("selection_actions").assertDoesNotExist()
            compose.runOnIdle {
                val clipboard = root.context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                assertTrue(clipboard.primaryClip?.getItemAt(0)?.text.toString() == "Security")
            }
            capture("terminal-small")
        } finally { manager.destroy() }
    }
}
