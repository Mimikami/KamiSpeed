package com.kamispeed.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.kamispeed.app.data.AccentTheme
import com.kamispeed.app.data.ThemeMode

private val DarkBg = Color(0xFF0D1117)
private val DarkSurface = Color(0xFF161B22)
private val DarkSurfaceHigh = Color(0xFF1E2530)
private val DarkOutline = Color(0xFF2B3442)

private val LightBg = Color(0xFFF6F8FA)
private val LightSurface = Color(0xFFFFFFFF)
private val LightSurfaceHigh = Color(0xFFEEF2F6)
private val LightOutline = Color(0xFFD0D7DE)

fun accentPrimaryColor(accent: AccentTheme): Color = when (accent) {
    AccentTheme.EMERALD -> Color(0xFF2EE588)
    AccentTheme.CYAN -> Color(0xFF22D3EE)
    AccentTheme.AMBER -> Color(0xFFF59E0B)
    AccentTheme.VIOLET -> Color(0xFFA78BFA)
    AccentTheme.DYNAMIC -> Color(0xFF2EE588)
}

@Composable
fun KamiSpeedTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    accent: AccentTheme = AccentTheme.EMERALD,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val context = LocalContext.current

    val colorScheme = if (accent == AccentTheme.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        val primary = accentPrimaryColor(accent)
        if (isDark) {
            darkColorScheme(
                primary = primary,
                onPrimary = Color(0xFF061A10),
                primaryContainer = primary.copy(alpha = 0.16f),
                onPrimaryContainer = primary,
                secondary = Color(0xFF60A5FA),
                background = DarkBg,
                surface = DarkSurface,
                surfaceVariant = DarkSurfaceHigh,
                surfaceContainerLow = DarkSurface,
                surfaceContainer = DarkSurface,
                surfaceContainerHigh = DarkSurfaceHigh,
                outline = DarkOutline,
                onBackground = Color(0xFFE6EDF3),
                onSurface = Color(0xFFE6EDF3),
                onSurfaceVariant = Color(0xFF8B949E),
                error = Color(0xFFEF4444),
            )
        } else {
            val lightPrimary = when (accent) {
                AccentTheme.EMERALD -> Color(0xFF0E9F57)
                AccentTheme.CYAN -> Color(0xFF0891B2)
                AccentTheme.AMBER -> Color(0xFFD97706)
                AccentTheme.VIOLET -> Color(0xFF7C3AED)
                AccentTheme.DYNAMIC -> Color(0xFF0E9F57)
            }
            lightColorScheme(
                primary = lightPrimary,
                onPrimary = Color.White,
                primaryContainer = lightPrimary.copy(alpha = 0.14f),
                onPrimaryContainer = lightPrimary,
                secondary = Color(0xFF2563EB),
                background = LightBg,
                surface = LightSurface,
                surfaceVariant = LightSurfaceHigh,
                surfaceContainerLow = LightSurface,
                surfaceContainer = LightSurface,
                surfaceContainerHigh = LightSurfaceHigh,
                outline = LightOutline,
                onBackground = Color(0xFF1F2328),
                onSurface = Color(0xFF1F2328),
                onSurfaceVariant = Color(0xFF57606A),
                error = Color(0xFFDC2626),
            )
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
