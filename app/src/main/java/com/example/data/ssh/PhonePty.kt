package com.example.data.ssh

import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay

internal interface LocalPty : Closeable {
    suspend fun read(buffer: ByteArray): Int
    suspend fun write(bytes: ByteArray)
    fun resize(columns: Int, rows: Int)
}

/** One interactive Android shell per tab. The session's IO reader is the sole owner of close(). */
internal class PhonePty(home: File, columns: Int, rows: Int) : LocalPty {
    companion object {
        init { System.loadLibrary("phone_pty") }
    }

    private external fun spawn(home: String, columns: Int, rows: Int): Long
    private external fun receive(fd: Int, buffer: ByteArray): Int
    private external fun transmit(fd: Int, bytes: ByteArray, offset: Int): Int
    private external fun setSize(fd: Int, columns: Int, rows: Int)
    private external fun release(fd: Int, pid: Int)

    private val handle: Long
    private var closed = false
    init {
        if (!home.isDirectory && !home.mkdirs() && !home.isDirectory) throw IOException("Cannot open HOME")
        handle = spawn(home.absolutePath, columns, rows)
    }

    override suspend fun read(buffer: ByteArray) = receive(handle.toInt(), buffer)

    override suspend fun write(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            val count = synchronized(this) {
                if (closed) return
                transmit(handle.toInt(), bytes, offset)
            }
            if (count == 0) delay(8) else offset += count
        }
    }

    @Synchronized override fun resize(columns: Int, rows: Int) {
        if (!closed) setSize(handle.toInt(), columns, rows)
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        release(handle.toInt(), (handle ushr 32).toInt())
    }
}
