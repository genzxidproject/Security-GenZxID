package com.example

import com.example.ui.terminal.TerminalShortcut
import com.example.ui.terminal.TerminalShortcutStore
import com.example.ui.terminal.moveShortcut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TerminalShortcutOrderTest {
    @Test fun defaultAndMigratedLayoutsIncludeEveryShortcutOnce() {
        val defaults = TerminalShortcutStore.decode(null)
        assertEquals(TerminalShortcut.INTERRUPT, defaults.first())
        assertEquals(15, defaults.map { it.id }.distinct().size)
        assertEquals(listOf("ctrl_c", "menu", "compose", "paste", "search", "snippets"),
            defaults.filterNot { it.extra }.map { it.id })
        val migrated = TerminalShortcutStore.decode("tab,old_id,tab,ctrl_c,,paste")
        assertEquals(listOf("tab", "ctrl_c", "paste"), migrated.take(3).map { it.id })
        assertEquals(defaults.size, migrated.size)
        assertEquals(defaults.toSet(), migrated.toSet())
    }

    @Test fun movingInEitherDirectionPreservesTheOtherKeysAndTheOriginalOrder() {
        val original = TerminalShortcut.entries
        val moved = original.moveShortcut(original.lastIndex, 0)
        assertEquals(TerminalShortcut.SNIPPETS, moved.first())
        assertEquals(original.dropLast(1), moved.drop(1))
        assertEquals(original, moved.moveShortcut(0, moved.lastIndex))
        assertSame(original, original.moveShortcut(0, -1))
        assertSame(original, original.moveShortcut(0, original.size))
    }
}
