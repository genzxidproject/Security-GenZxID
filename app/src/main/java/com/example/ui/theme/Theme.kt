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
    primary = Color(0xFF00695B), onPrimary = Color.White,
    primaryContainer = Color(0xFFC9FFF3), onPrimaryContainer = Color(0xFF005346),
    secondary = Color(0xFF287ED6), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8ECFF), onSecondaryContainer = Color(0xFF104D85),
    tertiary = Color(0xFF8754C7), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF0E1FF), onTertiaryContainer = Color(0xFF512783),
    background = Color(0xFFF3F8FA), onBackground = Color(0xFF14232D),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF14232D),
    surfaceVariant = Color(0xFFEAF2F5), onSurfaceVariant = Color(0xFF4C626D),
    surfaceDim = Color(0xFFE0EAEE), surfaceBright = Color.White,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF3F8FA),
    surfaceContainer = Color(0xFFEAF2F5), surfaceContainerHigh = Color(0xFFE0EAEE),
    surfaceContainerHighest = Color(0xFFD4E2E7),
    outline = Color(0xFF778C95), outlineVariant = Color(0xFFD1E0E5),
    error = Color(0xFFB4233B), onError = Color.White,
    errorContainer = Color(0xFFFFE1E5), onErrorContainer = Color(0xFF79172A),
    inverseSurface = Color(0xFF263943), inverseOnSurface = Color(0xFFF1F8FA),
    inversePrimary = Color(0xFF65EBD1), scrim = Color.Black,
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
