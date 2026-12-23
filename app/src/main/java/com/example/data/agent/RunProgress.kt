package com.example.data.agent

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okio.BufferedSource
import org.json.JSONObject

internal val runSegment = Regex("[A-Za-z0-9_-]{1,128}")
internal enum class RunPhase { CHECKING, SUBMITTING, WORKING, RECONNECTING, DECIDING, STOPPING }
internal enum class Work { METRICS, DOCKER, SKILL, TERMINAL, READ, WRITE, SEARCH, WEB, FOLDER, DELEGATE, TOOL, IMAGE }
internal enum class Outcome { ACTIVE, DONE, FAILED, UNKNOWN }
internal data class RunStep(val work: Work, val result: Outcome, val detail: String = "", val key: String = "") {
    // Only local enum values enter the chat archive. Never persist tool arguments or results.
    fun archive() = "${work.name}/${if (result == Outcome.ACTIVE) Outcome.UNKNOWN.name else result.name}"
    companion object {
        fun restore(text: String): RunStep? = runCatching {
            RunStep(Work.valueOf(text.substringBefore('/')), Outcome.valueOf(text.substringAfter('/')))
        }.getOrNull()
    }
}
internal class RunApproval(val id: String, val generation: Long?, val command: String?, val once: Boolean) {
    fun same(other: RunApproval?) = other != null && id == other.id && generation == other.generation &&
        command == other.command && once == other.once
}
internal class RunQuestion(val id: String, val generation: Long, val text: String, val options: List<String>, val multiple: Boolean) {
    fun same(other: RunQuestion?) = other != null && id == other.id && generation == other.generation && text == other.text &&
        options == other.options && multiple == other.multiple
}

internal fun pendingQuestion(status: JSONObject): RunQuestion? {
    val controls = status.optJSONArray("pending_controls") ?: return null
    val item = (0 until controls.length()).asSequence().mapNotNull { controls.optJSONObject(it) }
        .firstOrNull { it.optString("kind") == "clarify" } ?: return null
    val id = (item.opt("prompt_id") as? String)?.takeIf { it.matches(Regex("[a-zA-Z0-9_.:-]{1,180}")) } ?: return null
    val generation = (item.opt("execution_generation") as? Number)?.toLong()?.takeIf { it >= 0 } ?: return null
    val text = (item.opt("question") as? String)?.takeIf { it.isNotBlank() && it.length <= 1000 } ?: return null
    val choices = item.optJSONArray("choices")
    val options = if (choices == null) emptyList() else (0 until minOf(8, choices.length())).mapNotNull { index ->
        (choices.opt(index) as? String)?.takeIf { it.isNotBlank() && it.length <= 160 && it.none(Char::isISOControl) }
    }.distinct()
    return RunQuestion(id, generation, text, options, item.optBoolean("multi_select"))
}

internal data class RunState(val phase: RunPhase = RunPhase.CHECKING, val steps: List<RunStep> = emptyList(),
    val approval: RunApproval? = null, val canStop: Boolean = false, val needsReview: Boolean = false, val question: RunQuestion? = null)
internal class RunAction(val approval: RunApproval?, val allow: Boolean, val question: RunQuestion? = null, val answer: String = "")

private fun work(name: String) = when (name.lowercase()) {
    "skill_view", "skill_read", "read_skill", "skills_list", "skill" -> Work.SKILL
    "terminal", "shell", "exec", "execute_code", "process" -> Work.TERMINAL
    "vision_analyze", "image_analyze", "view_image", "image", "vision" -> Work.IMAGE
    "read_file", "file_read", "read", "read_files" -> Work.READ
    "write_file", "patch", "edit_file", "apply_patch", "write", "edit" -> Work.WRITE
    "search_files", "grep", "search", "session_search" -> Work.SEARCH
    "web_search", "web_extract", "browser_navigate", "browser_snapshot", "browser_click", "browser", "web_fetch", "browser_scroll", "browser_type" -> Work.WEB
    "list_directory", "list_files", "ls" -> Work.FOLDER
    "delegate_task", "subagent" -> Work.DELEGATE
    else -> Work.TOOL
}

// These previews are supplied by the server and can include passwords, file content or environment variables.
private fun preview(kind: Work, value: String): String = when (kind) {
    Work.SKILL -> value.takeIf { it.matches(Regex("[a-z][a-z0-9_-]{1,62}")) && !it.startsWith("sk-") }.orEmpty()
    Work.TERMINAL -> value.trimStart().substringBefore(' ').takeIf { it in setOf("ls", "pwd", "git", "npm", "python3", "ping", "curl", "set", "cd", "find", "docker", "systemctl") }?.let { "$it …" }.orEmpty()
    else -> ""
}

private val unsafe = Regex("(?i)secret|token|passw|api[_-]?key|authorization|bearer|private.key|://[^ ]*@|sk-|\\[redacted|\\*\\*\\*|[a-z0-9_+/=-]{32,}|…|\\.\\.\\.")
internal fun pendingApproval(status: JSONObject): RunApproval? {
    val controls = status.optJSONArray("pending_controls")
    val item = if (controls != null) (0 until controls.length()).asSequence().mapNotNull { controls.optJSONObject(it) }
        .firstOrNull { it.optString("kind", it.optString("type")) in setOf("approval", "approval.request") }
        else status.optJSONObject("approval").takeIf { status.optString("status") == "waiting_for_approval" }
    item ?: return null
    val id = (item.opt("prompt_id") as? String ?: item.opt("request_id") as? String)
        ?.takeIf { it.matches(Regex("[a-zA-Z0-9_.:-]{1,180}")) } ?: return null
    val generation = (item.opt("execution_generation") as? Number)?.toLong()?.takeIf { it >= 0 }
    if (controls != null && generation == null) return null
    val payload = item.optJSONObject("payload") ?: item
    val command = (payload.opt("command") as? String)?.takeIf { s -> s.isNotBlank() && s.length <= 1000 &&
        s.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it in ' '..' ' } && !unsafe.containsMatchIn(s) }
    val choices = payload.optJSONArray("choices") ?: item.optJSONArray("choices")
    val once = choices == null || (0 until choices.length()).any { choices.optString(it) == "once" || choices.optJSONObject(it)?.optString("value") == "once" }
    return RunApproval(id, generation, command, command != null && once && !payload.has("edit") && !payload.optBoolean("smart_denied"))
}

internal class RunProgress(val denyRequests: Boolean = false,
    val reconnect: com.example.data.hermes.ChatReconnect? = null, val checkpoint: (String) -> Unit = {}) {
    // A status poll may repeat earlier controls, even after reconnecting.
    val decisions = mutableSetOf<Pair<String, Long?>>()
    val state = MutableStateFlow(RunState())
    val actions = Channel<RunAction>(1)
    @Volatile var id: String? = null
    private var lastUpdate = 0L
    private val text = StringBuilder()
    fun decide(prompt: RunApproval, allow: Boolean) {
        val old = state.value
        if (old.approval !== prompt || (allow && (denyRequests || !prompt.once))) return
        if (state.compareAndSet(old, old.copy(phase = RunPhase.DECIDING, approval = null))) actions.trySend(RunAction(prompt, allow))
    }
    fun clarify(prompt: RunQuestion, answer: String) {
        val old = state.value
        if (old.question !== prompt || answer.isBlank() || answer.length > 3000) return
        if (state.compareAndSet(old, old.copy(phase = RunPhase.DECIDING, question = null))) {
            actions.trySend(RunAction(null, false, prompt, answer))
        }
    }
    fun stop() {
        val old = state.value
        if (!old.canStop || old.phase == RunPhase.DECIDING) return
        if (state.compareAndSet(old, old.copy(phase = RunPhase.STOPPING, approval = null, question = null, canStop = false))) actions.trySend(RunAction(null, false))
    }
    fun event(frame: JSONObject, onPreview: (String) -> Unit) {
        if (id == null || frame.opt("run_id") != id) return
        val event = frame.optString("event")
        if (event == "message.delta") {
            val delta = frame.opt("delta") as? String ?: return
            if (text.length >= 8000) return
            text.append(delta.take(8000 - text.length))
            val now = System.nanoTime()
            if (lastUpdate != 0L && now - lastUpdate < 50_000_000L) return
            lastUpdate = now
            val part = text.toString().trimEnd { it.isHighSurrogate() }
            if (part.isNotBlank() && part.trimStart().first() !in "{`[") onPreview(part)
            return
        }
        val result = when (event) {
            "tool.started", "subagent.start" -> Outcome.ACTIVE
            "tool.completed", "subagent.complete" -> if (frame.optBoolean("error") || frame.optString("status") == "failed") Outcome.FAILED else Outcome.DONE
            "tool.failed" -> Outcome.FAILED
            else -> return
        }
        val kind = if (event.startsWith("subagent.")) Work.DELEGATE else work(frame.optString("tool").ifBlank { frame.optString("tool_name") })
        val key = frame.optString("tool_call_id", frame.optString("subagent_id")).take(128)
        state.update { old ->
            val list = old.steps.toMutableList()
            val index = list.indexOfFirst { it.work == kind && it.key == key && it.result == Outcome.ACTIVE }
            if (result != Outcome.ACTIVE && index >= 0) list[index] = list[index].copy(result = result)
            else list.add(RunStep(kind, result, if (result == Outcome.ACTIVE) preview(kind, frame.optString("preview")) else "", key))
            old.copy(steps = list.takeLast(32))
        }
    }
}

internal fun readRunEvents(source: BufferedSource, receive: (JSONObject) -> Unit) {
    var remaining = AGENT_RESPONSE_LIMIT
    val data = StringBuilder()
    while (remaining > 1 && !source.exhausted()) {
        val line = source.readUtf8LineStrict(remaining - 1)
        remaining -= line.toByteArray().size + 2L
        if (line.startsWith("data:")) data.append(line.substringAfter(':')).append('\n')
        if (line.isEmpty() && data.isNotEmpty()) {
            val frame = runCatching { JSONObject(data.toString()) }.getOrNull()
            data.setLength(0)
            if (frame != null) receive(frame)
        }
    }
}
