package com.example

import com.example.data.hermes.HermesApiClient
import com.example.data.hermes.HermesEndpointPolicy
import com.example.data.model.ServerConfig
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.util.concurrent.TimeUnit

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class HermesEndpointPolicyTest {
    @Test fun publicHttpIncludingFcAndFdDomainNamesIsRejected() {
        listOf("http://fc-public.example", "http://fd-public.example", "http://8.8.8.8", "http://[2606:4700:4700::1111]",
            "http://100.128.0.1", "http://172.32.0.1").forEach {
            assertTrue(it, HermesEndpointPolicy.validate(it).isFailure)
        }
    }

    @Test fun privateHostsAndPublicHttpsAreAccepted() {
        listOf("http://127.0.0.1", "http://192.168.1.10", "http://100.64.0.1", "http://100.127.255.254",
            "http://172.16.0.1", "http://[::1]", "http://[fd00::1]", "http://node.example.ts.net", "https://api.example.com").forEach {
            assertTrue(it, HermesEndpointPolicy.validate(it).isSuccess)
        }
        assertTrue(HermesEndpointPolicy.validate("https://user@example.com").isFailure)
    }

    @Test fun resolvedPublicAddressesCannotMasqueradeAsLocalNames() {
        assertFalse(HermesEndpointPolicy.isPrivateAddress(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))))
        assertFalse(HermesEndpointPolicy.isPrivateAddress(InetAddress.getByName("2606:4700:4700::1111")))
        assertTrue(HermesEndpointPolicy.isPrivateAddress(InetAddress.getByAddress(byteArrayOf(100, 64, 0, 1))))
    }

    @Test fun redirectsAreCheckedBeforeSendingAnotherRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", "http://fc-public.example:${server.port}/collect"))
            server.enqueue(MockResponse().setBody("should never be reached"))
            val client = OkHttpClient.Builder().dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1"))
            })
                .readTimeout(2, TimeUnit.SECONDS).build()
            val api = HermesApiClient(client)
            val result = api.testConnection(ServerConfig(hermesBaseUrl = server.url("/").toString(), hermesModel = "test-model"))
            assertTrue(result.isFailure)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun directPrivateServerStillWorks() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{\"choices\":[{\"message\":{\"content\":\"OK\"}}]}"))
            val api = HermesApiClient()
            assertTrue(api.testConnection(ServerConfig(hermesBaseUrl = server.url("/").toString(), hermesModel = "test-model")).isSuccess)
            assertEquals("/v1/chat/completions", server.takeRequest().path)
        }
    }

    @Test fun modeGovernsBothProviderProtocolsAndKeepsCommandConfirmation() = runBlocking {
        MockWebServer().use { server ->
            for (native in listOf(true, false)) for (focused in listOf(true, false)) {
                val config = ServerConfig(hermesBaseUrl = server.url("/v1").toString(), hermesModel = "test-model",
                    hermesProvider = if (native) "claude" else "custom", hermesApiKey = "fixture-key",
                    sshUser = "demo", sshHost = "lab.example.org", sshPassword = "fixture")
                val response = if (native) """{"content":[{"type":"text","text":"OK"}]}""" else """{"choices":[{"message":{"content":"OK"}}]}"""
                server.enqueue(MockResponse().setBody(response))
                HermesApiClient().sendMessage("Bantu buat website", emptyList(), config, focused = focused).getOrThrow()
                val body = org.json.JSONObject(server.takeRequest().body.readUtf8())
                val system = if (native) body.getString("system") else body.getJSONArray("messages").getJSONObject(0).getString("content")
                assertEquals(focused, system.contains("Server & Web only"))
                assertEquals(!focused, system.contains("Topic policy: General"))
                assertFalse(system.contains("lab.example.org"))
                assertFalse(system.contains("demo@"))
                assertEquals(focused, system.contains("SSH target configured locally"))
                assertTrue(system.contains("only after the user confirms"))
                assertFalse(system.contains("fixture-key"))
            }
        }
    }

    @Test fun responsePreferencesAndSelectedModelReachTheActualRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{\"choices\":[{\"message\":{\"content\":\"Siap\"}}]}"))
            val preferences = com.example.data.preferences.AppPreferences(answerStyle = "concise", hermesInstructions = "Jelaskan dampak perintah.")
            val result = HermesApiClient().sendMessage("Periksa server", emptyList(),
                ServerConfig(hermesBaseUrl = server.url("/").toString(), hermesModel = "chosen-model"),
                responseInstructions = preferences.responseInstructions())
            assertEquals("Siap", result.getOrThrow())
            val body = org.json.JSONObject(server.takeRequest().body.readUtf8())
            assertEquals("chosen-model", body.getString("model"))
            val instruction = body.getJSONArray("messages").getJSONObject(0).getString("content")
            assertTrue(instruction.contains("jawaban ringkas"))
            assertTrue(instruction.contains("Jelaskan dampak perintah."))
            assertFalse(instruction.contains("You have direct SSH access"))
        }
    }

    @Test fun anEmptyModelCatalogIsDifferentFromRejectedCredentials() = runBlocking {
        MockWebServer().use { server ->
            repeat(6) { server.enqueue(MockResponse().setBody("{\"data\":[]}")) }
            val config = ServerConfig(hermesBaseUrl = server.url("/").toString())
            assertEquals(emptyList<String>(), HermesApiClient().fetchAvailableModels(config).getOrThrow())
            server.enqueue(MockResponse().setResponseCode(401))
            val rejected = HermesApiClient().fetchAvailableModels(config)
            assertTrue(rejected.exceptionOrNull()!!.message!!.contains("401"))
        }
    }
}
