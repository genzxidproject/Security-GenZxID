package com.example.ui.settings

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.ssh.SshBackgroundPolicy
import com.example.data.ssh.SshNotifications
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr
import com.example.ui.theme.TextSecondary

// The same preferences also appear in global Settings, outside the Terminal host library.
internal val LocalChooseTmuxHost = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun SshPreferences() {
    val context = LocalContext.current
    val policy = SshBackgroundPolicy
    var keep by remember(context) { mutableStateOf(policy.keepConnected(context)) }
    var keepAfterSwipe by remember(context) { mutableStateOf(policy.keepAfterSwipe(context)) }
    var quick by remember(context) { mutableStateOf(policy.quickDisconnect(context)) }
    var alerts by remember(context) { mutableStateOf(policy.notifyLoss(context)) }
    var tmux by remember(context) { mutableStateOf(policy.tmuxEnabled(context)) }
    // Settings and the Terminal sheet may both stay composed while switching tabs.
    DisposableEffect(context) {
        val prefs = policy.preferences(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            keep = policy.keepConnected(context)
            keepAfterSwipe = policy.keepAfterSwipe(context)
            quick = policy.quickDisconnect(context)
            alerts = policy.notifyLoss(context)
            tmux = policy.tmuxEnabled(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val chooseHost = LocalChooseTmuxHost.current
    var confirmDisable by remember { mutableStateOf(false) }
    if (confirmDisable && tmux) AlertDialog(onDismissRequest = { confirmDisable = false },
        icon = { CompanionArt(Pal.Terminal, Modifier.size(54.dp)) },
        title = { Text(tr("Matikan mode tmux?", "Turn off tmux mode?")) },
        text = { Text(tr("Koneksi baru memakai SSH biasa. Sesi di server dan catatan di HP tetap ada. Aktifkan lagi untuk melanjutkan sesi.",
            "New connections will use plain SSH. Server sessions and saved records stay intact. Turn tmux back on to resume.")) },
        confirmButton = { TextButton({ confirmDisable = false; policy.setTmuxEnabled(context, false) },
            Modifier.testTag("ssh_tmux_disable")) { Text(tr("Matikan", "Turn off")) } },
        dismissButton = { TextButton({ confirmDisable = false }) { Text(tr("Batal", "Cancel")) } })
    SettingsGroup(tr("Sesi di server", "Server sessions")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CompanionArt(Pal.Terminal, Modifier.size(52.dp), tmux)
            Text(tr("Lanjut dari tempat terakhir", "Pick up where you left off"), Modifier.weight(1f),
                fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
        }
        PreferenceSwitch(tr("Pakai tmux", "Use tmux"),
            tr("Proses bisa tetap berjalan di server saat SSH putus.", "Keep work running on the server when SSH drops."),
            tmux, "ssh_tmux") { if (it) policy.setTmuxEnabled(context, true) else confirmDisable = true }
        if (tmux) {
            Text(tr("Setelah pilih host, kamu bisa pakai SSH biasa, buat sesi tmux, atau lanjutkan sesi tersimpan.",
                "After choosing a host, use plain SSH, start a new tmux session or resume a saved session."),
                Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            if (chooseHost != null) FilledTonalButton(chooseHost, Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)
                .fillMaxWidth().testTag("ssh_tmux_choose_host")) { Text(tr("Pilih host SSH", "Choose SSH host")) }
        }
    }
    SettingsGroup(tr("SSH dan notifikasi", "SSH and notifications")) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Saat pindah aplikasi", "When switching apps"), Modifier.weight(1f),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            CompanionArt(Pal.Terminal, Modifier.size(52.dp), keep)
        }
        Column(Modifier.selectableGroup()) {
            SshChoice(tr("Putus otomatis", "Disconnect automatically"),
                tr("SSH berhenti sampai kamu menyambung lagi. Shell HP tetap aktif.",
                    "SSH stops until you reconnect. Device shells stay active."),
                !keep, "ssh_disconnect_background") { policy.setKeepConnected(context, false) }
            SshChoice(tr("Tetap terhubung", "Stay connected"),
                tr("Coba sambung lagi kalau SSH putus. SSH biasa membuka shell baru tanpa mengulang perintah.",
                    "Retry dropped connections. Plain SSH opens a fresh shell without replaying commands."),
                keep, "ssh_keep_background") { policy.setKeepConnected(context, true) }
        }
        if (keep) {
            SettingsDivider(false)
            PreferenceSwitch(tr("Tetap aktif setelah disapu", "Keep SSH after swipe"),
                tr("Saat Security GenZxID disapu dari aplikasi terbaru, sesi SSH tetap aktif. Putuskan lewat Terminal atau notifikasi.",
                    "Keep terminal SSH active when you swipe Security GenZxID away from Recents. Disconnect in Terminal or from the notification."),
                keepAfterSwipe, "ssh_keep_after_swipe") { policy.setKeepAfterSwipe(context, it) }
        }
        SettingsDivider(false)
        PreferenceSwitch(tr("Putuskan SSH sekali ketuk", "One-tap SSH disconnect"),
            tr("Saat HP tidak terkunci, putuskan semua SSH Terminal dari notifikasi tanpa konfirmasi. Proses di luar tmux bisa berhenti.",
                "When your phone is unlocked, disconnect all Terminal SSH sessions from the notification without confirmation. Processes outside tmux may stop."),
            quick, "ssh_quick_disconnect") { policy.setQuickDisconnect(context, it) }
        SettingsDivider(false)
        PreferenceSwitch(tr("Koneksi SSH terputus", "SSH connection lost"),
            tr("Beri tahu jika sesi Terminal terputus tanpa sengaja.", "Notify me if a Terminal session drops unexpectedly."),
            alerts, "ssh_loss_alerts") { policy.setNotifyLoss(context, it) }
        SettingsDivider(false)
        NotificationAccess()
        if (keep) {
            SettingsDivider()
            SshBatteryAccess()
        }
    }
}

@Composable
private fun SshChoice(title: String, description: String, selected: Boolean, tag: String, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect)
        .testTag(tag).padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioButton(selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp)
            Text(description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
}

@Composable
private fun NotificationAccess() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var asked by remember(context) { mutableStateOf(SshBackgroundPolicy.askedForNotifications(context)) }
    var appAllowed by remember(context) { mutableStateOf(SshNotifications.appAllowed(context)) }
    var permissionNeeded by remember(context) { mutableStateOf(SshNotifications.needsPermission(context)) }
    var status by remember(context) { mutableStateOf(SshNotifications.allowed(context)) }
    var loss by remember(context) { mutableStateOf(SshNotifications.allowed(context, loss = true)) }
    fun refresh() {
        asked = SshBackgroundPolicy.askedForNotifications(context)
        appAllowed = SshNotifications.appAllowed(context)
        permissionNeeded = SshNotifications.needsPermission(context)
        status = SshNotifications.allowed(context)
        loss = SshNotifications.allowed(context, loss = true)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    DisposableEffect(lifecycle, context) {
        SshNotifications.createChannels(context)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val request = permissionNeeded && !asked
    val state = when {
        !status && !loss -> tr("Nonaktif", "Off")
        !status -> tr("Status sesi nonaktif", "Session status off")
        !loss -> tr("Peringatan nonaktif", "Loss alerts blocked")
        else -> tr("Diizinkan", "Allowed")
    }
    SettingsRow(Icons.Default.Notifications,
        if (request) tr("Izinkan notifikasi", "Allow notifications") else tr("Notifikasi Android", "Android notifications"),
        "ssh_notification_access", value = state) {
        if (Build.VERSION.SDK_INT >= 33 && request) {
            asked = true
            SshBackgroundPolicy.markNotificationsAsked(context)
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            val settings = when {
                Build.VERSION.SDK_INT < 26 -> appDetails(context)
                appAllowed && (!status || !loss) -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, if (!status) SshNotifications.STATUS_CHANNEL else SshNotifications.LOSS_CHANNEL)
                else -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            openSettings(context, settings)
        }
    }
    if (!status) SshHint(tr("Android menyembunyikan status sesi. Izinkan notifikasi dan aktifkan kategori Sesi terminal.",
        "Android is hiding the session status. Allow notifications and enable the Terminal sessions channel."))
}

@Composable
private fun SshBatteryAccess() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun restricted() = Build.VERSION.SDK_INT >= 28 && context.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    fun exempt() = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    var limited by remember(context) { mutableStateOf(restricted()) }
    var ignored by remember(context) { mutableStateOf(exempt()) }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                limited = restricted()
                ignored = exempt()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val state = when {
        limited -> tr("Dibatasi", "Restricted")
        ignored -> tr("Tanpa optimasi", "Not optimized")
        else -> tr("Dioptimalkan", "Optimized")
    }
    SettingsRow(Icons.Default.BatteryFull, tr("Baterai aplikasi", "App battery"), "ssh_battery_access", value = state) {
        openSettings(context, if (limited) appDetails(context) else Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
    SshHint(tr("Jika SSH sering putus saat layar mati, periksa batasan baterai untuk Security GenZxID. Mengurangi batasan bisa membuat baterai lebih cepat habis.",
        "If SSH drops with the screen off, check battery restrictions for Security GenZxID. Fewer restrictions can increase battery use."))
}

@Composable
private fun SshHint(text: String) {
    Text(text, Modifier.padding(start = 52.dp, end = 16.dp, bottom = 14.dp),
        style = MaterialTheme.typography.bodySmall, color = TextSecondary)
}

private fun appDetails(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

private fun openSettings(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }.onFailure { runCatching { context.startActivity(appDetails(context)) } }
}
