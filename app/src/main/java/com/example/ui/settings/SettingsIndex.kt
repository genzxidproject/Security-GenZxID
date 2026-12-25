package com.example.ui.settings

import com.example.ui.components.*
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.graphicsLayer
import com.example.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.data.preferences.AppPreferences
import com.example.ui.i18n.tr
import com.example.ui.theme.PrimaryBlue

@Composable
internal fun SettingsBar(section: String, profile: String, onBack: () -> Unit, onSave: () -> Unit, canSave: Boolean = true,
                         action: @Composable () -> Unit = {}) {
    val root = section == "app"
    val editable = section in listOf("ssh", "provider", "connection", "add_host")
    val title = when (section) {
        "add_host" -> tr("Tambah host", "Add host")
        "terminal" -> "Terminal"
        "usage" -> tr("Pemakaian AI", "AI usage")
        "chat" -> tr("Chat Hermes", "Hermes chat")
        "ssh" -> tr("Koneksi SSH", "SSH connection")
        "provider" -> tr("Provider & model", "Provider & model")
        "connection" -> tr("Profil server", "Server profiles")
        "updates" -> tr("Pembaruan aplikasi", "App updates")
        "alerts" -> tr("Peringatan server", "Server alerts")
        "monitoring" -> tr("Monitoring layanan", "Service monitoring")
        "services" -> tr("Layanan systemd", "Systemd services")
        "audit" -> tr("Audit keamanan", "Security audit")
        "guard" -> "Security Guard"
        "web" -> "Nginx & Docker"
        "about" -> tr("Privasi & aplikasi", "Privacy & app")
        else -> tr("Pengaturan", "Settings")
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = if (root) 20.dp else 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (!root) IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back")) {
            MiniArt(R.drawable.pal_back, tr("Kembali", "Back"))
        }
        Column(Modifier.weight(1f).padding(end = 6.dp)) {
            Text(title, fontSize = if (root) 27.sp else 19.sp, lineHeight = if (root) 34.sp else 24.sp,
                fontWeight = FontWeight.Bold, letterSpacing = (-.5).sp, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val subtitle = when (section) {
                "provider", "ssh" -> profile
                "terminal", "chat" -> tr("Tersimpan otomatis", "Saved automatically")
                else -> ""
            }
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        action()
        if (editable) Button(onClick = onSave, enabled = canSave, shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), modifier = Modifier.springPress().testTag("settings_save_top")) {
            Text(tr("Simpan", "Save"), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun SettingsRow(icon: ImageVector?, title: String, tag: String, summary: String = "", value: String = "",
                         danger: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stackValue = maxWidth < 328.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).springPress().clickable(onClick = onClick).testTag(tag)
            .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val art = when (tag) {
                "ssh_notification_access" -> R.drawable.pal_bell
                "ssh_battery_access" -> R.drawable.pal_battery
                "app_theme_picker" -> R.drawable.pal_paint
                "app_language_picker" -> R.drawable.pal_world
                "settings_chat" -> R.drawable.pal_headset
                "settings_about", "app_security" -> R.drawable.pal_shield
                "app_license" -> R.drawable.pal_book
                "app_privacy" -> R.drawable.pal_lock
                "app_notices" -> R.drawable.pal_braces
                "edit_profile_ssh" -> R.drawable.pal_terminal
                "edit_profile_provider" -> R.drawable.pal_headset
                else -> null
            }
            // Mascots and line icons differ in size; one slot keeps every title on the same line.
            if (tag == "settings_terminal" || art != null || icon != null) Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                if (tag == "settings_terminal") CompanionArt(Pal.Terminal, Modifier.size(28.dp), greet = false)
                else if (art != null) MiniArt(art) else if (icon != null) Icon(icon, null, tint = when {
                    danger -> colors.error
                    tag in listOf("edit_profile_ssh", "app_license") -> Mint
                    tag in listOf("edit_profile_provider", "app_notices") -> Lilac
                    else -> colors.primary
                }, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = if (danger) colors.error else colors.onSurface, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
                if (summary.isNotBlank()) Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (stackValue && value.isNotBlank()) Text(value, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (!stackValue && value.isNotBlank()) Text(value, color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.widthIn(max = 132.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!danger) Icon(Icons.Default.ChevronRight, null, tint = Lilac, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun SettingsGroup(title: String = "", content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title.isNotEmpty()) Text(title, modifier = Modifier.padding(start = 4.dp), fontSize = 13.sp,
            lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) { Column(content = content) }
    }
}

@Composable
internal fun SettingsDivider(hasIcon: Boolean = true) = HorizontalDivider(
    Modifier.padding(start = if (hasIcon) 56.dp else 16.dp, end = 16.dp),
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .75f))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoiceRow(label: String, current: String, options: List<Pair<String, String>>, tag: String,
                       icon: ImageVector? = null, hint: String = "", onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val value = options.firstOrNull { it.first == current }?.second.orEmpty()
    SettingsRow(icon, label, "${tag}_picker", value = value) { focus.clearFocus(); expanded = true }
    if (expanded) ModalBottomSheet(onDismissRequest = { expanded = false }, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
            .padding(bottom = 16.dp).testTag("${tag}_choices")) {
            Row(Modifier.padding(start = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (tag == "llm_provider" || tag.startsWith("chat_") || tag == "answer_style") CompanionArt(Pal.Chat, Modifier.size(52.dp))
                Text(label, fontWeight = FontWeight.Bold, fontSize = 21.sp)
            }
            if (hint.isNotEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 8.dp).padding(bottom = 10.dp))
            options.forEach { (id, name) ->
                val active = id == current
                Surface(shape = RoundedCornerShape(14.dp), color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("${tag}_${id.ifBlank { "default" }}")
                        .springPress().selectable(active, role = Role.RadioButton, onClick = { expanded = false; onSelect(id) })
                        .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (tag == "llm_provider") {
                            ProviderSymbol(id)
                            Spacer(Modifier.width(14.dp))
                        } else if (tag == "app_theme") {
                            val symbol = when (id) {
                                "light" -> R.drawable.pal_sun
                                "dark" -> R.drawable.pal_moon
                                else -> R.drawable.pal_auto
                            }
                            MiniArt(symbol, size = 30)
                            Spacer(Modifier.width(14.dp))
                        } else if (tag == "app_language") {
                            val ink = if (id == "id") Coral else Lilac
                            Box(Modifier.size(34.dp).background(ink.copy(alpha = .12f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                if (id == "system") MiniArt(R.drawable.pal_world)
                                else Text(id.uppercase(), fontSize = 13.sp, color = ink, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(name, Modifier.weight(1f), fontSize = 15.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                        if (active) MiniArt(R.drawable.pal_tick, size = 24)
                    }
                }
            }
        }
    }
}

internal fun LazyListScope.settingsIndex(state: SettingsUiState, prefs: AppPreferences,
                                         update: (AppPreferences) -> Unit, open: (String) -> Unit) {
    item("connections") {
        SettingsGroup {
            Row(Modifier.fillMaxWidth().springPress().clickable { open("connection") }.testTag("settings_connection").padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                    val greeting = rememberGreeting(Pal.Server, Unit, true)
                    Image(painterResource(R.drawable.brand_logo_small), null, Modifier.fillMaxSize().graphicsLayer {
                        rotationZ = -8f * greeting.value
                        translationY = -size.height * .04f * greeting.value
                    })
                }
                Column(Modifier.weight(1f)) {
                    Text(tr("Profil server", "Server profiles"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(state.profileName.ifBlank { state.activeProfile.name }, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tr("SSH, provider dan model", "SSH, provider and model"), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Default.ChevronRight, null, tint = Lilac, modifier = Modifier.size(18.dp))
            }
        }
    }
    item("appearance") { SettingsGroup(tr("Tampilan", "Appearance")) { AppearancePreferences(prefs, update) } }
    item("experience") {
        SettingsGroup(tr("Preferensi", "Preferences")) {
            SettingsRow(Icons.Default.Terminal, "Terminal", "settings_terminal",
                value = if (prefs.terminalFont == "fira") "Fira Code" else "JetBrains Mono") { open("terminal") }
            SettingsDivider()
            SettingsRow(Icons.Default.Forum, tr("Chat Hermes", "Hermes chat"), "settings_chat",
                value = if (prefs.chatFocused) "Server & Web" else tr("Bebas", "General")) { open("chat") }
            SettingsDivider()
            SettingsRow(Icons.Default.DataUsage, tr("Pemakaian AI", "AI usage"), "settings_usage") { open("usage") }
            SettingsDivider()
            SettingsRow(Icons.Default.Security, "Security Guard", "settings_guard") { open("guard") }
            SettingsDivider()
            SettingsRow(Icons.Default.Language, "Nginx & Docker", "settings_web") { open("web") }
            SettingsDivider()
            SettingsRow(Icons.Default.Notifications, tr("Peringatan server", "Server alerts"), "settings_alerts") { open("alerts") }
            SettingsDivider()
            SettingsRow(Icons.Default.Public, tr("Monitoring layanan", "Service monitoring"), "settings_monitoring") { open("monitoring") }
            SettingsDivider()
            SettingsRow(Icons.Default.Dns, tr("Layanan systemd", "Systemd services"), "settings_services") { open("services") }
            SettingsDivider()
            SettingsRow(Icons.Default.Policy, tr("Audit keamanan", "Security audit"), "settings_audit") { open("audit") }
            SettingsDivider()
            SettingsRow(Icons.Default.Shield, tr("Privasi & aplikasi", "Privacy & app"), "settings_about",
                value = BuildConfig.VERSION_NAME) { open("about") }
        }
    }
    item("details") {
        val colors = MaterialTheme.colorScheme
        val context = androidx.compose.ui.platform.LocalContext.current
        val status = com.example.data.update.UpdateStatus
        val revision by status.revision.collectAsState()
        val release = remember(revision) { status.cached(context) }
        Surface(Modifier.fillMaxWidth().springPress(), shape = PanelShape, color = colors.primaryContainer) {
            Row(Modifier.clickable { open("updates") }.testTag("settings_updates").padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CompanionArt(Pal.Gift, Modifier.size(76.dp), revision)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Pembaruan aplikasi", "App updates"), fontWeight = FontWeight.Bold, color = colors.onPrimaryContainer)
                    Text(if (release != null) tr("${release.tag} tersedia", "${release.tag} available")
                        else tr("Cek versi dan atur notifikasi", "Check version and notifications"),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Icon(Icons.Default.ChevronRight, null, tint = colors.primary)
            }
        }
    }
}

@Composable
internal fun ProviderSymbol(id: String) {
    // Provider marks identify the service; 9Router and custom servers use Hermes Home art.
    MiniArt(when (id) {
        "google" -> R.drawable.logo_gemini
        "openai", "chatgpt" -> R.drawable.logo_openai
        "claude" -> R.drawable.logo_claude
        "9router" -> R.drawable.pal_route
        "openrouter" -> R.drawable.logo_openrouter
        "add" -> R.drawable.pal_plus
        else -> R.drawable.pal_server_mini
    }, size = 30)
}
