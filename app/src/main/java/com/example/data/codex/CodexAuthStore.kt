package com.example.data.codex

import android.content.Context
import android.content.SharedPreferences
import com.example.data.security.EncryptedStorage
import java.util.UUID
import org.json.JSONObject

/** Separate from exported profiles; platform backup already excludes every SharedPreferences file. */
internal class CodexAuthStore internal constructor(
    private val prefs: SharedPreferences,
    private val encrypt: (String) -> String,
    private val decrypt: (String) -> String,
    private val activeProfile: () -> String
) {
    constructor(context: Context, encrypted: EncryptedStorage = EncryptedStorage(context)) : this(
        context.applicationContext.getSharedPreferences("chatgpt_encrypted_sessions", Context.MODE_PRIVATE),
        encrypted::encrypt, encrypted::decrypt, encrypted::getActiveProfileId
    )

    fun save(profileId: String, credentials: CodexCredentials): String = synchronized(lock) {
        require(profileId.isNotBlank() && profileId == activeProfile()) { "Profil login ChatGPT sudah berubah." }
        val reference = "codex:${UUID.randomUUID()}"
        val edit = prefs.edit()
        // A new login invalidates the old reference, including any refresh currently in flight.
        prefs.all.keys.filter { it.startsWith("codex:") }.forEach { key ->
            if (record(key)?.optString("profile") == profileId) edit.remove(key)
        }
        check(edit.putString(reference, encrypt(encode(profileId, credentials).toString())).commit()) { "Login ChatGPT gagal disimpan." }
        reference
    }

    fun load(reference: String): CodexCredentials? = synchronized(lock) {
        val root = record(reference) ?: return null
        if (root.optString("profile") != activeProfile()) return null
        decode(root)
    }

    fun read(profileId: String): CodexCredentials? = reference(profileId)?.let(::load)

    fun reference(profileId: String): String? = synchronized(lock) {
        if (profileId != activeProfile()) return null
        prefs.all.keys.firstOrNull { key -> record(key)?.let { it.optString("profile") == profileId && decode(it) != null } == true }
    }

    /** Persist a rotated grant only while the exact login is still present and selected. */
    fun saveRefreshed(reference: String, expected: CodexCredentials, updated: CodexCredentials): Boolean = synchronized(lock) {
        val root = record(reference) ?: return false
        if (root.optString("profile") != activeProfile() || root.optString("access") != expected.accessToken ||
            root.optString("refresh") != expected.refreshToken || expected.accountId != updated.accountId) return false
        prefs.edit().putString(reference, encrypt(encode(root.getString("profile"), updated).toString())).commit()
    }

    fun clear(reference: String) = synchronized(lock) { prefs.edit().remove(reference).apply(); Unit }

    fun clearProfile(profileId: String) = synchronized(lock) {
        val edit = prefs.edit()
        prefs.all.keys.forEach { key -> if (record(key)?.optString("profile") == profileId) edit.remove(key) }
        edit.apply()
    }

    fun clearAll() = synchronized(lock) { prefs.edit().clear().apply(); Unit }

    private fun record(reference: String): JSONObject? {
        if (!reference.matches(Regex("codex:[0-9a-fA-F-]{36}"))) return null
        return runCatching { JSONObject(decrypt(prefs.getString(reference, null) ?: return null)) }.getOrNull()
    }

    private fun decode(root: JSONObject): CodexCredentials? = runCatching {
        CodexCredentials(root.getString("access"), root.getString("refresh"), root.optString("id_token"),
            root.getString("account"), root.getLong("expires"), root.optString("display"), root.optString("plan"))
    }.getOrNull()

    private fun encode(profile: String, credentials: CodexCredentials) = JSONObject()
        .put("profile", profile).put("access", credentials.accessToken).put("refresh", credentials.refreshToken)
        .put("id_token", credentials.idToken).put("account", credentials.accountId).put("expires", credentials.expiresAtMillis)
        .put("display", credentials.displayName).put("plan", credentials.planType)

    private companion object { val lock = Any() }
}
