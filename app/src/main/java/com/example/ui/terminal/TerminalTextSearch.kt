package com.example.ui.terminal

import com.example.data.ssh.TerminalEngine
import com.termux.terminal.WcWidth

data class TerminalMatch(val row: Int, val startColumn: Int, val endColumn: Int)

object TerminalTextSearch {
    fun find(engine: TerminalEngine, query: String): List<TerminalMatch> = synchronized(engine.lock) {
        if (query.isBlank()) return@synchronized emptyList()
        val emulator = engine.emulator
        val matches = mutableListOf<TerminalMatch>()
        for (row in -emulator.screen.activeTranscriptRows until emulator.mRows) {
            val text = emulator.screen.getSelectedText(0, row, emulator.mColumns - 1, row)
            var offset = text.indexOf(query, ignoreCase = true)
            var index = 0
            var column = 0
            while (offset >= 0) {
                // Matches never overlap, so each code point only needs one width lookup.
                while (index < offset) {
                    val point = text.codePointAt(index)
                    index += Character.charCount(point)
                    column += WcWidth.width(point).coerceAtLeast(0)
                }
                val start = column
                while (index < offset + query.length) {
                    val point = text.codePointAt(index)
                    index += Character.charCount(point)
                    column += WcWidth.width(point).coerceAtLeast(0)
                }
                matches.add(TerminalMatch(row, start, (column - 1).coerceAtLeast(start)))
                if (matches.size >= 1000) return@synchronized matches
                offset = text.indexOf(query, offset + query.length, ignoreCase = true)
            }
        }
        matches
    }
}
