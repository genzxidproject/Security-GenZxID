package com.example.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val REPO = "genzxidproject/Security-GenZxID"
private const val MAX_APK = 128L * 1024 * 1024
private val tagPattern = Regex("v([0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6})(?:-beta\\.[0-9]{1,6})?")
private val codePattern = Regex("<!-- hermes-version-code: ([1-9][0-9]{0,9}) -->")
private val digestPattern = Regex("[0-9a-f]{64}")
internal val previewBuild = BuildConfig.APPLICATION_ID.endsWith(".preview")

private const val MAX_HIGHLIGHTS = 6
private const val MAX_HIGHLIGHT_LENGTH = 240
private const val MAX_SECTION_ITEMS = 20
private const val MAX_BODY = 8_000
private const val MAX_HISTORY = 30

internal data class AppUpdate(
    val tag: String,
    val code: Int,
    val size: Long,
    val sha256: String,
    val highlightsId: List<String> = emptyList(),
    val highlightsEn: List<String> = emptyList()
) {
    init {
        require(tagPattern.matches(tag) && code > 0 && size in 1..MAX_APK && digestPattern.matches(sha256))
    }
    val notes get() = ReleaseNotes(highlightsId, highlightsEn)
    val version get() = tagPattern.matchEntire(tag)!!.groupValues[1]
    fun filename(preview: Boolean) = if (preview) "Security-GenZxID-Preview-$tag.apk" else "Security-GenZxID-$tag.apk"
    fun url(preview: Boolean) = "https://github.com/$REPO/releases/download/$tag/${filename(preview)}"
    fun encode() = JSONObject().put("tag", tag).put("code", code).put("size", size).put("sha256", sha256)
        .put("highlightsId", JSONArray(highlightsId)).put("highlightsEn", JSONArray(highlightsEn)).toString()

    companion object {
        fun decode(raw: String) = with(JSONObject(raw)) {
            AppUpdate(getString("tag"), getInt("code"), getLong("size"), getString("sha256"),
                readHighlights("highlightsId"), readHighlights("highlightsEn"))
        }

        private fun JSONObject.readHighlights(key: String): List<String> {
            val items = optJSONArray(key) ?: return emptyList()
            return (0 until minOf(items.length(), MAX_HIGHLIGHTS)).mapNotNull { index ->
                (items.opt(index) as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_HIGHLIGHT_LENGTH }
            }
        }
    }
}

internal data class ReleaseNotes(val indonesian: List<String>, val english: List<String>) {
    fun localized(useEnglish: Boolean) = if (useEnglish) english.ifEmpty { indonesian }
        else indonesian.ifEmpty { english }
}

internal fun installedReleaseNotes(context: Context): ReleaseNotes? = try {
    val body = context.assets.open("whats-new.md").bufferedReader().use { it.readText() }
    parseReleaseNotes(body).takeIf { releaseCode(body) == BuildConfig.VERSION_CODE }
} catch (_: IOException) {
    null
}

private fun releaseCode(body: String) = codePattern.find(body)?.groupValues?.get(1)?.toIntOrNull()
private fun parseReleaseNotes(body: String) = ReleaseNotes(highlights(body, false), highlights(body, true))

private val indonesianHeadings = listOf("Fitur baru", "Perbaikan", "Perubahan UI", "Yang baru")
private val englishHeadings = listOf("New features", "Fixes", "UI changes", "What's new")

internal data class ChangeSection(val title: String, val items: List<String>)

/** Release notes are Markdown lists under known headings. Anything else in the body is ignored. */
internal fun changelog(body: String, english: Boolean): List<ChangeSection> {
    val known = if (english) englishHeadings else indonesianHeadings
    val sections = mutableListOf<Pair<String, MutableList<String>>>()
    var open: MutableList<String>? = null
    for (line in body.lineSequence().map(String::trim)) {
        when {
            line.startsWith("### ") -> {
                val heading = line.drop(4)
                val title = known.firstOrNull { heading == it || heading.startsWith("$it in ") }
                open = title?.let { mutableListOf<String>().also { items -> sections += title to items } }
            }
            line.startsWith("- ") -> line.drop(2).trim().takeIf { it.isNotEmpty() && it.length <= MAX_HIGHLIGHT_LENGTH }
                ?.let { open?.add(it) }
            line.isNotEmpty() -> open = null
        }
    }
    return sections.filter { it.second.isNotEmpty() }.map { ChangeSection(it.first, it.second.take(MAX_SECTION_ITEMS)) }
}

private fun highlights(body: String, english: Boolean) =
    changelog(body, english).flatMap { it.items }.take(MAX_HIGHLIGHTS)

internal enum class UpdateChannel { BETA, STABLE }

/** One published release, shown in the version history. */
internal data class ReleaseEntry(val tag: String, val code: Int, val date: String, val beta: Boolean, val body: String) {
    fun visibleOn(channel: UpdateChannel) = channel == UpdateChannel.BETA || !beta
    fun json() = JSONObject().put("tag", tag).put("code", code).put("date", date).put("beta", beta).put("body", body)

    companion object {
        fun from(json: JSONObject) = ReleaseEntry(json.getString("tag"), json.getInt("code"), json.getString("date"),
            json.getBoolean("beta"), json.getString("body"))
    }
}

private fun JSONObject.isBeta() = optBoolean("prerelease", true) || "-beta." in optString("tag_name")

internal fun releaseHistory(releases: JSONArray): List<ReleaseEntry> = (0 until releases.length()).mapNotNull { index ->
    val release = releases.optJSONObject(index) ?: return@mapNotNull null
    val tag = release.optString("tag_name")
    if (release.optBoolean("draft", true) || release.isNull("published_at") || !tagPattern.matches(tag)) return@mapNotNull null
    val body = release.optString("body")
    val code = releaseCode(body) ?: return@mapNotNull null
    ReleaseEntry(tag, code, release.optString("published_at").take(10), release.isBeta(), body.take(MAX_BODY))
}.sortedByDescending { it.code }.take(MAX_HISTORY)

// Android versionCode is authoritative: two beta releases can have the same versionName.
internal fun findUpdate(releases: JSONArray, current: Int, preview: Boolean,
                        channel: UpdateChannel = UpdateChannel.BETA): AppUpdate? {
    var best: AppUpdate? = null
    for (i in 0 until releases.length()) {
        val release = releases.optJSONObject(i) ?: continue
        if (release.optBoolean("draft", true) || release.isNull("published_at")) continue
        if (channel == UpdateChannel.STABLE && release.isBeta()) continue
        val tag = release.optString("tag_name")
        if (!tagPattern.matches(tag)) continue
        val body = release.optString("body")
        val code = releaseCode(body) ?: continue
        if (code <= (best?.code ?: current)) continue
        val assets = release.optJSONArray("assets") ?: continue
        for (j in 0 until assets.length()) {
            val asset = assets.optJSONObject(j) ?: continue
            if (asset.optString("state") != "uploaded") continue
            val digest = asset.optString("digest")
            val size = asset.optLong("size")
            if (!digest.startsWith("sha256:") || !digestPattern.matches(digest.drop(7)) || size !in 1..MAX_APK) continue
            val candidate = AppUpdate(tag, code, size, digest.drop(7))
            if (asset.optString("name") == candidate.filename(preview) && asset.optString("browser_download_url") == candidate.url(preview)) {
                val notes = parseReleaseNotes(body)
                best = candidate.copy(highlightsId = notes.indonesian, highlightsEn = notes.english)
                break
            }
        }
    }
    return best
}

internal class InvalidUpdate : IOException()

internal suspend fun copyUpdate(input: InputStream, file: File, update: AppUpdate, onProgress: (Int) -> Unit) {
    var complete = false
    try {
        val hash = MessageDigest.getInstance("SHA-256")
        var total = 0L
        var last = -1
        val buffer = ByteArray(65536)
        file.outputStream().use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > update.size) throw InvalidUpdate()
                hash.update(buffer, 0, count)
                output.write(buffer, 0, count)
                val percent = (total * 100 / update.size).toInt()
                if (percent != last) { last = percent; onProgress(percent) }
            }
        }
        if (total != update.size || hash.digest().hex() != update.sha256) throw InvalidUpdate()
        complete = true
    } finally {
        if (!complete) file.delete()
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

@Suppress("DEPRECATION")
internal fun matchesInstalled(installed: PackageInfo, candidate: PackageInfo, update: AppUpdate): Boolean {
    fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
    fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    val app = candidate.applicationInfo ?: return false
    val original = installed.signers()?.toSet().orEmpty()
    return original.isNotEmpty() && original == candidate.signers()?.toSet() &&
        installed.packageName == candidate.packageName && installed.code() < candidate.code() &&
        candidate.code() == update.code.toLong() && candidate.versionName?.substringBefore('-') == update.version &&
        app.minSdkVersion <= Build.VERSION.SDK_INT && app.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0
}

internal class UpdateFiles : FileProvider()

internal class AppUpdates(client: OkHttpClient = OkHttpClient()) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private suspend fun <T> get(url: String, block: suspend (ResponseBody) -> T): T {
        var target = url.toHttpUrl()
        repeat(4) {
            currentCoroutineContext().ensureActive()
            val request = Request.Builder().url(target).header("User-Agent", "Android-Update-Client").build()
            http.newCall(request).execute().use { response ->
                if (response.code == 200) return block(response.body ?: throw IOException())
                if (!response.isRedirect) throw IOException()
                val next = response.header("Location")?.let { target.resolve(it) } ?: throw IOException()
                if (!next.isHttps || next.port != 443 || next.host !in setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")) throw InvalidUpdate()
                target = next
            }
        }
        throw IOException()
    }

    suspend fun releases(): JSONArray = get("https://api.github.com/repos/$REPO/releases?per_page=30") { body ->
        val bytes = ByteArrayOutputStream()
        com.example.data.sftp.FilePreview.copyBounded(body.byteStream(), bytes, 2L * 1024 * 1024)
        JSONArray(bytes.toString("UTF-8"))
    }

    suspend fun download(context: Context, update: AppUpdate, onProgress: (Int) -> Unit): File {
        val dir = context.cacheDir.resolve("app-updates").apply { mkdirs() }
        val temp = File.createTempFile("update-", ".apk", dir)
        try {
            get(update.url(previewBuild)) { body -> copyUpdate(body.byteStream(), temp, update, onProgress) }
            verify(context, temp, update)
            val file = dir.resolve("${update.sha256}.apk")
            if (!temp.renameTo(file)) throw IOException()
            return file
        } finally { temp.delete() }
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File, update: AppUpdate) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val candidate = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw InvalidUpdate()
        if (!matchesInstalled(installed, candidate, update)) throw InvalidUpdate()
    }

    // Recheck the private cache after a round-trip through Android's install-source settings.
    fun installer(context: Context, file: File, update: AppUpdate): Intent {
        if (file.length() != update.size) throw InvalidUpdate()
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        if (hash.digest().hex() != update.sha256) throw InvalidUpdate()
        verify(context, file, update)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
