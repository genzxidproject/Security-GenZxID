package com.example.data.preferences

internal enum class TerminalPalette(
    val id: String, val label: String, backgroundRgb: Int, inkRgb: Int, cursorRgb: Int,
    val light: Boolean = false
) {
    HERMES("hermes", "Hermes", 0x101624, 0xD5DEED, 0x91BDFF),
    PAPER("paper", "Paper", 0xEDF3FF, 0x172C48, 0x2152B9, true),
    OLED("oled", "OLED", 0x000000, 0xECEEF4, 0x67C4FF),
    PLUM("plum", "Plum", 0x20192E, 0xF1DCFF, 0xD6A6FF),
    SAND("sand", "Sand", 0xFFF4DB, 0x3A2A23, 0x975020, true),
    OCEAN("ocean", "Ocean", 0x08242E, 0xDDF6FA, 0x60DCEC);

    val background = backgroundRgb or 0xff000000.toInt()
    val ink = inkRgb or 0xff000000.toInt()
    val cursor = cursorRgb or 0xff000000.toInt()

    companion object {
        fun from(id: String) = entries.firstOrNull { it.id == id } ?: HERMES
    }
}
