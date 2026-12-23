package com.example.data.codex

import android.util.Base64
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject

/** Secrets deliberately have neither generated toString nor component/copy methods. */
internal class CodexCredentials internal constructor(
    internal val accessToken: String,
    internal val refreshToken: String,
    internal val idToken: String,
    val accountId: String,
    val expiresAtMillis: Long,
    val displayName: String = "",
    val planType: String = ""
) {
    init {
        require(accessToken.isNotBlank() && accessToken.all { it.code in 33..126 }) { "Token ChatGPT tidak valid." }
        require(refreshToken.isNotBlank()) { "Token pembaruan ChatGPT tidak tersedia. Login ulang." }
        require(accountId.isNotBlank() && accountId.all { it.code in 33..126 }) { "Identitas akun ChatGPT tidak tersedia." }
    }
    override fun toString() = "CodexCredentials([redacted])"
}

internal class CodexDeviceChallenge internal constructor(
    val userCode: String,
    val verificationUrl: String,
    val expiresAtMillis: Long,
    internal val deviceAuthId: String,
    internal val intervalMillis: Long,
    internal val deadlineNanos: Long
) {
    internal val claimed = AtomicBoolean(false)
    override fun toString() = "CodexDeviceChallenge([redacted])"
}

/** One browser sign-in attempt (OAuth authorization code + PKCE). The verifier never leaves the phone. */
internal class CodexBrowserLogin internal constructor(
    val authorizeUrl: String,
    internal val state: String,
    internal val verifier: String
) {
    internal val claimed = AtomicBoolean(false)
    override fun toString() = "CodexBrowserLogin([redacted])"
}

/** Protocol: openai/codex codex-rs/login/src/{server.rs,pkce.rs,device_code_auth.rs,oauth/client.rs,auth/manager.rs}. */
internal class CodexAuthClient(baseClient: OkHttpClient = OkHttpClient()) {
    private val client = codexHttpClient(baseClient)

    suspend fun start(): CodexDeviceChallenge {
        val root = client.codexJson(Request.Builder().url("$AUTH/api/accounts/deviceauth/usercode")
            .post(codexJsonBody(JSONObject().put("client_id", CLIENT_ID))).build(), "Memulai login ChatGPT")
        val code = root.optString("user_code").ifBlank { root.optString("usercode") }
        val id = root.optString("device_auth_id")
        if (code.isBlank() || id.isBlank()) throw IOException("Kode login ChatGPT tidak valid.")
        // Codex gives the user fifteen minutes; interval is a string in the upstream response.
        val seconds = root.optString("interval").trim().toLongOrNull()?.coerceIn(1, 900) ?: 5L
        return CodexDeviceChallenge(code, "$AUTH/codex/device", System.currentTimeMillis() + LOGIN_MILLIS,
            id, seconds * 1000, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LOGIN_MILLIS))
    }

    suspend fun await(challenge: CodexDeviceChallenge): CodexCredentials {
        check(challenge.claimed.compareAndSet(false, true)) { "Sesi login sudah digunakan. Mulai login lagi." }
        val remaining = TimeUnit.NANOSECONDS.toMillis(challenge.deadlineNanos - System.nanoTime())
        if (remaining <= 0) throw IOException("Kode login ChatGPT kedaluwarsa. Mulai login lagi.")
        return withTimeoutOrNull(remaining) {
            while (true) {
                currentCoroutineContext().ensureActive()
                val request = Request.Builder().url("$AUTH/api/accounts/deviceauth/token")
                    .post(codexJsonBody(JSONObject().put("device_auth_id", challenge.deviceAuthId)
                        .put("user_code", challenge.userCode))).build()
                val polled = client.codexAwait(request) { response ->
                    when (response.code) {
                        403, 404 -> null // Official Codex pending statuses; other rejections are terminal.
                        in 200..299 -> response.codexObject()
                        else -> throw codexHttpError(response.code, "Login ChatGPT")
                    }
                }
                if (polled != null) {
                    val code = polled.optString("authorization_code")
                    val verifier = polled.optString("code_verifier")
                    if (code.isBlank() || verifier.isBlank()) throw IOException("Persetujuan login ChatGPT tidak valid.")
                    val form = FormBody.Builder().add("grant_type", "authorization_code")
                        .add("client_id", CLIENT_ID).add("code", code).add("redirect_uri", "$AUTH/deviceauth/callback")
                        .add("code_verifier", verifier).build()
                    val root = client.codexJson(Request.Builder().url("$AUTH/oauth/token").post(codexOneShot(form)).build(), "Menukar kode login ChatGPT")
                    return@withTimeoutOrNull parseCredentials(root)
                }
                delay(challenge.intervalMillis)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        } ?: throw IOException("Kode login ChatGPT kedaluwarsa. Mulai login lagi.")
    }

    /** Same authorize parameters as the Codex CLI, whose OAuth client only accepts this loopback redirect. */
    fun beginBrowserLogin(random: java.security.SecureRandom = java.security.SecureRandom()): CodexBrowserLogin {
        fun token(bytes: Int) = ByteArray(bytes).also(random::nextBytes)
            .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
        val verifier = token(64)
        val challenge = Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val state = token(32)
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("auth.openai.com").addPathSegments("oauth/authorize")
            .addQueryParameter("response_type", "code").addQueryParameter("client_id", CLIENT_ID)
            .addQueryParameter("redirect_uri", REDIRECT_URI).addQueryParameter("scope", "openid profile email offline_access")
            .addQueryParameter("code_challenge", challenge).addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("id_token_add_organizations", "true").addQueryParameter("codex_cli_simplified_flow", "true")
            .addQueryParameter("state", state).addQueryParameter("originator", CODEX_ORIGINATOR).build()
        return CodexBrowserLogin(url.toString(), state, verifier)
    }

    /** Accepts the full callback URL (or just its query). The state must match this attempt. */
    suspend fun finishBrowserLogin(login: CodexBrowserLogin, callback: String): CodexCredentials {
        val code = codexCallbackCode(callback, login.state)
        check(login.claimed.compareAndSet(false, true)) { "Sesi login sudah digunakan. Mulai login lagi." }
        val form = FormBody.Builder().add("grant_type", "authorization_code").add("code", code)
            .add("redirect_uri", REDIRECT_URI).add("client_id", CLIENT_ID).add("code_verifier", login.verifier).build()
        val root = client.codexJson(Request.Builder().url("$AUTH/oauth/token").post(codexOneShot(form)).build(), "Menukar kode login ChatGPT")
        return parseCredentials(root)
    }

    suspend fun refresh(credentials: CodexCredentials): CodexCredentials {
        val root = client.codexJson(Request.Builder().url("$AUTH/oauth/token")
            .post(codexJsonBody(JSONObject().put("grant_type", "refresh_token").put("client_id", CLIENT_ID)
                .put("refresh_token", credentials.refreshToken).put("refresh_reason", "proactive_expiry"))).build(), "Memperbarui login ChatGPT")
        return parseCredentials(root, credentials)
    }

    internal fun parseCredentials(root: JSONObject, previous: CodexCredentials? = null): CodexCredentials {
        val access = (root.opt("access_token") as? String).orEmpty().ifBlank { throw IOException("Token akses ChatGPT tidak tersedia. Login ulang.") }
        val id = (root.opt("id_token") as? String).orEmpty().ifBlank { previous?.idToken.orEmpty() }
        val claims = codexJwtClaims(id)
        val accessClaims = codexJwtClaims(access)
        val identity = claims?.optJSONObject("https://api.openai.com/auth")
        val accessIdentity = accessClaims?.optJSONObject("https://api.openai.com/auth")
        val idAccount = (identity?.opt("chatgpt_account_id") as? String).orEmpty()
        val accessAccount = (accessIdentity?.opt("chatgpt_account_id") as? String).orEmpty()
        if (idAccount.isNotBlank() && accessAccount.isNotBlank() && idAccount != accessAccount) {
            throw IOException("Identitas token ChatGPT tidak cocok. Login ulang.")
        }
        val account = accessAccount.ifBlank { idAccount }.ifBlank { previous?.accountId.orEmpty() }
        if (previous != null && account != previous.accountId) throw IOException("Akun ChatGPT berubah. Login ulang.")
        if (identity?.optBoolean("chatgpt_account_is_fedramp") == true || accessIdentity?.optBoolean("chatgpt_account_is_fedramp") == true) {
            throw IOException("Workspace ini memerlukan layanan ChatGPT khusus yang belum didukung.")
        }
        val expires = root.optLong("expires_in", 0).takeIf { it in 1..31_536_000 }?.let { System.currentTimeMillis() + it * 1000 }
            ?: accessClaims?.optLong("exp", 0)?.takeIf { it in 1..253_402_300_799 }?.times(1000)
            ?: System.currentTimeMillis() + TimeUnit.HOURS.toMillis(1)
        return CodexCredentials(access, (root.opt("refresh_token") as? String).orEmpty().ifBlank { previous?.refreshToken.orEmpty() }, id,
            account, expires, claims?.optString("email").orEmpty().ifBlank {
                claims?.optJSONObject("https://api.openai.com/profile")?.optString("email").orEmpty()
            }.ifBlank { previous?.displayName.orEmpty() }, identity?.optString("chatgpt_plan_type").orEmpty().ifBlank { previous?.planType.orEmpty() })
    }

    internal companion object {
        const val AUTH = "https://auth.openai.com"
        const val CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"
        const val LOGIN_MILLIS = 15 * 60 * 1000L
        const val CALLBACK_PORT = 1455
        const val REDIRECT_URI = "http://localhost:1455/auth/callback"
    }
}

/** Codex protocol identity. The backend gates newer models on this client version. */
internal const val CODEX_ORIGINATOR = "codex_cli_rs"
internal const val CODEX_CLIENT_VERSION = "0.177.1"

internal fun codexCallbackCode(callback: String, expectedState: String): String {
    val text = callback.trim()
    if (text.isEmpty()) throw IOException("Tempel URL callback dari browser.")
    val query = when {
        text.contains("?") -> text.substringAfter('?')
        text.contains("code=") || text.contains("error=") -> text
        else -> throw IOException("URL callback tidak berisi kode login. Salin URL lengkap dari address bar.")
    }.substringBefore('#')
    val params = query.split('&').mapNotNull { part ->
        val key = part.substringBefore('=')
        if (key.isBlank()) null else key to java.net.URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
    }.toMap()
    params["error"]?.let { error ->
        val description = params["error_description"].orEmpty().replace(Regex("\\s+"), " ").take(160)
        throw IOException("Login ChatGPT dibatalkan atau ditolak" + (if (description.isNotBlank()) ": $description" else " ($error)") + ".")
    }
    if (params["state"] != expectedState) throw IOException("URL callback berasal dari percobaan login lain. Mulai login lagi.")
    return params["code"]?.takeIf { it.isNotBlank() && it.length <= 4096 && it.all { c -> c.code in 33..126 } }
        ?: throw IOException("URL callback tidak berisi kode login.")
}

// Claims are metadata from the TLS-authenticated token endpoint, never proof used to authorize another origin.
private fun codexJwtClaims(token: String): JSONObject? = runCatching {
    val parts = token.split('.')
    if (parts.size != 3) return null
    JSONObject(String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8))
}.getOrNull()

internal fun codexHttpClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .authenticator(okhttp3.Authenticator.NONE).proxyAuthenticator(okhttp3.Authenticator.NONE)
    .connectTimeout(30, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
    .callTimeout(240, TimeUnit.SECONDS)
    .addInterceptor { chain ->
        val url = chain.request().url
        check(url.scheme == "https" && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            ((url.host == "auth.openai.com" && url.encodedPath in setOf("/api/accounts/deviceauth/usercode", "/api/accounts/deviceauth/token", "/oauth/token")) ||
                (url.host == "chatgpt.com" && url.encodedPath in setOf("/backend-api/codex/models", "/backend-api/codex/responses")))) {
            "Tujuan koneksi ChatGPT tidak diizinkan."
        }
        // The Codex backend expects its client identity; the product name stays visible in the agent string.
        chain.proceed(chain.request().newBuilder()
            .header("User-Agent", "$CODEX_ORIGINATOR/$CODEX_CLIENT_VERSION (HermesHome ${com.example.BuildConfig.VERSION_NAME}; Android)")
            .header("originator", CODEX_ORIGINATOR).build())
    }.build()

internal fun codexJsonBody(root: JSONObject): RequestBody {
    val bytes = root.toString().toByteArray(Charsets.UTF_8)
    return object : RequestBody() {
        private val written = AtomicBoolean(false)
        override fun contentType() = "application/json; charset=utf-8".toMediaType()
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) {
            if (!written.compareAndSet(false, true)) throw IOException("Pengiriman ulang ChatGPT diblokir.")
            sink.write(bytes)
        }
    }
}

private fun codexOneShot(body: RequestBody): RequestBody = object : RequestBody() {
    private val written = AtomicBoolean(false)
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) {
        if (!written.compareAndSet(false, true)) throw IOException("Penukaran ulang kode login diblokir.")
        body.writeTo(sink)
    }
}

internal suspend fun <T> OkHttpClient.codexAwait(request: Request, consume: (Response) -> T): T = suspendCancellableCoroutine { pending ->
    val call = newCall(request)
    pending.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (pending.isActive) pending.resumeWith(Result.failure(IOException("Koneksi ChatGPT terputus. Permintaan tidak dikirim ulang.")))
        }
        override fun onResponse(call: Call, response: Response) {
            val value = try { response.use { Result.success(consume(it)) } }
            catch (e: CancellationException) { Result.failure(e) }
            catch (e: CodexRequestException) { Result.failure(e) }
            // Plain IOException and IllegalStateException carry only this app's fixed messages. Network exceptions do not.
            catch (e: IOException) {
                Result.failure(if (e.javaClass == IOException::class.java) e else IOException("Koneksi ke ChatGPT terputus saat membaca jawaban. Permintaan tidak dikirim ulang."))
            }
            catch (e: IllegalStateException) { Result.failure(e) }
            catch (_: Exception) { Result.failure(IOException("Respons ChatGPT tidak dikenali. Permintaan tidak dikirim ulang.")) }
            if (pending.isActive) pending.resumeWith(value)
        }
    })
}

internal class CodexRequestException(message: String, val status: Int) : IOException(message)
internal fun codexHttpError(code: Int, operation: String) = CodexRequestException(when (code) {
    401 -> "$operation: sesi ditolak. Login ulang dengan ChatGPT."
    403 -> "$operation: akses akun atau model ditolak. Pastikan akun ChatGPT punya akses Codex."
    404 -> "$operation: layanan belum tersedia untuk akun ini."
    429 -> "$operation: batas pemakaian ChatGPT tercapai. Coba lagi nanti."
    in 300..399 -> "$operation: pengalihan koneksi diblokir untuk melindungi sesi login."
    else -> "$operation gagal (HTTP $code). Coba lagi nanti."
}, code)
internal fun Response.codexObject(): JSONObject {
    val source = body?.source() ?: throw IOException("Respons kosong.")
    if (source.request(2_097_153)) throw IOException("Respons terlalu besar.")
    return JSONObject(source.readUtf8())
}
internal suspend fun OkHttpClient.codexJson(request: Request, operation: String): JSONObject = codexAwait(request) {
    if (!it.isSuccessful) throw codexHttpError(it.code, operation)
    it.codexObject()
}
