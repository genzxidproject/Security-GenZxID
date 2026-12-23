package com.example.data.ssh

import com.example.data.preferences.TerminalPalette
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSessionClient
import com.termux.terminal.TextStyle
import java.lang.reflect.Proxy

/** All emulator access is guarded by this object; network writes only enqueue bytes. */
class TerminalEngine(private val send: (ByteArray) -> Unit) {
    companion object {
        const val BACKGROUND = 0xFF101624.toInt()
        const val FOREGROUND = 0xFFD5DEED.toInt()
        const val ACCENT = 0xFF91BDFF.toInt()
    }
    val lock: Any get() = this
    private val client = Proxy.newProxyInstance(
        TerminalSessionClient::class.java.classLoader,
        arrayOf(TerminalSessionClient::class.java)
    ) { _, method, _ -> if (method.name == "getTerminalCursorStyle") 0 else null } as TerminalSessionClient

    val emulator = TerminalEmulator(object : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) = send(data.copyOfRange(offset, offset + count))
        override fun titleChanged(oldTitle: String?, newTitle: String?) {}
        override fun onCopyTextToClipboard(text: String?) {}
        override fun onPasteTextFromClipboard() {}
        override fun onBell() {}
        override fun onColorsChanged() {}
    }, 80, 24, 2000, client)

    private var theme = TerminalPalette.HERMES
    init { palette() }

    internal fun applyPalette(value: TerminalPalette) = synchronized(lock) {
        if (theme != value) {
            theme = value
            palette()
        }
    }

    private fun palette() {
        val colors = if (theme.light) longArrayOf(
            0xff222736, 0xff9f1d32, 0xff096437, 0xff795300, 0xff2456ad, 0xff753b99, 0xff006371, 0xff4b5666,
            0xff606676, 0xffbc2343, 0xff05713c, 0xff805600, 0xff1f5ab5, 0xff824696, 0xff006e80, 0xff333b47
        ) else longArrayOf(
            0xff293349, 0xffff8591, 0xff81daa6, 0xffefc882, 0xff82b6ff, 0xffc0a2ff, 0xff80daef, 0xffd5deed,
            0xff8996ad, 0xffffacb4, 0xff93efd4, 0xffffde9d, 0xffa6caff, 0xffd3beff, 0xffa4e9fa, 0xfff5f8ff
        )
        fun set(index: Int, value: Int) {
            emulator.mColors.setDefault(index, value)
        }
        colors.forEachIndexed { index, value -> set(index, value.toInt()) }
        set(TextStyle.COLOR_INDEX_FOREGROUND, theme.ink)
        set(TextStyle.COLOR_INDEX_BACKGROUND, theme.background)
        set(TextStyle.COLOR_INDEX_CURSOR, theme.cursor)
    }

    fun append(bytes: ByteArray) = synchronized(this) { emulator.append(bytes, bytes.size) }
    fun resize(columns: Int, rows: Int) = synchronized(this) { emulator.resize(columns, rows) }
    fun clear() = synchronized(this) {
        emulator.reset()
        append("\u001b[2J\u001b[H\u001b[3J".toByteArray())
        palette()
    }
    fun paste(text: String) = synchronized(this) { emulator.paste(text) }
    fun key(code: Int, modifiers: Int = 0) = synchronized(this) {
        com.termux.terminal.KeyHandler.getCode(code, modifiers,
            emulator.isCursorKeysApplicationMode, emulator.isKeypadApplicationMode)?.let { send(it.toByteArray()) }
    }
}
