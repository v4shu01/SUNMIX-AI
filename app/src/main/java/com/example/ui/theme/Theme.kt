package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

val LocalSunmixPalette = staticCompositionLocalOf { WhitePalette }
val LocalOrbPreset = staticCompositionLocalOf { OrbPresets.default }
val LocalThemeMode = staticCompositionLocalOf { SunmixThemeMode.WHITE }

object SunmixThemeTokens {
    val palette: SunmixPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalSunmixPalette.current

    val orb: OrbPreset
        @Composable
        @ReadOnlyComposable
        get() = LocalOrbPreset.current

    val mode: SunmixThemeMode
        @Composable
        @ReadOnlyComposable
        get() = LocalThemeMode.current
}

private val SunmixShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SunmixTheme(
    themeMode: SunmixThemeMode = SunmixThemeMode.WHITE,
    activeOrb: OrbPreset = OrbPresets.default,
    content: @Composable () -> Unit,
) {
    val palette = if (themeMode == SunmixThemeMode.BLACK) BlackPalette else WhitePalette
    val onAccent = if (activeOrb.accent.luminance() > 0.45f) Color(0xFF0A0A0D) else Color(0xFFFFFFFF)

    val colorScheme = if (themeMode == SunmixThemeMode.BLACK) {
        darkColorScheme(
            primary = activeOrb.accent,
            onPrimary = onAccent,
            secondary = activeOrb.orbB,
            onSecondary = Color.White,
            tertiary = activeOrb.orbA,
            background = palette.canvas,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surface2,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderStrong,
            outlineVariant = palette.border,
            error = AccentDanger,
            onError = Color.White,
        )
    } else {
        // Ensure crisp contrast on light canvas for pale orbs like Platinum Core or Champagne
        val lightSafeAccent = if (activeOrb.accent.luminance() > 0.62f) activeOrb.orbB else activeOrb.accent
        val lightOnAccent = if (lightSafeAccent.luminance() > 0.48f) Color(0xFF04070D) else Color.White
        lightColorScheme(
            primary = lightSafeAccent,
            onPrimary = lightOnAccent,
            secondary = activeOrb.orbB,
            onSecondary = Color.White,
            tertiary = activeOrb.orbA,
            background = palette.canvas,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surface2,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderStrong,
            outlineVariant = palette.border,
            error = AccentDanger,
            onError = Color.White,
        )
    }

    CompositionLocalProvider(
        LocalSunmixPalette provides palette,
        LocalOrbPreset provides activeOrb,
        LocalThemeMode provides themeMode,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SunmixTypography,
            shapes = SunmixShapes,
            content = content,
        )
    }
}
