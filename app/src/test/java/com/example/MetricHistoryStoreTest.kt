package com.example

import com.example.data.metrics.HistoryRange
import com.example.data.metrics.MetricHistoryStore
import com.example.data.metrics.MetricSample
import com.example.ui.home.sampleRuns
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MetricHistoryStoreTest {
    private lateinit var store: MetricHistoryStore
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    @Before fun open() { store = MetricHistoryStore(RuntimeEnvironment.getApplication()); store.clear(null) }
    @After fun close() = store.close()

    private fun record(server: String, age: Long, cpu: Float? = .5f) =
        store.record(server, MetricSample(now - age, cpu, .25f, .75f))

    private fun rows() = store.readableDatabase.rawQuery("SELECT COUNT(*) FROM samples", null)
        .use { it.moveToFirst(); it.getInt(0) }

    @Test fun readingsSurviveReopeningAndStayPerServer() {
        record("a", 1_000)
        store.close()
        store = MetricHistoryStore(RuntimeEnvironment.getApplication())
        val read = store.query("a", HistoryRange.HOUR, now).single()
        assertEquals(.5f, read.cpu!!, .001f)
        assertEquals(.25f, read.memory!!, .001f)
        assertEquals(.75f, read.disk!!, .001f)
        assertTrue(store.query("b", HistoryRange.HOUR, now).isEmpty())
        assertFalse(store.hasHistory("b"))
    }

    @Test fun eachRangeOnlyShowsItsOwnSpanAndAveragesBuckets() {
        record("a", 2_000, .2f)
        record("a", 1_000, .4f)
        record("a", 2 * 3_600_000L)
        record("a", 2 * day)
        assertEquals(.3f, store.query("a", HistoryRange.HOUR, now).single().cpu!!, .001f)
        assertEquals(2, store.query("a", HistoryRange.DAY, now).size)
        assertEquals(3, store.query("a", HistoryRange.WEEK, now).size)
    }

    @Test fun nothingIsInventedForMissingValuesOrTime() {
        record("a", 600_000, null)
        record("a", 1_000)
        store.record("a", MetricSample(now - 300_000, null, null, null))
        val read = store.query("a", HistoryRange.HOUR, now)
        assertEquals(2, read.size)
        assertNull(read.first().cpu)
        // Ten unmeasured minutes are two separate runs, not one line.
        assertEquals(2, sampleRuns(read, HistoryRange.HOUR.bucket * 3 / 2) { it.memory }.size)
    }

    @Test fun retentionDropsOldAndExcessReadings() {
        record("a", 8 * day)
        record("a", 3_000)
        record("a", 2_000)
        record("a", 1_000)
        store.prune(now)
        assertEquals(3, rows())
        store.prune(now, maxRows = 2)
        assertEquals(2, rows())
    }

    @Test fun historyCanBeDeletedForOneServerOrAll() {
        record("a", 1_000)
        record("b", 1_000)
        store.clear("a")
        assertFalse(store.hasHistory("a"))
        assertTrue(store.hasHistory("b"))
        store.clear(null)
        assertFalse(store.hasHistory("b"))
    }
}
