package com.example.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Thin edge that catches light at the top left. Null in light appearance. */
@Composable
fun glassBorder(): BorderStroke? = if (!IsDarkAppearance) null else BorderStroke(1.dp, Brush.linearGradient(
    listOf(Color.White.copy(alpha = .20f), Color.White.copy(alpha = .05f), Color(0xFF24E5C1).copy(alpha = .14f))))

/** Screen background with two soft glows in dark appearance, plain background in light. */
@Composable
fun Modifier.obsidianBackdrop(): Modifier {
    val base = background(MaterialTheme.colorScheme.background)
    if (!IsDarkAppearance) return base
    return base.drawBehind {
        fun glow(color: Color, center: Offset) =
            drawRect(Brush.radialGradient(listOf(color, Color.Transparent), center, size.width.coerceAtLeast(1f)))
        glow(Color(0xFF24E5C1).copy(alpha = .10f), Offset(0f, 0f))
        glow(Color(0xFFB084FF).copy(alpha = .09f), Offset(size.width, size.height * .45f))
    }
}
