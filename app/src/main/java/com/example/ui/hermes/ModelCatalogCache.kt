package com.example.ui.hermes

import com.example.data.model.ServerConfig
import java.math.BigInteger
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

// ServerConfig carries the SSH identity instead of a profile ID. Never retain the config,
// endpoint or credentials in the process-wide map, including credentials embedded in a URL.
private val catalogSalt = UUID.randomUUID().toString().toByteArray()

internal fun ServerConfig.catalogKey(): BigInteger {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(catalogSalt)
    for (field in listOf(hermesProvider, hermesBaseUrl, hermesApiKey, sshHost, sshPort.toString(), sshUser, sshPassword, sshPrivateKey)) {
        val bytes = field.toByteArray()
        digest.update("${bytes.size}:".toByteArray())
        digest.update(bytes)
    }
    return BigInteger(1, digest.digest())
}

internal val modelCatalogs = ModelCatalogCache()

internal class ModelCatalogCache(private val now: () -> Long = { System.nanoTime() }) {
    data class Snapshot(val models: List<String> = emptyList(), val recent: List<String> = emptyList())
    private data class Entry(val snapshot: Snapshot, val storedAt: Long)
    private val entries = LinkedHashMap<BigInteger, Entry>(16, .75f, true)
    private val lifetime = TimeUnit.MINUTES.toNanos(30)

    @Synchronized
    fun lookup(key: BigInteger): Snapshot {
        val time = now()
        entries.values.removeAll { time - it.storedAt >= lifetime }
        return entries[key]?.snapshot ?: Snapshot()
    }

    @Synchronized
    fun store(key: BigInteger, models: List<String>) {
        val recent = lookup(key).recent.filter { it in models }
        // Cap both the number and length of cached IDs. Live search still uses the full response.
        val cached = models.asSequence().filter { it.length in 1..256 }.take(512).toList()
        put(key, Entry(Snapshot(cached, recent), now()))
    }

    @Synchronized
    fun selected(key: BigInteger, previous: String, chosen: String) {
        val snapshot = lookup(key)
        val recent = (listOf(chosen, previous) + snapshot.recent).filter { it.isNotBlank() && it.length <= 256 }
            .distinct().take(4)
        put(key, Entry(snapshot.copy(recent = recent), entries[key]?.storedAt ?: now()))
    }

    private fun put(key: BigInteger, entry: Entry) {
        entries[key] = entry
        if (entries.size > 12) entries.remove(entries.keys.first())
    }
}

internal fun modelOptions(models: List<String>, current: String, recent: List<String>, query: String): List<String> {
    val terms = query.split(Regex("\\s+")).filter(String::isNotBlank)
    val ordered = linkedSetOf<String>()
    if (current in models || current in recent) ordered.add(current)
    ordered.addAll(recent)
    ordered.addAll(models)
    return ordered.filter { model -> terms.all { model.contains(it, ignoreCase = true) } }
}
