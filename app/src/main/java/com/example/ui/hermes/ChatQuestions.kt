package com.example.ui.hermes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.ui.i18n.tr
import com.example.data.hermes.ChatQuestion

internal class QuestionDraft {
    var step by mutableIntStateOf(0)
    var later by mutableStateOf(false)
    val selections = mutableStateMapOf<Int, Set<String>>()
    val custom = mutableStateMapOf<Int, String>()
    fun answers(index: Int) = selections[index].orEmpty().toList() + listOfNotNull(custom[index]?.trim()?.takeIf(String::isNotEmpty))
}

@Composable
internal fun QuestionCard(items: List<ChatQuestion>, draft: QuestionDraft, enabled: Boolean, answered: Boolean, submit: (String) -> Unit) {
    val index = draft.step
    val current = items[index]
    val colors = MaterialTheme.colorScheme
    val selected = draft.selections[index].orEmpty()
    Surface(Modifier.fillMaxWidth().testTag("chat_question"), shape = RoundedCornerShape(22.dp), color = colors.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Pertanyaan · ${index + 1} dari ${items.size}", "Question · ${index + 1} of ${items.size}"),
                color = colors.primary, style = MaterialTheme.typography.labelLarge)
            Text(if (answered) items.joinToString("\n") { it.text } else current.text, fontWeight = FontWeight.Bold)
            if (answered) Text(tr("Sudah dijawab", "Answered"), style = MaterialTheme.typography.bodySmall)
            else if (draft.later) TextButton({ draft.later = false }) { Text(tr("Jawab sekarang", "Answer now")) }
            else {
                current.options.forEachIndexed { optionIndex, value ->
                    val checked = value in selected
                    Surface(shape = RoundedCornerShape(14.dp), color = if (checked) colors.primaryContainer else colors.background) {
                        Row(Modifier.fillMaxWidth().clickable {
                            draft.selections[index] = when {
                                !current.multiple -> { draft.custom.remove(index); setOf(value) }
                                checked -> selected - value
                                else -> selected + value
                            }
                        }.testTag("answer_$optionIndex").heightIn(min = 48.dp).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (current.multiple) Checkbox(checked, null) else RadioButton(checked, null)
                            Text(value)
                        }
                    }
                }
                OutlinedTextField(draft.custom[index].orEmpty(), { value ->
                    if (!current.multiple && value.isNotBlank()) draft.selections.remove(index)
                    draft.custom[index] = value.take(1000)
                }, Modifier.fillMaxWidth().testTag("custom_answer"), placeholder = { Text(tr("Jawaban lain…", "Other answer…")) },
                    maxLines = 3, shape = RoundedCornerShape(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ draft.later = true }) { Text(tr("Nanti saja", "Later")) }
                    if (index > 0) TextButton({ draft.step-- }) { Text(tr("Kembali", "Back")) }
                    val last = index == items.lastIndex
                    Button({
                        if (!last) draft.step++ else submit(items.indices.joinToString("\n") { i -> "${i + 1}. ${draft.answers(i).joinToString(", ")}" })
                    }, Modifier.testTag("question_next"), enabled = draft.answers(index).isNotEmpty() && (!last || enabled)) {
                        Text(if (last) tr("Kirim", "Send") else tr("Lanjut", "Next"))
                    }
                }
            }
        }
    }
}

@Composable
internal fun Modifier.swipeReply(id: String, enabled: Boolean, reply: () -> Unit): Modifier {
    if (!enabled) return this
    var shift by remember(id) { mutableFloatStateOf(0f) }
    val action by rememberUpdatedState(reply)
    return offset { IntOffset(shift.toInt(), 0) }.pointerInput(id) {
        val threshold = 52.dp.toPx()
        detectHorizontalDragGestures(onDragEnd = {
            if (kotlin.math.abs(shift) >= threshold) action()
            shift = 0f
        }, onDragCancel = { shift = 0f }) { _, delta -> shift = (shift + delta).coerceIn(-threshold * 1.2f, threshold * 1.2f) }
    }
}
