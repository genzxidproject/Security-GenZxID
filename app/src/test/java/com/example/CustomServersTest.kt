package com.example

import com.example.data.hermes.HermesApiClient
import com.example.data.hermes.effortLevels
import com.example.data.model.LlmProvider
import com.example.data.model.ServerConfig
import com.example.data.model.isCustomProvider
import com.example.data.security.decodeProviders
import com.example.data.security.encodeProviders
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class CustomServersTest {
    private val original = ServerConfig(hermesBaseUrl = "https://first.example/v1", hermesApiKey = "first-fixture", hermesModel = "first-model")

    @Test fun severalCustomServersKeepTheirOwnNameUrlKeyAndModel() {
        val router = original.addCustomServer("9Router", "custom_router")
            .copy(hermesBaseUrl = "https://router.example/v1", hermesApiKey = "router-fixture", hermesModel = "router-model")
        val magpie = router.addCustomServer("Magpie", "custom_magpie")
            .copy(hermesBaseUrl = "https://magpie.example/v1", hermesApiKey = "magpie-fixture", hermesModel = "magpie-model")
        assertEquals("custom_magpie", magpie.hermesProvider)
        assertEquals(listOf("custom", "custom_router", "custom_magpie"), magpie.customServerIds)
        assertEquals("Magpie", magpie.providerLabel())

        val backToRouter = magpie.selectProviderId("custom_router")
        assertEquals("https://router.example/v1", backToRouter.hermesBaseUrl)
        assertEquals("router-fixture", backToRouter.hermesApiKey)
        assertEquals("router-model", backToRouter.hermesModel)
        assertEquals("9Router", backToRouter.providerLabel())

        val first = backToRouter.selectProviderId("custom")
        assertEquals(original.hermesBaseUrl, first.hermesBaseUrl)
        assertEquals(original.hermesApiKey, first.hermesApiKey)
        // Changing servers never touches the saved entry of another one.
        assertEquals("magpie-fixture", first.selectProviderId("custom_magpie").hermesApiKey)
        assertEquals("", first.selectProviderId(LlmProvider.GOOGLE.id).hermesApiKey)
    }

    @Test fun newServersStartBlankAndStayNotConfiguredUntilFilled() {
        val added = original.addCustomServer("  Lab  ", "custom_lab")
        assertEquals("Lab", added.customName())
        assertEquals("", added.hermesBaseUrl)
        assertEquals("", added.hermesApiKey)
        assertFalse(added.isHermesConfigured)
        assertEquals(original.hermesApiKey, added.selectProviderId("custom").hermesApiKey)
        assertTrue(isCustomProvider("custom_lab"))
        assertEquals(LlmProvider.CUSTOM, LlmProvider.fromId("custom_lab"))
    }

    @Test fun namesAndServersSurviveStorageAndOldDataStillLoads() {
        val saved = original.addCustomServer("9Router", "custom_router")
            .copy(hermesBaseUrl = "https://router.example/v1", hermesApiKey = "router-fixture", hermesModel = "router-model")
            .withCurrentProviderSaved()
        val restored = decodeProviders(encodeProviders(saved.llmProviders).toString())
        assertEquals(saved.llmProviders, restored)
        assertEquals("9Router", restored["custom_router"]?.name)
        assertEquals("first-fixture", restored["custom"]?.apiKey)
        // A record written before names existed decodes with a blank name.
        val legacy = decodeProviders("""{"custom":{"baseUrl":"https://a.example/v1","apiKey":"k","model":"m"}}""")
        assertEquals("", legacy["custom"]?.name)
        assertEquals("https://a.example/v1", legacy["custom"]?.baseUrl)
        // Unknown ids are ignored rather than becoming providers.
        assertTrue(decodeProviders("""{"surprise":{"baseUrl":"x"}}""").isEmpty())
    }

    @Test fun removingAServerFallsBackToTheOriginalSlotAndKeepsTheOthers() {
        val two = original.addCustomServer("9Router", "custom_router").copy(hermesBaseUrl = "https://router.example/v1", hermesApiKey = "router-fixture")
            .addCustomServer("Magpie", "custom_magpie").copy(hermesBaseUrl = "https://magpie.example/v1", hermesApiKey = "magpie-fixture")
        val withoutActive = two.removeCustomServer("custom_magpie")
        assertEquals("custom", withoutActive.hermesProvider)
        assertEquals(original.hermesBaseUrl, withoutActive.hermesBaseUrl)
        assertFalse("custom_magpie" in withoutActive.llmProviders)
        assertEquals("router-fixture", withoutActive.selectProviderId("custom_router").hermesApiKey)
        // The inactive one can be removed without changing the active server, and the original slot is permanent.
        val withoutInactive = two.removeCustomServer("custom_router")
        assertEquals("custom_magpie", withoutInactive.hermesProvider)
        assertFalse("custom_router" in withoutInactive.llmProviders)
        assertSame(two, two.removeCustomServer("custom"))
    }

    @Test fun renamingChangesOnlyTheLabel() {
        val named = original.addCustomServer("Old", "custom_x").copy(hermesBaseUrl = "https://x.example/v1", hermesApiKey = "x-fixture")
        val renamed = named.renameCustomServer("custom_x", "New").withCurrentProviderSaved()
        assertEquals("New", renamed.providerLabel())
        assertEquals("x-fixture", renamed.llmProviders["custom_x"]?.apiKey)
        assertSame(original, original.renameCustomServer(LlmProvider.GOOGLE.id, "Nope"))
    }

    @Test fun everyCustomServerUsesItsOwnKeyAndTheOpenAiCompatiblePaths() = runBlocking {
        MockWebServer().use { server ->
            val config = original.addCustomServer("Magpie", "custom_magpie")
                .copy(hermesBaseUrl = server.url("/v1/").toString(), hermesApiKey = "magpie-fixture", hermesModel = "gpt-6-example")
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"gpt-6-example"},{"id":"other-model"}]}"""))
            assertEquals(listOf("gpt-6-example", "other-model"), HermesApiClient().fetchAvailableModels(config).getOrThrow())
            val request = server.takeRequest()
            assertEquals("/v1/models", request.path)
            assertEquals("Bearer magpie-fixture", request.getHeader("Authorization"))
            // Custom servers behave like the original slot for reasoning controls.
            assertEquals(config.copy(hermesProvider = "custom").effortLevels(null), config.effortLevels(null))
            // An empty key is allowed for a server that needs none.
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"local"}]}"""))
            HermesApiClient().fetchAvailableModels(config.copy(hermesApiKey = "")).getOrThrow()
            assertNull(server.takeRequest().getHeader("Authorization"))
        }
    }
}
