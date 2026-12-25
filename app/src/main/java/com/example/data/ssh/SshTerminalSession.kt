package com.example.data.ssh

import com.example.data.security.authenticate
import com.example.data.model.ServerConfig
import com.jcraft.jsch.Channel as SshChannel
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal enum class SshStop { MANUAL, BACKGROUND, REMOVED, EXIT }

class SshTerminalSession(
    val id: String = UUID.randomUUID().toString(),
    initialTitle: String = "bash",
    private val coroutineScope: CoroutineScope,
    private val onUnexpectedLoss: () -> Unit = {},
    private val terminalText: (String, String) -> String = { id, _ -> id },
    private val onConnectionRequested: () -> Unit = {}
) {
    private val _title = MutableStateFlow(initialTitle)
    val title: StateFlow<String> = _title.asStateFlow()
    var lastConfig: ServerConfig? = null
        private set

    internal suspend fun containers(): List<DockerContainer> {
        val current = checkNotNull(session)
        val snapshot = readContainers(current)
        check(current === session && current.isConnected)
        return snapshot
    }

    internal suspend fun containerDetail(name: String): ContainerDetail {
        val current = checkNotNull(session)
        return readContainerDetail(current, name).also { check(current === session && current.isConnected) }
    }

    internal suspend fun containerLogs(name: String): String {
        val current = checkNotNull(session)
        return readContainerLogs(current, name).also { check(current === session && current.isConnected) }
    }

    internal suspend fun containerAction(name: String, action: DockerAction) {
        val current = checkNotNull(session)
        check(current.isConnected)
        runContainerAction(current, name, action)
    }

    internal suspend fun metrics(): ServerMetrics {
        val current = checkNotNull(session) // Local and disconnected sessions have no SSH transport.
        val snapshot = readServerMetrics(current)
        check(current === session && current.isConnected)
        return snapshot
    }

    /** Read-only: the first 4 KiB of the backup status file the user named. */
    internal suspend fun backupStatus(path: String): String {
        val current = checkNotNull(session)
        val text = readBackupStatus(current, path)
        check(current === session && current.isConnected)
        return text
    }

    private suspend fun <T> probe(read: suspend (com.jcraft.jsch.Session) -> T): T {
        val current = checkNotNull(session)
        return read(current).also { check(current === session && current.isConnected) }
    }

    // All read-only.
    internal suspend fun webStatus() = probe { readWeb(it) }
    internal suspend fun securityGuard() = probe { readGuard(it) }
    internal suspend fun securityAudit() = probe { readSecurityAudit(it) }
    internal suspend fun services() = probe { readServices(it) }
    internal suspend fun serviceStates(names: List<String>) = probe { readServiceStates(it, names) }
    internal suspend fun serviceDetail(name: String) = probe { readServiceDetail(it, name) }
    internal suspend fun serviceLogs(name: String) = probe { readServiceLogs(it, name) }

    private val recentIds = MutableStateFlow(emptyList<String>())
    internal val recentSnippetIds = recentIds.asStateFlow()
    internal fun rememberSnippet(id: String) {
        recentIds.value = (listOf(id) + recentIds.value.filterNot { it == id }).take(8)
    }

    fun setTitle(newTitle: String) {
        _title.value = newTitle
    }

    internal var network = SshNetwork()
    internal var sshFactory: () -> JSch = ::JSch
    private var openingSession: Session? = null
    @Volatile private var session: Session? = null
    @Volatile private var channel: SshChannel? = null
    @Volatile private var tmux: TmuxTab? = null
    internal suspend fun tmuxHistory(): List<String> = withContext(Dispatchers.IO) {
        val current = checkNotNull(session)
        val target = checkNotNull(tmuxTarget)
        check(current.isConnected && target.matches(checkNotNull(lastConfig), current.hostKey.key))
        val rows = readTmuxHistory(current, target)
        check(current === session && current.isConnected && tmuxTarget == target)
        rows
    }

    internal val usesTmux get() = tmux != null
    internal val tmuxTarget get() = tmux?.target
    internal val tmuxName get() = tmuxTarget?.name
    @Volatile internal var tmuxUnavailable = false
        private set
    @Volatile private var outputStream: OutputStream? = null
    private var readJob: Job? = null

    private val _connectionState = MutableStateFlow<TerminalConnectionState>(TerminalConnectionState.Disconnected)
    val connectionState: StateFlow<TerminalConnectionState> = _connectionState.asStateFlow()

    val engine by lazy { TerminalEngine(::sendRawBytes) }
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    private var resizeJob: Job? = null
    private var connectJob: Job? = null
    private var reconnectJob: Job? = null
    @Volatile private var keepConnected = false
    private var connectedAtNanos = 0L
    private var connectedAttempt = 0
    private val _reconnectAttempt = MutableStateFlow(0)
    val reconnectAttempt = _reconnectAttempt.asStateFlow()
    private val generation = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var columns = 80
    @Volatile private var rows = 24
    private data class Input(val generation: Long, val bytes: ByteArray)
    private val pendingInput = Channel<Input>(Channel.UNLIMITED)
    private val inputJob = coroutineScope.launch(Dispatchers.IO) {
        for (input in pendingInput) {
            if (input.generation != generation.get()) continue
            try {
                val device = localPty
                val remote = outputStream
                if (input.generation != generation.get()) continue
                if (device != null) device.write(input.bytes)
                else remote?.let { out -> out.write(input.bytes); out.flush() }
            } catch (e: Exception) {
                synchronized(this@SshTerminalSession) {
                    if (input.generation != generation.get()) return@synchronized
                    val config = lastConfig
                    if (!isLocal && config != null && _connectionState.value is TerminalConnectionState.Connected) {
                        finishRemote(config, channel?.exitStatus ?: -1, e)
                    } else {
                        _connectionState.value = TerminalConnectionState.Error("Gagal mengirim input: ${e.message}")
                        disconnectInternal()
                    }
                }
            }
        }
    }
    // Preserve the final bytes on EOF, but discard an old shell's queued output after reopening.
    private data class Output(val bytes: ByteArray, val outputRun: Long)
    @Volatile private var outputRun = 0L
    private val pendingOutput = Channel<Output>(64)
    private fun render(output: Output) = synchronized(engine.lock) {
        if (output.outputRun == outputRun) engine.append(output.bytes)
    }
    private val outputJob by lazy { coroutineScope.launch(Dispatchers.Default) {
        for (first in pendingOutput) {
            delay(8)
            render(first)
            // Bound each batch so a continuous producer cannot starve drawing or resizing.
            for (index in 1..63) {
                val next = pendingOutput.tryReceive().getOrNull() ?: break
                render(next)
            }
            _isInteractiveMode.value = synchronized(engine.lock) { engine.emulator.isAlternateBufferActive }
            _revision.value++
        }
    } }

    fun resize(columns: Int, rows: Int) {
        val cols = columns.coerceIn(20, 240)
        val lines = rows.coerceIn(4, 120)
        resizeJob?.cancel()
        if (cols == this.columns && lines == this.rows) return
        resizeJob = coroutineScope.launch(Dispatchers.IO) {
            delay(100)
            this@SshTerminalSession.columns = cols
            this@SshTerminalSession.rows = lines
            engine.resize(cols, lines)
            _revision.value++
            localPty?.resize(cols, lines)
            try {
                when (val active = channel) {
                    is ChannelShell -> active.setPtySize(cols, lines, 0, 0)
                    is ChannelExec -> active.setPtySize(cols, lines, 0, 0)
                    else -> Unit
                }
            } catch (_: Exception) { }
        }
    }

    private val _isInteractiveMode = MutableStateFlow(false)
    val isInteractiveMode: StateFlow<Boolean> = _isInteractiveMode.asStateFlow()

    @Volatile internal var isLocal = false
        private set
    @Volatile private var localPty: LocalPty? = null
    internal val isNewSession get() = lastConfig == null && !isLocal

    init {
        outputJob.start()
    }

    internal val isRunning: Boolean get() = when (_connectionState.value) {
        is TerminalConnectionState.Connected, is TerminalConnectionState.Connecting -> true
        else -> false
    }

    @Volatile internal var lastStop: SshStop? = null
        private set

    @Synchronized internal fun disconnectIfRemote(reason: SshStop = SshStop.MANUAL) {
        if (!isLocal && (isRunning || reconnectJob?.isActive == true)) stop(reason)
    }

    // Only an explicit choice in Terminal can start a tmux tab. Other callers keep the
    // standard shell, and changing settings cannot convert a live tab on a retry.
    @Synchronized internal fun connectTmux(config: ServerConfig, store: TmuxStore, target: TmuxTarget?) {
        if (!isNewSession || isRunning || !config.isSshConfigured || !store.enabled) return
        tmux = TmuxTab(store, target)
        connect(config)
    }

    @Synchronized internal fun openPlainShell() {
        val config = lastConfig ?: return
        if (!usesTmux || isRunning) return
        tmux = null // The bookmark remains available from the host picker.
        connect(config)
    }

    // A manual connection replaces the notification target. Automatic retries keep it.
    private val target = MutableStateFlow(Any())
    internal val disconnectTarget = target.asStateFlow()

    @Synchronized fun connect(config: ServerConfig) {
        if (isLocal) return // A phone tab never changes into an SSH destination.
        if (_connectionState.value is TerminalConnectionState.Connected ||
            (_connectionState.value is TerminalConnectionState.Connecting && _reconnectAttempt.value == 0)) return
        val previous = lastConfig
        if (usesTmux && previous != null && !config.sameSshAccount(previous)) return
        reconnectJob?.cancel()
        target.value = Any()
        keepConnected = true
        openConnection(config, 0)
    }

    private fun openConnection(config: ServerConfig, attempt: Int) {
        disconnectInternal()
        val token = generation.get()
        outputRun = token
        _reconnectAttempt.value = attempt
        lastStop = null
        tmuxUnavailable = false
        val persistent = tmux
        if (persistent != null && !persistent.store.enabled) {
            keepConnected = false
            _reconnectAttempt.value = 0
            _connectionState.value = TerminalConnectionState.Error(terminalText(
                "Aktifkan tmux lagi untuk melanjutkan sesi.", "Enable tmux again to resume this session."))
            return
        }
        if (!config.isSshConfigured) {
            keepConnected = false
            val message = terminalText("Lengkapi host, pengguna, dan kata sandi SSH di Setelan.",
                "Complete your SSH connection details in Settings.")
            _connectionState.value = TerminalConnectionState.Error(message)
            appendOutput("\u001B[31m[ERROR] $message\u001B[0m\n")
            return
        }

        if (lastConfig != config) recentIds.value = emptyList()
        lastConfig = config
        _connectionState.value = TerminalConnectionState.Connecting
        // The same foreground service owns the whole retry cycle, including backoff.
        if (attempt == 0) onConnectionRequested()
        appendOutput("\u001B[33mConnecting to ${config.sshUser}@${config.sshHost}:${config.sshPort}...\u001B[0m\n")
        connectJob = coroutineScope.launch(Dispatchers.IO) {
            var newSession: Session? = null
            try {
                val jsch = sshFactory()
                val trust = com.example.data.security.SshTrust.configure(jsch, coroutineContext[Job])
                newSession = jsch.getSession(config.sshUser, config.sshHost, config.sshPort)
                newSession.authenticate(jsch, config)
                newSession.userInfo = trust
                newSession.setConfig("StrictHostKeyChecking", "ask")
                SshConnectionPolicy.configureTerminal(newSession)
                synchronized(this@SshTerminalSession) {
                    if (generation.get() != token) return@launch
                    openingSession = newSession
                }
                ensureActive()
                newSession.connect(15000)
                ensureActive()

                val newChannel: SshChannel = if (persistent == null) {
                    (newSession.openChannel("shell") as ChannelShell).apply {
                        setPtyType("xterm-256color", columns, rows, 0, 0)
                    }
                } else {
                    openTmuxChannel(newSession, config, persistent)
                }
                // JSch's channel streams must be created before connect so its packet reader
                // is attached before the shell request starts sending the greeting.
                val newInput: InputStream = newChannel.inputStream
                val newOutput: OutputStream = newChannel.outputStream
                ensureActive()
                if (persistent != null) persistent.verify(config, newSession.hostKey.key, terminalText)
                newChannel.connect(10000)
                synchronized(this@SshTerminalSession) {
                    if (generation.get() != token) {
                        newSession.disconnect()
                        return@launch
                    }
                    openingSession = null
                    session = newSession
                    channel = newChannel
                    outputStream = newOutput
                    connectedAtNanos = System.nanoTime()
                    connectedAttempt = attempt
                    _reconnectAttempt.value = 0
                    _connectionState.value = TerminalConnectionState.Connected(config.sshHost, config.sshUser)
                    if (persistent == null && attempt > 0) appendOutput("\n[SSH] " + terminalText(
                        "Shell baru terbuka. Perintah sebelumnya tidak dikirim ulang.",
                        "New shell opened. Previous commands were not resent.") + "\n")
                }

                val bytes = ByteArray(8192)
                var failure: Exception? = null
                try {
                    while (isActive && generation.get() == token) {
                        val count = newInput.read(bytes)
                        if (count < 0) break
                        pendingOutput.send(Output(bytes.copyOf(count), token))
                    }
                } catch (error: Exception) {
                    ensureActive()
                    failure = error
                }
                // EOF can precede exit-status on a live channel. A closed channel cannot
                // deliver any more packets. Never turn a delayed normal exit into a retry.
                for (poll in 1..20) {
                    if (newChannel.exitStatus >= 0 || newChannel.isClosed || !newSession.isConnected) break
                    delay(50)
                }
                synchronized(this@SshTerminalSession) {
                    if (generation.get() != token) return@launch
                    finishRemote(config, newChannel.exitStatus, failure)
                }
            } catch (e: Exception) {
                newSession?.disconnect()
                synchronized(this@SshTerminalSession) {
                    if (generation.get() != token || e is kotlinx.coroutines.CancellationException) return@launch
                    openingSession = null
                    tmuxUnavailable = (e as? TmuxFailure)?.unavailable == true
                    val errMsg = e.localizedMessage ?: terminalText("Koneksi SSH gagal.", "SSH connection failed.")
                    appendOutput("\u001B[31m[CONNECTION FAILED] $errMsg\u001B[0m\n")
                    disconnectInternal()
                    if (e is TmuxFailure || !SshConnectionPolicy.canRetry(e) || !scheduleReconnect(config, attempt + 1)) {
                        keepConnected = false
                        _reconnectAttempt.value = 0
                        _connectionState.value = TerminalConnectionState.Error(errMsg)
                    }
                }
            }
        }
    }

    // Keep the branch type public: inferring the common superclass of ChannelShell and
    // ChannelExec emits a checkcast to JSch's package-private ChannelSession at runtime.
    private suspend fun openTmuxChannel(transport: Session, config: ServerConfig, tab: TmuxTab): SshChannel {
        val hostKey = transport.hostKey.key
        tab.verify(config, hostKey, terminalText)
        // A timeout or interrupted probe is a transport error, not evidence of a missing package.
        val available = supportsTmux(transport)
        if (!transport.isConnected) throw java.io.IOException("SSH disconnected")
        if (!available) throw TmuxFailure(terminalText(
            "tmux tidak tersedia untuk akun SSH ini.", "tmux unavailable for this SSH account."), unavailable = true)
        val job = kotlinx.coroutines.currentCoroutineContext()
        val command = synchronized(tab) {
            job.ensureActive()
            tab.prepare(config, hostKey, terminalText)
        }
        appendOutput("[tmux] " + terminalText("Membuka sesi…\n", "Opening session…\n"))
        return (transport.openChannel("exec") as ChannelExec).apply {
            setPty(true)
            setPtyType("xterm-256color", columns, rows, 0, 0)
            setCommand(command)
        }
    }

    @Synchronized internal fun startLocal(home: java.io.File, factory: (java.io.File, Int, Int) -> LocalPty) {
        if (lastConfig != null || _connectionState.value is TerminalConnectionState.Connected ||
            _connectionState.value is TerminalConnectionState.Connecting) return
        disconnectInternal()
        val token = generation.get()
        keepConnected = false
        reconnectJob?.cancel()
        isLocal = true
        outputRun = token
        recentIds.value = emptyList()
        _connectionState.value = TerminalConnectionState.Connecting
        onConnectionRequested()
        clearBuffer()
        appendOutput("\u001b[94mSecurity GenZxID\u001b[0m  /  Android sh\n\n")
        readJob = coroutineScope.launch(Dispatchers.IO) {
            var failure: Throwable? = null
            try {
                factory(home, columns, rows).use { device ->
                    synchronized(this@SshTerminalSession) {
                        if (generation.get() != token) return@launch
                        localPty = device
                        device.resize(columns, rows)
                        _connectionState.value = TerminalConnectionState.Connected("android", "phone")
                    }
                    val buffer = ByteArray(8192)
                    while (isActive && generation.get() == token) {
                        val count = device.read(buffer)
                        if (count < 0) break
                        if (count > 0 && generation.get() == token) pendingOutput.send(Output(buffer.copyOf(count), token))
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                failure = error
            } catch (error: LinkageError) {
                failure = error
            } finally {
                synchronized(this@SshTerminalSession) {
                    if (generation.compareAndSet(token, token + 1)) {
                        localPty = null
                        readJob = null
                        if (failure == null) {
                            _connectionState.value = TerminalConnectionState.Disconnected
                            appendOutput("\n[Android shell closed]\n")
                        } else {
                            val message = "Terminal HP: ${failure.message ?: "PTY unavailable"}"
                            _connectionState.value = TerminalConnectionState.Error(message)
                            appendOutput("\n$message\n")
                        }
                    }
                }
            }
        }
    }

    // A command approved in Chat belongs only to the original connection attempt.
    internal suspend fun sendWhenConnected(command: String): Boolean {
        val token = generation.get()
        val state = connectionState.first { it !is TerminalConnectionState.Connecting }
        return synchronized(this) {
            // An attached pane may be running an editor or a password prompt.
            if (isLocal || usesTmux || token != generation.get() || state !is TerminalConnectionState.Connected ||
                channel?.isConnected != true) return@synchronized false
            sendCommand(command)
            true
        }
    }

    fun sendCommand(command: String) {
        if (!isLocal) {
            val firstWord = command.trim().substringBefore(' ')
            if (firstWord.length in 2..12) _title.value = firstWord
        }
        if (localPty != null || channel?.isConnected == true) sendRawBytes((command + "\r").toByteArray())
        else appendOutput("\n[Terminal disconnected]\n")
    }

    fun sendRawBytes(bytes: ByteArray) {
        val token = generation.get()
        if (token != outputRun || _connectionState.value !is TerminalConnectionState.Connected) return
        if (localPty != null || (outputStream != null && channel?.isConnected == true)) {
            pendingInput.trySend(Input(token, bytes))
        }
    }

    fun sendKeyUp() = sendRawBytes(byteArrayOf(0x1B, '['.code.toByte(), 'A'.code.toByte()))
    fun sendKeyDown() = sendRawBytes(byteArrayOf(0x1B, '['.code.toByte(), 'B'.code.toByte()))
    fun sendKeyRight() = sendRawBytes(byteArrayOf(0x1B, '['.code.toByte(), 'C'.code.toByte()))
    fun sendKeyLeft() = sendRawBytes(byteArrayOf(0x1B, '['.code.toByte(), 'D'.code.toByte()))
    fun sendKeyEsc() = sendRawBytes(byteArrayOf(0x1B))
    fun sendKeyTab() = sendRawBytes(byteArrayOf(0x09))
    fun sendKeyEnter() = sendRawBytes(byteArrayOf(0x0D)) // Enter (\r, Carriage Return)
    fun sendKeyCtrlC() = sendRawBytes(byteArrayOf(0x03)) // Ctrl+C (Interrupt)
    fun sendKeyCtrlO() = sendRawBytes(byteArrayOf(0x0F)) // Ctrl+O (Nano Write Out / Save)
    fun sendKeyCtrlX() = sendRawBytes(byteArrayOf(0x18)) // Ctrl+X (Nano Exit)
    fun sendKeyAlt() = sendRawBytes(byteArrayOf(0x1B, 0x1B))

    fun sendKeyCtrl(char: Char) {
        val upper = char.uppercaseChar()
        if (upper in 'A'..'Z') {
            val byteVal = (upper.code - 64).toByte()
            sendRawBytes(byteArrayOf(byteVal))
        }
    }

    fun clearBuffer() {
        engine.clear()
        _revision.value++
        _isInteractiveMode.value = false
    }

    private fun appendOutput(newText: String) {
        pendingOutput.trySend(Output(newText.replace("\n", "\r\n").toByteArray(Charsets.UTF_8), outputRun))
    }

    @Synchronized fun disconnect() = stop(SshStop.MANUAL)

    private fun stop(reason: SshStop) {
        lastStop = reason
        keepConnected = false
        reconnectJob?.cancel()
        _reconnectAttempt.value = 0
        disconnectInternal()
        _connectionState.value = TerminalConnectionState.Disconnected
        if (isLocal) appendOutput("\n[Android shell closed]\n")
        else appendOutput("\n[SSH] " + if (usesTmux) terminalText(
            "Koneksi ditutup. Sesi tmux yang masih berjalan bisa dilanjutkan.\n",
            "Disconnected. You can resume tmux if the session is still running.\n") else terminalText(
            "Koneksi ditutup. Sambung ulang membuka shell baru.\n", "Disconnected. Reconnecting opens a new shell.\n"))
    }

    // Called under the session lock by the first reader or writer to observe the drop.
    private fun finishRemote(config: ServerConfig, exit: Int, failure: Exception?) {
        disconnectInternal()
        if (exit >= 0) {
            keepConnected = false
            lastStop = SshStop.EXIT
            // tmux returns zero both on detach and when its last shell ends. Neither
            // event should trigger a retry or deletion of a potentially live bookmark.
            val message = when {
                !usesTmux -> terminalText("Shell selesai (exit $exit).", "Shell exited (exit $exit).")
                exit == 0 -> terminalText("tmux dilepas atau sesi selesai.", "tmux detached or the session ended.")
                else -> terminalText("tmux gagal (exit $exit). Sesi mungkin sudah berakhir. Buka tab baru untuk memulai lagi.",
                    "tmux failed (exit $exit). The session may have ended. Open a new tab to start again.")
            }
            _connectionState.value = if (usesTmux && exit != 0) TerminalConnectionState.Error(message)
                else TerminalConnectionState.Disconnected
            appendOutput("\n[SSH] $message\n")
            return
        }
        // JSch uses -1 when the server supplied no exit-status, including transport loss.
        val message = terminalText("Koneksi SSH terputus tanpa status keluar.", "SSH connection lost without an exit status.")
        appendOutput("\n[SSH] $message\n")
        val connectedMillis = (System.nanoTime() - connectedAtNanos) / 1_000_000
        val attempt = SshConnectionPolicy.nextRetryAfterDrop(connectedAttempt, connectedMillis)
        if ((failure != null && !SshConnectionPolicy.canRetry(failure)) || !scheduleReconnect(config, attempt)) {
            keepConnected = false
            _reconnectAttempt.value = 0
            _connectionState.value = TerminalConnectionState.Error(message)
        }
        onUnexpectedLoss()
    }

    private fun scheduleReconnect(config: ServerConfig, attempt: Int): Boolean {
        if (!keepConnected || tmux?.store?.enabled == false) return false
        // A transport that failed while Android lost its route should wait rather
        // than exhausting the final attempt in airplane mode.
        val retryNumber = if (network.state.value?.online == false) 1 else attempt
        val wait = SshConnectionPolicy.retryDelay(retryNumber) ?: return false
        _reconnectAttempt.value = retryNumber
        _connectionState.value = TerminalConnectionState.Connecting
        val retry = terminalText("Menyambung ulang", "Reconnecting")
        appendOutput("\n[SSH] $retry ($retryNumber/${SshConnectionPolicy.MAX_RETRIES})…\n")
        val token = generation.get()
        reconnectJob = coroutineScope.launch {
            network.awaitRetry(wait)
            synchronized(this@SshTerminalSession) {
                if (isActive && keepConnected && generation.get() == token) openConnection(config, retryNumber)
            }
        }
        return true
    }

    @Synchronized private fun disconnectInternal() {
        generation.incrementAndGet()
        connectJob?.cancel()
        connectJob = null
        localPty = null // The reader releases the PTY in use{} after its bounded read returns.
        readJob?.cancel()
        readJob = null
        val oldChannel = channel
        val oldSession = session ?: openingSession
        channel = null
        outputStream = null
        session = null
        openingSession = null
        // JSch can write a close packet. Never do this on the activity's onStop thread.
        // The owner scope may be cancelled immediately after destroy().
        if (oldSession != null) CoroutineScope(Dispatchers.IO).launch {
            try { oldChannel?.disconnect() } catch (_: Exception) { }
            try { oldSession.disconnect() } catch (_: Exception) { }
        }
    }

    @Synchronized fun destroy() {
        keepConnected = false
        reconnectJob?.cancel()
        resizeJob?.cancel()
        disconnectInternal()
        _reconnectAttempt.value = 0
        _connectionState.value = TerminalConnectionState.Disconnected
        pendingOutput.close()
        outputJob.cancel()
        pendingInput.close()
        inputJob.cancel()
    }
}
