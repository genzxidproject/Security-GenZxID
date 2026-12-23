package com.example.ui.settings

import com.example.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.i18n.tr

internal enum class AppDocument(val asset: String, val tag: String, val icon: ImageVector) {
    LICENSE("LICENSE", "app_license", Icons.Default.Gavel),
    PRIVACY("PRIVACY.md", "app_privacy", Icons.Default.PrivacyTip),
    SECURITY("SECURITY.md", "app_security", Icons.Default.Security),
    NOTICES("THIRD_PARTY_NOTICES.md", "app_notices", Icons.Default.Code);

    @Composable fun label() = when (this) {
        LICENSE -> tr("Lisensi aplikasi", "App license")
        PRIVACY -> tr("Kebijakan privasi", "Privacy policy")
        SECURITY -> tr("Pelaporan keamanan", "Security reporting")
        NOTICES -> tr("Lisensi pihak ketiga", "Third-party licenses")
    }
}

@Composable
internal fun DocumentLinks(onOpen: (AppDocument) -> Unit) {
    SettingsGroup(tr("Dokumen", "Documents")) {
        AppDocument.entries.forEachIndexed { index, doc ->
            if (index > 0) SettingsDivider(true)
            SettingsRow(doc.icon, doc.label(), doc.tag) { onOpen(doc) }
        }
    }
}

@Composable
internal fun DocumentReader(doc: AppDocument, text: String?, close: () -> Unit) = key(doc) {
    val colors = MaterialTheme.colorScheme
    FixedListDialog(close) {
        Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).testTag("document_reader").padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                PanelTitle(doc.icon, doc.label(), Modifier.weight(1f), Pal.Book)
                IconButton(close, Modifier.testTag("close_document")) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = com.example.ui.components.Coral) }
            }
            val scroll = rememberScrollState()
            Box(Modifier.weight(1f, fill = false).fillMaxWidth().background(colors.background, RoundedCornerShape(16.dp)).padding(14.dp)) {
                if (text == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp))
                else SelectionContainer {
                    Text(text, Modifier.verticalScroll(scroll).testTag("document_text"), color = colors.onSurface,
                        fontSize = 14.sp, lineHeight = 22.sp)
                }
            }
            if (scroll.maxValue in 1 until Int.MAX_VALUE) LinearProgressIndicator(
                progress = { scroll.value.toFloat() / scroll.maxValue.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 12.dp).height(3.dp))
        }
    }
}
