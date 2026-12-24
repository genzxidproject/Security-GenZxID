package com.example.data.monitor

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal enum class UrlError { DNS, TIMEOUT, TLS, NETWORK }

/** What one request really returned. [code] is null when no HTTP response arrived. */
internal data class UrlResult(
    val checkedAt: Long, val code: Int?, val millis: Long?, val certExpiresAt: Long?, val error: UrlError?
) {
    val ok get() = code != null && code < 400
    fun certDaysLeft(now: Long = checkedAt): Long? = certExpiresAt?.let { Math.floorDiv(it - now, DAY_MILLIS) }
}

internal const val DAY_MILLIS = 86_400_000L

/** Addresses that could carry a secret (user:password, ?token=) are refused, so none is ever stored. */
internal fun normalizeMonitorUrl(input: String): String? {
    val url = input.trim().toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    return url.toString().takeIf { it.length <= 300 }
}

private val checkClient by lazy {
    OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        // A new handshake each time, so a renewed or replaced certificate is seen.
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
}

/** One GET without following redirects. The body is not read; certificate verification stays on. */
internal suspend fun checkUrl(url: String, clock: () -> Long = System::currentTimeMillis): UrlResult =
    runInterruptible(Dispatchers.IO) {
        val started = System.nanoTime()
        try {
            checkClient.newCall(Request.Builder().url(url).header("User-Agent", "SecurityGenZxID-monitor").build())
                .execute().use { response ->
                    val certificate = response.handshake?.peerCertificates?.firstOrNull() as? X509Certificate
                    UrlResult(clock(), response.code, (System.nanoTime() - started) / 1_000_000,
                        certificate?.notAfter?.time, null)
                }
        } catch (error: Exception) {
            // Only the category is kept: exception messages can repeat the address.
            UrlResult(clock(), null, null, null, when (error) {
                is UnknownHostException -> UrlError.DNS
                is SSLException -> UrlError.TLS
                is SocketTimeoutException, is java.io.InterruptedIOException -> UrlError.TIMEOUT
                else -> UrlError.NETWORK
            })
        }
    }

internal enum class BackupState { OK, RUNNING, FAILED, STALE, UNREADABLE }

internal data class BackupResult(val checkedAt: Long, val state: BackupState, val finishedAt: Long?)

private val BACKUP_PATH = Regex("/[A-Za-z0-9._/-]{1,200}")
internal fun isBackupPath(path: String) = BACKUP_PATH.matches(path) && ".." !in path

internal fun backupStatusCommand(path: String): String {
    require(isBackupPath(path)) { "Invalid status file path" }
    return "head -c 4096 -- '$path'"
}

/**
 * Reads {"status":"success|failed|running","finished_at":unix seconds}. For "running" the time is
 * when it started. Anything else is unreadable, never assumed to be a good backup.
 */
internal fun parseBackupStatus(text: String, maxAgeHours: Int, now: Long): BackupResult {
    val unreadable = BackupResult(now, BackupState.UNREADABLE, null)
    val item = runCatching { JSONObject(text) }.getOrNull() ?: return unreadable
    val seconds = item.optLong("finished_at", 0)
    if (seconds <= 0 || seconds > now / 1000 + 3600) return unreadable
    val finished = seconds * 1000
    val old = now - finished > maxAgeHours * 3_600_000L
    val state = when (item.optString("status")) {
        "success" -> if (old) BackupState.STALE else BackupState.OK
        "running" -> if (old) BackupState.STALE else BackupState.RUNNING
        "failed" -> BackupState.FAILED
        else -> return unreadable
    }
    return BackupResult(now, state, finished)
}
