package com.example.data.agent

import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.example.data.ssh.SshConnectionPolicy
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.net.*
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// No listener on the phone. Each HTTP connection is a direct-tcpip channel on this SSH session.
private class ChannelSockets(private val session: Session, private val remotePort: Int) : SocketFactory() {
    override fun createSocket() = object : Socket() {
        private var channel: ChannelDirectTCPIP? = null
        private lateinit var input: java.io.InputStream
        private lateinit var output: java.io.OutputStream
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            if (endpoint !is InetSocketAddress || endpoint.address?.hostAddress != LOOPBACK || endpoint.port != remotePort)
                throw IOException("Unexpected destination")
            try {
                val stream = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
                channel = stream
                stream.setHost(LOOPBACK)
                stream.setPort(remotePort)
                stream.setOrgIPAddress(LOOPBACK)
                stream.setOrgPort(0)
                input = stream.inputStream
                stream.connect(timeout)
                output = stream.outputStream
            } catch (e: Exception) {
                close()
                throw IOException("SSH channel unavailable", e)
            }
        }
        override fun getInputStream() = input
        override fun getOutputStream() = output
        override fun isConnected() = channel?.isConnected == true
        override fun close() {
            channel?.disconnect()
            super.close()
        }
    }
    override fun createSocket(host: String, port: Int): Socket = throw IOException()
    override fun createSocket(address: InetAddress, port: Int): Socket = throw IOException()
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = throw IOException()
    override fun createSocket(address: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = throw IOException()
}

private const val LOOPBACK = "127.0.0.1"
internal class AgentError(val reason: Reason) : IOException() {
    enum class Reason { SSH, RETRY_SSH, STOPPED, INTERRUPTED, UNAVAILABLE, AUTH, INCOMPATIBLE, TIMEOUT, PHOTO, FAILED, TOO_LARGE, CHANGED, PAYLOAD, BUSY }
}

// One idle SSH transport per visible Hermes chat. Never pool HTTP requests or share with Terminal.
internal class ChatTunnel(private val scope: CoroutineScope, private val idleMillis: Long = 60_000L) {
    private class Idle(val session: Session, val identity: String) {
        var claimed = false
        var expiry: Job? = null
    }
    private var idle: Idle? = null
    private var generation = 0L

    @Synchronized fun generation() = generation

    @Synchronized fun take(identity: String): Session? {
        val entry = idle ?: return null
        idle = null
        entry.claimed = entry.identity == identity && entry.session.isConnected
        entry.expiry?.cancel()
        return entry.session.takeIf { entry.claimed }
    }

    @Synchronized fun release(session: Session, identity: String, started: Long): Boolean {
        if (generation != started || idle != null || !session.isConnected || !scope.isActive) return false
        val entry = Idle(session, identity)
        idle = entry
        entry.expiry = scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { delay(idleMillis) } finally {
                val close = synchronized(this@ChatTunnel) {
                    if (idle === entry) idle = null
                    !entry.claimed
                }
                if (close) session.disconnect()
            }
        }
        return true
    }

    @Synchronized fun clear() {
        generation++
        val entry = idle
        idle = null
        entry?.expiry?.cancel()
    }
}

private fun connectAgentSsh(config: ServerConfig, job: Job): Session {
    val jsch = JSch()
    val trust = SshTrust.configure(jsch, job)
    val session = jsch.getSession(config.sshUser, config.sshHost, config.sshPort)
    try {
        session.setPassword(config.sshPassword)
        session.userInfo = trust
        session.setConfig("StrictHostKeyChecking", "ask")
        session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        SshConnectionPolicy.configure(session)
        session.connect(15_000)
        return session
    } catch (failure: Exception) {
        session.disconnect()
        throw failure
    }
}

internal suspend fun <T> viaAgentSsh(config: ServerConfig, tunnel: ChatTunnel? = null,
    agentId: String = "", block: suspend (Session) -> T): T = withContext(Dispatchers.IO) {
    val job = currentCoroutineContext().job
    val identity = if (tunnel != null) agentIdentity(agentId, config) else ""
    val started = tunnel?.generation() ?: 0L
    var owned: Session? = null
    try {
        val session = tunnel?.take(identity) ?: connectAgentSsh(config, job)
        owned = session
        job.ensureActive()
        val value = block(session)
        job.ensureActive()
        if (tunnel?.release(session, identity, started) == true) owned = null
        value
    } catch (e: CancellationException) { throw e }
    catch (e: AgentError) { throw e }
    catch (failure: Exception) {
        job.ensureActive()
        throw AgentError(if (SshConnectionPolicy.canRetry(failure) && owned == null) AgentError.Reason.RETRY_SSH else AgentError.Reason.SSH)
    }
    finally { owned?.disconnect() }
}

// A fixed, read-only PATH check. Never interpolate user input or read service configuration.
internal suspend fun Session.installedAgents(): Set<String> {
    val exec = openChannel("exec") as ChannelExec
    try {
        exec.setCommand("for app in hermes openclaw; do if command -v \"\$app\" >/dev/null 2>&1; then printf '%s\\n' \"\$app\"; fi; done")
        val output = exec.inputStream
        exec.connect(4000)
        repeat(50) {
            if (exec.isClosed) {
                val bytes = ByteArray(output.available().coerceAtMost(256))
                if (bytes.isEmpty()) return emptySet()
                return String(bytes, 0, output.read(bytes).coerceAtLeast(0)).lines().toSet()
            }
            delay(40)
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { /* exec may be disabled */ }
    finally { exec.disconnect() }
    return emptySet()
}

internal class AgentHttp(private val session: Session, private val target: AgentTarget, private val secret: String) {
    // Once an HTTP body may have left the phone a failure is ambiguous. Never re-submit it.
    @Volatile var sentBody = false
        private set
    private val client = OkHttpClient.Builder().socketFactory(ChannelSockets(session, target.port))
        .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun request(path: String, json: JSONObject? = null, slow: Boolean = false): String =
        exchange(path, json, slow, "application/json") { it.readAgentBody() }

    // Each GET opens its own direct-tcpip channel. A single channel can fail while SSH is healthy.
    suspend fun runStatus(path: String): String = try {
        request(path)
    } catch (error: AgentError) {
        if (error.reason != AgentError.Reason.UNAVAILABLE || !session.isConnected) throw error
        kotlinx.coroutines.delay(350)
        request(path)
    }

    suspend fun runEvents(path: String, receive: (JSONObject) -> Unit) =
        exchange(path, null, true, "text/event-stream") { response ->
            if (response.header("Content-Type")?.substringBefore(';')?.trim().equals("text/event-stream", true)) {
                response.body?.source()?.let { readRunEvents(it, receive) }
            }
        }

    suspend fun complete(json: JSONObject, stream: Boolean, onPreview: (String) -> Unit): AgentAnswer =
        exchange("/v1/chat/completions", json, slow = true,
            accept = if (stream) "text/event-stream, application/json" else "application/json") { response ->
            if (stream && response.header("Content-Type")?.substringBefore(';')?.trim().equals("text/event-stream", ignoreCase = true)) {
                val source = response.body?.source() ?: throw AgentError(AgentError.Reason.INCOMPATIBLE)
                readHermesStream(source, onPreview)
            } else {
                parseAgentAnswer(response.readAgentBody())
            }
        }

    private suspend fun <T> exchange(path: String, json: JSONObject?, slow: Boolean, accept: String, read: (Response) -> T): T {
        val request = Request.Builder().url("http://$LOOPBACK:${target.port}$path")
            .header("Connection", "close").header("Accept", accept)
        if (secret.isNotEmpty()) request.header("Authorization", if (target.kind == AgentKind.CODE)
            Credentials.basic("opencode", secret, Charsets.UTF_8) else "Bearer $secret")
        if (json != null) request.post(object : RequestBody() {
            private val bytes = json.toString().toByteArray()
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = bytes.size.toLong()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                sentBody = true
                sink.write(bytes)
            }
        })
        val call = client.newCall(request.build())
        call.timeout().timeout(when {
            slow -> 480L
            path == "/v1/runs" && json != null -> 45L
            else -> 9L
        }, TimeUnit.SECONDS)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(transportError(e))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            if (it.code == 401 || it.code == 403) throw AgentError(AgentError.Reason.AUTH)
                            if (it.code == 413) throw AgentError(AgentError.Reason.PAYLOAD)
                            if (it.code == 429) throw AgentError(AgentError.Reason.BUSY)
                            if (!it.isSuccessful) throw AgentError(if (it.code in 500..599) AgentError.Reason.FAILED else AgentError.Reason.INCOMPATIBLE)
                            read(it)
                        }
                    } catch (error: Exception) {
                        continuation.resumeWithException(transportError(error))
                        return
                    }
                    continuation.resume(result)
                }
            })
        }
    }

    private fun Response.readAgentBody(): String {
        val source = body?.source() ?: return ""
        if (source.request(AGENT_RESPONSE_LIMIT + 1L)) throw AgentError(AgentError.Reason.TOO_LARGE)
        return source.readUtf8()
    }

    private fun transportError(error: Exception): AgentError = when (error) {
        is AgentError -> error
        is java.io.InterruptedIOException -> AgentError(AgentError.Reason.TIMEOUT)
        else -> AgentError(AgentError.Reason.UNAVAILABLE)
    }
}
