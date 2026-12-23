package com.example

import com.example.data.model.ServerConfig
import com.example.ui.hermes.ModelCatalogCache
import com.example.ui.hermes.catalogKey
import com.example.ui.hermes.modelOptions
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ModelCatalogCacheTest {
    private val config = ServerConfig(hermesBaseUrl = "https://example.org/v1", hermesApiKey = "fixture",
        sshHost = "host", sshUser = "user", sshPassword = "fixture-password")

    @Test fun providerEndpointCredentialsAndSshIdentityAreSeparateButModelChangesShareTheCatalog() {
        val cache = ModelCatalogCache()
        val key = config.catalogKey()
        cache.store(key, listOf("a", "b"))
        cache.selected(key, "a", "b")
        assertEquals(key, config.copy(hermesModel = "b").withCurrentProviderSaved().catalogKey())
        listOf(config.copy(hermesProvider = "google"), config.copy(hermesBaseUrl = "https://example.org/v2"),
            config.copy(hermesApiKey = "rotated"), config.copy(sshHost = "other"), config.copy(sshPort = 2222),
            config.copy(sshUser = "other"), config.copy(sshPassword = "rotated")).forEach { other ->
            assertEquals(ModelCatalogCache.Snapshot(), cache.lookup(other.catalogKey()))
        }
        assertNotEquals(config.copy(sshUser = "ab", sshPassword = "c").catalogKey(),
            config.copy(sshUser = "a", sshPassword = "bc").catalogKey())
    }

    @Test fun readsAndSelectionsDoNotExtendExpiryAndAnEmptyCatalogClearsRecents() {
        var time = 0L
        val cache = ModelCatalogCache { time }
        val key = config.catalogKey()
        cache.store(key, listOf("a", "b"))
        time = TimeUnit.MINUTES.toNanos(29)
        cache.selected(key, "a", "b")
        assertEquals(listOf("b", "a"), cache.lookup(key).recent)
        time += TimeUnit.MINUTES.toNanos(1)
        assertEquals(ModelCatalogCache.Snapshot(), cache.lookup(key))
        cache.selected(key, "c", "d")
        cache.store(key, emptyList())
        assertEquals(ModelCatalogCache.Snapshot(), cache.lookup(key))
    }

    @Test fun cacheBoundsModelIdsAndEvictsTheLeastRecentlyUsedConnection() {
        val cache = ModelCatalogCache()
        val keys = (0..12).map { config.copy(sshPort = 2000 + it).catalogKey() }
        keys.take(12).forEach { cache.store(it, listOf("x".repeat(257)) + List(600) { index -> "model-$index" }) }
        val first = cache.lookup(keys.first())
        assertEquals(512, first.models.size)
        assertEquals("model-0", first.models.first())
        cache.store(keys.last(), listOf("new"))
        assertEquals(ModelCatalogCache.Snapshot(), cache.lookup(keys[1]))
        assertEquals(first, cache.lookup(keys.first()))
    }

    @Test fun currentPrecedesUniqueRecentChoicesAndSearchUsesEveryWord() {
        val key = config.catalogKey()
        val cache = ModelCatalogCache()
        repeat(6) { cache.selected(key, "chat-$it", "chat-${it + 1}") }
        val recent = cache.lookup(key).recent
        assertEquals(listOf("chat-6", "chat-5", "chat-4", "chat-3"), recent)
        val all = listOf("alpha", "chat-4", "chat-5", "chat-6")
        assertEquals(listOf("chat-4", "chat-6", "chat-5", "chat-3", "alpha"), modelOptions(all, "chat-4", recent, ""))
        assertEquals(listOf("chat-6"), modelOptions(all, "chat-4", recent, "  CHAT  6 "))
    }
}
