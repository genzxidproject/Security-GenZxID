package com.example.data.metrics

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest

/** A measured reading, or the average of the readings that fell in one time bucket. */
internal data class MetricSample(val time: Long, val cpu: Float?, val memory: Float?, val disk: Float? = null)

/** Ranges offered by the chart. Readings are averaged per bucket so every range stays drawable. */
internal enum class HistoryRange(val millis: Long, val bucket: Long) {
    // One minute, so readings taken about every 30 seconds always fill neighbouring buckets.
    HOUR(3_600_000L, 60_000L),
    DAY(86_400_000L, 300_000L),
    WEEK(604_800_000L, 1_800_000L)
}

/**
 * Metric history on this device only. It holds readings actually received over SSH; nothing
 * is filled in. Servers are keyed by a hash so no address is written to this database.
 */
internal class MetricHistoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, NAME, null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE samples(server TEXT NOT NULL, time INTEGER NOT NULL, cpu REAL, memory REAL, disk REAL)")
        db.execSQL("CREATE INDEX samples_server_time ON samples(server, time)")
        db.execSQL("CREATE INDEX samples_time ON samples(time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun record(server: String, sample: MetricSample) {
        if (sample.cpu == null && sample.memory == null && sample.disk == null) return
        writableDatabase.insert("samples", null, ContentValues().apply {
            put("server", key(server))
            put("time", sample.time)
            put("cpu", sample.cpu)
            put("memory", sample.memory)
            put("disk", sample.disk)
        })
    }

    private var prunedAt = 0L

    /** Pruning walks the index, so the Dashboard's refreshes only do it every few minutes. */
    fun pruneIfDue(now: Long) {
        if (now - prunedAt in 0L until 300_000L) return
        prune(now)
        prunedAt = now
    }

    /** Drops readings older than the retention window, then the oldest beyond the row limit. */
    fun prune(now: Long, maxRows: Int = MAX_ROWS) {
        val db = writableDatabase
        db.delete("samples", "time < ?", arrayOf((now - RETENTION_MS).toString()))
        db.execSQL("DELETE FROM samples WHERE rowid IN (SELECT rowid FROM samples ORDER BY time DESC LIMIT -1 OFFSET $maxRows)")
    }

    fun query(server: String, range: HistoryRange, now: Long): List<MetricSample> {
        val bucket = range.bucket
        val from = now - minOf(range.millis, RETENTION_MS)
        readableDatabase.rawQuery(
            "SELECT time / $bucket AS slot, AVG(cpu), AVG(memory), AVG(disk) FROM samples " +
                "WHERE server = ? AND time >= $from AND time <= $now GROUP BY slot ORDER BY slot",
            arrayOf(key(server))
        ).use { rows ->
            val result = ArrayList<MetricSample>(rows.count)
            fun value(column: Int) = if (rows.isNull(column)) null else rows.getFloat(column)
            while (rows.moveToNext()) {
                // The middle of the bucket, so neighbouring buckets are exactly one bucket apart.
                result += MetricSample(rows.getLong(0) * bucket + bucket / 2, value(1), value(2), value(3))
            }
            return result
        }
    }

    fun lastReading(server: String): Long? =
        readableDatabase.rawQuery("SELECT MAX(time) FROM samples WHERE server = ?", arrayOf(key(server)))
            .use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    fun hasHistory(server: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM samples WHERE server = ? LIMIT 1", arrayOf(key(server))).use { it.moveToFirst() }

    /** Deletes one server's history, or everything when [server] is null. */
    fun clear(server: String?) {
        val db = writableDatabase
        if (server == null) db.delete("samples", null, null) else db.delete("samples", "server = ?", arrayOf(key(server)))
    }

    private fun key(server: String) =
        MessageDigest.getInstance("SHA-256").digest(server.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val NAME = "metric_history.db"
        const val RETENTION_DAYS = 7
        const val RETENTION_MS = RETENTION_DAYS * 86_400_000L
        // Five servers around the clock for a week, one of them on the Dashboard at a reading per 10 seconds.
        const val MAX_ROWS = 160_000
    }
}

/** Whether every connected server is recorded while the app runs, or only the one on the Dashboard. */
internal class MetricRecording(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("metric_recording", Context.MODE_PRIVATE)
    var everyServer: Boolean
        get() = prefs.getBoolean("every_server", true)
        set(value) = prefs.edit().putBoolean("every_server", value).apply()
}
