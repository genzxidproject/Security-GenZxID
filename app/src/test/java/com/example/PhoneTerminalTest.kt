package com.example

import com.example.data.model.ServerConfig
import com.example.data.ssh.LocalPty
import com.example.data.ssh.SshTerminalManager
import com.example.data.ssh.TerminalConnectionState
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

/** Only the transport is replaced. Production input, reader and emulator remain in use. */
internal class TestPty : LocalPty {
    val output = Channel<ByteArray>(Channel.UNLIMITED)
    val input = Channel<ByteArray>(Channel.UNLIMITED)
    val closes = AtomicInteger()
    @Volatile var size = 0 to 0
    init { output.trySend("phone@android$ ".toByteArray()) }
    override suspend fun read(buffer: ByteArray): Int {
        val bytes = output.receiveCatching().getOrNull() ?: return -1
        bytes.copyInto(buffer)
        return bytes.size
    }
    override suspend fun write(bytes: ByteArray) {
        input.send(bytes)
        output.trySend(if (bytes.contentEquals(byteArrayOf(13))) "\r\nfixture.txt\r\nphone@android$ ".toByteArray() else bytes)
    }
    override fun resize(columns: Int, rows: Int) { size = columns to rows }
    override fun close() { closes.incrementAndGet() }
}

internal fun SshTerminalManager.withTestPty() = apply { localFactory = { _, _, _ -> TestPty() } }
internal fun SshTerminalManager.openTestPty() {
    startLocal(File("fixture-home"))
    runBlocking { withTimeout(5000) { activeSession.value.connectionState.first { it is TerminalConnectionState.Connected } } }
}

class PhoneTerminalTest {
    private fun withManager(check: suspend SshTerminalManager.() -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val manager = SshTerminalManager(scope)
        try { withTimeout(5000) { manager.check() } } finally { manager.destroy(); scope.cancel() }
    }

    @Test fun rawKeysResizeAndEofBelongToOneTab() = withManager {
        val one = TestPty()
        val two = TestPty()
        val devices = listOf(one, two).iterator()
        localFactory = { _, _, _ -> devices.next() }
        openTestPty()
        val firstTab = activeSession.value
        firstTab.resize(95, 36)
        sendKeyCtrlC()
        sendKeyUp()
        sendRawBytes("café".toByteArray())
        createSession()
        openTestPty()
        sendCommand("pwd")
        assertArrayEquals(byteArrayOf(3), one.input.receive())
        assertArrayEquals("\u001b[A".toByteArray(), one.input.receive())
        assertArrayEquals("café".toByteArray(), one.input.receive())
        assertArrayEquals("pwd\r".toByteArray(), two.input.receive())
        while (one.size != (95 to 36)) delay(5)
        one.output.close()
        firstTab.connectionState.first { it is TerminalConnectionState.Disconnected }
        assertTrue(firstTab.isLocal && !firstTab.isNewSession)
        assertEquals(1, one.closes.get())
        assertTrue(activeSession.value.connectionState.value is TerminalConnectionState.Connected)
        closeSession(1)
        while (two.closes.get() == 0) delay(5)
        assertEquals(1, two.closes.get())
    }

    @Test fun missingSshNeverInvokesPhoneOrReturnsInventedOutput() = withManager {
        val phone = TestPty()
        localFactory = { _, _, _ -> phone }
        openTestPty()
        val result = executeCommand(ServerConfig(), "pwd")
        assertTrue(result.isFailure)
        assertTrue(phone.input.tryReceive().isFailure)
        assertNull(activeSession.value.lastConfig)
    }

    @Test fun missingNativeLibraryAllowsManualRetryAndCleanShutdown() = withManager {
        localFactory = { _, _, _ -> throw UnsatisfiedLinkError("missing test library") }
        startLocal(File("fixture-home"))
        activeSession.value.connectionState.first { it is TerminalConnectionState.Error }
        val retry = TestPty()
        localFactory = { _, _, _ -> retry }
        openTestPty()
        destroy()
        while (retry.closes.get() == 0) delay(5)
        assertEquals(1, retry.closes.get())
    }

    @Test fun lateOpeningCannotReplaceOrCloseTheNextShell() = withManager {
        val old = TestPty()
        val current = TestPty()
        val opening = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        localFactory = { _, _, _ ->
            opening.complete(Unit)
            runBlocking { withTimeout(4000) { release.await() } }
            old
        }
        startLocal(File("fixture-home"))
        opening.await()
        disconnect()
        localFactory = { _, _, _ -> current }
        openTestPty()
        release.complete(Unit)
        while (old.closes.get() == 0) delay(5)
        sendKeyEnter()
        assertArrayEquals(byteArrayOf(13), current.input.receive())
        assertTrue(old.input.tryReceive().isFailure)
        assertEquals(0, current.closes.get())
    }
}
