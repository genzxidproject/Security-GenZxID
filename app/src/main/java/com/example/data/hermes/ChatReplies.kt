package com.example.data.hermes

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.data.agent.*
import com.example.data.model.LlmProvider
import com.example.data.model.ServerConfig
import com.example.data.preferences.AppPreferences
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshBackgroundPolicy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// All request inputs are snapshots. No Activity, composable state or navigation callbacks.
internal class ChatRequest(
    val session: String, val profile: String, private val config: ServerConfig,
    private val agent: AgentConnection?, private val client: HermesApiClient,
    private val preferences: AppPreferences, private val history: List<ChatMessage>,
    val prompt: ChatMessage, private val photos: List<String>?, private val tunnel: ChatTunnel?,
    private val workspace: ChatWorkspace?, private val reasons: Map<AgentError.Reason, String>,
    private val cancelled: String, private val photoHint: String,
    private val pdfs: List<PdfAttachment> = emptyList()
) {
    val label = agent?.target?.kind?.label ?: LlmProvider.fromId(config.hermesProvider).label

    val binding = photoBinding(profile, config, agent)
    val denyRequests = preferences.denyAgentRequests
    val supportsRuns = agent?.target?.kind == AgentKind.HERMES && photos.isNullOrEmpty()
    private fun matchesProvider(store: EncryptedStorage?): Boolean {
        if (store == null) return true
        val latest = store.loadConfig()
        return store.getActiveProfileId() == profile && store.loadAgent(profile, latest) == null &&
            photoBinding(profile, latest, null) == binding && session in store.getChatSessionIds()
    }
    fun checks(store: EncryptedStorage?): ProviderChecks? {
        if (config.hermesProvider == "chatgpt" || prompt.isServerOutput || agent != null || preferences.providerCopyOnly || !config.isSshConfigured || !photos.isNullOrEmpty() || pdfs.isNotEmpty()) return null
        return ProviderChecks(config, current = { matchesProvider(store) })
    }
    fun retryPhotos(): RetryPhotos? {
        if (photos.isNullOrEmpty() || pdfs.isNotEmpty()) return null
        return RetryPhotos(session, prompt.id, binding, photos)
    }
    fun followUp(answer: ChatMessage, item: FollowUp): ChatRequest = ChatRequest(
        session, profile, config, agent, client, preferences, history + prompt + answer,
        item.message.copy(timestamp = System.currentTimeMillis()), item.photos.ifEmpty { null }, tunnel,
        workspace, reasons, cancelled, photoHint, item.pdfs)

    fun persistFollowUp(store: EncryptedStorage, previous: ChatMessage): Boolean {
        if (store.getActiveProfileId() != profile) return false
        val current = store.loadConfig()
        val selected = store.loadAgent(profile, current)
        if (photoBinding(profile, current, selected) != binding) return false
        return store.appendFollowUp(session, previous, prompt, workspace?.path)
    }

    suspend fun generate(progress: RunProgress?, checks: ProviderChecks?, reconnect: ChatReconnect, store: EncryptedStorage? = null, preview: (String) -> Unit): AgentAnswer {
        require(prompt.agentId == agent?.id && prompt.hasPdf == pdfs.isNotEmpty())
        require(agent == null || pdfs.isEmpty())
        if (agent != null) return AgentClient.send(config, agent, session, history, prompt, photos.orEmpty(),
            preferences.chatFocused, preferences.responseInstructions(), tunnel, workspace, profile, progress, preferences.agentEffort, reconnect, preview)
        var usage = UsageCount()
        var reportedModel = config.hermesModel
        val text = client.sendMessage(userMessage = if (prompt.isServerOutput) analysisPrompt(prompt, config) else prompt.content,
            history = history, config = config, beforeAttempt = { attempt ->
                if (prompt.isServerOutput || attempt > 0) check(matchesProvider(store)) { "Tujuan berubah. Pengiriman dihentikan." }
            },
            currentConnection = { matchesProvider(store) },
            focused = preferences.chatFocused, responseInstructions = preferences.responseInstructions(),
            reasoningEffort = preferences.chatEffort.ifBlank { null }, replyToId = prompt.replyToId,
            photos = photos.orEmpty(), pdfs = pdfs, checks = checks, waitToRetry = reconnect::waitForRoute, onConnected = reconnect::connected, onUsage = { data, model ->
                usage += if (config.hermesProvider == "openrouter") tokenUsage(data, data?.opt("cost")) else tokenUsage(data)
                reportedModel = model?.takeIf { it.isNotBlank() } ?: config.hermesModel
            }).getOrThrow()
        return AgentAnswer(text, usage = usage, model = reportedModel)
    }

    fun failure(error: Exception): ChatMessage {
        val message = when {
            error is CancellationException -> cancelled
            error is AgentError -> reasons[error.reason]
            agent != null -> reasons[AgentError.Reason.FAILED]
            else -> error.localizedMessage
        } ?: "Hermes unavailable"
        return ChatMessage(role = "assistant", agentId = prompt.agentId, isError = true,
            content = when {
                pdfs.isNotEmpty() && error !is CancellationException -> "$message\n$photoHint"
                photos.isNullOrEmpty() || agent != null -> message
                else -> "$message\n$photoHint"
            })
    }
}

// A fingerprint, never credentials, binds each queued turn and photo retry to its destination.
internal fun photoBinding(profile: String, config: ServerConfig, agent: AgentConnection?): String {
    val fields = listOf(agentIdentity(profile, config)) + if (agent == null)
        listOf("provider", config.hermesProvider, config.hermesBaseUrl, config.hermesModel, config.hermesApiKey)
    else listOf("agent", agent.id, agent.target.kind.name, agent.target.port.toString(), agent.secret,
        agent.selectedModel, agent.selection?.provider.orEmpty())
    val bytes = fields.joinToString("") { "${it.length}:$it" }.toByteArray()
    return java.math.BigInteger(1, java.security.MessageDigest.getInstance("SHA-256").digest(bytes)).toString(16)
}

internal class RetryPhotos(private val session: String, private val prompt: String,
    private val identity: String, private val images: List<String>) {
    fun forTurn(chat: String, message: String?, binding: String) = images.takeIf {
        session == chat && prompt == message && binding == identity
    }
}

internal class PendingReply(val session: String, val promptId: String, val agentId: String?, val profile: String, val binding: String,
    val queue: FollowUps = FollowUps(session, profile, agentId), val chain: List<ChatMessage> = emptyList()) {
    // One stable list key and timestamp from the first typing frame to the archived answer.
    val bubble = ChatMessage(role = "assistant", content = "", agentId = agentId)
    val preview = MutableStateFlow("")
    val reconnect = ChatReconnect()
    var checks: ProviderChecks? = null
    var progress: RunProgress? = null
    var background = false
    lateinit var job: Job
    fun cancel() { queue.pause(); job.cancel() }
}

internal class FinishedReply(val session: String, val promptId: String, val message: ChatMessage, val binding: String,
    val chain: List<ChatMessage> = emptyList(), val paused: FollowUps? = null, val streamedChars: Int = 0)

// One turn at a time, just like the composer. Reattaching is read-only and cannot replay a POST.
internal class ChatReplies(private val scope: CoroutineScope) {
    private val active = MutableStateFlow<PendingReply?>(null)
    val running = active.asStateFlow()
    private val completed = MutableStateFlow<FinishedReply?>(null)
    val result = completed.asStateFlow()
    private val retry = MutableStateFlow<RetryPhotos?>(null)
    val retryPhotos = retry.asStateFlow()
    private var expiry: Job? = null

    fun clearPhotos() {
        expiry?.cancel()
        retry.value = null
    }

    fun newTunnel() = ChatTunnel(scope)

    fun consume(value: FinishedReply) { completed.compareAndSet(value, null) }

    private val readers = mutableMapOf<Any, String>()
    fun viewing(context: Context, viewer: Any, session: String?) {
        if (session == null) readers.remove(viewer) else {
            readers[viewer] = session
            if (this === shared) ChatReplyService.opened(context, session)
        }
    }

    // ON_PAUSE can precede both the next Compose frame and Activity.onStop.
    fun observeReader(context: Context, lifecycle: Lifecycle, session: String): () -> Unit {
        val viewer = Any()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewing(context, viewer, session)
                Lifecycle.Event.ON_PAUSE -> viewing(context, viewer, null)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        return {
            lifecycle.removeObserver(observer)
            viewing(context, viewer, null)
        }
    }

    fun background(context: Context) {
        val turn = active.value ?: return
        turn.background = true
        val checkingSsh = turn.checks?.hide() == true
        if ((turn.agentId != null || checkingSsh) && !SshBackgroundPolicy.keepConnected(context)) turn.cancel()
    }

    fun foreground() { active.value?.background = false }

    // Called on the main thread on Send only. The service protects the running transfer,
    // but has no request data and can never start a generation itself.
    fun start(context: Context, storage: EncryptedStorage?, request: ChatRequest) {
        if (active.value != null) return
        val app = context.applicationContext
        val turn = PendingReply(request.session, request.prompt.id, request.prompt.agentId, request.profile, request.binding)
        if (this === shared) ChatReplyService.begin(app)
        launchTurn(app, storage, request, turn)
        if (this === shared && active.value === turn && (turn.agentId == null || SshBackgroundPolicy.keepConnected(app))) {
            ChatReplyService.protect(app)
        }
    }

    private fun launchTurn(app: Context, storage: EncryptedStorage?, request: ChatRequest, turn: PendingReply) {
        if (storage != null && request.supportsRuns) turn.progress = RunProgress(denyRequests = request.denyRequests, reconnect = turn.reconnect) { key ->
            runCatching { storage.checkpointRun(turn.session, request.prompt, key) }
        }
        completed.value = null
        clearPhotos()
        turn.checks = request.checks(storage)
        active.value = turn
        turn.job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var response: AgentAnswer? = null
            val answer = try {
                if (turn.chain.isNotEmpty() && storage != null) {
                    val ok = withContext(Dispatchers.IO) { request.persistFollowUp(storage, turn.chain[turn.chain.lastIndex - 1]) }
                    if (!ok) throw AgentError(AgentError.Reason.CHANGED)
                }
                ensureActive()
                val stopMonitoring = turn.reconnect.monitor(app)
                val received = try {
                    request.generate(turn.progress, turn.checks, turn.reconnect, storage) { turn.preview.value = it }
                } finally {
                    stopMonitoring()
                    turn.reconnect.connected()
                }
                ensureActive()
                response = received
                turn.bubble.copy(content = received.text, remoteId = received.remoteId,
                    activityCodes = (turn.progress?.state?.value?.steps ?: turn.checks?.steps?.value).orEmpty().map { it.archive() })
            } catch (e: Exception) {
                val remote = turn.progress?.id ?: request.prompt.remoteId
                val failure = request.failure(e).copy(remoteId = remote, activityCodes = turn.checks?.steps?.value.orEmpty().map { it.archive() }, actionType = if (e is AgentError && e.reason == AgentError.Reason.STOPPED) "stopped" else null)
                val snapshot = if (e is java.io.IOException && isActive) turn.checks?.localSummary().orEmpty() else ""
                if (snapshot.isEmpty()) failure else failure.copy(isServerOutput = true, actionType = "check_snapshot",
                    content = "**Hasil dari server**\n\n$snapshot\n\n${failure.content}")
            }
            val cancelled = !isActive
            var outcome: Boolean? = null
            var needsInput = false
            withContext(NonCancellable) {
                try {
                    val saved = withContext(Dispatchers.IO) {
                        val written = runCatching { storage?.finishReply(turn.session, request.prompt, answer) }.getOrNull()
                        response?.let { reply ->
                            runCatching { ChatUsage.record(app, request.label, reply.usage, model = reply.model, session = turn.session) }
                        }
                        written == true
                    }
                    // Swap the active turn without an idle gap so one foreground notification covers the batch.
                    needsInput = !answer.isError && withContext(Dispatchers.Default) { questions(answer.content) != null }
                    val canContinue = !answer.isError && !cancelled && (saved || storage == null) && !needsInput
                    val item = if (canContinue) turn.queue.take() else null
                    if (item != null) {
                        val next = request.followUp(answer, item)
                        val chain = turn.chain.ifEmpty { listOf(request.prompt) } + answer + next.prompt
                        val following = PendingReply(turn.session, next.prompt.id, turn.agentId, turn.profile, turn.binding, turn.queue, chain)
                        following.background = turn.background
                        launchTurn(app, storage, next, following)
                        return@withContext
                    }
                    turn.queue.pause()
                    if (!cancelled && answer.actionType != "stopped") {
                        outcome = !answer.isError && (saved || storage == null)
                    }
                    if (answer.isError) request.retryPhotos()?.let { images ->
                        retry.value = images
                        expiry = scope.launch { delay(600_000); retry.compareAndSet(images, null) }
                    }
                    // Bridge an in-progress vault read or a transient write failure.
                    val streamed = turn.preview.value
                    // Never replay an already displayed prefix. Server corrections replace, not append.
                    val shown = if (answer.content.startsWith(streamed)) streamed.length else answer.content.length
                    val value = FinishedReply(turn.session, turn.promptId, answer, turn.binding, turn.chain,
                        turn.queue.takeIf { it.pending.value.isNotEmpty() }, shown)
                    completed.value = value
                    if (storage != null) scope.launch { delay(if (value.paused == null) 60_000L else 600_000L); consume(value) }
                } finally {
                    // Only the last turn owns the slot. Finish synchronously even if the
                    // service was delayed or Android declined foreground promotion.
                    if (active.compareAndSet(turn, null) && this@ChatReplies === shared) {
                        val reading = !turn.background && turn.session in readers.values
                        ChatReplyService.finished(app, turn.session, outcome.takeUnless { reading }, needsInput && outcome == true)
                    }
                }
            }
        }
    }

    companion object {
        val shared by lazy { ChatReplies(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) }
    }
}
