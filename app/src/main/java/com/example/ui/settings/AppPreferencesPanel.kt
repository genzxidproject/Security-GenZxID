package com.example.ui.settings

import com.example.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Language
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.example.data.preferences.AppPreferences
import com.example.data.ssh.SshBackgroundPolicy
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.R
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.tr

@Composable
fun AppPreferencesPanel(value: AppPreferences, onChange: (AppPreferences) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PreferencesHeading()
        AppearancePreferences(value, onChange)
        TerminalPreferences(value, onChange)
        ChatPreferences(value, onChange)
        ResetPreferences(onChange)
    }
}

internal fun LazyListScope.appPreferenceItems(value: AppPreferences, onChange: (AppPreferences) -> Unit) {
    item(key = "preferences_heading", contentType = "preferences_heading") { PreferencesHeading() }
    item(key = "appearance", contentType = "appearance") { AppearancePreferences(value, onChange) }
    item(key = "terminal_preferences", contentType = "terminal_preferences") { TerminalPreferences(value, onChange) }
    item(key = "chat_preferences", contentType = "chat_preferences") { ChatPreferences(value, onChange) }
    item(key = "reset_preferences", contentType = "reset_preferences") { ResetPreferences(onChange) }
}

@Composable
private fun PreferencesHeading() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(tr("Pengaturan aplikasi", "App preferences"), color = TextPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(tr("Perubahan langsung diterapkan dan disimpan di perangkat ini.", "Changes apply immediately and are saved on this device."), color = TextSecondary, fontSize = 13.sp)
    }
}

@Composable
internal fun AppearancePreferences(value: AppPreferences, onChange: (AppPreferences) -> Unit) {
    ChoiceRow(tr("Tema", "Theme"), value.themeMode, listOf(
        "system" to tr("Ikuti perangkat", "System"), "light" to tr("Terang", "Light"), "dark" to tr("Gelap", "Dark")
    ), "app_theme", Icons.Default.Palette) { onChange(value.copy(themeMode = it)) }
    SettingsDivider()
    ChoiceRow(tr("Bahasa", "Language"), value.appLanguage, listOf(
        "system" to tr("Ikuti perangkat", "System"), "id" to "Indonesia", "en" to "English"
    ), "app_language", Icons.Default.Language) {
        onChange(value.copy(appLanguage = it))
        AppLanguage.apply(it)
    }
}

@Composable
internal fun TerminalPreferences(value: AppPreferences, onChange: (AppPreferences) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SettingsGroup(tr("Tampilan", "Appearance")) {
            val font = FontFamily(androidx.compose.ui.text.font.Font(if (value.terminalFont == "fira") R.font.fira_code else R.font.jetbrains_mono))
            Row(Modifier.fillMaxWidth().padding(12.dp).background(com.example.ui.terminal.ShellCanvas, RoundedCornerShape(16.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("user@server:~$ ls", fontFamily = font, color = com.example.ui.terminal.ShellAccent,
                        fontSize = value.terminalFontSize.sp, lineHeight = (value.terminalFontSize + 7).sp)
                    Text("docs  scripts  logs", fontFamily = font, color = com.example.ui.terminal.ShellInk,
                        fontSize = value.terminalFontSize.sp, lineHeight = (value.terminalFontSize + 7).sp)
                }
                if (value.terminalFontSize <= 16) CompanionArt(Pal.Terminal, Modifier.size(58.dp), value.terminalFont)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("jetbrains" to "JetBrains Mono", "fira" to "Fira Code").forEach { (id, label) ->
                    val selected = value.terminalFont == id
                    Surface(Modifier.weight(if (id == "jetbrains") 1.35f else 1f), shape = RoundedCornerShape(11.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                        Box(Modifier.heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = { onChange(value.copy(terminalFont = id)) })
                            .padding(6.dp), contentAlignment = Alignment.Center) {
                            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else TextSecondary)
                        }
                    }
                }
            }
            FontSizeControl(tr("Ukuran huruf", "Font size"), value.terminalFontSize, 10..24, "terminal_font") {
                onChange(value.copy(terminalFontSize = it))
            }
        }
        SettingsGroup(tr("Saat memakai terminal", "Terminal controls")) {
            PreferenceSwitch(tr("Tombol tambahan", "Extra keys"), tr("Ctrl, Esc, panah, dan F1–F12", "Ctrl, Esc, arrows and F1–F12"), value.extraKeys, "Tombol tambahan") { onChange(value.copy(extraKeys = it)) }
            SettingsDivider(false)
            PreferenceSwitch(tr("Layar tetap menyala", "Keep screen on"), tr("Selama Terminal terbuka", "While Terminal is open"), value.keepScreenOn, "Layar tetap menyala") { onChange(value.copy(keepScreenOn = it)) }
            SettingsDivider(false)
            PreferenceSwitch(tr("Tinjau sebelum menempel", "Preview pasted text"), tr("Periksa teks sebelum dikirim", "Review text before sending"), value.previewPaste, "Tinjau sebelum menempel") { onChange(value.copy(previewPaste = it)) }
        }
        Text(tr("Cubit layar untuk mengubah ukuran huruf. Tahan teks untuk memilihnya.", "Pinch to resize text. Touch and hold to select it."),
            Modifier.padding(horizontal = 4.dp), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        SshPreferences()
    }
}

@Composable
internal fun ChatPreferences(value: AppPreferences, onChange: (AppPreferences) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SettingsGroup(tr("Pesan", "Messages")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CompanionArt(Pal.Chat, Modifier.padding(start = 12.dp, top = 12.dp).size(48.dp))
                Text(tr("Ini contoh ukuran teks chat.", "This is a sample chat message."),
                Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)).padding(12.dp),
                color = MaterialTheme.colorScheme.onPrimaryContainer, fontSize = value.chatFontSize.sp, lineHeight = (value.chatFontSize + 7).sp)
            }
            FontSizeControl(tr("Ukuran teks", "Text size"), value.chatFontSize, 12..22, "chat_font") { onChange(value.copy(chatFontSize = it)) }
            SettingsDivider(false)
            PreferenceSwitch(tr("Tampilkan waktu", "Show timestamps"), "", value.chatTimestamps, "Waktu pesan") { onChange(value.copy(chatTimestamps = it)) }
            SettingsDivider(false)
            PreferenceSwitch(tr("Enter untuk mengirim", "Enter to send"), tr("Shift+Enter untuk baris baru", "Shift+Enter for a new line"), value.chatEnterSends, "Enter untuk mengirim") { onChange(value.copy(chatEnterSends = it)) }
        }
        SettingsGroup(tr("Jawaban Hermes", "Hermes responses")) {
            ChoiceRow(tr("Mode chat", "Chat mode"), if (value.chatFocused) "focused" else "general", listOf(
                "focused" to tr("Server & Web", "Server & Web"), "general" to tr("Bebas", "General")
            ), "chat_mode", hint = tr("Server & Web membatasi topik ke infrastruktur dan pengembangan web. Bebas untuk topik umum.",
                "Server & Web focuses on infrastructure and web development. General allows other topics.")) {
                onChange(value.copy(chatFocused = it == "focused"))
            }
            SettingsDivider(false)
            ChoiceRow(tr("Gaya jawaban", "Response style"), value.answerStyle, listOf(
                "concise" to tr("Ringkas", "Concise"), "steps" to tr("Langkah kerja", "Step by step"), "detailed" to tr("Terperinci", "Detailed")
            ), "answer_style") { onChange(value.copy(answerStyle = it)) }
            SettingsDivider(false)
            ChoiceRow(tr("Penalaran", "Reasoning"), value.chatEffort, listOf(
                "" to tr("Otomatis", "Default"), "low" to tr("Rendah", "Low"), "medium" to tr("Sedang", "Medium"), "high" to tr("Tinggi", "High")
            ), "chat_effort", hint = tr("Otomatis mengikuti model. Gunakan /effort untuk mengubahnya pada model yang mendukung.",
                "Default follows the model. Use /effort to change it on supported models.")) { onChange(value.copy(chatEffort = it)) }
            OutlinedTextField(value.hermesInstructions, { onChange(value.copy(hermesInstructions = it.take(2000))) },
                label = { Text(tr("Instruksi tambahan", "Additional instructions")) },
                placeholder = { Text(tr("Misalnya, jelaskan setiap perintah", "For example, explain each command")) },
                supportingText = { Text(tr("Mulai pesan berikutnya", "Applies to the next message") + " · ${value.hermesInstructions.length}/2000") },
                shape = RoundedCornerShape(12.dp), minLines = 2, maxLines = 5,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("hermes_instructions"))
        }
    }
}

@Composable
internal fun ResetPreferences(onChange: (AppPreferences) -> Unit) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    TextButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth().testTag("reset_app_preferences")) {
        Text(tr("Pulihkan pengaturan aplikasi", "Reset app preferences"), color = MaterialTheme.colorScheme.error)
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(tr("Pulihkan pengaturan?", "Reset preferences?")) },
        text = { Text(tr("Preferensi aplikasi akan kembali ke nilai awal. Profil server dan riwayat chat tetap ada.",
            "Restore app defaults without deleting server profiles or chat history.")) },
        confirmButton = { TextButton(onClick = { confirm = false; SshBackgroundPolicy.reset(context); onChange(AppPreferences()); AppLanguage.apply("id") },
            modifier = Modifier.testTag("confirm_reset")) { Text(tr("Pulihkan", "Reset")) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("Batal", "Cancel")) } })
}

@Composable
private fun FontSizeControl(label: String, size: Int, range: IntRange, tag: String, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp)), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onChange(size - 1) }, enabled = size > range.first, modifier = Modifier.testTag("${tag}_decrease")) {
                Icon(Icons.Default.Remove, tr("Perkecil teks", "Decrease text size"), modifier = Modifier.size(20.dp))
            }
            Text("$size sp", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("${tag}_value"))
            IconButton(onClick = { onChange(size + 1) }, enabled = size < range.last, modifier = Modifier.testTag("${tag}_increase")) {
                Icon(Icons.Default.Add, tr("Perbesar teks", "Increase text size"), modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
internal fun PreferenceSwitch(title: String, summary: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().springPress().toggleable(checked, role = Role.Switch, onValueChange = onChange).testTag(tag)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            if (summary.isNotEmpty()) Text(summary, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
        FaceSwitch(checked)
    }
}
