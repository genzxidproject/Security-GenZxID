package com.example.ui.terminal

import android.content.Context
import android.view.KeyEvent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.ui.i18n.tr

// Declaration order is the factory layout. Only the stable IDs are persisted.
internal enum class TerminalShortcut(
    val id: String,
    val keyLabel: String? = null,
    val extra: Boolean = false,
    val code: Int? = null
) {
    INTERRUPT("ctrl_c", "Ctrl+C"),
    MENU("menu"), COMPOSE("compose"), PASTE("paste"), SEARCH("search"),
    REVERSE_TAB("shift_tab", "Shift+Tab", true), CTRL("ctrl", "Ctrl", true),
    ESC("esc", "Esc", true, KeyEvent.KEYCODE_ESCAPE),
    LEFT("left", "←", true, KeyEvent.KEYCODE_DPAD_LEFT),
    UP("up", "↑", true, KeyEvent.KEYCODE_DPAD_UP),
    DOWN("down", "↓", true, KeyEvent.KEYCODE_DPAD_DOWN),
    RIGHT("right", "→", true, KeyEvent.KEYCODE_DPAD_RIGHT),
    ALT("alt", "Alt", true), TAB("tab", "Tab", true, KeyEvent.KEYCODE_TAB),
    SNIPPETS("snippets");

    fun icon(searching: Boolean = false): ImageVector? = when (this) {
        MENU -> Icons.Default.MoreHoriz
        COMPOSE -> Icons.Default.Edit
        PASTE -> Icons.Default.ContentPaste
        SEARCH -> if (searching) Icons.Default.Refresh else Icons.Default.Search
        SNIPPETS -> Icons.Default.DataObject
        else -> null
    }

    @Composable
    fun label(searching: Boolean = false): String = when (this) {
        MENU -> tr("Menu terminal", "Terminal menu")
        COMPOSE -> tr("Susun perintah", "Compose command")
        PASTE -> tr("Tempel", "Paste")
        SEARCH -> if (searching) tr("Perbarui pencarian", "Refresh search") else tr("Cari output", "Search output")
        SNIPPETS -> tr("Perintah tersimpan", "Saved commands")
        LEFT -> tr("Panah kiri", "Left arrow")
        RIGHT -> tr("Panah kanan", "Right arrow")
        UP -> tr("Panah atas", "Up arrow")
        DOWN -> tr("Panah bawah", "Down arrow")
        else -> checkNotNull(keyLabel)
    }
}

internal fun List<TerminalShortcut>.moveShortcut(from: Int, to: Int): List<TerminalShortcut> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

internal class TerminalShortcutStore(context: Context) {
    private val prefs = context.getSharedPreferences("terminal_shortcuts", Context.MODE_PRIVATE)

    fun read(): List<TerminalShortcut> = decode(prefs.getString("order", null))

    fun save(order: List<TerminalShortcut>) {
        prefs.edit().putString("order", order.joinToString(",") { it.id }).apply()
    }

    companion object {
        fun decode(ids: String?): List<TerminalShortcut> {
            val known = TerminalShortcut.entries.associateBy { it.id }
            val saved = ids.orEmpty().split(',').mapNotNull(known::get)
            // Keep new or previously hidden shortcuts reachable after upgrades.
            return (saved + TerminalShortcut.entries).distinct()
        }
    }
}
