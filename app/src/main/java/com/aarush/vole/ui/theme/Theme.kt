package com.aarush.vole.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Immutable
data class VolePalette(
    val paper: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val ink: Color,
    val muted: Color,
    val hairline: Color,
    val accent: Color,
    val danger: Color
)

object VoleTokens {
    val Light = VolePalette(
        paper = Color(0xFFFAF8F5),
        surface = Color(0xFFFFFFFF),
        surfaceSubtle = Color(0xFFF1EDE6),
        ink = Color(0xFF1A1816),
        muted = Color(0xFF5F5A54),
        hairline = Color(0xFFE6E1D8),
        accent = Color(0xFFBF4329),
        danger = Color(0xFFB3261E)
    )

    // Warm charcoal-obsidian dark mode — never cold blue-gray AI slop.
    val Dark = VolePalette(
        paper = Color(0xFF11100F),
        surface = Color(0xFF1A1917),
        surfaceSubtle = Color(0xFF24221F),
        ink = Color(0xFFF5F2EC),
        muted = Color(0xFFA8A29A),
        hairline = Color(0xFF2E2B27),
        accent = Color(0xFFE0654A),
        danger = Color(0xFFF25C54)
    )

    val PageMargin = 24.dp
    val SectionGap = 28.dp
    val RowPaddingV = 20.dp
    val RadiusControl = 8.dp
    val RadiusCard = 14.dp
}

val LocalVoleColors = staticCompositionLocalOf { VoleTokens.Light }

object VoleThemeTokens {
    val colors: VolePalette
        @Composable get() = LocalVoleColors.current
}

@Composable
fun VoleTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val palette = if (useDark) VoleTokens.Dark else VoleTokens.Light
    val scheme = if (useDark) {
        darkColorScheme(
            primary = palette.ink,
            onPrimary = palette.paper,
            primaryContainer = palette.surfaceSubtle,
            onPrimaryContainer = palette.ink,
            secondary = palette.accent,
            onSecondary = palette.paper,
            secondaryContainer = palette.surfaceSubtle,
            onSecondaryContainer = palette.ink,
            tertiary = palette.accent,
            onTertiary = palette.paper,
            background = palette.paper,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.muted,
            surfaceContainerLowest = palette.paper,
            surfaceContainerLow = palette.paper,
            surfaceContainer = palette.surface,
            surfaceContainerHigh = palette.surfaceSubtle,
            surfaceContainerHighest = palette.surfaceSubtle,
            outline = palette.hairline,
            outlineVariant = palette.hairline,
            error = palette.danger,
            onError = palette.paper,
            errorContainer = palette.surfaceSubtle,
            onErrorContainer = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.ink,
            onPrimary = palette.paper,
            primaryContainer = palette.surfaceSubtle,
            onPrimaryContainer = palette.ink,
            secondary = palette.accent,
            onSecondary = palette.surface,
            secondaryContainer = palette.surfaceSubtle,
            onSecondaryContainer = palette.ink,
            tertiary = palette.accent,
            onTertiary = palette.surface,
            background = palette.paper,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.muted,
            surfaceContainerLowest = palette.paper,
            surfaceContainerLow = palette.paper,
            surfaceContainer = palette.surface,
            surfaceContainerHigh = palette.surfaceSubtle,
            surfaceContainerHighest = palette.surfaceSubtle,
            outline = palette.hairline,
            outlineVariant = palette.hairline,
            error = palette.danger,
            onError = palette.surface,
            errorContainer = palette.surfaceSubtle,
            onErrorContainer = palette.danger
        )
    }

    CompositionLocalProvider(LocalVoleColors provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
