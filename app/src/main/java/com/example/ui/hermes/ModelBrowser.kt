package com.example.ui.hermes

import com.example.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.preferences.AppPreferences
import com.example.ui.components.*
import com.example.ui.i18n.tr
import com.example.ui.settings.ProviderSymbol

internal data class ModelEntry(val key: String, val name: String, val selected: Boolean, val detail: String = "", val badge: String = "")

// The local preference contains fingerprints only. The catalog remains the only source of selectable models.
private fun fingerprint(value: String) = java.math.BigInteger(1,
    java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray())).toString(16)

@Composable
internal fun ModelWindow(close: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize().testTag("model_picker"), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) { content() }
            }
        }
    }
}

@Composable
internal fun ProviderShortcut(id: String, name: String, current: Boolean, select: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
        .background(if (current) colors.surfaceContainerHigh else colors.surface)
        .selectable(current, role = Role.Tab, onClick = select).semantics { contentDescription = name }
        .testTag("rail_provider_$id"), contentAlignment = Alignment.Center) {
        when (id) {
            "all" -> Icon(Icons.Default.Apps, null, tint = colors.primary)
            "hermes", "hermesagent", "hermes-agent" -> CompanionArt(Pal.Hermes, Modifier.size(34.dp), greet = false)
            "nous" -> CompanionArt(Pal.Cloud, Modifier.size(34.dp), greet = false)
            "9router", "google", "openai", "chatgpt", "claude", "openrouter", "custom" -> ProviderSymbol(id)
            "anthropic" -> ProviderSymbol("claude")
            "gemini" -> ProviderSymbol("google")
            else -> Text(name.take(2).uppercase(), color = Lilac, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun ModelBrowser(scope: String, entries: List<ModelEntry>, query: String, change: (String) -> Unit,
    close: () -> Unit, refresh: () -> Unit, loading: Boolean, agent: Boolean, onSelect: (String) -> Unit,
    shortcuts: @Composable (Boolean, () -> Unit) -> Unit, header: @Composable () -> Unit,
    status: @Composable () -> Unit, empty: @Composable () -> Unit, options: (@Composable () -> Unit)? = null,
    group: String = "", onFavorites: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current.applicationContext
    val store = remember { context.getSharedPreferences("model_favorites", 0) }
    val bucket = remember(scope) { fingerprint(scope) }
    var stars by remember(bucket) { mutableStateOf(store.getStringSet(bucket, emptySet()).orEmpty().toSet()) }
    var favorites by remember(bucket) { mutableStateOf(false) }
    val visible = remember(entries, stars, favorites) {
        if (favorites) entries.filter { fingerprint(it.key) in stars } else entries
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().testTag("model_picker_header").padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(close, Modifier.testTag("close_model_picker")) { MiniArt(R.drawable.pal_back, tr("Tutup", "Close")) }
            val surface = colors.surfaceContainerHigh
            val clear = androidx.compose.ui.graphics.Color.Transparent
            TextField(query, change, Modifier.weight(1f).testTag(if (agent) "agent_model_query" else "model_search"),
                singleLine = true, shape = RoundedCornerShape(30.dp),
                colors = TextFieldDefaults.colors(focusedContainerColor = surface, unfocusedContainerColor = surface,
                    focusedIndicatorColor = clear, unfocusedIndicatorColor = clear),
                leadingIcon = { MiniArt(R.drawable.pal_search, size = 26) },
                placeholder = { Text(tr("Cari model", "Find a model"), maxLines = 1) },
                trailingIcon = { if (query.isNotEmpty()) IconButton({ change("") }, Modifier.testTag("clear_model_search")) {
                    Icon(Icons.Default.Close, tr("Hapus pencarian", "Clear search"), tint = com.example.ui.components.Coral)
                } })
            IconButton(refresh, Modifier.testTag(if (agent) "agent_models_refresh" else "reload_models"), enabled = !loading || !agent) {
                MiniArt(R.drawable.pal_refresh, tr("Muat ulang model", "Reload models"), size = 30)
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f).background(colors.surface, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(top = 8.dp)) {
            Column(Modifier.width(62.dp).fillMaxHeight().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                IconToggleButton(favorites, { favorites = it; if (it) onFavorites() }, Modifier.testTag("model_favorites").background(
                    if (favorites) colors.primaryContainer else colors.surface, RoundedCornerShape(14.dp))) {
                    Icon(Icons.Default.Star, tr("Favorit", "Favorites"), tint = Gold)
                }
                shortcuts(favorites) { favorites = false }
            }
            VerticalDivider(color = colors.outlineVariant)
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 8.dp)) {
                val headerHeight = maxHeight * .52f
                val optionHeight = (maxHeight * .35f).coerceAtLeast(56.dp).coerceAtMost(maxHeight * .48f)
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = headerHeight).verticalScroll(rememberScrollState())) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (favorites) Text(tr("Favorit", "Favorites"), fontWeight = FontWeight.Bold) else header()
                        }
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        status()
                    }
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        if (visible.isEmpty()) Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
                            if (favorites) Text(tr("Belum ada favorit yang cocok. Ketuk bintang di samping model.",
                                "No matching favorites. Tap the star beside a model."), color = colors.onSurfaceVariant)
                            else empty()
                        } else key(bucket, group, query, favorites) {
                            LazyColumn(Modifier.fillMaxSize().selectableGroup().testTag("model_list"), overscrollEffect = null,
                                contentPadding = PaddingValues(vertical = 4.dp)) {
                                items(visible, key = { it.key }) { model ->
                                    val id = remember(model.key) { fingerprint(model.key) }
                                    val starred = id in stars
                                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(
                                        if (model.selected) colors.surfaceContainerHigh else colors.surface), verticalAlignment = Alignment.CenterVertically) {
                                        Row(Modifier.weight(1f).selectable(model.selected, role = Role.RadioButton) { onSelect(model.key) }
                                            .heightIn(min = 60.dp).testTag("model_option_${model.key}").padding(start = 8.dp, top = 9.dp, bottom = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                            RadioButton(selected = model.selected, onClick = null, modifier = Modifier.size(20.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(model.name, style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (model.selected) FontWeight.Bold else FontWeight.Medium)
                                                if (model.detail.isNotBlank()) Text(model.detail, style = MaterialTheme.typography.bodySmall,
                                                    color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (model.badge.isNotEmpty()) Text(model.badge, Modifier.background(colors.surfaceContainerHigh,
                                                RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
                                        }
                                        IconToggleButton(starred, { checked ->
                                            stars = if (checked) stars + id else stars - id
                                            store.edit().putStringSet(bucket, stars).apply()
                                        }, Modifier.testTag("favorite_${model.key}")) {
                                            Icon(if (starred) Icons.Default.Star else Icons.Default.StarBorder,
                                                if (starred) tr("Hapus dari favorit", "Remove favorite") else tr("Jadikan favorit", "Add favorite"),
                                                Modifier.size(21.dp), tint = if (starred) Gold else Lilac)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (options != null) Column(Modifier.fillMaxWidth().heightIn(max = optionHeight).verticalScroll(rememberScrollState()).padding(bottom = 10.dp)) {
                        Column(Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(18.dp))) { options() }
                    }
                }
            }
        }
    }
}

internal val directLevels = com.example.data.hermes.providerEfforts
internal fun effortLabel(id: String) = when (id) {
    "low" -> "Low"
    "medium" -> "Medium"
    "high" -> "High"
    "xhigh" -> "Extra High"
    "max" -> "Max"
    else -> "Default"
}

@Composable
internal fun ModelPreferenceRows(preferences: AppPreferences, update: (AppPreferences) -> Unit,
    supported: List<String> = directLevels, agent: Boolean = false,
    autoRead: Boolean = false, autoTarget: String = "", onAutoRead: ((Boolean) -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    // This is a saved provider preference, not a claim that every model accepts it.
    val choices = supported.ifEmpty { directLevels }
    val levels = if (agent) com.example.data.preferences.agentEfforts else listOf("") + choices
    val current = if (agent) preferences.agentEffort else preferences.chatEffort.takeIf { it in levels }.orEmpty()
    var expanded by remember { mutableStateOf(false) }
    Box {
        ModelOption(tr("Penalaran", "Reasoning"), effortLabel(current), "model_effort", { expanded = true }) {
            MiniArt(R.drawable.pal_tune, size = 26)
        }
        AppMenu(expanded, { expanded = false }) {
            if (!agent && supported.isEmpty()) Text(
                tr("Pilihan disimpan untuk model yang mendukung.", "Saved for models that support reasoning."),
                Modifier.widthIn(max = 232.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            for (id in levels) DropdownMenuItem(text = { Text(effortLabel(id)) },
                modifier = Modifier.testTag("effort_" + id.ifEmpty { "default" }),
                trailingIcon = { if (id == current) Icon(Icons.Default.Check, null, tint = colors.primary) },
                onClick = {
                    expanded = false
                    update(if (agent) preferences.copy(agentEffort = id) else preferences.copy(chatEffort = id))
                })
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
    var permission by remember { mutableStateOf(false) }
    val limited = if (agent) preferences.denyAgentRequests else preferences.providerCopyOnly
    val manual = if (agent) tr("Tinjau", "Review") else "Supervised"
    val restrict = if (agent) tr("Tolak otomatis", "Auto-deny") else "Chat Only"
    Box {
        ModelOption(tr("Izin tindakan", "Approvals"), if (limited) restrict else if (autoRead) "Auto Read" else manual, "model_approval", { permission = true }) {
            MiniArt(R.drawable.pal_shield, size = 26)
        }
        AppMenu(permission, { permission = false }) {
            val choices = if (!agent && onAutoRead != null) listOf(manual, "Auto Read", restrict) else listOf(manual, restrict)
            for (choice in choices) {
                val block = choice == restrict
                val automatic = choice == "Auto Read"
                DropdownMenuItem(
                    modifier = Modifier.widthIn(max = 300.dp).testTag(if (block) "approval_restrict" else if (automatic) "approval_auto" else "approval_review"),
                    text = { Column(Modifier.padding(vertical = 8.dp)) {
                        Text(choice, fontWeight = FontWeight.SemiBold)
                        Text(when {
                            agent && block -> tr("Tolak permintaan izin baru dari Hermes. Aturan server tetap berlaku.", "Deny new approval requests from Hermes. Server rules still apply.")
                            agent -> tr("Tinjau saat Hermes meminta izin. Berlaku untuk permintaan dari server.", "Review actions when Hermes asks for permission.")
                            automatic -> "$autoTarget\n" + tr("Chat ini saja: baca dan kirim angka CPU, RAM, disk, uptime dan jumlah Docker tanpa bertanya.", "This chat only: read and send CPU, RAM, disk, uptime and Docker counts without asking.")
                            block -> tr("Tanpa alat atau tombol jalankan.", "No tools or run buttons.")
                            else -> tr("Minta izin tiap kali AI mau cek server.", "Ask before each server check.")
                        }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    } },
                    trailingIcon = { if (limited == block && (block || autoRead == automatic)) Icon(Icons.Default.Check, null, tint = colors.primary) },
                    onClick = {
                        permission = false
                        onAutoRead?.invoke(automatic)
                        update(if (agent) preferences.copy(denyAgentRequests = block) else preferences.copy(providerCopyOnly = block))
                    })
            }
        }
    }
}

@Composable
private fun ModelOption(label: String, value: String, tag: String, click: () -> Unit, icon: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag).clickable(onClick = click).heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        icon()
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
    }
}
