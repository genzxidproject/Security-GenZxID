package com.example.data.hermes

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.example.data.agent.AgentKind
import com.example.data.model.LlmProvider
import com.example.data.security.EncryptedStorage
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Calendar

internal data class UsageCount(
    val replies: Long = 0, val measured: Long = 0, val input: Long = 0, val output: Long = 0, val total: Long = 0,
    val cached: Long = 0, val written: Long = 0, val reasoning: Long = 0,
    val cacheReports: Long = 0, val reasoningReports: Long = 0, val priced: Long = 0, val usd: Double = 0.0
) {
    operator fun plus(other: UsageCount) = UsageCount(replies + other.replies, measured + other.measured,
        input + other.input, output + other.output, total + other.total, cached + other.cached,
        written + other.written, reasoning + other.reasoning, cacheReports + other.cacheReports,
        reasoningReports + other.reasoningReports, priced + other.priced, usd + other.usd)
}

internal fun tokenUsage(data: JSONObject?, costUsd: Any? = data?.opt("cost_usd")): UsageCount {
    fun JSONObject?.count(key: String) = (this?.opt(key) as? Number)?.toDouble()
        ?.takeIf { it in 0.0..1_000_000_000.0 && it % 1.0 == 0.0 }?.toLong()
    val cost = (costUsd as? Number)?.toDouble()?.takeIf { it.isFinite() && it in 0.0..1_000_000.0 }
    val reply = UsageCount(replies = 1, priced = if (cost != null) 1 else 0, usd = cost ?: 0.0)
    val input = data.count("prompt_tokens") ?: data.count("input_tokens") ?: data.count("input") ?: return reply
    val output = data.count("completion_tokens") ?: data.count("output_tokens") ?: data.count("output") ?: return reply
    val cache = data?.optJSONObject("cache")
    val details = data?.optJSONObject("prompt_tokens_details") ?: data?.optJSONObject("input_tokens_details")
    // OpenAI-style details are subsets. Anthropic and OpenCode report separate input buckets.
    val separateRead = data.count("cache_read_input_tokens") ?: cache.count("read")
    val separateWrite = data.count("cache_creation_input_tokens") ?: cache.count("write")
    val incoming = input + (separateRead ?: 0) + (separateWrite ?: 0)
    val read = separateRead ?: details.count("cached_tokens")?.takeIf { it <= input }
    val write = separateWrite ?: details.count("cache_write_tokens")?.takeIf { it <= input }
    val separateThinking = data.count("reasoning")
    val thinking = separateThinking ?: (data?.optJSONObject("completion_tokens_details") ?: data?.optJSONObject("output_tokens_details"))
        .count("reasoning_tokens")?.takeIf { it <= output }
    val outgoing = output + (separateThinking ?: 0)
    val total = maxOf(data.count("total_tokens") ?: 0, incoming + outgoing)
    if (total == 0L) return reply
    return reply.copy(measured = 1, input = incoming, output = outgoing, total = total,
        cached = read ?: 0, written = write ?: 0, reasoning = thinking ?: 0,
        cacheReports = if (read != null) 1 else 0, reasoningReports = if (thinking != null) 1 else 0)
}

internal data class UsageSample(val at: Long, val service: String, val model: String, val session: String,
    val count: UsageCount)

internal enum class UsagePeriod(val days: Int) {
    HOURS(1), WEEK(7), MONTH(30), QUARTER(90);

    // A rolling 24 hours, or local calendar days including today (also across DST changes).
    fun starts(now: Long): List<Long> {
        if (this == HOURS) return List(24) { now - (24 - it) * 3_600_000L }
        val date = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_MONTH, 1 - days)
        }
        return List(days) { date.timeInMillis.also { date.add(Calendar.DAY_OF_MONTH, 1) } }
    }
}

internal fun List<UsageSample>.totalUsage() = fold(UsageCount()) { sum, item -> sum + item.count }
internal fun List<UsageSample>.sessionCount() = distinctBy { it.session }.size

private class UsageDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, "chat_usage.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE usage(at_ms INTEGER, service TEXT, model_key TEXT, chat TEXT,
            measured INTEGER, input INTEGER, output INTEGER, total INTEGER, cached INTEGER, written INTEGER,
            reasoning INTEGER, cache_reports INTEGER, reasoning_reports INTEGER, usd REAL, requests_left INTEGER, tokens_left INTEGER)""")
        db.execSQL("CREATE INDEX usage_time ON usage(at_ms)")
        db.execSQL("CREATE TABLE models(key TEXT PRIMARY KEY, name TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
}

internal object ChatUsage {
    val revision = MutableStateFlow(0)
    val labels = AgentKind.entries.map { it.label } + LlmProvider.entries.map { it.label }
    private val modelId = Regex("[a-zA-Z0-9][a-zA-Z0-9./_:@+-]{0,127}")
    private fun digest(text: String) = java.math.BigInteger(1, MessageDigest.getInstance("SHA-256").digest(text.toByteArray())).toString(16)
    private inline fun <T> database(context: Context, block: (SQLiteDatabase) -> T): T {
        // SQLiteOpenHelper implements AutoCloseable only on API 29 and newer.
        val helper = UsageDatabase(context)
        return try { block(helper.writableDatabase) } finally { helper.close() }
    }

    // One local sample per successful reply. Model aliases are encrypted separately, never store remote IDs or prompts.
    @Synchronized fun record(context: Context, label: String, count: UsageCount, now: Long = System.currentTimeMillis(),
        model: String = "", session: String = "") {
        if (label !in labels || count.replies != 1L) return
        database(context) { db ->
            db.beginTransaction()
            try {
                val key = model.takeIf { modelId.matches(it) && !it.contains("://") && !it.startsWith("sk-") }?.let { name ->
                    val hash = digest(name)
                    if (!db.rawQuery("SELECT 1 FROM models WHERE key=?", arrayOf(hash)).use { it.moveToFirst() }) {
                        val sealed = runCatching { EncryptedStorage(context).encrypt(name) }.getOrNull() ?: return@let null
                        db.execSQL("INSERT INTO models VALUES (?,?)", arrayOf(hash, sealed))
                    }
                    hash
                }
                db.insertOrThrow("usage", null, ContentValues().apply {
                    put("at_ms", now); put("service", label); put("model_key", key); put("chat", digest(session))
                    put("measured", count.measured); put("input", count.input); put("output", count.output); put("total", count.total)
                    put("cached", count.cached); put("written", count.written); put("reasoning", count.reasoning)
                    put("cache_reports", count.cacheReports); put("reasoning_reports", count.reasoningReports)
                    if (count.priced == 1L) put("usd", count.usd)
                })
                if (db.delete("usage", "at_ms < ?", arrayOf((now - 90L * 86_400_000L).toString())) > 0)
                    db.execSQL("DELETE FROM models WHERE key NOT IN (SELECT model_key FROM usage WHERE model_key IS NOT NULL)")
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        revision.value++
    }

    @Synchronized fun samples(context: Context, from: Long, now: Long): List<UsageSample> = database(context) { db ->
        val names = mutableMapOf<String, String>()
        val vault = EncryptedStorage(context)
        db.rawQuery("""SELECT u.at_ms,u.service,m.name,u.chat,u.measured,u.input,u.output,u.total,u.cached,u.written,
            u.reasoning,u.cache_reports,u.reasoning_reports,u.usd
            FROM usage u LEFT JOIN models m ON u.model_key=m.key WHERE at_ms BETWEEN ? AND ? ORDER BY at_ms""",
            arrayOf(from.toString(), now.toString())).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(2)?.let { names.getOrPut(it) { vault.decrypt(it) } }.orEmpty()
                    val count = UsageCount(1, c.getLong(4), c.getLong(5), c.getLong(6), c.getLong(7), c.getLong(8),
                        c.getLong(9), c.getLong(10), c.getLong(11), c.getLong(12), if (c.isNull(13)) 0 else 1, c.getDouble(13))
                    add(UsageSample(c.getLong(0), c.getString(1), name, c.getString(3), count))
                }
            }
        }
    }

    @Synchronized fun clear(context: Context) {
        database(context) { db ->
            db.beginTransaction()
            try {
                db.delete("usage", null, null); db.delete("models", null, null)
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        revision.value++
    }
}
