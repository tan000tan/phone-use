package com.phoneuse.agent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.data.AppThemeMode

/**
 * 严格对齐 UI_SPEC.md 的纯黑白极简工具风色板与四色安全语义体系。
 */
@Immutable
data class PhoneUsePalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val card: Color,
    val hairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val primaryAction: Color,
    val onPrimaryAction: Color,
    val safetyReadOnly: Color = Color(0xFF607D8B),
    val safetyAuto: Color = Color(0xFF10A37F),
    val safetyTurbo: Color = Color(0xFFF59E0B),
    val danger: Color = Color(0xFFEF4444)
) {
    fun colorForSafetyMode(mode: SafetyMode): Color = when (mode) {
        SafetyMode.READ_ONLY -> safetyReadOnly
        SafetyMode.AUTO -> safetyAuto
        SafetyMode.TURBO -> safetyTurbo
    }
}

private val LightPalette = PhoneUsePalette(
    isDark = false,
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFF7F7F8),
    card = Color(0xFFFFFFFF),
    hairline = Color(0xFFE5E5E5),
    textPrimary = Color(0xFF0D0D0D),
    textSecondary = Color(0xFF6B7280),
    primaryAction = Color(0xFF0D0D0D),
    onPrimaryAction = Color(0xFFFFFFFF)
)

private val DarkPalette = PhoneUsePalette(
    isDark = true,
    background = Color(0xFF000000),
    surface = Color(0xFF121212),
    card = Color(0xFF1A1A1A),
    hairline = Color(0xFF2A2A2A),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF9CA3AF),
    primaryAction = Color(0xFFFFFFFF),
    onPrimaryAction = Color(0xFF000000)
)

val LocalPhoneUsePalette = staticCompositionLocalOf { LightPalette }

@Composable
fun PhoneUseTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }
    val palette = if (useDark) DarkPalette else LightPalette
    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.primaryAction,
            onPrimary = palette.onPrimaryAction,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.card,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.hairline,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.primaryAction,
            onPrimary = palette.onPrimaryAction,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.card,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.hairline,
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalPhoneUsePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
