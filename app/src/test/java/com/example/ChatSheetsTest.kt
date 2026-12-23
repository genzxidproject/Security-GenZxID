package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.hermes.historyItem
import com.example.data.hermes.ChatMessage
import com.example.data.hermes.HermesChatSession
import com.example.data.model.LlmProvider
import com.example.data.model.LlmProviderSettings
import com.example.data.model.ServerConfig
import com.example.ui.hermes.ChatHistory
import com.example.ui.hermes.ChatModelPicker
import com.example.ui.hermes.HermesChatHeader
import com.example.ui.hermes.ModelPickerDialog
import com.example.ui.hermes.catalogKey
import com.example.ui.hermes.modelCatalogs
import com.example.ui.theme.MyApplicationTheme
import java.util.Calendar
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatSheetsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun headerGroupsSshSetupWithTheDestinationPicker() {
        var opened = false
        compose.setContent { MyApplicationTheme {
            HermesChatHeader("id", "Obrolan Baru", "models/small", LlmProvider.CUSTOM, true, false, true,
                onMode = {}, onModel = {}, onNew = {}, onHistory = {}, onClear = {}, onSettings = {}, onProvider = {},
                onAgents = { opened = true })
        } }
        compose.onNodeWithTag("chat_destination").assertTextContains("small")
        compose.onNodeWithTag("chat_destination").performClick()
        compose.onNodeWithText("Kelola agent SSH").performClick()
        assertTrue(opened)
    }

    @Test fun historyGroupsByLocalDayAndSearchesTheExcerptWithoutSelectingOrDeleting() {
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, -1) }.timeInMillis
        val sessions = listOf(HermesChatSession("old", "Docker", updatedAt = yesterday),
            HermesChatSession("current", "Server", messages = listOf(ChatMessage(role = "assistant", content = "Disk\ntersedia"))))
        var changed = false
        compose.setContent { MyApplicationTheme {
            ChatHistory(sessions.map { it.historyItem() }, "current", false, {}, {}, "Provider", { changed = true }, { changed = true })
        } }
        compose.onNodeWithText("Hari ini").assertIsDisplayed()
        compose.onNodeWithText("Kemarin").assertIsDisplayed()
        compose.onNodeWithTag("chat_session_current").assertIsSelected()
        compose.onNodeWithTag("chat_history_search").performTextInput("DISK tersedia")
        compose.onNodeWithTag("chat_session_old").assertDoesNotExist()
        compose.onNodeWithTag("delete_chat_current").performClick()
        compose.onNodeWithText("Batal").performClick()
        assertFalse(changed)
    }

    @Test fun cachedChoicesRemainUsableWhileRefreshingAndAfterFailure() {
        val config = ServerConfig(hermesModel = "current", hermesBaseUrl = "https://example.org/cached")
        val key = config.catalogKey()
        modelCatalogs.store(key, listOf("current", "previous", "other"))
        modelCatalogs.selected(key, "previous", "current")
        var selected = ""
        var requests = 0
        compose.setContent { MyApplicationTheme {
            ModelPickerDialog(config, onSelect = { selected = it }, onDismiss = {}, onOpenSettings = {}, loadModels = {
                if (++requests == 1) awaitCancellation()
                Result.failure(IllegalStateException("sensitive error"))
            })
        } }
        compose.onNodeWithTag("model_option_current").assertIsSelected()
        compose.onNodeWithTag("model_option_previous").performClick()
        assertEquals("previous", selected)
        compose.onNodeWithTag("model_search").performTextInput("other")
        compose.onNodeWithTag("reload_models").assertIsEnabled().performClick()
        compose.onNodeWithText("Daftar model gagal dimuat").assertIsDisplayed()
        compose.onNodeWithText("sensitive error").assertDoesNotExist()
        compose.onNodeWithTag("model_search").assertTextContains("other")
        compose.onNodeWithTag("model_option_other").performClick()
        assertEquals("other", selected)
        assertEquals(2, requests)
    }

    @Test fun starsPersistForOneProfileAndEndpointWithoutSelectingOrReloading() {
        val config = ServerConfig(hermesModel = "first", hermesBaseUrl = "https://example.org/one", llmProviders = mapOf(
            "google" to LlmProviderSettings("https://example.org/two", "fixture", "first")))
        var selected: ServerConfig? = null
        var requests = 0
        val profile = androidx.compose.runtime.mutableStateOf("fixture-a")
        compose.setContent { MyApplicationTheme {
            ChatModelPicker(config, "", { selected = it }, {}, {}, profile = profile.value, loadModels = {
                requests++
                Result.success(listOf("first", "second"))
            })
        } }
        compose.onNodeWithTag("favorite_second").performClick().assertIsOn()
        compose.onNodeWithTag("model_favorites").performClick()
        compose.onNodeWithTag("model_option_first").assertDoesNotExist()
        compose.onNodeWithTag("model_option_second").assertIsDisplayed()
        assertEquals(1, requests)
        compose.onNodeWithTag("rail_provider_google").performClick()
        compose.onNodeWithTag("favorite_second").assertIsOff()
        compose.onNodeWithTag("rail_provider_custom").performClick()
        compose.onNodeWithTag("favorite_second").assertIsOn()
        compose.runOnIdle { profile.value = "fixture-b" }
        compose.onNodeWithTag("favorite_second").assertIsOff()
        compose.runOnIdle { profile.value = "fixture-a" }
        compose.onNodeWithTag("favorite_second").assertIsOn().performClick().assertIsOff()
        assertNull(selected)
        compose.onNodeWithTag("model_option_second").performClick()
        assertEquals("second", selected?.hermesModel)
        assertEquals("custom", selected?.hermesProvider)
    }

    @Test fun textOnlyChatKeepsTextFilesAndCommandsWithoutOfferingPhotos() {
        var pickedPhoto: Boolean? = null
        compose.setContent { MyApplicationTheme {
            com.example.ui.hermes.AddToChat(true, false, {}, { pickedPhoto = it }, allowPhoto = false)
        } }
        compose.onNodeWithTag("chat_commands").performClick()
        compose.onNodeWithTag("chat_add_photo").assertDoesNotExist()
        compose.onNodeWithTag("chat_show_commands").assertIsDisplayed()
        compose.onNodeWithTag("chat_add_document").assertIsDisplayed().performClick()
        assertEquals(false, pickedPhoto)
    }

    @Test fun chatProviderMenuListsCustomServersUnderTheirOwnNames() {
        val config = ServerConfig(hermesBaseUrl = "https://example.org/local", hermesApiKey = "local-fixture", hermesModel = "m1", llmProviders = mapOf(
            "custom_router" to LlmProviderSettings("https://example.org/router", "router-fixture", "m2", "9Router"),
            "custom_magpie" to LlmProviderSettings("https://example.org/magpie", "magpie-fixture", "m3", "Magpie")))
        var applied: ServerConfig? = null
        compose.setContent { MyApplicationTheme {
            ChatModelPicker(config, "", { applied = it }, {}, {}, loadModels = { Result.success(listOf(it.hermesModel)) })
        } }
        compose.onNodeWithTag("chat_provider").performClick()
        compose.onNodeWithTag("chat_provider_custom_router").assertIsDisplayed()
        compose.onAllNodesWithText("9Router").assertCountEquals(2)
        compose.onNodeWithText("Magpie").assertExists()
        compose.onNodeWithTag("chat_provider_custom_router").performClick()
        compose.onNodeWithTag("model_option_m2").assertIsDisplayed().performClick()
        assertEquals("custom_router", applied?.hermesProvider)
        assertEquals("https://example.org/router", applied?.hermesBaseUrl)
        assertEquals("router-fixture", applied?.hermesApiKey)
        assertEquals("m2", applied?.hermesModel)
    }

    @Test fun providerSearchIsRestoredOnlyWhenReturningToThatProvider() {
        val config = ServerConfig(hermesBaseUrl = "https://example.org/local", llmProviders = mapOf(
            "google" to LlmProviderSettings("https://example.org/second", "fixture", "second")))
        compose.setContent { MyApplicationTheme {
            ChatModelPicker(config, "", {}, {}, {}, loadModels = { Result.success(listOf(it.hermesProvider)) })
        } }
        compose.onNodeWithTag("model_search").performTextInput("custom")
        compose.onNodeWithTag("chat_provider").performClick()
        compose.onNodeWithTag("chat_provider_google").performClick()
        compose.onNodeWithTag("clear_model_search").assertDoesNotExist()
        compose.onNodeWithTag("model_option_google").assertIsDisplayed()
        compose.onNodeWithTag("chat_provider").performClick()
        compose.onNodeWithTag("chat_provider_custom").performClick()
        compose.onNodeWithTag("model_search").assertTextContains("custom")
        compose.onNodeWithTag("model_option_custom").assertIsDisplayed()
    }
}
