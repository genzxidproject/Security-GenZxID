package com.example.ui.theme

import android.content.Context
import android.content.ContextWrapper
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.data.preferences.AppPreferencesStore

internal val LightColorScheme = lightColorScheme(
    primary = Color(0xFF225AD7), onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EEFF), onPrimaryContainer = Color(0xFF123D82),
    secondary = Color(0xFF225AD7), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDAE9FF), onSecondaryContainer = Color(0xFF193E78),
    tertiary = Color(0xFF216AAB), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDDF0FF), onTertiaryContainer = Color(0xFF163D59),
    background = Color(0xFFF4F7FC), onBackground = Color(0xFF1E293B),
    surface = Color.White, onSurface = Color(0xFF1E293B),
    surfaceVariant = Color(0xFFF0F4FA), onSurfaceVariant = Color(0xFF58677B),
    surfaceDim = Color(0xFFE4EAF3), surfaceBright = Color.White,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF4F7FC),
    surfaceContainer = Color(0xFFF0F4FA), surfaceContainerHigh = Color(0xFFE9EEF7),
    surfaceContainerHighest = Color(0xFFDBE4F2),
    outline = Color(0xFF7E8B9E), outlineVariant = Color(0xFFDBE4F2),
    error = Color(0xFFB91C1C), onError = Color.White,
    errorContainer = Color(0xFFFEE2E2), onErrorContainer = Color(0xFF7F1D1D),
    inverseSurface = Color(0xFF263343), inverseOnSurface = Color(0xFFF1F5FB),
    inversePrimary = Color(0xFF91BDFF), scrim = Color.Black,
    surfaceTint = Color.Transparent
)

// Obsidian Glass: deep navy surfaces with mint, blue and lavender accents.
internal val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF24E5C1), onPrimary = Color(0xFF00261F),
    primaryContainer = Color(0xFF0C3B36), onPrimaryContainer = Color(0xFFC9FFF3),
    secondary = Color(0xFF24E5C1), onSecondary = Color(0xFF00261F),
    secondaryContainer = Color(0xFF124641), onSecondaryContainer = Color(0xFFC9FFF3),
    tertiary = Color(0xFF38A8FF), onTertiary = Color(0xFF001E33),
    tertiaryContainer = Color(0xFF0F3456), onTertiaryContainer = Color(0xFFD3EBFF),
    background = Color(0xFF070B14), onBackground = Color(0xFFEAF2FF),
    surface = Color(0xFF111A2A), onSurface = Color(0xFFEAF2FF),
    surfaceVariant = Color(0xFF1A2538), onSurfaceVariant = Color(0xFFA9B8CF),
    surfaceDim = Color(0xFF050810), surfaceBright = Color(0xFF26344C),
    surfaceContainerLowest = Color(0xFF050810), surfaceContainerLow = Color(0xFF0C1220),
    surfaceContainer = Color(0xFF151F31), surfaceContainerHigh = Color(0xFF1A2538),
    surfaceContainerHighest = Color(0xFF223048),
    outline = Color(0xFF7386A3), outlineVariant = Color(0xFF24344D),
    error = Color(0xFFFF6B7A), onError = Color(0xFF3A0008),
    errorContainer = Color(0xFF4F1822), onErrorContainer = Color(0xFFFFDADD),
    inverseSurface = Color(0xFFEAF2FF), inverseOnSurface = Color(0xFF111A2A),
    inversePrimary = Color(0xFF00695A), scrim = Color.Black,
    surfaceTint = Color.Transparent
)

internal fun resolveDarkAppearance(mode: String, systemDark: Boolean): Boolean = when (mode) {
    "light" -> false
    "dark" -> true
    else -> systemDark
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean? = null,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val store = remember(context) { AppPreferencesStore(context) }
    DisposableEffect(store) { onDispose { store.close() } }
    val preferences by store.state.collectAsState()
    val dark = darkTheme ?: resolveDarkAppearance(preferences.themeMode, isSystemInDarkTheme())
    val nightMode = when (preferences.themeMode) {
        "light" -> AppCompatDelegate.MODE_NIGHT_NO
        "dark" -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }
    SideEffect {
        val activity = context.appCompatActivity()
        if (darkTheme == null && activity != null && activity.delegate.localNightMode != nightMode) {
            activity.delegate.localNightMode = nightMode
        }
    }
    CompositionLocalProvider(LocalDarkAppearance provides dark) {
        MaterialTheme(
            colorScheme = if (dark) DarkColorScheme else LightColorScheme,
            typography = Typography,
            shapes = Shapes(
                small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp),
                large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp)
            ),
        ) {
            CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content)
        }
    }
}

private tailrec fun Context.appCompatActivity(): AppCompatActivity? = when (this) {
    is AppCompatActivity -> this
    is ContextWrapper -> baseContext.appCompatActivity()
    else -> null
}
