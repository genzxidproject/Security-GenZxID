package com.example

import androidx.compose.ui.test.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.hermes.HermesApiClient
import com.example.data.model.ServerConfig
import com.example.ui.settings.ModelTestBoard
import com.example.ui.settings.ModelTestPanel
import com.example.ui.settings.ModelTestResult
import com.example.ui.settings.formatLatency
import com.example.ui.settings.rankedResults
import com.example.ui.settings.runModelTest
import com.example.ui.settings.testSummary
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [28], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModelTestPanelTest {
    @get:Rule val compose = createComposeRule()

    @Before fun clean() {
        ModelTestBoard.clear()
        // The first OkHttp call in a JVM initializes its platform; do it here, outside the Compose wait loop.
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"warm"}]}"""))
            runBlocking { HermesApiClient().fetchAvailableModels(ServerConfig(hermesBaseUrl = server.url("/v1").toString())) }
        }
    }

    // Network replies resume on the main looper; keep it running while waiting.
    private fun settle(timeout: Long = 60_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < end) {
            compose.waitForIdle()
            if (condition()) return
            // Dialog windows can miss frames late in a long JVM run; push one through explicitly.
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20))
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(50)
        }
        val tree = runCatching { compose.onAllNodes(isRoot(), useUnmergedTree = true).printToString(maxDepth = Int.MAX_VALUE) }.getOrElse { it.toString() }
        throw AssertionError("Condition not met in $timeout ms\n$tree")
    }

    // Lazy rows outside the viewport are not composed; scroll the list to the node first.
    private fun reveal(tag: String, timeout: Long = 60_000) = try {
        settle(timeout) {
            compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
                runCatching { compose.onNodeWithTag("model_test_list").performScrollToNode(hasTestTag(tag)) }.isSuccess
        }
    } catch (e: AssertionError) {
        runCatching { println("reveal-$tag\n" + compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).printToString(maxDepth = Int.MAX_VALUE)) }
        throw e
    }

    private fun provider(models: List<String>, failing: Set<String> = emptySet(), sent: MutableList<String> = mutableListOf()) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.path == "/v1/models") return MockResponse().setBody("""{"data":[${models.joinToString(",") { """{"id":"$it"}""" }}]}""")
            val body = request.body.readUtf8()
            sent += body
            val model = models.firstOrNull { body.contains("\"$it\"") }.orEmpty()
            return if (model in failing) MockResponse().setResponseCode(401).setBody("""{"error":{"message":"denied"}}""")
            else MockResponse().setBody("""{"choices":[{"message":{"content":"OK from $model"}}]}""")
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) = compose.onNodeWithTag("model_test_dialog").captureRoboImage(
        filePath = "build/outputs/workspace/$name.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))

    @Test fun oneTestSendsOneMessageAndReportsFailuresWithoutRetry() = runBlocking {
        MockWebServer().use { server ->
            val sent = mutableListOf<String>()
            server.dispatcher = provider(listOf("fast", "denied"), setOf("denied"), sent)
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "fast")
            var now = 0L
            val clock = { now.also { now += 1250 } }
            val ok = runModelTest(HermesApiClient(), config, "fast", clock)
            assertTrue(ok.ok)
            assertEquals(1250L, ok.millis)
            assertEquals("OK from fast", ok.detail)
            val bad = runModelTest(HermesApiClient(), config, "denied", clock)
            assertFalse(bad.ok)
            assertTrue(bad.detail, bad.detail.isNotBlank())
            assertEquals(2, sent.size)
        }
    }

    @Test fun summaryRanksFastestSuccessesFirstAndFailuresLast() {
        val rows = listOf(
            ModelTestResult("A", "slow", true, 4000, "OK"), ModelTestResult("B", "broken", false, 90, "HTTP 401"),
            ModelTestResult("C", "quick", true, 800, "OK"))
        assertEquals(listOf("quick", "slow", "broken"), rankedResults(rows).map { it.model })
        assertEquals("1.2 s", formatLatency(1250))
        val text = testSummary(rows)
        assertTrue(text.lines().drop(1).first().contains("quick"))
        assertTrue(text.contains("GAGAL"))
        assertFalse(text.contains("Authorization"))
    }

    @Test fun nothingIsSentUntilARowIsTappedAndComparisonKeepsEveryProvider() {
        MockWebServer().use { server ->
            val sent = mutableListOf<String>()
            server.dispatcher = provider(listOf("alpha", "beta", "gamma"), setOf("beta"), sent)
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "alpha")
            ModelTestBoard.add(ModelTestResult("Elsewhere", "other-model", true, 2100, "OK"))
            compose.setContent { MyApplicationTheme(darkTheme = true) { ModelTestPanel(HermesApiClient(), config) {} } }
            reveal("model_test_run_beta")
            assertTrue(sent.isEmpty())
            reveal("model_test_run_alpha")
            compose.onNodeWithTag("model_test_run_alpha").performClick()
            compose.waitUntil(60_000) { compose.onAllNodesWithTag("model_test_ok_alpha", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, sent.size)
            reveal("model_test_run_beta")
            compose.onNodeWithTag("model_test_run_beta").performClick()
            compose.waitUntil(60_000) { compose.onAllNodesWithTag("model_test_fail_beta", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(2, sent.size)
            reveal("model_test_row_gamma")
            assertEquals(3, ModelTestBoard.results.size)
            compose.onNodeWithTag("model_test_copy").assertIsEnabled()
            capture("model-test")
        }
    }

    @Test fun longListsGetASearchFieldAndNothingRunsOnItsOwn() {
        MockWebServer().use { server ->
            val sent = mutableListOf<String>()
            server.dispatcher = provider((1..12).map { "model-$it" }, sent = sent)
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "model-1")
            compose.setContent { MyApplicationTheme(darkTheme = true) { ModelTestPanel(HermesApiClient(), config) {} } }
            reveal("model_test_search")
            compose.onNodeWithTag("model_test_search").performTextInput("model-12")
            reveal("model_test_run_model-12")
            compose.waitUntil(60_000) { compose.onAllNodesWithTag("model_test_run_model-2").fetchSemanticsNodes().isEmpty() }
            assertTrue(sent.isEmpty())
        }
    }

    @Test fun aFailedModelListStillAllowsTheChosenModel() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(403) }
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "chosen")
            compose.setContent { MyApplicationTheme(darkTheme = true) { ModelTestPanel(HermesApiClient(), config) {} } }
            compose.waitUntil(60_000) { compose.onAllNodesWithTag("model_test_list_error").fetchSemanticsNodes().isNotEmpty() }
            // The chosen model stays in the list and can be tested; the bottom button counts it.
            settle { runCatching { compose.onNodeWithTag("model_test_all").assertTextContains("(1)", substring = true).assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("model_test_all").performClick()
            settle { compose.onAllNodesWithTag("model_test_all_dialog").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun testAllAsksOnceThenRunsEveryVisibleModelInOrder() {
        MockWebServer().use { server ->
            val sent = mutableListOf<String>()
            server.dispatcher = provider(listOf("alpha", "beta", "gamma"), setOf("gamma"), sent)
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "alpha")
            compose.setContent { MyApplicationTheme(darkTheme = true) { ModelTestPanel(HermesApiClient(), config) {} } }
            reveal("model_test_run_beta")
            settle { runCatching { compose.onNodeWithTag("model_test_all").assertTextContains("(3)", substring = true).assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("model_test_all").performClick()
            compose.onNodeWithTag("model_test_all_dialog").assertIsDisplayed()
            compose.onNodeWithText("Batal").performClick()
            assertTrue(sent.isEmpty())
            compose.onNodeWithTag("model_test_all").performClick()
            compose.onNodeWithTag("model_test_all_confirm").performClick()
            settle { ModelTestBoard.results.size == 3 && compose.onAllNodesWithTag("model_test_all").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(3, sent.size)
            assertEquals(listOf("alpha", "beta", "gamma"), sent.map { body -> listOf("alpha", "beta", "gamma").first { body.contains("\"$it\"") } })
            assertEquals(setOf("gamma"), ModelTestBoard.results.filter { !it.ok }.map { it.model }.toSet())
        }
    }

    @Test fun iconGallery() {
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.testTag("gallery")
                .androidx_bg().padding(12.dp)) {
                androidx.compose.foundation.layout.Row { listOf("9router", "google", "chatgpt", "claude", "openrouter", "custom").forEach {
                    com.example.ui.settings.ProviderSymbol(it) } }
                androidx.compose.foundation.layout.Row { listOf(com.example.R.drawable.pal_trash, com.example.R.drawable.pal_info,
                    com.example.R.drawable.pal_search, com.example.R.drawable.pal_refresh, com.example.R.drawable.pal_keys, com.example.R.drawable.pal_terminal).forEach {
                    com.example.ui.components.MiniArt(it, size = 40) } }
            }
        } }
        compose.onNodeWithTag("gallery").captureRoboImage(filePath = "build/outputs/workspace/icon-gallery.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
    @Test fun aPassedModelCanBeSwitchedToFromItsRow() {
        MockWebServer().use { server ->
            server.dispatcher = provider(listOf("alpha", "beta", "gamma"), setOf("beta"))
            val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "alpha")
            val used = mutableListOf<String>()
            compose.setContent { MyApplicationTheme(darkTheme = true) { ModelTestPanel(HermesApiClient(), config, onUse = { used += it }) {} } }
            reveal("model_test_run_gamma")
            // Nothing offers a switch before a model has passed.
            assertTrue(compose.onAllNodesWithTag("model_test_use_gamma").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("model_test_run_beta").performClick()
            settle { compose.onAllNodesWithTag("model_test_fail_beta", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            // A failed model and the model already in use never offer a switch.
            assertTrue(compose.onAllNodesWithTag("model_test_use_beta").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("model_test_run_alpha").performClick()
            settle { compose.onAllNodesWithTag("model_test_ok_alpha", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(compose.onAllNodesWithTag("model_test_use_alpha").fetchSemanticsNodes().isEmpty())
            reveal("model_test_run_gamma")
            compose.onNodeWithTag("model_test_run_gamma").performClick()
            settle { compose.onAllNodesWithTag("model_test_use_gamma").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(used.isEmpty())
            compose.onNodeWithTag("model_test_use_gamma").performClick()
            assertEquals(listOf("gamma"), used)
        }
    }
}

private fun androidx.compose.ui.Modifier.androidx_bg() = this.then(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color(0xff101624)))

