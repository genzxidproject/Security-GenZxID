package com.example.data.agent

import com.example.data.agent.AgentError.Reason
import com.example.data.hermes.tokenUsage
import com.example.data.model.ServerConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

private data class Features(val events: Boolean, val approval: Boolean, val stop: Boolean)
private fun parse(raw: String) = try { JSONObject(raw) } catch (_: org.json.JSONException) { throw AgentError(Reason.INCOMPATIBLE) }

private suspend fun AgentHttp.features(): Features? {
    val flags = try { parse(request("/v1/capabilities")).optJSONObject("features") }
    catch (error: AgentError) {
        // Old servers may have chat completions but no capabilities route. No prompt has been sent yet.
        if (error.reason != Reason.INCOMPATIBLE) throw error
        null
    } ?: return null
    if (!flags.optBoolean("run_submission") || !flags.optBoolean("run_status")) return null
    return Features(flags.optBoolean("run_events_sse"), flags.optBoolean("run_approval") || flags.optBoolean("run_approval_response"), flags.optBoolean("run_stop"))
}

private fun validRunId(id: String) = id.startsWith("run_") && runSegment.matches(id)

internal suspend fun AgentHttp.runOrLegacy(config: ServerConfig, agent: AgentConnection, progress: RunProgress,
    resume: String?, prompt: String, policy: String, history: JSONArray, effort: String, preview: (String) -> Unit): AgentAnswer? {
    if (resume != null && !validRunId(resume)) throw AgentError(Reason.INCOMPATIBLE)
    progress.id = resume
    val features = features() ?: if (resume != null) throw AgentError(Reason.INCOMPATIBLE) else return null
    val id = resume ?: run {
        progress.state.update { it.copy(phase = RunPhase.SUBMITTING) }
        val payload = JSONObject().put("input", prompt).put("instructions", policy).put("model", agent.selectedModel)
            .put("conversation_history", history)
        payload.hermesOptions(agent, effort)
        // Only this call creates work. Losing its acknowledgement is ambiguous and never causes a second POST.
        val accepted = parse(request("/v1/runs", payload))
        val key = (accepted.opt("run_id") as? String)?.takeIf(::validRunId) ?: throw AgentError(Reason.INCOMPATIBLE)
        progress.id = key
        progress.checkpoint(key)
        key
    }
    val path = "/v1/runs/$id"
    return withTimeoutOrNull(12 * 60_000L) {
        try {
            monitorRun(id, path, features, progress, resume == null && features.events, preview, autoDeny = resume == null && progress.denyRequests)
        } catch (error: AgentError) {
            if (!error.transient()) throw error
            // The original tunnel may be dead. Only GET status on fresh authenticated connections.
            for (attempt in 1..6) {
                progress.state.update { it.copy(phase = RunPhase.RECONNECTING, canStop = false, approval = null, question = null) }
                val wait = (1000L shl (attempt - 1)).coerceAtMost(15_000)
                if (progress.reconnect == null) delay(wait)
                else if (!progress.reconnect.waitForRoute(attempt, 6, wait)) throw error
                try {
                    return@withTimeoutOrNull viaAgentSsh(config) { ssh ->
                        AgentHttp(ssh, agent.target, agent.secret).monitorRun(id, path, features, progress, false, preview)
                    }
                } catch (next: AgentError) {
                    if (!next.transient() || attempt == 6) throw next
                }
            }
            throw error
        }
    } ?: throw AgentError(Reason.TIMEOUT)
}

private fun AgentError.transient() = reason == Reason.UNAVAILABLE || reason == Reason.TIMEOUT || reason == Reason.RETRY_SSH

private suspend fun AgentHttp.monitorRun(id: String, path: String, features: Features, progress: RunProgress,
    events: Boolean, preview: (String) -> Unit, autoDeny: Boolean = false): AgentAnswer = coroutineScope {
    val state = progress.state
    state.update { it.copy(phase = RunPhase.WORKING, canStop = features.stop) }
    // Events are optional. Never derive consent, status or the final answer from a text preview.
    val stream = if (events) launch {
        try { runEvents("$path/events") { frame -> progress.event(frame, preview) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* polling remains authoritative */ }
    } else null
    try {
        if (stream != null) delay(450)
        var lastQuestion: RunQuestion? = null
        var stopping = false
        while (true) {
            ensureActive()
            val status = parse(runStatus(path))
            progress.reconnect?.connected()
            if (status.opt("run_id") != id) throw AgentError(Reason.INCOMPATIBLE)
            when (status.optString("status")) {
                "completed" -> {
                    if (status.optBoolean("partial") || status.optBoolean("interrupted") || status.opt("completed") == false) throw AgentError(Reason.FAILED)
                    val answer = (status.opt("output") as? String)?.takeIf { it.isNotBlank() } ?: throw AgentError(Reason.FAILED)
                    val model = status.optJSONObject("runtime")?.opt("model") as? String ?: status.opt("model") as? String ?: ""
                    return@coroutineScope AgentAnswer(answer, id, tokenUsage(status.optJSONObject("usage")), model)
                }
                "cancelled", "canceled" -> throw AgentError(Reason.STOPPED)
                "failed", "interrupted", "unknown" -> throw AgentError(Reason.FAILED)
                "started", "running", "queued", "waiting_for_approval", "waiting_for_input", "stopping" -> Unit
                else -> throw AgentError(Reason.INCOMPATIBLE)
            }
            val pending = if (features.approval) pendingApproval(status) else null
            val approval = pending?.takeUnless { (it.id to it.generation) in progress.decisions || stopping }
            // Auto-denial only applies to this newly submitted run. Recovery never posts a decision.
            if (autoDeny && approval != null && approval.generation != null) {
                progress.decisions.add(approval.id to approval.generation)
                state.update { it.copy(phase = RunPhase.DECIDING, approval = null, question = null, canStop = false) }
                request("$path/approval", JSONObject().put("request_id", approval.id)
                    .put("execution_generation", approval.generation).put("choice", "deny"))
                delay(500L)
                continue
            }
            val question = if (pending == null && !stopping) pendingQuestion(status)?.takeUnless { it.same(lastQuestion) } else null
            state.update { old ->
                val same = old.approval?.takeIf { it.same(approval) }
                old.copy(phase = if (stopping) RunPhase.STOPPING else RunPhase.WORKING,
                    approval = same ?: approval, canStop = features.stop && !stopping,
                    question = old.question?.takeIf { it.same(question) } ?: question,
                    needsReview = approval == null && question == null && (status.optString("status").startsWith("waiting_") ||
                        (status.optJSONArray("pending_controls")?.length() ?: 0) > 0))
            }
            val action = withTimeoutOrNull(1_800L) { progress.actions.receive() } ?: continue
            val decision = action.approval
            if (action.question != null) {
                if (action.question.same(question)) {
                    lastQuestion = action.question
                    request("$path/clarify", JSONObject().put("request_id", action.question.id)
                        .put("execution_generation", action.question.generation).put("answer", action.answer))
                }
            } else if (decision == null && features.stop && !stopping) {
                request("$path/stop", JSONObject())
                stopping = true
            } else if (decision != null && decision.same(approval) && (!action.allow || decision.once)) {
                progress.decisions.add(decision.id to decision.generation)
                val body = JSONObject().put("request_id", decision.id).put("choice", if (action.allow) "once" else "deny")
                decision.generation?.let { body.put("execution_generation", it) }
                request("$path/approval", body)
            }
        }
        @Suppress("UNREACHABLE_CODE") throw AgentError(Reason.FAILED)
    } finally { stream?.cancelAndJoin() }
}
