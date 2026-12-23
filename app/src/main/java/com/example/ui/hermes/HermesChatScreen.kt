package com.example.ui.hermes

import com.example.ui.components.MiniArt
import com.example.R
import com.example.data.agent.*
import com.example.data.hermes.ChatReplies
import com.example.data.hermes.effortLevels
import android.content.Intent
import androidx.compose.material.icons.filled.Share
import com.example.data.hermes.ChatRequest
import com.example.data.hermes.FollowUp
import com.example.data.hermes.FollowUps
import com.example.data.ssh.SshBackgroundPolicy
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import com.example.data.model.LlmProvider
import com.example.data.model.isCustomProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.example.data.preferences.AppPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.hermes.PdfAttachment
import com.example.data.hermes.supportsPdf
import com.example.data.hermes.ChatHistoryItem
import com.example.data.hermes.ChatMessage
import com.example.data.hermes.HermesApiClient
import com.example.data.hermes.HermesChatSession
import com.example.data.hermes.questions
import com.example.data.hermes.ChatQuestion
import com.example.data.model.ServerConfig
import com.example.data.security.EncryptedStorage
import com.example.ui.theme.BurntOrange
import com.example.ui.theme.BurntOrangeBadgeBg
import com.example.ui.theme.NavyDarkBorder
import com.example.ui.theme.NavyDarkSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.ui.i18n.tr
import java.util.UUID

// Keep one unsent conversation in memory while the user reads older chats.
private data class UnsentChat(val id: String, val createdAt: Long, val text: String, val uploads: List<ChatUpload>, val agentId: String?)

private class ModeDraft(val binding: String, val current: UnsentChat, val blank: UnsentChat?)

@Composable
fun HermesChatScreen(
    hermesClient: HermesApiClient,
    serverConfig: ServerConfig,
    sshTerminalManager: com.example.data.ssh.SshTerminalManager? = null,
    encryptedStorage: EncryptedStorage? = null,
    onConfigUpdated: ((ServerConfig) -> Unit)? = null,
    onExecuteInTerminal: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    messages: SnapshotStateList<ChatMessage> = remember { mutableStateListOf() },
    preferences: AppPreferences = AppPreferences(),
    onOpenSettings: () -> Unit = {},
    onOpenConnectionSettings: () -> Unit = onOpenSettings,
    onConfigureProvider: (LlmProvider) -> Unit = { onOpenConnectionSettings() },
    onPreferencesUpdated: (AppPreferences) -> Unit = {},
    attachment: Pair<String, String>? = null,
    onRemoveAttachment: () -> Unit = {},
    isTabActive: Boolean = true,
    profileId: String = encryptedStorage?.getActiveProfileId().orEmpty(),
    profileRevision: Int = 0,
    onOpenServerProfiles: () -> Unit = onOpenSettings,
    folderRequest: String? = null, onFolderHandled: () -> Unit = {}, onUsage: () -> Unit = onOpenSettings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val identity = remember(profileId, serverConfig) { agentIdentity(profileId, serverConfig) }
    var agent by remember(identity, profileRevision) { mutableStateOf(encryptedStorage?.loadAgent(profileId, serverConfig)) }
    var agentSheet by remember(identity) { mutableStateOf(false) }
    var resumeAgentSetup by remember { mutableStateOf(false) }
    LaunchedEffect(isTabActive) {
        if (isTabActive && resumeAgentSetup) {
            resumeAgentSetup = false
            agentSheet = true
        }
    }
    val connection = agent
    val agentLabel = connection?.target?.kind?.label
    val hasSavedHermes = remember(profileId, profileRevision, agentSheet, connection?.id) {
        encryptedStorage?.hasAgentRecord(profileId, AgentKind.HERMES) == true
    }
    val hasSavedClaw = remember(profileId, profileRevision, agentSheet, connection?.id) {
        encryptedStorage?.hasAgentRecord(profileId, AgentKind.CLAW) == true
    }
    val reasons = if (connection == null) emptyMap() else AgentError.Reason.entries.associateWith { agentError(it) }
    val listState = rememberLazyListState()

    var inputText by androidx.compose.runtime.key(identity, connection?.id) {
        androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    }
    var followReply by remember { mutableStateOf(true) }
    val replies = remember(encryptedStorage) { if (encryptedStorage == null) ChatReplies(scope) else ChatReplies.shared }
    val pendingReply by replies.running.collectAsState()
    val finished by replies.result.collectAsState()
    var isRunningServerCommand by remember { mutableStateOf(false) }
    val lane = identity to connection?.id
    var sessionLoaded by remember(lane) { mutableStateOf(false) }
    var requestedChat by remember(lane) { mutableStateOf<String?>(null) }
    var requestedAgent by remember(lane) { mutableStateOf<AgentKind?>(null) }
    val drafts = remember(identity) { mutableMapOf<AgentKind?, ModeDraft>() }
    var modelPicker by remember { mutableStateOf(false) }
    var modelQuery by remember { mutableStateOf("") }
    val hermesAgent = connection?.takeIf { it.target.kind == AgentKind.HERMES }
    val routerCatalog by hermesClient.routerEfforts.collectAsState()
    val providerLevels = remember(serverConfig, routerCatalog) { serverConfig.effortLevels(routerCatalog) }
    val currentEffort = if (hermesAgent != null) preferences.agentEffort else preferences.chatEffort.takeIf { it in providerLevels }.orEmpty()
    val supportsEffort = hermesAgent != null || (connection == null && providerLevels.isNotEmpty())
    var agentPicker by remember(identity, connection?.id) { mutableStateOf(false) }
    var catalog by remember(identity, connection?.id) { mutableStateOf<AgentCatalog?>(null) }
    var confirmFiles by remember(identity, connection?.id) { mutableStateOf(false) }
    fun chooseModel() {
        modelQuery = ""
        when {
            hermesAgent != null -> agentPicker = true
            connection != null -> agentSheet = true
            else -> modelPicker = true
        }
    }
    var browseFolder by remember(identity, hermesAgent?.id) { mutableStateOf(false) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val tunnel = remember(replies, identity, connection?.id, profileRevision) { replies.newTunnel() }
    DisposableEffect(owner, tunnel, isTabActive) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) tunnel.clear()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            tunnel.clear()
        }
    }
    DisposableEffect(owner, identity, connection) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !SshBackgroundPolicy.keepConnected(context)) {
                agentSheet = false
                agentPicker = false
                confirmFiles = false
                browseFolder = false
                onFolderHandled()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
        }
    }
    var confirmClear by remember { mutableStateOf(false) }
    var commandMenu by remember { mutableStateOf(false) }
    var skillsOnly by remember { mutableStateOf(false) }
    LaunchedEffect(commandMenu) { if (!commandMenu) skillsOnly = false }
    var suggestCommands by remember { mutableStateOf(false) }

    var currentSessionId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var sessionFolder by remember { mutableStateOf<ChatWorkspace?>(null) }
    var draftFolder by remember(identity, hermesAgent?.id) {
        mutableStateOf(hermesAgent?.let { encryptedStorage?.draftWorkspace(it.id) })
    }
    var currentSessionTitle by remember(lane) { mutableStateOf("Obrolan Baru") }
    var showHistorySheet by remember(lane) { mutableStateOf(false) }
    var savedSessions by remember(lane) { mutableStateOf<List<ChatHistoryItem>?>(null) }
    var historyRevision by remember { mutableStateOf(0) }
    var createdAt by remember { mutableStateOf(System.currentTimeMillis()) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    var unsent by remember(lane) { mutableStateOf<UnsentChat?>(null) }
    var picked by remember(lane) { mutableStateOf(emptyList<ChatUpload>()) }
    var picking by remember { mutableStateOf(false) }
    val external = remember(attachment) { attachment?.let { ChatUpload.Document(it.first, it.second) } }
    val uploads = remember(external, picked) { listOfNotNull(external) + picked }
    val upload = uploads.firstOrNull()
    val tooMany = tr("Maksimal 4 lampiran: teks 1 MB, foto/PDF terenkode 8 MB, file SFTP 50 MB.", "Up to 4 attachments: 1 MB text, 8 MB encoded photos/PDFs, 50 MB SFTP files.")
    val pickServerFile = rememberServerFilePicker(connection?.id, { item ->
        if ((uploads + item).fitsDraft()) picked = picked + item else Toast.makeText(context, tooMany, Toast.LENGTH_LONG).show()
    }, { picking = it })
    val binding = remember(profileId, serverConfig, connection) {
        com.example.data.hermes.photoBinding(profileId, serverConfig, connection)
    }
    var pendingCommand by remember(currentSessionId, binding, preferences.providerCopyOnly, preferences.denyAgentRequests) {
        mutableStateOf<Pair<String, Boolean>?>(null)
    }
    var analyzeResult by remember(currentSessionId, binding) { mutableStateOf<ChatMessage?>(null) }
    val latestBinding by androidx.compose.runtime.rememberUpdatedState(binding)
    val recipient = remember(binding) { if (connection == null && serverConfig.isHermesConfigured) providerRecipient(serverConfig) else null }
    // Auto Read is deliberately ephemeral: no permission survives a new chat, identity or model.
    var autoRead by remember(currentSessionId, binding) { mutableStateOf(false) }
    val allowPdf = connection == null && supportsPdf(serverConfig.hermesProvider)
    val unsupportedPdf = tr("Pilih model yang menerima PDF atau lepas PDF dulu.", "Choose a model that accepts PDFs or remove the PDF first.")
    val pdfs = remember(uploads) { uploads.filterIsInstance<ChatUpload.Pdf>().map { it.file } }
    val pick = rememberUploadPicker(currentSessionId, binding, uploads, tooMany, { item ->
        if ((uploads + item).fitsDraft()) picked = picked + item else Toast.makeText(context, tooMany, Toast.LENGTH_LONG).show()
    }, { picking = it }, allowPdf = allowPdf)
    var replying by remember(currentSessionId, identity, connection?.id) { mutableStateOf<ChatMessage?>(null) }
    val photoRetry by replies.retryPhotos.collectAsState()
    val failedPhoto = photoRetry?.forTurn(currentSessionId, messages.getOrNull(messages.size - 2)?.id, binding)
    var held by remember(currentSessionId, binding) { mutableStateOf<FollowUps?>(null) }
    val questionDrafts = remember(identity, currentSessionId) { mutableMapOf<String, QuestionDraft>() }
    val firstSubmitted = messages.firstOrNull { it.isSubmittedPrompt }
    val wrongTarget = firstSubmitted != null && firstSubmitted.agentId != connection?.id
    var typingId by remember(currentSessionId) { mutableStateOf<String?>(null) }
    val visibleChars = remember { mutableIntStateOf(0) }
    val workspace = (if (firstSubmitted == null) draftFolder else sessionFolder)?.takeIf { it.matches(identity, hermesAgent) }
    val currentTurn = pendingReply?.takeIf { it.session == currentSessionId && it.promptId == messages.lastOrNull()?.id }
    val activeQueue = currentTurn?.takeIf { it.profile == profileId && it.agentId == connection?.id && it.binding == binding && !wrongTarget }?.queue
    val queue = held ?: activeQueue
    val queued = queue?.pending?.collectAsState()?.value.orEmpty()
    val queueAvailable = activeQueue != null && held == null && !activeQueue.paused && queued.size < 5
    var resumed by remember(owner) { mutableStateOf(false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ -> resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val chatVisible = isTabActive && sessionLoaded && !showHistorySheet && !modelPicker && !agentPicker && !agentSheet && !wrongTarget
    val reading = chatVisible && resumed
    if (chatVisible) DisposableEffect(replies, currentSessionId, owner) {
        onDispose(replies.observeReader(context, owner.lifecycle, currentSessionId))
    }
    val visibleTurn = currentTurn?.takeIf { it.profile == profileId && !wrongTarget && it.agentId == connection?.id }
    val checks = visibleTurn?.takeIf { it.binding == binding }?.checks
    val checkReview = checks?.review?.collectAsState()?.value
    val checkSteps = checks?.steps?.collectAsState()?.value
    val lease = remember(checks, reading, preferences.providerCopyOnly, autoRead) { Any() }
    if (checks != null && reading && !preferences.providerCopyOnly) {
        DisposableEffect(checks, lease, owner) {
            val observer = LifecycleEventObserver { _, _ ->
                if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) checks.attach(lease, autoRead)
                else checks.detach(lease)
            }
            owner.lifecycle.addObserver(observer)
            onDispose { checks.detach(lease); owner.lifecycle.removeObserver(observer) }
        }
    }
    LaunchedEffect(checks, preferences.providerCopyOnly) {
        if (preferences.providerCopyOnly) {
            autoRead = false
            if (checks != null && replies.running.value === currentTurn) currentTurn?.cancel()
        }
    }
    val preview = visibleTurn?.takeIf { reading }?.preview?.collectAsState()?.value.orEmpty()
    // Keep the same row through the frame between service completion and history insertion.
    val handoff = finished?.takeIf { it.session == currentSessionId && it.promptId == messages.lastOrNull()?.id &&
        it.message.agentId == connection?.id && !wrongTarget && it.binding == binding && !it.message.isError }
    val pendingBubble = visibleTurn?.bubble ?: handoff?.message
    val liveText = if (handoff != null) handoff.message.content.take(handoff.streamedChars) else preview
    val reconnect = currentTurn?.takeIf { reading && it.profile == profileId && it.binding == binding }?.reconnect
    val retryNotice = reconnect?.notice?.collectAsState()?.value
    val offline = reconnect?.network?.state?.collectAsState()?.value?.online == false
    val tracker = currentTurn?.takeIf { it.profile == profileId && it.agentId == hermesAgent?.id && !wrongTarget }?.progress
    val activity = tracker?.takeIf { isTabActive && resumed }?.state?.collectAsState()?.value
    var review by remember(tracker) { mutableStateOf<RunApproval?>(null) }
    var confirmStop by remember(tracker) { mutableStateOf(false) }
    var compact by remember(currentSessionId, identity, hermesAgent?.id) { mutableStateOf<CompactDraft?>(null) }
    val noContext = tr("Belum cukup pesan untuk diringkas. Selesaikan percakapan dulu.", "Not enough context yet. Finish a few exchanges first.")
    val noRequest = tr("Tidak ada permintaan aktif yang cocok.", "No matching active request.")
    val controls = buildSet {
        if (activity?.canStop == true) add("/stop")
        if (activity?.approval != null) { add("/deny"); if (activity.approval.once && tracker?.denyRequests != true) add("/approve") }
    }
    val controlAllowed = replying == null && uploads.isEmpty() && inputText.trim().lowercase() in controls
    val busy = requestedChat != null || requestedAgent != null || pendingReply != null || (finished?.session == currentSessionId && finished?.message?.agentId == connection?.id) || isRunningServerCommand || !sessionLoaded || picking || confirmFiles
    fun jumpTo(id: String) {
        val index = messages.indexOfFirst { it.id == id }
        if (index >= 0) {
            followReply = false
            scope.launch { listState.animateScrollToItem(index) }
        }
    }
    fun removeUpload(item: ChatUpload) {
        if (item === external) onRemoveAttachment() else picked = picked - item
    }
    val dragging by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragging) {
        if (dragging) followReply = false
    }
    LaunchedEffect(typingId, isTabActive, resumed) {
        val id = typingId ?: return@LaunchedEffect
        val reply = messages.lastOrNull()?.takeIf { it.id == id }
        if (!isTabActive || !resumed || reply == null) { typingId = null; return@LaunchedEffect }
        // The complete reply is already saved. Only animate this newly received answer.
        val size = reply.content.length
        val from = visibleChars.intValue.coerceIn(0, size)
        val remaining = size - from
        val duration = (remaining.coerceAtMost(220) * 13L).coerceIn(150L, 2400L)
        val start = withFrameNanos { it }
        var shown = from
        while (shown < size) {
            delay(30)
            val elapsed = (withFrameNanos { it } - start) / 1_000_000
            shown = from + (elapsed.coerceAtMost(duration) * remaining / duration).toInt().coerceAtLeast(1)
            if (shown < size && reply.content[shown - 1].isHighSurrogate()) shown++
            visibleChars.intValue = shown
            // Include the end spacer in the same layout pass as the growing text.
            if (followReply && !listState.isScrollInProgress) listState.requestScrollToItem(messages.size)
        }
        typingId = null
    }
    LaunchedEffect(lane, showHistorySheet, historyRevision, isTabActive) {
        savedSessions = if (showHistorySheet && isTabActive) withContext(Dispatchers.IO) {
            encryptedStorage?.historyFor(connection?.id).orEmpty()
        } else null
    }
    LaunchedEffect(showHistorySheet, modelPicker, isTabActive, attachment) {
        if (showHistorySheet || modelPicker || !isTabActive || attachment != null) {
            commandMenu = false
            suggestCommands = false
            if (isTabActive) focus.clearFocus()
        }
    }

    val canStartNew = !busy && messages.any { it.isSubmittedPrompt }

    fun autoSaveCurrentSession(): Boolean {
        val firstPrompt = messages.firstOrNull { it.isSubmittedPrompt } ?: return false
        val firstUserMsg = firstPrompt.content.trim().takeIf { it.isNotEmpty() }
        val derivedTitle = when {
            firstUserMsg != null -> {
                val clean = firstUserMsg.substringBefore('\n')
                if (clean.length > 28) clean.take(28) + "..." else clean
            }
            currentSessionTitle.isNotBlank() && currentSessionTitle != "Obrolan Baru" -> currentSessionTitle
            else -> "Obrolan Baru"
        }
        currentSessionTitle = derivedTitle
        val session = HermesChatSession(
            id = currentSessionId,
            title = derivedTitle,
            createdAt = createdAt,
            updatedAt = System.currentTimeMillis(),
            messages = messages.toList(), workspace = sessionFolder
        )
        return encryptedStorage?.saveChatSession(session) ?: true
    }

    // A vault read can finish after a queued turn has already advanced. The coordinator
    // owns earlier prompts in that chain too, so don't synthesize an interruption for them.
    fun restore(session: HermesChatSession): List<ChatMessage> {
        val turn = replies.running.value?.takeIf { it.session == session.id }
        val done = replies.result.value?.takeIf { it.session == session.id }
        val last = session.messages.lastOrNull()?.id
        val chain = turn?.chain ?: done?.chain.orEmpty()
        return session.conversation(if (chain.any { it.id == last }) last else turn?.promptId ?: done?.promptId)
    }

    fun selectSession(session: HermesChatSession) {
        showHistorySheet = false
        if (session.id == currentSessionId) return
        val openingDraft = session.messages.isEmpty()
        if (!openingDraft && messages.none { it.isSubmittedPrompt } && currentSessionTitle == "Obrolan Baru") {
            unsent = UnsentChat(currentSessionId, createdAt, inputText, uploads, connection?.id)
        }
        val draft = if (openingDraft) unsent?.takeIf { it.agentId == connection?.id } else null
        if (draft != null) unsent = null
        currentSessionId = draft?.id ?: session.id
        createdAt = draft?.createdAt ?: session.createdAt
        currentSessionTitle = session.title
        sessionFolder = session.workspace
        encryptedStorage?.setActiveChatSessionId(if (openingDraft) "" else session.id, connection?.id)
        inputText = draft?.text.orEmpty()
        commandMenu = false
        suggestCommands = false
        onRemoveAttachment()
        picked = draft?.uploads.orEmpty()
        messages.clear()
        messages.addAll(restore(session))
    }

    fun switchAgent(next: AgentConnection?) {
        agentSheet = false
        if (connection?.id != next?.id) {
            // One draft per destination, never serialized into history. A changed
            // endpoint, credential or model invalidates its old attachments.
            if (inputText.isNotEmpty() || uploads.isNotEmpty() || unsent != null) {
                drafts[connection?.target?.kind] = ModeDraft(binding,
                    UnsentChat(currentSessionId, createdAt, inputText, uploads, connection?.id), unsent)
            }
            encryptedStorage?.setActiveChatSessionId(if (firstSubmitted == null) "" else currentSessionId, connection?.id)
            replies.clearPhotos()
            tunnel.clear()
            focus.clearFocus()
            commandMenu = false
            suggestCommands = false
            pendingCommand = null
            onRemoveAttachment()
            messages.clear()
            sessionFolder = null
            currentSessionTitle = "Obrolan Baru"
            currentSessionId = UUID.randomUUID().toString()
            createdAt = System.currentTimeMillis()
            sessionLoaded = false
        }
        agent = next
    }

    fun useProvider() {
        if (busy || (encryptedStorage != null && encryptedStorage.getActiveProfileId() != profileId)) return
        if (!serverConfig.isHermesConfigured || serverConfig.hermesBaseUrl.contains("100.x.y.z")) {
            modelQuery = ""
            modelPicker = true
            return
        }
        encryptedStorage?.clearAgent(profileId)
        onFolderHandled()
        switchAgent(null)
    }

    LaunchedEffect(lane, requestedAgent, profileRevision, isTabActive) {
        val kind = requestedAgent ?: return@LaunchedEffect
        if (isTabActive && replies.running.value == null) {
            val saved = withContext(Dispatchers.IO) { encryptedStorage?.loadAgent(profileId, serverConfig, kind) }
            if (saved != null && encryptedStorage?.activateSavedAgent(profileId, saved) == true) switchAgent(saved)
            else agentSheet = true
        }
        requestedAgent = null
    }

    val missingChat = tr("Obrolan tidak bisa dibuka.", "Couldn't open chat.")
    LaunchedEffect(lane, requestedChat) {
        val id = requestedChat ?: return@LaunchedEffect
        val session = withContext(Dispatchers.IO) { encryptedStorage?.chatFor(id, connection?.id) }
        if (session != null) selectSession(session)
        else Toast.makeText(context, missingChat, Toast.LENGTH_SHORT).show()
        requestedChat = null
    }

    fun openHistory(item: ChatHistoryItem) {
        if (requestedChat != null) return
        showHistorySheet = false
        if (item.id != currentSessionId) requestedChat = item.id
    }

    fun startNewChatSession() {
        if (!canStartNew || messages.none { it.isSubmittedPrompt }) return
        selectSession(HermesChatSession())
    }

    LaunchedEffect(encryptedStorage, lane) {
        if (encryptedStorage != null) {
            val session = withContext(Dispatchers.IO) { encryptedStorage.currentChat(connection?.id) }
            val draft = drafts.remove(connection?.target?.kind)?.takeIf { it.binding == binding }
            unsent = draft?.blank
            draft?.current?.takeIf { it.id == session.id || session.messages.isEmpty() }?.let {
                inputText = it.text
                picked = it.uploads
            }
            currentSessionId = session.id
            currentSessionTitle = session.title
            createdAt = session.createdAt
            sessionFolder = session.workspace
            messages.clear()
            messages.addAll(restore(session))
        }
        sessionLoaded = true
    }

    LaunchedEffect(currentSessionId, sessionLoaded) {
        if (sessionLoaded && messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }
    LaunchedEffect(activity?.approval, activity?.question, activity?.steps?.size, checkReview) {
        if ((activity != null || checkReview != null) && followReply && isTabActive && messages.isNotEmpty()) listState.scrollToItem(messages.size)
    }
    LaunchedEffect(preview, followReply, isTabActive) {
        if (preview.isNotEmpty() && activity?.approval == null && activity?.question == null && followReply && isTabActive && listState.layoutInfo.totalItemsCount > 0) {
            listState.scrollToItem(listState.layoutInfo.totalItemsCount - 1)
        }
    }
    // Streaming and completion share a key: don't reposition an answer when its toolbar appears.
    // A newly inserted, already complete answer should open at its start, not skip to the end.
    LaunchedEffect(pendingBubble?.id ?: messages.lastOrNull()?.id, isRunningServerCommand) {
        if (messages.isNotEmpty() && followReply && !listState.isScrollInProgress) {
            val target = if (pendingBubble != null || isRunningServerCommand) messages.size + 1 else messages.lastIndex
            listState.requestScrollToItem(target)
        }
    }

    fun copyToClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Hermes Response", text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(context, "Disalin ke clipboard", Toast.LENGTH_SHORT).show()
    }

    fun applyModel(updated: ServerConfig) {
        if (busy || (encryptedStorage != null && encryptedStorage.getActiveProfileId() != profileId)) return
        if (connection != null) {
            encryptedStorage?.clearAgent(profileId)
            onFolderHandled()
            switchAgent(null)
        }
        encryptedStorage?.saveConfig(updated)
        onConfigUpdated?.invoke(updated)
        modelPicker = false
        Toast.makeText(context, "${updated.providerLabel()} · ${updated.hermesModel}", Toast.LENGTH_SHORT).show()
    }

    fun handleInteractiveAction(actionType: String?, actionValue: String) {
        when (actionType) {
            "select_profile" -> {
                val profiles = encryptedStorage?.loadProfiles() ?: emptyList()
                val target = profiles.find { it.name == actionValue }
                if (target != null) {
                    encryptedStorage?.setActiveProfileId(target.id)
                    onConfigUpdated?.invoke(target.config)
                    messages.add(ChatMessage(
                        role = "assistant",
                        content = "✅ Berhasil beralih ke profil: *${target.name}*\n• Host SSH: `${target.config.sshHost}`\n• Hermes URL: `${target.config.hermesBaseUrl}`\n• Model AI: *${target.config.hermesModel}*"
                    ))
                    autoSaveCurrentSession()
                }
            }
        }
    }

    val photoHint = tr("Pastikan model mendukung lampiran ini. Pilih ulang file jika perlu.",
        "Check that the model accepts these attachments. Reattach the file if needed.")
    val cancelledReply = tr("Menunggu jawaban dibatalkan. Provider mungkin masih memproses pesan.",
        "Stopped waiting. The provider may still process this message.")
    fun requestReply(userMsg: ChatMessage, photo: List<String>? = null, files: List<PdfAttachment> = emptyList()) {
        if (replies.running.value != null || userMsg.agentId != connection?.id) return
        if (encryptedStorage != null && encryptedStorage.getActiveProfileId() != profileId) return
        replies.start(context, encryptedStorage, ChatRequest(currentSessionId, profileId, serverConfig,
            connection, hermesClient, preferences, messages.dropLast(1), userMsg, photo?.toList(),
            tunnel.takeIf { hermesAgent != null }, workspace, reasons, cancelledReply, photoHint, files))
    }

    val commandFailure = tr("Hasil perintah belum diterima. Periksa server sebelum mencoba lagi.",
        "No result received. Check the server before running the command again.")
    fun handleRunOnServer(command: String, analyze: Boolean) {
        if (isRunningServerCommand || !reading || busy || replies.running.value != null) return
        val origin = currentSessionId
        val tail = messages.lastOrNull()?.id
        isRunningServerCommand = true
        scope.launch {
            try {
                val result = sshTerminalManager?.executeCommand(serverConfig, command)
                    ?: Result.failure(Exception("SSH Manager belum tersedia"))
                // The approval belongs to the original chat, not whatever is open on return.
                if (currentSessionId != origin || latestBinding != binding || messages.lastOrNull()?.id != tail ||
                    (encryptedStorage != null && encryptedStorage.getActiveProfileId() != profileId)) return@launch
                followReply = !listState.canScrollForward
                val output = result.getOrNull()
                val item = ChatMessage(role = "assistant", agentId = connection?.id, isServerOutput = true,
                    isError = output == null, content = if (output == null) commandFailure else
                        "**Hasil dari server**\n\nPerintah: `$command`\n\n```text\n$output\n```")
                messages.add(item)
                if (autoSaveCurrentSession() && analyze && recipient != null && output != null) requestReply(item)
            } finally { isRunningServerCommand = false }
        }
    }

    // Catch up after fast consecutive answers or after unlocking mid-queue. Only append
    // the suffix of a chain that already overlaps the current conversation.
    fun catchUp(chain: List<ChatMessage>) {
        if (chain.isEmpty()) return
        val index = chain.indexOfLast { it.id == messages.lastOrNull()?.id }
        if (index >= 0) messages.addAll(chain.drop(index + 1))
    }
    LaunchedEffect(pendingReply, sessionLoaded, currentSessionId) {
        val turn = pendingReply ?: return@LaunchedEffect
        if (sessionLoaded && turn.session == currentSessionId && turn.profile == profileId && turn.agentId == connection?.id) {
            catchUp(turn.chain)
        }
    }
    LaunchedEffect(finished, sessionLoaded, currentSessionId) {
        val value = finished ?: return@LaunchedEffect
        if (!sessionLoaded || value.session != currentSessionId || value.message.agentId != connection?.id) return@LaunchedEffect
        val answer = value.message
        if (answer.agentId == connection?.id) {
            catchUp(value.chain)
            value.paused?.takeIf { it.profile == profileId && it.agentId == connection?.id && value.binding == binding }?.let { held = it }
        }
        if (messages.lastOrNull()?.id == value.promptId) {
            messages.add(answer)
            if (reading && !answer.isError && answer.content.length - value.streamedChars > 3 && questions(answer.content) == null) {
                visibleChars.intValue = value.streamedChars
                typingId = answer.id
            }
        }
        replies.consume(value)
    }

    fun doSendMessage(prompt: String, photo: List<String>? = null, files: List<PdfAttachment> = emptyList()) {
        if (wrongTarget) { agentSheet = true; return }
        if (prompt.isBlank() || replies.running.value != null || isRunningServerCommand || !sessionLoaded) return
        val rawPrompt = prompt.trim()
        commandMenu = false
        suggestCommands = false
        followReply = true
        typingId = null
        val command = if (photo == null && files.isEmpty() && replying == null) rawPrompt.substringBefore(' ').lowercase() else ""
        when (command) {
            "/model", "/models" -> {
                modelQuery = rawPrompt.substringAfter(' ', "").trim()
                inputText = ""
                if (hermesAgent != null) agentPicker = true else if (connection == null) modelPicker = true else agentSheet = true
                return
            }
            "/new" -> { inputText = ""; startNewChatSession(); return }
            "/usage" -> { inputText = ""; onUsage(); return }
            "/provider" -> { inputText = ""; modelQuery = ""; modelPicker = true; return }
            "/stop", "/approve", "/deny" -> { inputText = ""; Toast.makeText(context, noRequest, Toast.LENGTH_SHORT).show(); return }
            "/compress", "/compres" -> {
                inputText = ""
                compact = hermesAgent?.let { compactChat(messages, it.id) }
                if (compact == null) Toast.makeText(context, noContext, Toast.LENGTH_SHORT).show()
                return
            }
            "/skills" -> { inputText = ""; commandMenu = true; skillsOnly = true; return }
            "/history", "/sesi", "/resume" -> { inputText = ""; showHistorySheet = true; return }
            "/clear", "/reset" -> { inputText = ""; confirmClear = true; return }
        }
        val userMsg = ChatMessage(role = "user", content = rawPrompt, replyToId = replying?.id, hasPhoto = photo != null, hasPdf = files.isNotEmpty(), agentId = connection?.id)
        replying = null
        if (firstSubmitted == null && userMsg.isSubmittedPrompt) {
            sessionFolder = workspace
            if (workspace != null) {
                draftFolder = null
                encryptedStorage?.setDraftWorkspace(workspace.agentId, null)
            }
        }
        messages.add(userMsg)
        autoSaveCurrentSession()
        inputText = ""

        // Process Telegram-like Slash Commands
        if (command.startsWith("/")) {
            val parts = rawPrompt.split("\\s+".toRegex())
            val cmd = parts.getOrNull(0)?.lowercase() ?: ""

            when (cmd) {
                "/status" -> {
                    if (connection != null) {
                        val reasoning = if (hermesAgent != null) " · ${effortLabel(currentEffort)}" else ""
                        messages.add(ChatMessage(role = "assistant", content = "$agentLabel · SSH · ${connection.selectedModel}$reasoning", actionType = "status", agentId = connection.id))
                        return
                    }
                    val activeProfileName = encryptedStorage?.loadProfiles()?.find { it.id == encryptedStorage.getActiveProfileId() }?.name ?: "Default"
                    val isConfigured = serverConfig.isHermesConfigured
                    messages.add(ChatMessage(
                        role = "assistant",
                        content = """
                            *Konfigurasi saat /status dijalankan*
                            • Provider: ${serverConfig.providerLabel()}
                            • Profil Aktif: *$activeProfileName*
                            • SSH Host: `${serverConfig.sshHost}:${serverConfig.sshPort}`
                            • Base URL: `${serverConfig.hermesBaseUrl}`
                            • Model AI: *${serverConfig.hermesModel.ifBlank { "Belum diset" }}*
                            • Effort: *${if (supportsEffort) effortLabel(currentEffort) else "—"}*
                            • Konfigurasi: ${if (isConfigured) "Endpoint dan model tersimpan" else "Belum lengkap"}
                            • API Key: ${if (serverConfig.hermesApiKey.isNotBlank()) "Tersimpan" else "Belum diisi"}
                        """.trimIndent()
                    ))
                    autoSaveCurrentSession()
                    return
                }

                "/effort" -> {
                    val requested = parts.getOrNull(1)?.lowercase().orEmpty()
                    val normalized = when (requested) {
                        "default", "auto", "off", "reset" -> ""
                        "low", "medium", "high" -> requested
                        "max", "xhigh" -> requested.takeIf { hermesAgent != null }
                        else -> null
                    }
                    if (!supportsEffort || (connection == null && !normalized.isNullOrEmpty() && normalized !in providerLevels)) {
                        messages.add(ChatMessage(role = "assistant", content = "Pengaturan effort belum tersedia untuk model ini."))
                    } else if (normalized == null) {
                        val levels = if (hermesAgent != null) "low, medium, high, xhigh, max" else "low, medium, high"
                        messages.add(ChatMessage(role = "assistant", content = "Effort **${effortLabel(currentEffort)}**. Pilih $levels atau `/effort default`."))
                    } else {
                        onPreferencesUpdated(if (hermesAgent != null) preferences.copy(agentEffort = normalized) else preferences.copy(chatEffort = normalized))
                        messages.add(ChatMessage(role = "assistant", content = "Effort chat diatur ke **${normalized.ifBlank { "Default" }}**."))
                    }
                    autoSaveCurrentSession()
                    return
                }

                "/profile", "/profiles" -> {
                    val profiles = encryptedStorage?.loadProfiles() ?: emptyList()
                    val activeId = encryptedStorage?.getActiveProfileId()
                    val activeName = profiles.find { it.id == activeId }?.name ?: "Default"
                    messages.add(ChatMessage(
                        role = "assistant",
                        content = "🌐 *Profil Koneksi:* Saat ini aktif di *$activeName*.\n\nKetuk profil di bawah untuk beralih jaringan:",
                        interactiveActions = profiles.map { it.name },
                        actionType = "select_profile"
                    ))
                    autoSaveCurrentSession()
                    return
                }

                "/help", "/start" -> {
                    messages.add(ChatMessage(
                        role = "assistant",
                        content = """
                            *Perintah Hermes Home*
                            • `/new` · Obrolan baru
                            • `/resume` · Buka sesi tersimpan di HP
                            • `/usage` · Lihat pemakaian AI
                            • `/provider` · Pilih provider dan model
                            ${if (hermesAgent != null) "• `/skills` · Skill agent\n• `/compress` · Ringkas konteks di HP\n• `/stop` · Hentikan tugas jika didukung\n• `/approve` atau `/deny` · Tinjau izin saat diminta" else ""}
                            • `/model` - Deteksi otomatis & pilih model di 9router/server
                            • `/model [nama]` - Cari dan pilih model dari server
                            • `/history` - Buka riwayat & sesi percakapan
                            • `/status` - Cek koneksi, profil, & model aktif
                            • `/effort ${if (hermesAgent != null) "low|medium|high|xhigh|max" else "low|medium|high"}` - Atur reasoning effort, `/effort default` untuk mengikuti model
                            • `/profile` - Ganti profil (Rumah / Tailscale)
                            • `/clear` - Bersihkan obrolan saat ini
                            • `/help` - Tampilkan bantuan ini
                        """.trimIndent()
                    ))
                    autoSaveCurrentSession()
                    return
                }
            }
        }

        requestReply(userMsg, photo, files)
    }

    val fileQuestion = tr("Jelaskan fungsi berkas ini dan beri saran jika perlu.", "Explain this file and suggest improvements if needed.")
    val photoQuestion = tr("Jelaskan foto ini.", "Describe this photo.")
    val serverFiles = uploads.filterIsInstance<ChatUpload.ServerFile>()
    fun prepare(paths: List<String> = emptyList()): Pair<String, List<String>?> {
        val documents = uploads.filterIsInstance<ChatUpload.Document>()
        val photos = uploads.filterIsInstance<ChatUpload.Photo>().map { it.jpeg }.ifEmpty { null }
        val prompt = if (upload == null) inputText else inputText.ifBlank { if (documents.isEmpty() && pdfs.isEmpty() && paths.isEmpty()) photoQuestion else fileQuestion }
        val framed = documents.foldRight(prompt) { doc, rest -> doc.prompt(rest) }
        val references = if (paths.isEmpty()) "" else paths.joinToString("\n", prefix = "SFTP · ", postfix = "\n\n")
        return references + framed to photos
    }
    fun submit(paths: List<String> = emptyList()) {
        val (prompt, photos) = prepare(paths)
        doSendMessage(prompt, photos, pdfs)
        if (upload != null) { picked = emptyList(); onRemoveAttachment() }
    }
    val restoreError = tr("Lampiran tidak bisa dibuka. Pesan masih di antrean.", "Could not open attachments. Message remains queued.")
    val queueFull = tr("Antrean penuh. Tunggu balasan atau kurangi lampiran.", "Queue full. Wait for a reply or remove attachments.")
    val queueSend: (() -> Unit)? = if (queueAvailable && (pdfs.isEmpty() || allowPdf) && !controlAllowed && !picking && serverFiles.isEmpty() &&
        !inputText.trimStart().startsWith('/') && (inputText.isNotBlank() || upload != null)) ({
        val (text, photos) = prepare()
        val item = FollowUp(ChatMessage(role = "user", content = text.trim(), agentId = connection?.id,
            replyToId = replying?.id, hasPhoto = photos != null, hasPdf = pdfs.isNotEmpty()), photos.orEmpty(), inputText,
            uploads.filterIsInstance<ChatUpload.Document>().map { it.name to it.text },
            uploads.filterIsInstance<ChatUpload.Photo>().map { it.name }, pdfs)
        if (!uploads.fitsDraft()) Toast.makeText(context, tooMany, Toast.LENGTH_LONG).show()
        else if (replies.running.value === currentTurn && activeQueue?.enqueue(item) == true) {
            inputText = ""
            replying = null
            picked = emptyList()
            onRemoveAttachment()
            followReply = true
        } else Toast.makeText(context, queueFull, Toast.LENGTH_SHORT).show()
    }) else null
    val send: () -> Unit = {
        if (controlAllowed && tracker != null && !wrongTarget) {
            val command = inputText.trim().lowercase()
            inputText = ""
            suggestCommands = false
            commandMenu = false
            when (command) {
                "/stop" -> confirmStop = true
                "/approve" -> review = activity?.approval
                "/deny" -> activity?.approval?.let { tracker.decide(it, false) }
            }
        } else if (!busy && !wrongTarget) {
            if (pdfs.isNotEmpty() && !allowPdf) Toast.makeText(context, unsupportedPdf, Toast.LENGTH_LONG).show()
            else if (!uploads.fitsDraft()) Toast.makeText(context, tooMany, Toast.LENGTH_LONG).show()
            else if (connection?.target?.kind == AgentKind.CODE && uploads.any { it is ChatUpload.Photo }) {
                Toast.makeText(context, reasons[AgentError.Reason.PHOTO], Toast.LENGTH_LONG).show()
            } else if (serverFiles.isNotEmpty()) confirmFiles = true
            else submit()
        }
    }
    if (confirmFiles && connection != null && serverFiles.isNotEmpty() && isTabActive) {
        androidx.compose.runtime.key(identity, connection.id, currentSessionId, uploads) {
            AgentFileDialog(serverConfig, serverFiles, connection.target.kind.label, authorized = {
                !wrongTarget && agent?.id == connection.id && serverFiles.all { it.agentId == connection.id } &&
                    (encryptedStorage == null || encryptedStorage.getActiveProfileId() == profileId)
            }, onDismiss = { confirmFiles = false }, onUploaded = { paths -> confirmFiles = false; submit(paths) })
        }
    }
    val folderBusy = tr("Tunggu balasan selesai, lalu pilih folder lagi.", "Wait for the reply to finish, then choose the folder again.")
    val needHermes = tr("Sambungkan Hermes Agent untuk memilih folder kerja.", "Connect Hermes Agent to choose a working folder.")
    LaunchedEffect(folderRequest, sessionLoaded, isTabActive, hermesAgent?.id) {
        if (folderRequest == null || !sessionLoaded || !isTabActive) return@LaunchedEffect
        when {
            busy -> { onFolderHandled(); Toast.makeText(context, folderBusy, Toast.LENGTH_SHORT).show() }
            hermesAgent == null -> {
                agentSheet = true
                Toast.makeText(context, needHermes, Toast.LENGTH_LONG).show()
            }
            wrongTarget -> selectSession(HermesChatSession())
        }
    }
    val saveFolderError = tr("Folder kerja gagal disimpan.", "Could not save the working folder.")
    if (isTabActive && sessionLoaded && !busy && !wrongTarget && hermesAgent != null && (browseFolder || folderRequest != null)) {
        fun closeFolder() { browseFolder = false; onFolderHandled() }
        androidx.compose.runtime.key(identity, hermesAgent.id, currentSessionId, folderRequest) {
            WorkspaceSheet(folderRequest ?: workspace?.path, workspace?.path, { browseWorkspace(serverConfig, it) }, ::closeFolder) { path ->
                try {
                    check(encryptedStorage == null || encryptedStorage.getActiveProfileId() == profileId)
                    val next = path?.let { ChatWorkspace(it, identity, hermesAgent.id) }
                    if (firstSubmitted == null) {
                        encryptedStorage?.setDraftWorkspace(hermesAgent.id, next)
                        encryptedStorage?.setActiveChatSessionId("", connection?.id)
                        draftFolder = next
                    } else {
                        val previous = sessionFolder
                        sessionFolder = next
                        if (!autoSaveCurrentSession()) {
                            sessionFolder = previous
                            error("Could not save folder")
                        }
                    }
                    closeFolder()
                } catch (_: Exception) { Toast.makeText(context, saveFolderError, Toast.LENGTH_LONG).show() }
            }
        }
    }
    if (agentPicker && isTabActive && hermesAgent != null) {
        val failedSave = tr("Pilihan model tidak dapat disimpan.", "Could not save the selected model.")
        AgentModelSheet(hermesAgent, modelQuery, catalog, load = { loadAgentModels(serverConfig, hermesAgent) },
            onLoaded = { catalog = it }, onApply = { model ->
                val updated = hermesAgent.select(model)
                try {
                    check(replies.running.value == null && agent?.id == hermesAgent.id)
                    check(encryptedStorage == null || encryptedStorage.getActiveProfileId() == profileId)
                    encryptedStorage?.saveAgent(profileId, serverConfig, updated)
                    agent = updated
                    agentPicker = false
                } catch (_: Exception) { Toast.makeText(context, failedSave, Toast.LENGTH_LONG).show() }
            }, dismiss = { agentPicker = false },
            options = { ModelPreferenceRows(preferences, onPreferencesUpdated, agent = true) })
    }

    if (agentSheet && isTabActive) androidx.compose.runtime.key(identity, profileRevision) {
        val connected = tr("Terhubung ke", "Connected to")
        AgentSheet(serverConfig, profileId, encryptedStorage, connection,
            onSetup = { agentSheet = false; resumeAgentSetup = true; onOpenServerProfiles() },
            onDismiss = { agentSheet = false; onFolderHandled() }, onUse = { next ->
                if (next?.target?.kind != AgentKind.HERMES) onFolderHandled()
                switchAgent(next)
                if (next != null) Toast.makeText(context, "$connected ${next.target.kind.label}", Toast.LENGTH_SHORT).show()
            })
    }

    val offerCommands = if (connection == null) !preferences.providerCopyOnly else hermesAgent == null || !preferences.denyAgentRequests
    pendingCommand?.takeIf { offerCommands }?.let { (command, interactive) ->
        val activeTerminal = sshTerminalManager?.activeSession?.value
        val targetConfig = if (interactive) activeTerminal?.lastConfig ?: serverConfig else serverConfig
        val phone = interactive && activeTerminal?.isLocal == true
        val available = if (phone) activeTerminal?.connectionState?.value is com.example.data.ssh.TerminalConnectionState.Connected
            else targetConfig.isSshConfigured
        val editor = phone || (interactive && activeTerminal?.usesTmux == true)
        val destination = if (phone) tr("Editor lokal di HP ini", "Local editor on this device")
            else "${targetConfig.sshUser}@${targetConfig.sshHost}:${targetConfig.sshPort}"
        val commandReview = pendingCommand
        CommandReview(destination, command, editor, available && !busy, { pendingCommand = null }, phone = phone,
            recipient = recipient.takeUnless { interactive }, analyze = {
                if (pendingCommand === commandReview && reading && !interactive && recipient != null) {
                    pendingCommand = null
                    handleRunOnServer(command, true)
                }
            }) {
            if (pendingCommand !== commandReview || !reading || busy) return@CommandReview
            pendingCommand = null
            if (!interactive) handleRunOnServer(command, false)
            else if (sshTerminalManager?.activeSession?.value === activeTerminal &&
                (phone || (activeTerminal?.lastConfig ?: serverConfig) == targetConfig)) onExecuteInTerminal?.invoke(command)
        }
    }
    // A failed analysis can use the saved output again, never the SSH command.
    val tail = messages.lastOrNull()
    val savedOutput = (if (tail?.isError == true && !tail.isServerOutput) messages.getOrNull(messages.lastIndex - 1) else tail)
        ?.takeIf { it.isServerOutput && it.agentId == null && (!it.isError || it.actionType == "check_snapshot") }
    if (recipient != null && reading) analyzeResult?.takeIf { it == savedOutput }?.let { result ->
        ChatReview(com.example.ui.components.Pal.Hermes, tr("Analisis hasil?", "Analyze output?"), recipient,
            { analyzeResult = null }, tr("Kirim ke AI", "Send to AI"), confirm = {
                if (analyzeResult == result && messages.lastOrNull() == tail && replies.running.value == null && !busy) {
                    analyzeResult = null
                    if (tail != result) messages.removeAt(messages.lastIndex)
                    if (autoSaveCurrentSession()) requestReply(result)
                }
            }, enabled = !busy) {
            Text(tr("Hanya hasil yang tersimpan dan konteks chat yang dikirim. Perintah tidak dijalankan lagi. Periksa data rahasia dan biaya AI sebelum mengirim.",
                "Sends the saved result and chat context without running the command again. Check for secrets and possible AI charges."))
            CommandText(remember(result, binding) { com.example.data.hermes.analysisExcerpt(result, serverConfig) })
        }
    }
    if (isTabActive && tracker != null) {
        review?.takeIf { it === activity?.approval }?.let { prompt ->
            ReviewApproval(prompt, { review = null }, allowOnce = !tracker.denyRequests) { allow ->
                review = null
                if (replies.running.value === currentTurn) tracker.decide(prompt, allow)
            }
        }
        if (confirmStop && activity?.canStop == true) StopReview({ confirmStop = false }, {
            confirmStop = false
            currentTurn.cancel()
        }) {
            confirmStop = false
            if (replies.running.value === currentTurn && tracker.state.value.canStop) {
                currentTurn.queue.pause()
                tracker.stop()
            }
        }
    }
    if (isTabActive && hermesAgent != null && !busy && !wrongTarget) compact?.let { draft ->
        val failed = tr("Ringkasan gagal disimpan.", "Couldn't save summary.")
        CompactReview(draft, { compact = null }) {
            compact = null
            val mark = ChatMessage(role = "assistant", content = draft.excerpt, agentId = hermesAgent.id, actionType = COMPACT_CONTEXT)
            messages.add(mark)
            if (!autoSaveCurrentSession()) {
                messages.remove(mark)
                Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val menuVisible = upload == null && replying == null && (commandMenu || suggestCommands) && !wrongTarget
    androidx.activity.compose.BackHandler(enabled = isTabActive && menuVisible) { commandMenu = false; suggestCommands = false }
    CompositionLocalProvider(LocalContentColor provides colors.onBackground) {
        Column(modifier.fillMaxSize().background(colors.background), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 740.dp).fillMaxSize()) {
                HermesChatHeader(currentSessionId, currentSessionTitle, agentLabel?.let { "$it · SSH" } ?: serverConfig.hermesModel, LlmProvider.fromId(serverConfig.hermesProvider),
                    !busy && held == null, preferences.chatFocused, canStartNew,
                    onMode = { onPreferencesUpdated(preferences.copy(chatFocused = it)) },
                    onModel = ::chooseModel, onNew = ::startNewChatSession,
                    onHistory = { showHistorySheet = true }, onClear = { confirmClear = true },
                    onSettings = onOpenSettings, onProvider = ::useProvider, onAgents = { agentSheet = true }, agentName = agentLabel,
                    onQuickAgent = { requestedAgent = AgentKind.HERMES },
                    onClaw = if (hasSavedClaw) ({ requestedAgent = AgentKind.CLAW }) else null,
                    customName = serverConfig.customName(),
                    activity = activity?.headline())
                if (wrongTarget) TextButton({ agentSheet = true }, Modifier.fillMaxWidth()) {
                    Text(tr("Tujuan berbeda. Pilih koneksi asal atau mulai chat baru.", "Different destination. Choose the original connection or start a new chat."))
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (!sessionLoaded || messages.isEmpty()) {
                        if (sessionLoaded && upload == null && inputText.isBlank() && !picking) {
                            ChatWelcome(connection != null || serverConfig.isHermesConfigured, preferences.chatFocused, onOpenConnectionSettings,
                                onAgent = if (connection == null && !hasSavedHermes) ({ agentSheet = true }) else null) { inputText = it }
                        } else if (!sessionLoaded) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    } else {
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("chat_messages"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val history = messages.toList()
                            val rows = history.size + if (pendingBubble == null) 0 else 1
                            fun messageAt(index: Int) = history.getOrNull(index) ?: checkNotNull(pendingBubble)
                            items(rows, key = { messageAt(it).id }, contentType = { messageAt(it).role }) { index ->
                                val msg = messageAt(index)
                                val live = index == history.size
                                val typing = live || msg.id == typingId
                                val display = when {
                                    live -> msg.copy(content = liveText)
                                    typing -> msg.copy(content = msg.content.take(visibleChars.intValue))
                                    else -> msg
                                }
                                val quote = msg.replyToId?.let { id -> messages.firstOrNull { it.id == id } }?.let { original ->
                                    val prompts = remember(original.id) { questions(original.content) }
                                    if (prompts == null) original else original.copy(content = prompts.joinToString(" · ") { it.text })
                                }
                                val respond: (ChatMessage) -> Unit = { original ->
                                    replying = original
                                    commandMenu = false
                                    suggestCommands = false
                                }
                                val form = remember(msg.id, typing) {
                                    if (!typing && msg.role == "assistant" && !msg.isError && msg.actionType == null && !msg.isExecutionResult) questions(msg.content) else null
                                }
                                val steps = if (live && checkSteps != null) checkSteps else if (live && activity != null) activity.steps else remember(msg.activityCodes) {
                                    msg.activityCodes.mapNotNull { RunStep.restore(it) }
                                }
                                ActivityList(steps, live = live)
                                if (msg.actionType == COMPACT_CONTEXT) {
                                    var expanded by remember(msg.id) { mutableStateOf(false) }
                                    TextButton({ expanded = !expanded }, Modifier.testTag("compact_marker")) {
                                        Text(tr("Konteks diringkas · ${msg.content.length} karakter", "Context compacted · ${msg.content.length} characters"))
                                        Icon(Icons.Default.ExpandMore, null, tint = com.example.ui.components.Lilac)
                                    }
                                    if (expanded) Text(msg.content, style = MaterialTheme.typography.bodySmall)
                                    return@items
                                }
                                val showBubble = !live || liveText.isNotEmpty() || (activity?.question == null &&
                                    activity?.approval == null && checkReview == null && retryNotice == null && !offline)
                                if (form != null) QuestionCard(form, questionDrafts.getOrPut(msg.id) { QuestionDraft() },
                                    !busy && !wrongTarget && msg.agentId == connection?.id, msg.questionAnswered) { answer ->
                                    val position = messages.indexOfFirst { it.id == msg.id }
                                    if (position >= 0 && !messages[position].questionAnswered && pendingReply == null) {
                                        val oldText = inputText
                                        messages[position] = msg.copy(questionAnswered = true)
                                        replying = msg
                                        doSendMessage(answer)
                                        inputText = oldText
                                    }
                                } else if (showBubble) ChatMessageItem(message = display,
                                    currentModel = connection?.selectedModel ?: serverConfig.hermesModel,
                                    typing = typing, quote = quote, jump = ::jumpTo, onReply = respond,
                                    fontSize = preferences.chatFontSize, showTime = preferences.chatTimestamps,
                                    onActionClick = { type, value ->
                                        if (!busy) {
                                            if (type == "select_model") { chooseModel(); modelQuery = value }
                                            else handleInteractiveAction(type, value)
                                        }
                                    },
                                    onRunOnServer = if (offerCommands && !typing && !busy && serverConfig.isSshConfigured) ({ cmd -> pendingCommand = cmd to false }) else null,
                                    onExecuteInTerminal = if (offerCommands && !typing && !busy && onExecuteInTerminal != null) ({ cmd -> pendingCommand = cmd to true }) else null)
                                if (live) {
                                    if (reading && checkReview != null && !preferences.providerCopyOnly) {
                                        ProviderReview(checkReview.check, serverConfig) { allow ->
                                            if (replies.running.value === currentTurn && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                                                checks.decide(checkReview, lease, allow)
                                        }
                                    }
                                    if (activity != null) {
                                        activity.question?.let { question ->
                                            val draft = remember(question) { QuestionDraft() }
                                            QuestionCard(listOf(ChatQuestion(question.text, question.options, question.multiple)), draft, true, false) {
                                                tracker.clarify(question, draft.answers(0).joinToString(", "))
                                            }
                                        }
                                        RunControls(activity, { review = it })
                                    }
                                    if (offline || retryNotice != null) RetryLine(retryNotice, offline, connection != null)
                                }
                                if (form == null && msg.role == "assistant") {
                                    if (!typing) AnswerActions(msg, preferences.chatTimestamps, ::copyToClipboard, respond)
                                    // Reserve the toolbar height so a short answer never jumps on completion.
                                    else if (showBubble) Spacer(Modifier.height(40.dp))
                                }
                                if (!typing && recipient != null && savedOutput != null && msg == tail && !busy) {
                                    TextButton({ analyzeResult = savedOutput }, Modifier.testTag("analyze_saved_output")) {
                                        Text(tr("Analisis hasil", "Analyze output"))
                                    }
                                }
                                if (!typing && msg.isError) Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!wrongTarget && msg.agentId == connection?.id && msg.isError && msg.actionType != "stopped" && !msg.isExecutionResult && messages.lastOrNull() == msg &&
                                        messages.getOrNull(messages.lastIndex - 1)?.role == "user" &&
                                        !messages[messages.lastIndex - 1].hasPdf &&
                                        (!messages[messages.lastIndex - 1].hasPhoto || failedPhoto != null)) {
                                        TextButton({
                                            if (messages.lastOrNull() == msg && pendingReply == null) {
                                                messages.removeAt(messages.lastIndex)
                                                if (msg.remoteId != null && hermesAgent != null) {
                                                    messages[messages.lastIndex] = messages.last().copy(remoteId = msg.remoteId)
                                                }
                                                autoSaveCurrentSession()
                                                requestReply(messages.last(), failedPhoto)
                                            }
                                        }, Modifier.testTag("retry_reply"), enabled = !busy) { Text(if (msg.remoteId != null && hermesAgent != null) tr("Ambil hasil", "Fetch result") else tr("Coba lagi", "Retry")) }
                                        TextButton(if (connection == null) onOpenConnectionSettings else { { agentSheet = true } }, enabled = !busy) { Text(tr("Atur koneksi", "Connection settings")) }
                                    }
                                }
                            }
                            if (isRunningServerCommand && pendingBubble == null) item(key = "thinking") {
                                ServerCommandIndicator()
                            }
                            item(key = "end") { Spacer(Modifier.height(1.dp)) }
                        }
                        val showLatest by remember { derivedStateOf { listState.canScrollForward } }
                        if (showLatest) FilledTonalIconButton({ followReply = true; scope.launch {
                            listState.animateScrollToItem(listState.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1, 0)
                        } }, Modifier.align(Alignment.BottomCenter).testTag("chat_latest")) {
                            MiniArt(R.drawable.pal_latest, tr("Pesan terbaru", "Latest messages"))
                        }
                    }
                }
                if (menuVisible) {
                    val commands = listOf(
                        "/model" to tr("Ganti model", "Change model"),
                        "/history" to tr("Riwayat", "History"),
                        "/status" to tr("Status koneksi", "Connection status"),
                        "/effort" to tr("Atur effort", "Change effort"),
                        "/profile" to tr("Pilih profil", "Select profile"),
                        "/help" to tr("Bantuan", "Help"),
                        "/clear" to tr("Bersihkan obrolan", "Clear chat"),
                        "/new" to tr("Obrolan baru", "New chat"),
                        "/resume" to tr("Buka obrolan tersimpan", "Resume saved chat"),
                        "/provider" to tr("Pilih provider & model", "Choose provider & model"),
                        "/usage" to tr("Pemakaian AI", "AI usage")
                    ) + if (hermesAgent != null) listOf(
                        "/skills" to tr("Lihat skill agent", "Agent skills"),
                        "/compress" to tr("Ringkas konteks di HP", "Compact context on device"),
                        "/stop" to tr("Hentikan tugas aktif", "Stop active task"),
                        "/approve" to tr("Tinjau permintaan izin", "Review approval request"),
                        "/deny" to tr("Tolak permintaan izin", "Deny request")
                    ) else emptyList()
                    val skills = connection?.skills.orEmpty().map { "/${it.name}" to it.description }
                    val filtered = (if (skillsOnly) skills else commands + skills).distinctBy { it.first.lowercase() }
                        .filter { (cmd, _) -> (!busy || cmd in controls) && (commandMenu || cmd.startsWith(inputText, ignoreCase = true)) }
                    if (skillsOnly && filtered.isEmpty()) TextButton({ commandMenu = false }) { Text(tr("Tidak ada skill terdaftar · Tutup", "No skills listed · Close")) }
                    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(max = 188.dp)
                        .background(colors.surface, RoundedCornerShape(20.dp))) {
                        items(filtered, key = { it.first }) { (cmd, desc) ->
                            TextButton({
                                val fromMenu = commandMenu
                                commandMenu = false
                                suggestCommands = false
                                if (cmd == "/model") {
                                    if (inputText == "/") inputText = ""
                                    chooseModel()
                                } else {
                                    val suffix = if (fromMenu && inputText.isNotBlank() && !inputText.startsWith('/')) " $inputText" else if ((cmd to desc) in skills) " " else ""
                                    inputText = cmd + suffix
                                }
                            }, enabled = !busy || cmd in controls,
                                modifier = Modifier.fillMaxWidth().testTag("chat_command_$cmd")) {
                                Text(cmd, fontWeight = FontWeight.Bold)
                                Text("  $desc", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant, fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (hermesAgent != null && !wrongTarget) WorkspaceButton(workspace?.path, !busy) {
                    focus.clearFocus()
                    commandMenu = false
                    suggestCommands = false
                    browseFolder = true
                }
                if (queue != null) QueuedMessages(queued, paused = queue.paused,
                    canEdit = !picking && inputText.isBlank() && uploads.isEmpty() && replying == null,
                    edit = { item ->
                        if (!picking) scope.launch {
                            picking = true
                            try {
                                val restored = withContext(Dispatchers.Default) { item.restoreUploads() }
                                if (restored == null) Toast.makeText(context, restoreError, Toast.LENGTH_SHORT).show()
                                else if (queue.session == currentSessionId && queue.agentId == agent?.id &&
                                    inputText.isBlank() && picked.isEmpty() && replying == null && queue.remove(item)) {
                                    if (queue.pending.value.isEmpty()) held = null
                                    inputText = item.caption
                                    replying = messages.firstOrNull { it.id == item.message.replyToId }
                                    picked = restored
                                }
                            } finally { picking = false }
                        }
                    }, remove = { item ->
                        queue.remove(item)
                        if (queue.pending.value.isEmpty()) held = null
                    })
                ChatComposer(inputText, { inputText = it; commandMenu = false; suggestCommands = it.startsWith('/') && it.none(Char::isWhitespace) }, preferences, busy || wrongTarget, menuVisible,
                    { replying = null; commandMenu = !menuVisible; suggestCommands = false }, send, uploads,
                    agentLabel ?: if (upload != null && isCustomProvider(serverConfig.hermesProvider)) {
                        android.net.Uri.parse(serverConfig.hermesBaseUrl).host ?: tr("server pilihan", "selected server")
                    } else serverConfig.providerLabel(), ::removeUpload,
                    onPick = pick, allowPdf = allowPdf, allowPhoto = connection != null || serverConfig.hermesProvider != "chatgpt",
                    loading = picking, reply = replying, cancelReply = { replying = null }, jump = ::jumpTo,
                    onModel = ::chooseModel, agentMode = connection != null,
                    modelName = when {
                        hermesAgent != null -> hermesAgent.selection?.id ?: catalog?.current?.id ?: hermesAgent.model
                        connection != null -> connection.selectedModel
                        else -> serverConfig.hermesModel
                    }, effort = currentEffort.takeIf { supportsEffort },
                    onServerFile = if (connection != null) pickServerFile else null, uploading = confirmFiles || requestedChat != null || requestedAgent != null || !sessionLoaded, controlAllowed = controlAllowed,
                    queueAvailable = queueAvailable, onQueue = queueSend, remoteStop = activity?.canStop == true,
                    onStop = if (currentTurn == null || wrongTarget || currentTurn.profile != profileId) null else ({
                        if (activity?.canStop == true) confirmStop = true else currentTurn.cancel()
                    }))
            }
        }
    }

    if (modelPicker && isTabActive) ChatModelPicker(serverConfig, modelQuery, onApply = ::applyModel, fromAgent = connection != null,
        onDismiss = { modelPicker = false }, onConfigure = { modelPicker = false; onConfigureProvider(it) },
        profile = profileId, options = { selected ->
            val sameTarget = connection == null && selected.hermesProvider != "chatgpt" && selected.isSshConfigured &&
                remember(selected, profileId) { com.example.data.hermes.photoBinding(profileId, selected, null) } == binding
            ModelPreferenceRows(preferences, onPreferencesUpdated, autoRead = sameTarget && autoRead,
                onAutoRead = if (sameTarget) ({ enabled -> autoRead = enabled }) else null,
                autoTarget = if (sameTarget) "${selected.sshUser}@${selected.sshHost}:${selected.sshPort} → " +
                    (runCatching { java.net.URI(selected.hermesBaseUrl).host }.getOrNull() ?: selected.providerLabel()) else "",
                supported = remember(selected, routerCatalog) { selected.effortLevels(routerCatalog) })
        },
        loadModels = hermesClient::fetchAvailableModels)
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text(tr("Bersihkan obrolan ini?", "Clear this chat?")) },
        text = { Text(tr("Pesan pada percakapan ini akan dihapus. Percakapan lain tetap tersimpan.", "Messages in this conversation will be removed. Other conversations are kept.")) },
        confirmButton = { TextButton(onClick = {
            replies.clearPhotos()
            encryptedStorage?.deleteChatSession(currentSessionId)
            if (unsent != null) selectSession(HermesChatSession())
            else {
                messages.clear()
                sessionFolder = null
                currentSessionId = UUID.randomUUID().toString()
                createdAt = System.currentTimeMillis()
                currentSessionTitle = "Obrolan Baru"
                encryptedStorage?.setActiveChatSessionId("", connection?.id)
            }
            confirmClear = false
        }) { Text(tr("Bersihkan", "Clear")) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("Batal", "Cancel")) } })

    if (showHistorySheet && isTabActive) ChatHistory(savedSessions, currentSessionId, canStartNew, { showHistorySheet = false },
        ::startNewChatSession, agentLabel ?: "Provider", ::openHistory) { removed ->
        replies.clearPhotos()
        encryptedStorage?.deleteChatSession(removed.id)
        if (removed.id == currentSessionId) {
            val next = savedSessions.orEmpty().firstOrNull { it.id != removed.id }
            if (next == null) selectSession(HermesChatSession()) else openHistory(next)
        } else historyRevision++
    }
}

// Old versions stored the welcome copy as a fake assistant reply.
internal fun HermesChatSession.conversation(activePrompt: String? = null): List<ChatMessage> {
    val restored = conversationMessages()
    // A prompt is persisted before the network call. Never replay it on unlock or process restart.
    val pending = restored.lastOrNull() ?: return restored
    if (pending.id == activePrompt || pending.role != "user" || pending.isLocalCommand) return restored
    val hint = if (pending.hasPdf) " Pilih ulang PDF untuk mengirim kembali." else if (pending.hasPhoto) " Pilih ulang foto untuk mengirim kembali." else ""
    return restored + ChatMessage(id = "interrupted-${pending.id}", role = "assistant", isError = true, agentId = pending.agentId, remoteId = pending.remoteId,
        content = if (pending.remoteId != null) "Koneksi terputus. Ambil hasil tugas yang sudah dikirim." else "Jawaban terputus. Provider mungkin sudah memproses pesan.$hint")
}

internal fun shareReplyIntent(text: String, label: String): Intent = Intent.createChooser(
    Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, label)

@Composable
internal fun AnswerActions(message: ChatMessage, time: Boolean, copy: (String) -> Unit, respond: (ChatMessage) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val share = tr("Bagikan jawaban", "Share reply")
    val failed = tr("Tidak bisa membuka menu bagikan.", "Could not open the share menu.")
    Row(Modifier.height(40.dp).testTag("reply_actions_${message.id}"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconButton({ copy(message.content) }, Modifier.size(40.dp).testTag("copy_reply_${message.id}")) {
            MiniArt(R.drawable.pal_copy, tr("Salin jawaban", "Copy reply"), 22)
        }
        if (!message.isError) {
            if (message.actionType == null && !message.isExecutionResult) IconButton({
                try { context.startActivity(shareReplyIntent(message.content, share)) }
                catch (_: RuntimeException) { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
            }, Modifier.size(40.dp).testTag("share_reply_${message.id}")) {
                Icon(Icons.Default.Share, share, Modifier.size(18.dp), tint = com.example.ui.components.Mint)
            }
            ReplyAction(message, respond)
        }
        if (time) Text(remember(message.timestamp) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestamp)) },
            Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun ServerCommandIndicator() {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BurntOrange)
        Text(tr("Menjalankan perintah…", "Running command…"), color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun WaitingBubbleBody(fontSize: Int) {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(15_000); slow = true }
    Row(Modifier.heightIn(min = (fontSize * 1.5f).dp).testTag("waiting_reply"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { index ->
            val lift = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                delay(index * 105L)
                repeat(3) {
                    lift.animateTo(1f, tween(160))
                    lift.animateTo(0f, tween(210))
                    delay(420)
                }
            }
            Box(Modifier.size(6.dp).graphicsLayer {
                translationY = -3.dp.toPx() * lift.value
                alpha = .55f + .45f * lift.value
            }.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)))
        }
        if (slow) Text(tr("Masih menunggu jawaban…", "Still waiting for a reply…"),
            Modifier.padding(start = 6.dp), color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
fun ChatMessageItem(
    message: ChatMessage,
    currentModel: String = "",
    onActionClick: (String?, String) -> Unit = { _, _ -> },
    onRunOnServer: ((String) -> Unit)? = null,
    onExecuteInTerminal: ((String) -> Unit)? = null,
    fontSize: Int = 15,
    showTime: Boolean = false,
    typing: Boolean = false,
    quote: ChatMessage? = null,
    jump: (String) -> Unit = {},
    onReply: ((ChatMessage) -> Unit)? = null
) {
    val isUser = message.role == "user"
    val bubbleShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (isUser) 22.dp else 7.dp,
        bottomEnd = if (isUser) 7.dp else 22.dp
    )

    Column(
        modifier = Modifier.fillMaxWidth().testTag("chat_message_${message.id}")
            .swipeReply(message.id, onReply != null && !typing && !message.isError) { onReply?.invoke(message) },
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = if (isUser) Alignment.CenterVertically else Alignment.Bottom,
            horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
        ) {
            if (isUser && onReply != null) {
                ReplyAction(message, onReply)
                Spacer(Modifier.width(4.dp))
            }
            Box(
                modifier = Modifier
                    .padding(end = if (isUser) 0.dp else 24.dp).widthIn(max = if (isUser) 480.dp else 600.dp)
                    .clip(bubbleShape).background(if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 14.dp, vertical = if (isUser) 8.dp else 11.dp)
            ) {
                Column {
                    if (message.isError) {
                        Text(tr("Perlu diperiksa", "Needs attention"), color = MaterialTheme.colorScheme.error,
                            fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                    }
                    if (quote != null) QuotedMessage(quote, { jump(quote.id) })
                    if (message.hasPdf) Text("PDF", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    if (message.hasPhoto) Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        MiniArt(R.drawable.pal_photo, size = 20)
                        Text(tr("Foto", "Photo"), fontSize = 12.sp)
                    }
                    if (typing && message.content.isEmpty()) {
                        WaitingBubbleBody(fontSize)
                    } else if (isUser && message.agentId != null && message.content.startsWith("SFTP · /") &&
                        message.content.contains("/Hermes-Chat-") && "\n\n" in message.content) {
                        SentAgentFiles(message, fontSize)
                    } else if (isUser && message.content.length > 1500) {
                        var expanded by remember(message.id) { mutableStateOf(false) }
                        SelectionContainer {
                            Text(if (expanded) message.content else message.content.take(220) + "…",
                                color = MaterialTheme.colorScheme.onPrimaryContainer, fontSize = fontSize.sp,
                                lineHeight = (fontSize * 1.5f).sp)
                        }
                        TextButton({ expanded = !expanded }, Modifier.testTag("expand_prompt")) {
                            Text(if (expanded) tr("Ringkas", "Show less") else tr("Lihat selengkapnya", "Show more"))
                        }
                    } else SelectionContainer {
                        HermesMessageBody(message.content, fontSize,
                            textColor = if (message.isError) MaterialTheme.colorScheme.error else if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else TextPrimary,
                            onRun = if (message.canOfferCommandActions) onRunOnServer else null,
                            onTerminal = if (message.canOfferCommandActions) onExecuteInTerminal else null,
                            fillWidth = false, typing = typing)
                    }

                    if (isUser && showTime) {
                        Text(remember(message.timestamp) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestamp)) },
                            Modifier.align(Alignment.End).testTag("sent_time_${message.id}"), fontSize = 11.sp, lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .76f))
                    }

                    // Interactive Action Buttons (e.g. detected models or profiles)
                    if (message.interactiveActions.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (message.actionType == "select_model") tr("Pilih model untuk mengaktifkan:", "Select a model to activate:") else tr("Pilih profil jaringan:", "Select a network profile:"),
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            message.interactiveActions.forEach { actionLabel ->
                                val isSelected = actionLabel == currentModel
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSelected) BurntOrangeBadgeBg else NavyDarkSurface)
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) BurntOrange else NavyDarkBorder,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable { onActionClick(message.actionType, actionLabel) }
                                        .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (message.actionType == "select_model") Icons.Default.SmartToy else Icons.Default.Dns,
                                        contentDescription = null,
                                        tint = if (isSelected) BurntOrange else com.example.ui.components.Lilac,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = actionLabel,
                                        color = if (isSelected) BurntOrange else TextPrimary,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isSelected) {
                                        Text(
                                            text = tr("AKTIF", "ACTIVE"),
                                            color = BurntOrange,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

                }
            }
        }
    }
}
