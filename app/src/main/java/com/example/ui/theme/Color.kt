package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

enum class SunmixThemeMode(val label: String) {
    WHITE("White & Gold"),
    BLACK("Royal Black & Gold");

    companion object {
        fun fromStored(value: String?): SunmixThemeMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: WHITE
    }
}

@Immutable
data class SunmixPalette(
    val canvas: Color,
    val surface: Color,
    val surface2: Color,
    val surfaceElevated: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val dockBackground: Color,
    val isDark: Boolean,
)

// Exact Black Theme tokens: #040507 canvas, #0b0e15 surface, #121824 surface-2
val BlackPalette = SunmixPalette(
    canvas = Color(0xFF040507),
    surface = Color(0xFF0B0E15),
    surface2 = Color(0xFF121824),
    surfaceElevated = Color(0xFF161D2B),
    border = Color(0x1CFFFFFF),
    borderStrong = Color(0x2EFFFFFF),
    textPrimary = Color(0xFFF3F6FC),
    textSecondary = Color(0xFFA6B2C8),
    textMuted = Color(0xFF6B7890),
    dockBackground = Color(0xE8070A10),
    isDark = true,
)

// Exact White Theme tokens: #f4f6fa canvas, #ffffff surface, #eef2f8 surface-2
val WhitePalette = SunmixPalette(
    canvas = Color(0xFFF4F6FA),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFEEF2F8),
    surfaceElevated = Color(0xFFE5ECF5),
    border = Color(0x160E172A),
    borderStrong = Color(0x280E172A),
    textPrimary = Color(0xFF0C1220),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF7B879B),
    dockBackground = Color(0xF0FFFFFF),
    isDark = false,
)

val AccentSuccess = Color(0xFF10B981)
val AccentDanger = Color(0xFFEF4444)
val AccentWarning = Color(0xFFF59E0B)
