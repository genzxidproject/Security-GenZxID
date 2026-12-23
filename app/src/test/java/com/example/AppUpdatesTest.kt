package com.example

import android.app.NotificationManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import com.example.data.update.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [28])
class AppUpdatesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val next = AppUpdate("v1.5.0-beta.2", BuildConfig.VERSION_CODE + 1, 3,
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")

    private fun release(update: AppUpdate, preview: Boolean = false) = JSONObject()
        .put("tag_name", update.tag).put("draft", false).put("prerelease", true).put("published_at", "2026-12-14")
        .put("body", "<!-- hermes-version-code: ${update.code} -->\nNotes")
        .put("assets", JSONArray().put(JSONObject().put("size", update.size).put("state", "uploaded")
            .put("name", update.filename(preview)).put("browser_download_url", update.url(preview))
            .put("digest", "sha256:${update.sha256}")))

    @Test fun highestPublishedVersionCodeForMatchingChannelWins() {
        val newer = next.copy(code = next.code + 1, tag = "v1.5.0-beta.3")
        val releases = JSONArray().put(release(newer)).put(release(next)).put(release(next, true))
        assertEquals(newer, findUpdate(releases, next.code - 1, false))
        assertEquals(next, findUpdate(releases, next.code - 1, true))
        assertNull(findUpdate(releases, next.code, true))
        assertNull(findUpdate(releases, newer.code, false))
        assertEquals(next, AppUpdate.decode(next.encode()))
    }

    @Test fun updateKeepsBoundedLocalizedHighlightsFromTheMatchingRelease() {
        val older = next.copy(code = next.code - 1, tag = "v1.5.0-beta.1")
        val body = """
            <!-- hermes-version-code: ${next.code} -->
            - Outside the highlights

            ### Yang baru
            - Balasan chat di latar belakang.
            - ${"x".repeat(241)}

            ### What's new in 1.5.0 beta
            ${(1..7).joinToString("\n            ") { "- Highlight $it" }}

            **Upgrading**
            - Outside the highlights again
        """.trimIndent()
        val releases = JSONArray().put(release(next).put("body", body)).put(release(older))
        val update = checkNotNull(findUpdate(releases, older.code - 1, false))
        assertEquals(next.tag, update.tag)
        assertEquals(listOf("Balasan chat di latar belakang."), update.highlightsId)
        assertEquals((1..6).map { "Highlight $it" }, update.highlightsEn)
        assertEquals(update, AppUpdate.decode(update.encode()))
    }

    @Test fun stableChannelSkipsBetaReleases() {
        val stable = next.copy(tag = "v1.5.0")
        val beta = next.copy(code = next.code + 1, tag = "v1.6.0-beta.1")
        val releases = JSONArray().put(release(beta)).put(release(stable).put("prerelease", false))
        assertEquals(beta, findUpdate(releases, next.code - 1, false, UpdateChannel.BETA))
        assertEquals(stable, findUpdate(releases, next.code - 1, false, UpdateChannel.STABLE))
        assertNull(findUpdate(JSONArray().put(release(beta)), next.code - 1, false, UpdateChannel.STABLE))
        // A beta-suffixed tag stays on Beta even if it was not marked as a prerelease.
        assertNull(findUpdate(JSONArray().put(release(beta).put("prerelease", false)), next.code - 1, false, UpdateChannel.STABLE))
    }

    @Test fun historyKeepsDatesAndCategorizedChangelogPerLanguage() {
        val body = "<!-- hermes-version-code: 12 -->\n### Fitur baru\n- Satu\n### Perbaikan\n- Dua\n### New features\n- One\n" +
            "### UI changes\n- Three\n\nSHA-256: abc\n- not a change"
        val releases = JSONArray().put(release(next).put("body", body)).put(release(next).put("draft", true))
        val entry = releaseHistory(releases).single()
        assertEquals("2026-12-14", entry.date)
        assertTrue(entry.beta)
        assertEquals(listOf("Fitur baru", "Perbaikan"), changelog(entry.body, false).map { it.title })
        assertEquals(listOf("One", "Three"), changelog(entry.body, true).flatMap { it.items })
        assertEquals(entry, ReleaseEntry.from(entry.json()))
    }

    @Test fun olderCacheWithoutHighlightsRemainsReadable() {
        val oldCache = JSONObject(next.encode()).apply {
            remove("highlightsId")
            remove("highlightsEn")
        }
        assertEquals(next, AppUpdate.decode(oldCache.toString()))
    }

    @Test fun untrustedOrIncompleteAssetsNeverBecomeUpdates() {
        fun bad(field: String, value: Any) = release(next).apply {
            getJSONArray("assets").getJSONObject(0).put(field, value)
        }
        val invalid = JSONArray().put(release(next).put("draft", true)).put(release(next).put("body", ""))
            .put(release(next).put("tag_name", "../other")).put(bad("digest", "sha256:short"))
            .put(bad("browser_download_url", "https://example.org/other.apk"))
            .put(bad("state", "open")).put(bad("size", 0)).put(bad("size", 160_000_000))
        assertNull(findUpdate(invalid, 1, false))
        assertNull(findUpdate(JSONArray().put(release(next)), 1, true))
    }

    @Test fun checksumAndByteCountRejectBadDownloadsAndCleanUp() = runBlocking {
        val file = context.cacheDir.resolve("candidate-test.apk")
        for (data in listOf("ab", "abd", "abcd")) {
            try {
                copyUpdate(data.byteInputStream(), file, next) {}
                fail("Expected a rejected update")
            } catch (_: InvalidUpdate) { assertFalse(file.exists()) }
        }
        val progress = mutableListOf<Int>()
        copyUpdate("abc".byteInputStream(), file, next) { progress.add(it) }
        assertEquals("abc", file.readText())
        assertEquals(100, progress.last())
    }

    @Suppress("DEPRECATION")
    @Config(sdk = [24])
    @Test fun refuseDowngradeWrongPackageSignerAndDebugBuild() {
        fun info(code: Int) = PackageInfo().apply {
            packageName = "org.example.app"
            versionCode = code
            versionName = next.version
            signatures = arrayOf(Signature(byteArrayOf(1, 2, 3)))
            applicationInfo = ApplicationInfo().apply { minSdkVersion = 24 }
        }
        val installed = info(next.code - 1)
        assertTrue(matchesInstalled(installed, info(next.code), next))
        assertFalse(matchesInstalled(installed, info(next.code).apply { packageName += ".preview" }, next))
        assertFalse(matchesInstalled(installed, info(next.code).apply { signatures = arrayOf(Signature(byteArrayOf(4))) }, next))
        assertFalse(matchesInstalled(installed, info(next.code).apply { applicationInfo!!.flags = ApplicationInfo.FLAG_DEBUGGABLE }, next))
        assertFalse(matchesInstalled(installed, info(next.code).apply { applicationInfo!!.minSdkVersion = 35 }, next))
        assertFalse(matchesInstalled(info(next.code), info(next.code), next))
        assertFalse(matchesInstalled(installed, info(next.code + 1), next))
    }

    @Test fun checksAreOptInAndDoNotRepeatReviewedNotifications() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val prefs = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        assertFalse(UpdateStatus.enabled(context))
        UpdateStatus.record(context, next, background = true)
        assertNull(UpdateStatus.cached(context))
        prefs.edit().putBoolean("automatic", true).commit()
        UpdateStatus.record(context, next, background = true)
        assertEquals(next, UpdateStatus.cached(context))
        assertTrue(UpdateStatus.unseen(context))
        assertTrue(manager.activeNotifications.any { it.notification.channelId == "app_updates" })
        UpdateStatus.reviewed(context, next)
        UpdateStatus.record(context, next, background = true)
        assertFalse(UpdateStatus.unseen(context))
        assertFalse(manager.activeNotifications.any { it.notification.channelId == "app_updates" })
        val newer = next.copy(code = next.code + 1, tag = "v1.5.0-beta.3")
        UpdateStatus.record(context, newer, background = true)
        assertTrue(UpdateStatus.unseen(context))
        UpdateStatus.record(context, null, background = false)
        assertNull(UpdateStatus.cached(context))
    }
}
