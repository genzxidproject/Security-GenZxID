package com.example.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.ui.i18n.tr
import com.example.ui.theme.TerminalFont
import kotlin.math.roundToInt

@Composable
internal fun ShortcutEditor(draft: List<TerminalShortcut>, extra: Boolean, onReorder: (List<TerminalShortcut>) -> Unit,
                            onCancel: () -> Unit, onSave: () -> Unit) {
    var chosen by remember { mutableStateOf(draft.first()) }
    val index = draft.indexOf(chosen)
    fun move(to: Int) { onReorder(draft.moveShortcut(index, to)) }
    Text(tr("Seret pintasan untuk mengubah urutan, atau ketuk lalu gunakan tombol di bawah.",
        "Drag shortcuts to reorder them, or select one and use the buttons below."), color = ShellMuted,
        fontSize = 14.sp, lineHeight = 20.sp)
    if (!extra) Text(tr("Pintasan redup akan muncul saat Tombol tambahan aktif.",
        "Dimmed shortcuts appear when Extra keys is on."), color = ShellMuted, fontSize = 13.sp)
    ShortcutGrid(draft, chosen, extra, onSelect = { chosen = it }, onReorder = onReorder)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${index + 1} / ${draft.size}  ·  ${chosen.label()}", Modifier.weight(1f),
            fontWeight = FontWeight.SemiBold, color = ShellInk, fontSize = 14.sp)
        TextButton(onClick = { onReorder(TerminalShortcut.entries) }, enabled = draft != TerminalShortcut.entries,
            modifier = Modifier.testTag("reset_shortcuts")) {
            Icon(Icons.Default.RestartAlt, null, Modifier.size(18.dp), tint = ShellAccent)
            Spacer(Modifier.width(5.dp))
            Text(tr("Reset", "Reset"))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { move(0) }, enabled = index > 0, shape = ShortcutShape,
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("shortcut_first")) {
            Icon(Icons.Default.FirstPage, null, Modifier.size(20.dp), tint = ShellAccent)
            Spacer(Modifier.width(4.dp))
            Text(tr("Paling kiri", "Move to start"))
        }
        FilledTonalIconButton({ move(index - 1) }, Modifier.size(48.dp).testTag("shortcut_move_left"),
            shape = ShortcutShape, enabled = index > 0) {
            Icon(Icons.Default.ChevronLeft, tr("Geser ke kiri", "Move left"))
        }
        FilledTonalIconButton({ move(index + 1) }, Modifier.size(48.dp).testTag("shortcut_move_right"),
            shape = ShortcutShape, enabled = index < draft.lastIndex) {
            Icon(Icons.Default.ChevronRight, tr("Geser ke kanan", "Move right"))
        }
    }
    Spacer(Modifier.height(2.dp))
    SessionButtons(onCancel = onCancel, onConfirm = onSave)
}

private val ShortcutShape = RoundedCornerShape(12.dp)

@Composable
private fun ShortcutGrid(order: List<TerminalShortcut>, chosen: TerminalShortcut, extra: Boolean,
                         onSelect: (TerminalShortcut) -> Unit, onReorder: (List<TerminalShortcut>) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup().testTag("shortcut_grid")) {
        val columns = if (maxWidth >= 460.dp) 5 else 3
        val stepX = maxWidth / columns
        val stepY = 56.dp
        val rows = (order.size + columns - 1) / columns
        Spacer(Modifier.size(maxWidth, stepY * rows))
        var dragging by remember(order) { mutableStateOf<TerminalShortcut?>(null) }
        var delta by remember { mutableStateOf(Offset.Zero) }
        var target by remember { mutableIntStateOf(0) }
        val preview = dragging?.let { order.moveShortcut(order.indexOf(it), target) } ?: order
        order.forEachIndexed { index, item ->
            key(item.id) {
                val active = item == chosen
                val lifted = item == dragging
                val slot = if (lifted) index else preview.indexOf(item)
                val label = item.label()
                val hidden = item.extra && !extra
                val color = when { active -> ShellAccent; hidden -> ShellMuted; else -> ShellInk }
                val position = tr("Posisi ${index + 1} dari ${order.size}", "Position ${index + 1} of ${order.size}")
                val hiddenLabel = tr("Tersembunyi", "Hidden")
                Box(Modifier.offset(x = stepX * (slot % columns), y = stepY * (slot / columns))
                    .size(stepX, stepY).padding(3.dp).zIndex(if (lifted) 1f else 0f)
                    .pointerInput(order, columns) {
                        detectDragGestures(
                            onDragStart = {
                                onSelect(item)
                                dragging = item
                                delta = Offset.Zero
                                target = index
                            },
                            onDragEnd = {
                                dragging = null
                                onReorder(order.moveShortcut(index, target))
                            },
                            onDragCancel = { dragging = null }
                        ) { change, amount ->
                            change.consume()
                            delta += amount
                            val column = (index % columns + (delta.x / stepX.toPx()).roundToInt()).coerceIn(0, columns - 1)
                            val row = (index / columns + (delta.y / stepY.toPx()).roundToInt()).coerceIn(0, rows - 1)
                            target = (row * columns + column).coerceAtMost(order.lastIndex)
                        }
                    }
                    .graphicsLayer {
                        translationX = if (lifted) delta.x else 0f
                        translationY = if (lifted) delta.y else 0f
                        shadowElevation = if (lifted) 6.dp.toPx() else 0f
                        shape = ShortcutShape
                    }
                    .clip(ShortcutShape).background(when { active -> ShellSelected; hidden -> ShellCanvas; else -> ShellKey })
                    .border(1.dp, if (active) ShellAccent else Color.Transparent, ShortcutShape)
                    .selectable(active, role = Role.RadioButton) { onSelect(item) }
                    .semantics {
                        contentDescription = label
                        stateDescription = if (hidden) "$position · $hiddenLabel" else position
                    }.testTag("edit_shortcut_${item.id}"), contentAlignment = Alignment.Center) {
                    val icon = item.icon()
                    if (icon != null) Icon(icon, null, Modifier.size(21.dp), tint = color)
                    else {
                        val text = checkNotNull(item.keyLabel)
                        Text(text, fontFamily = TerminalFont, color = color,
                            fontSize = if (text.length == 1) 20.sp else 13.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
