package com.example.data.hermes

import com.example.data.agent.Outcome
import com.example.data.agent.RunStep
import com.example.data.agent.Work
import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.example.data.ssh.*
import com.jcraft.jsch.JSch
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Android's regex engine rejects the bare closing brace the desktop JVM accepted.
// Match exactly one empty object, with only JSON whitespace inside or around it.
internal fun emptyToolArguments(value: Any?): Boolean {
    val text = (value as? String)?.trim { it in " \t\r\n" } ?: return false
    return text.startsWith('{') && text.endsWith('}') &&
        (1 until text.lastIndex).all { text[it] in " \t\r\n" }
}

// No path, hostname, command, flags or arguments can be chosen by the model.
internal enum class ProviderCheck(val wire: String, val description: String, val work: Work) {
    SYSTEM("server_metrics", "Read current Linux CPU, RAM and root disk usage and uptime. Only when the user requests live server health. No arguments.", Work.METRICS),
    DOCKER("docker_counts", "Count total and running Docker containers when asked for live Docker status. No names, images or logs. No arguments.", Work.DOCKER);

    suspend fun inspect(config: ServerConfig, guard: () -> Unit): String = withContext(Dispatchers.IO) {
        val ssh = JSch()
        SshTrust.configure(ssh, coroutineContext[Job])
        val session = ssh.getSession(config.sshUser, config.sshHost, config.sshPort)
        try {
            session.setConfig("StrictHostKeyChecking", "yes")
            session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
            session.setPassword(config.sshPassword)
            SshConnectionPolicy.configure(session)
            ensureActive()
            guard()
            session.connect(10_000)
            ensureActive()
            guard()
            val result = JSONObject()
            when (this@ProviderCheck) {
                SYSTEM -> with(readServerMetrics(session)) {
                    cpu?.let { result.put("cpu_percent", (it * 100).roundToInt()) }
                    uptimeSeconds?.let { result.put("uptime_seconds", it) }
                    memory?.let { result.put("ram_used_kib", it.usedKiB).put("ram_total_kib", it.totalKiB) }
                    root?.let { result.put("root_used_kib", it.usedKiB).put("root_total_kib", it.totalKiB) }
                }
                DOCKER -> {
                    val rows = readContainers(session)
                    result.put("total", rows.size).put("running", rows.count { it.state == "running" })
                }
            }
            result.toString()
        } finally { session.disconnect() }
    }
}

internal class CheckReview(val check: ProviderCheck) {
    internal val answer = CompletableDeferred<Unit>()
}

private class DestinationChanged : IllegalStateException("Profil, server, atau provider berubah. Pemeriksaan dihentikan.")

// One instance per turn. A screen lease authorizes a tap, not the lifetime of the SSH call.
internal class ProviderChecks(
    private val config: ServerConfig,
    private val current: () -> Boolean,
    private val inspect: suspend (ProviderCheck, () -> Unit) -> String = { check, guard -> check.inspect(config, guard) }
) {
    private val pending = MutableStateFlow<CheckReview?>(null)
    val review = pending.asStateFlow()
    private val activity = MutableStateFlow<List<RunStep>>(emptyList())
    val steps = activity.asStateFlow()
    private var viewer: Any? = null
    private var automatic = false
    @Volatile private var inspecting = false
    private val summaries = mutableListOf<String>()
    fun localSummary(): String = summaries.joinToString("\n")
    private val used = mutableSetOf<ProviderCheck>()
    private val ids = mutableSetOf<String>()

    // Atomically stop accepting new decisions and report whether SSH is in flight.
    @Synchronized fun hide(): Boolean {
        viewer = null
        automatic = false
        return inspecting
    }
    @Synchronized fun attach(lease: Any, autoRead: Boolean = false) { viewer = lease; automatic = autoRead }
    @Synchronized fun detach(lease: Any) { if (viewer === lease) hide() }
    @Synchronized fun decide(request: CheckReview, lease: Any, allow: Boolean): Boolean {
        if (viewer !== lease || !pending.compareAndSet(request, null)) return false
        return if (allow) approve(request)
        else request.answer.completeExceptionally(IllegalStateException("Pemeriksaan ditolak. Tindakan ini tidak dijalankan."))
    }

    private fun approve(request: CheckReview): Boolean {
        inspecting = true
        return request.answer.complete(Unit)
    }

    private fun verifyDestination() {
        if (!current()) throw DestinationChanged()
    }

    fun beforeSend() {
        // Recheck the original profile, credentials and provider before each result POST.
        if (activity.value.isNotEmpty()) verifyDestination()
    }

    private suspend fun run(check: ProviderCheck): String {
        val request = CheckReview(check)
        synchronized(this) {
            // An offscreen proposal remains manual even if the app is later reopened.
            if (automatic && viewer != null) approve(request) else pending.value = request
        }
        val previous = activity.value
        try {
            withTimeoutOrNull(120_000) { request.answer.await() } ?: error("Izin kedaluwarsa. Pemeriksaan dibatalkan.")
            val job = currentCoroutineContext().job
            fun guard() { job.ensureActive(); verifyDestination() }
            guard()
            activity.value = previous + RunStep(check.work, Outcome.ACTIVE)
            val result = try {
                inspect(check, ::guard)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (changed: DestinationChanged) { throw changed }
            catch (_: Exception) {
                activity.value = previous + RunStep(check.work, Outcome.FAILED)
                error("Pemeriksaan gagal. Cek koneksi dan verifikasi kunci server di Terminal dulu.")
            }
            guard()
            checkSummary(check, result).takeIf { it.isNotBlank() }?.let { summaries.add(it) }
            activity.value = previous + RunStep(check.work, Outcome.DONE)
            return result
        } finally {
            synchronized(this) {
                pending.compareAndSet(request, null)
                inspecting = false
            }
        }
    }

    fun definitions() = JSONArray().apply {
        for (check in ProviderCheck.entries) {
            val schema = JSONObject().put("type", "object").put("properties", JSONObject())
            // Gemini's OpenAPI schema subset need not accept this JSON Schema keyword.
            // Local validation rejects all arguments regardless of the advertised schema.
            if (config.hermesProvider != "google") schema.put("additionalProperties", false)
            val tool = JSONObject().put("name", check.wire).put("description", check.description)
            put(if (config.hermesProvider == "claude") tool.put("input_schema", schema)
                else JSONObject().put("type", "function").put("function", tool.put("parameters", schema)))
        }
    }

    // Validate the complete batch before showing even the first approval. Each of the
    // two checks can be used at most once; the provider never gets a retry on denial.
    suspend fun appendResults(reply: JSONObject, messages: JSONArray): Boolean {
        val claude = config.hermesProvider == "claude"
        val choice = reply.optJSONArray("choices")?.optJSONObject(0)
        val message = if (claude) reply else choice?.optJSONObject("message") ?: return false
        val blocks = message.optJSONArray(if (claude) "content" else "tool_calls") ?: return false
        val calls = (0 until blocks.length()).mapNotNull { blocks.optJSONObject(it) }
            .filter { !claude || it.optString("type") == "tool_use" }
        if (calls.isEmpty()) return false
        val invalid = "Permintaan alat tidak valid atau berulang. Pemeriksaan dihentikan."
        require(message.opt("role") == "assistant" && message.toString().length <= 128 * 1024 &&
            calls.size <= ProviderCheck.entries.size && if (claude) reply.opt("stop_reason") == "tool_use"
            else choice?.opt("finish_reason") == "tool_calls" && calls.size == blocks.length()) { invalid }
        val validated = calls.map { call ->
            val id = call.opt("id") as? String ?: error(invalid)
            require(id.matches(Regex("[a-zA-Z0-9_.:-]{1,200}")) && ids.add(id)) { invalid }
            val function = if (claude) {
                require(call.optJSONObject("input")?.length() == 0) { invalid }
                call
            } else {
                require(call.opt("type") == "function") { invalid }
                val fn = call.optJSONObject("function") ?: error(invalid)
                require(emptyToolArguments(fn.opt("arguments"))) { invalid }
                fn
            }
            val check = ProviderCheck.entries.singleOrNull { it.wire == function.opt("name") } ?: error(invalid)
            require(used.add(check)) { invalid }
            id to check
        }
        // Keep reasoning signatures intact only in this in-memory exchange with the same endpoint.
        messages.put(if (claude) JSONObject().put("role", "assistant").put("content", blocks) else message)
        val results = JSONArray()
        for ((id, check) in validated) {
            val data = run(check)
            if (claude) results.put(JSONObject().put("type", "tool_result").put("tool_use_id", id).put("content", data))
            else messages.put(JSONObject().put("role", "tool").put("tool_call_id", id).put("content", data))
        }
        if (claude) messages.put(JSONObject().put("role", "user").put("content", results))
        return true
    }
}
