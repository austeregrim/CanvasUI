package org.canvasui.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.canvasui.app.data.ThemePreference

object StudioColors {
    val ReadyGreen = Color(0xFF66BB6A)
    val WarningAmber = Color(0xFFFFB74D)
    val ErrorRed = Color(0xFFEF5350)
    val MaskCrimson = Color(0x88E53935)
    val AccentCyan = Color(0xFF4CC2FF)
}

private val DarkStudioColorScheme = darkColorScheme(
    primary = Color(0xFF4CC2FF),
    onPrimary = Color(0xFF002438),
    primaryContainer = Color(0xFF0E4A68),
    onPrimaryContainer = Color(0xFFCDEEFF),
    secondary = Color(0xFF90CAF9),
    onSecondary = Color(0xFF002742),
    secondaryContainer = Color(0xFF283543),
    onSecondaryContainer = Color(0xFFD6E6F5),
    background = Color(0xFF121417),
    onBackground = Color(0xFFE6E8EC),
    surface = Color(0xFF1B1E23),
    onSurface = Color(0xFFE6E8EC),
    surfaceVariant = Color(0xFF252A32),
    onSurfaceVariant = Color(0xFFAAB2BE),
    outline = Color(0xFF3A414C),
    outlineVariant = Color(0xFF2C323B),
    error = Color(0xFFEF5350),
    onError = Color(0xFF3B0909)
)

private val LightStudioColorScheme = lightColorScheme(
    primary = Color(0xFF006D9E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCE8F9),
    onPrimaryContainer = Color(0xFF002538),
    background = Color(0xFFF3F4F6),
    onBackground = Color(0xFF1A1C1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1C1E),
    surfaceVariant = Color(0xFFE7EAEF),
    onSurfaceVariant = Color(0xFF4A515A),
    outline = Color(0xFFC4CAD4)
)

@Composable
fun CanvasUiTheme(
    themePreference: ThemePreference = ThemePreference.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themePreference) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkStudioColorScheme else LightStudioColorScheme,
        content = content
    )
}
