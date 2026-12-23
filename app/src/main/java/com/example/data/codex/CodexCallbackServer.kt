package com.example.data.codex

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Catches the OAuth redirect to http://localhost:1455/auth/callback on this phone, like the Codex
 * CLI does on a computer. Listens on loopback only, answers one callback and closes. If the port is
 * taken or the system pauses the app, the user can still paste the callback URL by hand.
 */
internal class CodexCallbackServer(private val port: Int = CodexAuthClient.CALLBACK_PORT) {
    private val sockets = mutableListOf<ServerSocket>()

    /** Binds before the browser opens so the redirect cannot arrive too early. */
    fun open() {
        val addresses = listOf(InetAddress.getByName("127.0.0.1"), InetAddress.getByName("::1"))
        for (address in addresses) {
            runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(address, port), 4)
                }
            }.onSuccess { synchronized(sockets) { sockets += it } }
        }
        if (synchronized(sockets) { sockets.isEmpty() }) {
            throw IOException("Port $port sedang dipakai aplikasi lain. Tempel URL callback secara manual.")
        }
    }

    /** Returns the callback URL with its query. Cancelling the caller closes every socket. */
    suspend fun await(): String = try {
        coroutineScope {
            val listeners = synchronized(sockets) { sockets.toList() }.map { socket -> async(Dispatchers.IO) { listen(socket) } }
            select { listeners.forEach { listener -> listener.onAwait { it } } }.also { listeners.forEach { it.cancel() } }
        }
    } finally {
        close()
    }

    fun close() = synchronized(sockets) {
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    private suspend fun listen(server: ServerSocket): String {
        while (true) {
            val client = acceptCancellable(server)
            val target = client.use { socket -> respond(socket) }
            if (target != null) return "http://localhost:$port$target"
        }
    }

    private suspend fun acceptCancellable(server: ServerSocket): Socket = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { server.close() } }
        try {
            continuation.resumeWith(Result.success(server.accept()))
        } catch (e: SocketException) {
            continuation.resumeWith(Result.failure(IOException("Penerima login ditutup.", e)))
        }
    }

    // Reads only the request line. Anything other than the callback path gets a 404 and is ignored.
    private fun respond(socket: Socket): String? {
        socket.soTimeout = 5_000
        val line = runCatching {
            val input = socket.getInputStream()
            val bytes = StringBuilder()
            while (bytes.length < 8192) {
                val next = input.read()
                if (next < 0 || next == '\n'.code) break
                bytes.append(next.toChar())
            }
            bytes.toString().trim()
        }.getOrDefault("")
        val target = line.split(' ').getOrNull(1).orEmpty()
        val callback = line.startsWith("GET ") && target.startsWith("/auth/callback")
        val html = if (callback) PAGE_DONE else PAGE_MISSING
        val status = if (callback) "200 OK" else "404 Not Found"
        runCatching {
            socket.getOutputStream().apply {
                write(("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n" +
                    "Connection: close\r\nContent-Length: ${html.toByteArray().size}\r\n\r\n$html").toByteArray())
                flush()
            }
        }
        return target.takeIf { callback }
    }

    private companion object {
        const val PAGE_DONE = "<!doctype html><meta name=viewport content='width=device-width'><title>Hermes Home</title>" +
            "<body style='font-family:sans-serif;background:#101624;color:#d5deed;display:grid;place-items:center;height:90vh;text-align:center'>" +
            "<div><h2>Login ChatGPT diterima</h2><p>Kembali ke Hermes Home untuk menyelesaikan.</p></div>"
        const val PAGE_MISSING = "<!doctype html><title>Hermes Home</title><p>Not found</p>"
    }
}
