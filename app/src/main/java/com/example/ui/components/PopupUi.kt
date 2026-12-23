package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val PanelShape = RoundedCornerShape(24.dp)
internal val FieldShape = RoundedCornerShape(16.dp)

@Composable
internal fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    DropdownMenu(expanded, onDismissRequest, modifier = Modifier.widthIn(min = 192.dp).testTag("action_menu"),
        shape = RoundedCornerShape(24.dp), containerColor = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .65f)),
        tonalElevation = 0.dp, shadowElevation = 6.dp, content = content)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FormDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit
) {
    androidx.compose.ui.window.Dialog(onDismissRequest,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.padding(16.dp).imePadding().widthIn(max = 440.dp).fillMaxWidth().then(modifier),
            shape = PanelShape, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                title()
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    dismissButton()
                    confirmButton()
                }
            }
        }
    }
}

@Composable
internal fun PanelTitle(icon: ImageVector, label: String, modifier: Modifier = Modifier, pal: Pal? = null) {
    val colors = MaterialTheme.colorScheme
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (pal != null) CompanionArt(pal, Modifier.size(54.dp))
        else Box(Modifier.size(40.dp).background(colors.primaryContainer, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(21.dp), tint = colors.onPrimaryContainer)
        }
        Text(label, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp, color = colors.onSurface)
    }
}
