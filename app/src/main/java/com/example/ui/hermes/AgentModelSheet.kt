package com.example.ui.hermes

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.agent.*
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

@Composable
internal fun AgentModelSheet(agent: AgentConnection, initial: String, cached: AgentCatalog?,
    load: suspend () -> AgentCatalog, onLoaded: (AgentCatalog) -> Unit,
    onApply: (AgentModel?) -> Unit, dismiss: () -> Unit, options: (@Composable () -> Unit)? = null) {
    var query by remember { mutableStateOf(initial) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<AgentError.Reason?>(null) }
    var catalog by remember(agent.id) { mutableStateOf(cached) }
    val colors = MaterialTheme.colorScheme
    val default = AgentModel(agent.model)
    val selected = agent.selection ?: default
    LaunchedEffect(agent.id, refresh) {
        if (refresh == 0 && cached != null) return@LaunchedEffect
        loading = true
        problem = null
        try {
            val result = load()
            ensureActive()
            catalog = result
            onLoaded(result)
        } catch (e: CancellationException) { throw e }
        catch (e: AgentError) { problem = e.reason }
        catch (_: Exception) { problem = AgentError.Reason.UNAVAILABLE }
        finally { loading = false }
    }
    val models = remember(catalog, selected) { (listOf(selected, default) + catalog?.models.orEmpty()).distinct() }
    val providers = remember(models) { models.map { it.provider }.filter { it.isNotEmpty() }.distinct() }
    var group by remember(agent.id, providers) { mutableStateOf("") }
    val follow = tr("Ikuti server", "Server default")
    val alias = tr("Alias server", "Server alias")
    val entries = remember(query, models, group, follow, default) {
        val terms = query.split(Regex("\\s+")).filter(String::isNotBlank)
        models.filter { model ->
            (group.isEmpty() || model.provider == group) && terms.all { term ->
                model.id.contains(term, true) || model.provider.contains(term, true) || (model == default && follow.contains(term, true))
            }
        }.associateBy { "${it.provider.length}:${it.provider}${it.id}" }
    }
    val badge = tr("Bawaan", "Default")
    val rows = remember(entries, selected, default, group, follow, alias, badge, catalog) {
        entries.map { (key, model) ->
            ModelEntry(key, if (model == default) follow else model.id, selected == model,
                detail = when {
                    model == default -> catalog?.current?.id ?: agent.model
                    group.isNotEmpty() -> ""
                    else -> model.provider.ifEmpty { alias }
                }, badge = if (model != default && model == catalog?.current) badge else "")
        }
    }
    ModelWindow(dismiss) {
        ModelBrowser("agent:${agent.id}", rows, query, { query = it }, dismiss, { refresh++ }, loading, true,
            group = group, onFavorites = { group = "" },
            onSelect = { key -> entries[key]?.let { onApply(it.takeUnless { choice -> choice == default }) } },
            shortcuts = { favorites, showAll ->
                ProviderShortcut("all", tr("Semua model", "All models"), !favorites && group.isEmpty()) { group = ""; showAll() }
                providers.forEach { name ->
                    ProviderShortcut(name, name, !favorites && group == name) { group = name; showAll() }
                }
            }, header = { Text(group.ifBlank { "Hermes Agent" }, fontWeight = FontWeight.Bold) },
            status = {
                val note = problem?.let { agentError(it) } ?: when {
                    catalog?.limited == true -> tr("Server hanya menampilkan alias API.", "Only API aliases are available.")
                    !loading && catalog?.models?.size == 1 -> tr("Hanya model bawaan tersedia. Tambah provider di server, lalu muat ulang.",
                        "Only the default model is available. Configure providers on the server and refresh.")
                    else -> null
                }
                if (note != null) Text(note, Modifier.padding(6.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }, empty = { if (!loading) Text(tr("Model tidak ditemukan", "No matching models")) }, options = options)
    }
}
