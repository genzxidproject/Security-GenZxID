package com.example.data.monitor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class BackupTarget(val path: String, val maxAgeHours: Int)

/** What the user asked to watch and the last real result of each. Excluded from Android backup. */
internal class MonitorStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("service_monitor", Context.MODE_PRIVATE)

    fun urls(): List<String> = runCatching {
        val items = JSONArray(prefs.getString("urls", "[]"))
        List(items.length()) { items.getString(it) }
    }.getOrDefault(emptyList())

    /** False when the address is refused or the list is full. */
    fun addUrl(input: String): Boolean {
        val url = normalizeMonitorUrl(input) ?: return false
        val current = urls()
        if (url in current) return true
        if (current.size >= MAX_URLS) return false
        prefs.edit().putString("urls", JSONArray(current + url).toString()).apply()
        return true
    }

    fun removeUrl(url: String) {
        prefs.edit().putString("urls", JSONArray(urls() - url).toString()).remove("url_$url").apply()
    }

    var certWarnDays: Int
        get() = prefs.getInt("cert_warn_days", 14)
        set(value) = prefs.edit().putInt("cert_warn_days", value).apply()

    fun urlResult(url: String): UrlResult? = read("url_$url") { item ->
        UrlResult(item.getLong("at"), item.optionalLong("code")?.toInt(), item.optionalLong("millis"),
            item.optionalLong("cert"), if (item.has("error")) UrlError.valueOf(item.getString("error")) else null)
    }

    fun saveUrlResult(url: String, result: UrlResult) {
        if (url !in urls()) return // Removed while the request was running.
        prefs.edit().putString("url_$url", JSONObject().put("at", result.checkedAt).putOpt("code", result.code)
            .putOpt("millis", result.millis).putOpt("cert", result.certExpiresAt).putOpt("error", result.error?.name)
            .toString()).apply()
    }

    fun backupTarget(profileId: String): BackupTarget? {
        val path = prefs.getString("backup_path_$profileId", null) ?: return null
        return BackupTarget(path, prefs.getInt("backup_age_$profileId", DEFAULT_MAX_AGE_HOURS))
    }

    /** An empty path turns the check off. False when the path is refused. */
    fun setBackupTarget(profileId: String, path: String, maxAgeHours: Int): Boolean {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) {
            removeProfile(profileId)
            return true
        }
        if (!isBackupPath(trimmed)) return false
        val edit = prefs.edit()
        if (backupTarget(profileId)?.path != trimmed) edit.remove("backup_result_$profileId")
        edit.putString("backup_path_$profileId", trimmed).putInt("backup_age_$profileId", maxAgeHours).apply()
        return true
    }

    fun backupResult(profileId: String): BackupResult? = read("backup_result_$profileId") { item ->
        BackupResult(item.getLong("at"), BackupState.valueOf(item.getString("state")), item.optionalLong("finished"))
    }

    fun saveBackupResult(profileId: String, result: BackupResult) {
        if (backupTarget(profileId) == null) return
        prefs.edit().putString("backup_result_$profileId", JSONObject().put("at", result.checkedAt)
            .put("state", result.state.name).putOpt("finished", result.finishedAt).toString()).apply()
    }

    fun removeProfile(profileId: String) {
        prefs.edit().remove("backup_path_$profileId").remove("backup_age_$profileId")
            .remove("backup_result_$profileId").apply()
    }

    private fun <T> read(key: String, decode: (JSONObject) -> T): T? =
        prefs.getString(key, null)?.let { runCatching { decode(JSONObject(it)) }.getOrNull() }

    private fun JSONObject.optionalLong(name: String): Long? = if (has(name)) getLong(name) else null

    companion object {
        const val MAX_URLS = 10
        const val DEFAULT_MAX_AGE_HOURS = 26
    }
}
