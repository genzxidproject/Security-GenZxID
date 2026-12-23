package com.example.ui.settings

import com.example.ui.components.*
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.update.*
import com.example.ui.i18n.tr
import java.util.Locale
import kotlinx.coroutines.*

@Composable
internal fun UpdateOfferDialog(release: AppUpdate, onDismiss: () -> Unit, onViewUpdate: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = PanelShape,
        title = { Text(tr("Pembaruan tersedia", "Update available")) },
        text = {
            Column(
                Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(tr("Security GenZxID ${release.tag} bisa diunduh langsung dari aplikasi.",
                    "Security GenZxID ${release.tag} is ready to download in the app."))
                release.notes.localized(tr("id", "en") == "en").firstOrNull()?.let { Text(it) }
            }
        },
        confirmButton = { Button(onViewUpdate) { Text(tr("Lihat pembaruan", "View update")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Nanti", "Later")) } }
    )
}

@Composable
private fun UpdateHighlights(notes: ReleaseNotes, installed: Boolean = false) {
    val bullets = notes.localized(tr("id", "en") == "en")
    if (bullets.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (installed) tr("Yang baru di versi terpasang", "What's new in this version")
            else tr("Yang baru", "What's new"), fontWeight = FontWeight.SemiBold)
        for (bullet in bullets) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("•", color = MaterialTheme.colorScheme.primary)
                Text(bullet, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun UpdatePanel(active: Boolean, client: AppUpdates = remember { AppUpdates() }) {
    val context = LocalContext.current
    val installedNotes = remember(context) { installedReleaseNotes(context) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var automatic by remember { mutableStateOf(UpdateStatus.enabled(context)) }
    var available by remember { mutableStateOf(UpdateStatus.cached(context)) }
    var checked by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var operation by remember { mutableStateOf<Job?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = operation != null
    var channel by remember { mutableStateOf(UpdateStatus.channel(context)) }
    var history by remember { mutableStateOf(UpdateStatus.history(context)) }
    var showHistory by remember { mutableStateOf(false) }
    val latest = history.filter { it.visibleOn(channel) }.maxByOrNull { it.code }
    val release = available
    val file = release?.let { context.cacheDir.resolve("app-updates/${it.sha256}.apk") }
    var ready by remember(release) { mutableStateOf(file?.isFile == true) }
    fun canInstall() = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()
    var permitted by remember { mutableStateOf(runCatching { canInstall() }.getOrDefault(false)) }
    var notify by remember { mutableStateOf(context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notify = it }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permitted = canInstall()
        notify = context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
    }
    val failed = tr("Gagal menghubungi GitHub. Periksa koneksi dan coba lagi.", "Could not reach GitHub. Check your connection and try again.")
    val invalid = tr("APK gagal diverifikasi. Unduh ulang atau tunggu rilis yang sesuai.", "APK verification failed. Download again or wait for a compatible release.")
    val cannotInstall = tr("Pemasang Android tidak tersedia atau akses dibatasi.", "The Android installer is unavailable or restricted.")
    val downloadError = tr("Unduhan gagal. Periksa koneksi dan ruang kosong.", "Download failed. Check your connection and storage.")
    val revision by UpdateStatus.revision.collectAsState()
    LaunchedEffect(active, revision, busy) {
        if (active && !busy) {
            available = UpdateStatus.cached(context)
            history = UpdateStatus.history(context)
            UpdateStatus.reviewed(context, available)
        }
    }
    fun runTask(failure: String, task: suspend () -> Unit) {
        if (operation != null) return
        error = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try { task() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: InvalidUpdate) { file?.delete(); ready = false; error = invalid }
            catch (_: Exception) { error = failure }
            finally { operation = null; downloading = false }
        }
        operation = job
        job.start()
    }
    fun checkNow() = runTask(failed) {
        val selected = channel
        val releases = withContext(Dispatchers.IO) { client.releases() }
        val found = findUpdate(releases, BuildConfig.VERSION_CODE, previewBuild, selected)
        history = releaseHistory(releases)
        UpdateStatus.recordHistory(context, history)
        UpdateStatus.record(context, found, background = false)
        available = found
        checked = true
    }
    fun openSettings(intent: Intent) {
        try { settings.launch(intent) } catch (_: Exception) { error = cannotInstall }
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        SettingsGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PanelTitle(Icons.Default.SystemUpdate, when {
                    release != null -> tr("Update tersedia", "Update available")
                    checked && error == null -> tr("Belum ada update", "No updates available")
                    else -> if (previewBuild) "Security GenZxID Preview" else "Security GenZxID"
                }, pal = Pal.Gift)
                Text(tr("Terpasang: ", "Installed: ") + BuildConfig.VERSION_NAME + " (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                latest?.let {
                    Text(tr("Terbaru: ", "Latest: ") + "${it.tag}  ·  ${it.date}", style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, modifier = Modifier.testTag("update_latest"))
                }
                if (checked && release == null && latest == null) Text(
                    if (channel == UpdateChannel.STABLE) tr("Belum ada rilis Stable.", "No Stable release yet.")
                    else tr("Belum ada rilis.", "No releases yet."), style = MaterialTheme.typography.bodySmall)
                if (release != null && file != null) {
                    Text("${release.tag}  ·  ${String.format(Locale.getDefault(), "%.1f MB", release.size / 1_000_000.0)}",
                        color = colors.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("update_version"))
                    val sections = history.firstOrNull { it.tag == release.tag }
                        ?.let { changelog(it.body, tr("id", "en") == "en") }.orEmpty()
                    if (sections.isEmpty()) UpdateHighlights(release.notes) else ChangeList(sections)
                    if (downloading) {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Text(tr("Mengunduh $progress%", "Downloading $progress%"))
                    } else if (ready) {
                        Text(if (permitted) tr("APK terverifikasi. Simpan pekerjaan di terminal sebelum memperbarui.", "APK verified. Save your terminal work before updating.")
                            else tr("Izinkan instalasi dari aplikasi ini di Setelan Android, lalu kembali dan ketuk Pasang.", "Allow installs from this app in Android Settings, then return and tap Install."),
                            style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = {
                            if (!file.isFile) {
                                ready = false
                                error = invalid
                            } else if (!canInstall()) {
                                permitted = false
                                if (Build.VERSION.SDK_INT >= 26) openSettings(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                            } else runTask(cannotInstall) {
                                val intent = withContext(Dispatchers.IO) { client.installer(context, file, release) }
                                context.startActivity(intent)
                            }
                        }, enabled = !busy, shape = FieldShape, modifier = Modifier.fillMaxWidth().testTag("install_update")) {
                            Text(if (permitted) tr("Pasang", "Install") else tr("Izinkan instalasi", "Allow installation"))
                        }
                    } else Button(onClick = {
                        progress = 0
                        downloading = true
                        runTask(downloadError) {
                            val downloaded = withContext(Dispatchers.IO) { client.download(context, release) { progress = it } }
                            ready = true
                            // Android still asks the user to confirm in its own installer.
                            if (canInstall()) context.startActivity(withContext(Dispatchers.IO) {
                                client.installer(context, downloaded, release)
                            })
                        }
                    }, enabled = !busy, shape = FieldShape, modifier = Modifier.fillMaxWidth().testTag("download_update")) {
                        Text(tr("Unduh & Instal", "Download & Install"))
                    }
                } else if (installedNotes != null) {
                    UpdateHighlights(installedNotes, installed = true)
                }
                error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
                if (busy) {
                    if (!downloading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    TextButton({ operation?.cancel() }) { Text(tr("Batal", "Cancel")) }
                } else OutlinedButton(::checkNow, shape = FieldShape, modifier = Modifier.fillMaxWidth().testTag("check_update")) {
                    Text(tr("Cek pembaruan", "Check for updates"))
                }
            }
        }
        SettingsGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Kanal pembaruan", "Update channel"), fontWeight = FontWeight.SemiBold)
                ChannelChips(channel, enabled = !busy, tag = "update_channel") { next ->
                    UpdateStatus.setChannel(context, next)
                    channel = next
                    available = null
                    checked = false
                    error = null
                }
                Text(if (channel == UpdateChannel.BETA) tr("Menerima rilis uji coba dan Stable.", "Receives test releases and Stable.")
                    else tr("Hanya rilis Stable.", "Stable releases only."),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                OutlinedButton({ showHistory = true }, shape = FieldShape,
                    modifier = Modifier.fillMaxWidth().testTag("version_history_button")) {
                    Text(tr("Riwayat versi", "Version history"))
                }
            }
        }
        SettingsGroup {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Cek otomatis", "Automatic checks"), fontWeight = FontWeight.SemiBold)
                    Text(tr("Sekitar 12 jam sekali saat online. Hanya cek versi, tanpa mengunduh APK.", "About every 12 hours when online. Checks only, no APK download."),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(automatic, { enable ->
                    UpdateStatus.schedule(context, enable)
                    automatic = enable
                    if (enable && Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }, modifier = Modifier.testTag("update_automatic"))
            }
            if (automatic && !notify) TextButton({
                openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            }, Modifier.padding(horizontal = 8.dp)) { Text(tr("Aktifkan notifikasi Android", "Enable Android notifications")) }
        }
        Text(if (previewBuild) tr("Sumber: GitHub Releases. Preview hanya menerima APK Preview dengan tanda tangan yang sama, bukan APK rilis utama.",
            "Source: GitHub Releases. Preview accepts only matching signed Preview APKs, not the main release.")
            else tr("Sumber: GitHub Releases. Android selalu meminta konfirmasi instalasi.", "Source: GitHub Releases. Android asks you to confirm installation."),
            modifier = Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    if (showHistory) VersionHistoryDialog(history) { showHistory = false }
}

@Composable
private fun ChannelChips(selected: UpdateChannel, enabled: Boolean, tag: String, onSelect: (UpdateChannel) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in UpdateChannel.entries) {
            FilterChip(selected = option == selected, enabled = enabled, onClick = { if (option != selected) onSelect(option) },
                label = { Text(if (option == UpdateChannel.BETA) "Beta" else "Stable") },
                modifier = Modifier.testTag("${tag}_${option.name.lowercase()}"))
        }
    }
}

@Composable
private fun ChangeList(sections: List<ChangeSection>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (section in sections) {
            Text(section.title, fontWeight = FontWeight.SemiBold)
            for (item in section.items) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("•", color = MaterialTheme.colorScheme.primary)
                Text(item, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Beta and Stable releases are listed separately. */
@Composable
internal fun VersionHistoryDialog(history: List<ReleaseEntry>, onDismiss: () -> Unit) {
    var tab by remember { mutableStateOf(UpdateChannel.BETA) }
    val english = tr("id", "en") == "en"
    val entries = history.filter { it.beta == (tab == UpdateChannel.BETA) }
    AlertDialog(onDismissRequest = onDismiss, shape = PanelShape, modifier = Modifier.testTag("version_history"),
        title = { Text(tr("Riwayat versi", "Version history")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChannelChips(tab, enabled = true, tag = "history") { tab = it }
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (entries.isEmpty()) Text(if (history.isEmpty()) tr("Ketuk Cek pembaruan untuk memuat riwayat.", "Check for updates to load the history.")
                        else tr("Belum ada rilis di kanal ini.", "No releases on this channel yet."))
                    for (entry in entries) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${entry.tag}  ·  ${entry.date}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        ChangeList(changelog(entry.body, english))
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Tutup", "Close")) } })
}
