package com.example.ui.navigation

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import com.example.AppTab
import kotlin.math.roundToInt

@Composable
internal fun rememberNavigationAnimationsEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun readEnabled() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    var enabled by remember(resolver) { mutableStateOf(readEnabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { enabled = readEnabled() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        enabled = readEnabled()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled
}

// Preserve scroll/draft/session state, but only place one page. In particular,
// a transparent outgoing page is still hit-testable during a rapid reversal.
internal fun Modifier.navigationPage(tab: AppTab, selected: AppTab): Modifier =
    then(if (tab == selected) Modifier else Modifier.clearAndSetSemantics {})
        .layout { measurable, constraints ->
            if (tab != selected) layout(0, 0) {} else {
                val page = measurable.measure(constraints)
                layout(page.width, page.height) { page.placeRelative(0, 0) }
            }
        }

internal fun navigationTabAt(x: Float, width: Float, count: Int, rtl: Boolean): Int {
    if (width <= 0f || count <= 1) return 0
    val physical = (x / width * count).toInt().coerceIn(0, count - 1)
    return if (rtl) count - 1 - physical else physical
}

internal fun nearestNavigationTab(position: Float, count: Int): Int =
    position.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

internal fun Modifier.navigationContentPadding(navigationHeight: Dp, ime: WindowInsets): Modifier =
    windowInsetsPadding(ime.union(WindowInsets(bottom = navigationHeight)))
