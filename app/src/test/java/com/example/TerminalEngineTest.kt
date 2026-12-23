package com.example

import com.example.data.ssh.TerminalEngine
import com.termux.terminal.TextStyle
import org.junit.Assert.*
import org.junit.Test

class TerminalEngineTest {
    private fun TerminalEngine.feed(text: String) = append(text.toByteArray())

    @Test fun colorResetIsPerSessionAndBackTabSendsTheShiftSequence() {
        var input = ""
        val first = TerminalEngine { input = it.decodeToString() }
        val second = TerminalEngine {}
        val theme = com.example.data.preferences.TerminalPalette.PAPER
        first.applyPalette(theme)
        first.feed("\u001b]111\u0007")
        second.clear()
        assertEquals(theme.background, first.emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND])
        assertEquals(TerminalEngine.BACKGROUND, second.emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND])
        first.key(android.view.KeyEvent.KEYCODE_TAB, com.termux.terminal.KeyHandler.KEYMOD_SHIFT)
        assertEquals("\u001b[Z", input)
    }

    @Test fun recentCommandsIgnoreUnsubmittedLinesUnknownArgumentsAndEditorOutput() {
        val engine = TerminalEngine {}
        val saved = com.example.data.model.CustomSnippet.getDefaultSnippets()
        fun recent() = com.example.ui.terminal.recentCommands(engine, saved, emptyList()).map { it.command }
        engine.feed("demo@server:~$ ls\r\n$ docker ps\r\n$ ls\r\n$ echo private-input\r\nPassword: pwd\r\n$ uptime")
        assertEquals(listOf("ls", "docker ps"), recent())
        engine.feed("\r\n$ ")
        assertEquals(listOf("uptime", "ls", "docker ps"), recent())
        engine.feed("\u001b[?1049h$ pwd\r\n")
        assertEquals(emptyList<String>(), recent())
    }

    @Test fun decoratedPromptOnlyMatchesCompleteKnownCommands() {
        val engine = TerminalEngine {}
        engine.resize(80, 24)
        engine.feed("\u001b[32mdemo@lab\u001b[0m ~ ➜ ls\r\n")
        engine.feed("demo@lab ~/src ➜  git status\r\ndemo@lab ~ ➜ ls private\r\n")
        engine.feed("output ➜ pwd\r\n➜ date\r\ndemo@lab ~ ➜ uptime")
        val recent = com.example.ui.terminal.recentCommands(engine, emptyList(), emptyList())
        assertEquals(listOf("git status", "ls"), recent.map { it.command })
    }

    @Test fun columnsTabsAndCrLfStayAligned() {
        val engine = TerminalEngine {}
        engine.resize(80, 24)
        engine.feed("Name\tSize\r\nroot\t12G\r\nhome\t44G")
        val lines = engine.emulator.screen.transcriptText.lines()
        assertEquals("Name    Size", lines[0])
        assertEquals("root    12G", lines[1])
        assertEquals("home    44G", lines[2])
    }

    @Test fun splitUtf8WideAndCombiningCharactersKeepCellPositions() {
        val engine = TerminalEngine {}
        "界e\u0301🙂".toByteArray().forEach { engine.append(byteArrayOf(it)) }
        assertEquals(5, engine.emulator.cursorCol)
        assertTrue(engine.emulator.screen.transcriptText.contains("界e\u0301🙂"))
    }

    @Test fun fullLineFollowedByCrLfDoesNotInsertBlankLine() {
        val engine = TerminalEngine {}
        engine.resize(5, 4)
        engine.feed("12345\r\nabc")
        assertEquals("12345\nabc", engine.emulator.screen.transcriptText.trimEnd())
    }

    @Test fun alternateScreenRestoresShellAndResizeKeepsHistory() {
        val engine = TerminalEngine {}
        engine.feed("root@server:~$ ")
        engine.feed("\u001b[?1049h\u001b[2J\u001b[Hnano")
        assertTrue(engine.emulator.isAlternateBufferActive)
        engine.feed("\u001b[?1049l")
        assertTrue(engine.emulator.screen.transcriptText.contains("root@server"))
        repeat(60) { engine.feed("\r\nrow-$it") }
        engine.resize(40, 10)
        engine.resize(80, 24)
        val output = engine.emulator.screen.transcriptText
        assertTrue(output.contains("row-0"))
        assertTrue(output.contains("row-59"))
    }

    @Test fun ansiTrueColorAndBracketedPasteAreSupported() {
        val sent = java.io.ByteArrayOutputStream()
        val engine = TerminalEngine { sent.write(it) }
        engine.feed("\u001b[38;2;12;34;56mA\u001b[0m\u001b[?2004h")
        assertEquals(0xff0c2238.toInt(), TextStyle.decodeForeColor(engine.emulator.screen.getStyleAt(0, 0)))
        engine.paste("echo hello")
        assertEquals("\u001b[200~echo hello\u001b[201~", sent.toString("UTF-8"))
    }
}
