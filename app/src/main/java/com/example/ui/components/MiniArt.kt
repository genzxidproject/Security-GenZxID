package com.example.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

// Decorative pixels stay inside the existing button: labels and hit targets are unchanged.
@Composable
internal fun MiniArt(@DrawableRes image: Int, description: String? = null, size: Int = 28) {
    Image(painterResource(image), description, Modifier.size(size.dp))
}
