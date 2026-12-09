package com.phoneuse.agent.ui.theme

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.data.AppThemeMode

/**
 * 对标 MChat（ChatGPT 极简工具风）真实视觉令牌与 UI_SPEC 四色安全语义体系：
 * - 浅色模式：纯白主背景 `#FFFFFF`，设置/抽屉浅灰底 `#F9F9F9`，输入框 `#F4F4F4`，极细边框 `#E5E5E5`，炭黑文字 `#0D0D0D`；
 * - 深色模式：OLED 护眼深色背景 `#0F1115` / `#171717`，卡片 `#242426`，极细边框 `#343438`，高对比文字 `#ECECEC`；
 * - 自动同步状态栏与导航栏图标浅/深反色，避免边到边显示时状态栏图标不可见。
 */
@Immutable
data class PhoneUsePalette(
    val isDark: Boolean,
    val background: Color,
    val settingsBackground: Color,
    val drawerBackground: Color,
    val surface: Color,
    val card: Color,
    val field: Color,
    val userBubble: Color,
    val sidebarSelected: Color,
    val codeBackground: Color,
    val hairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val placeholder: Color,
    val primaryAction: Color,
    val onPrimaryAction: Color,
    val sendDisabledBg: Color,
    val sendDisabledFg: Color,
    val safetyReadOnly: Color,
    val safetyAuto: Color,
    val safetyTurbo: Color,
    val danger: Color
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
    settingsBackground = Color(0xFFF9F9F9),
    drawerBackground = Color(0xFFF9F9F9),
    surface = Color(0xFFF4F4F4),
    card = Color(0xFFFFFFFF),
    field = Color(0xFFF4F4F4),
    userBubble = Color(0xFFEDE9F8),
    sidebarSelected = Color(0xFFECECEC),
    codeBackground = Color(0xFFF9F9F9),
    hairline = Color(0xFFE5E5E5),
    textPrimary = Color(0xFF0D0D0D),
    textSecondary = Color(0xFF676767),
    placeholder = Color(0xFF8E8E8E),
    primaryAction = Color(0xFF0D0D0D),
    onPrimaryAction = Color(0xFFFFFFFF),
    sendDisabledBg = Color(0xFFD7D7D7),
    sendDisabledFg = Color(0xFFFFFFFF),
    safetyReadOnly = Color(0xFF64748B),
    safetyAuto = Color(0xFF10B981),
    safetyTurbo = Color(0xFFF59E0B),
    danger = Color(0xFFE5484D)
)

private val DarkPalette = PhoneUsePalette(
    isDark = true,
    background = Color(0xFF0F1115),
    settingsBackground = Color(0xFF121316),
    drawerBackground = Color(0xFF171717),
    surface = Color(0xFF212226),
    card = Color(0xFF1D1E22),
    field = Color(0xFF2A2B30),
    userBubble = Color(0xFF2C283B),
    sidebarSelected = Color(0xFF2B2C30),
    codeBackground = Color(0xFF0D0D0D),
    hairline = Color(0xFF33343A),
    textPrimary = Color(0xFFECECEC),
    textSecondary = Color(0xFFB4B4B4),
    placeholder = Color(0xFF8E8E8E),
    primaryAction = Color(0xFFFFFFFF),
    onPrimaryAction = Color(0xFF0D0D0D),
    sendDisabledBg = Color(0xFF4A4A50),
    sendDisabledFg = Color(0xFF242428),
    safetyReadOnly = Color(0xFF94A3B8),
    safetyAuto = Color(0xFF34D399),
    safetyTurbo = Color(0xFFFBBF24),
    danger = Color(0xFFF87171)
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

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            var ctx = view.context
            while (ctx is ContextWrapper) {
                if (ctx is Activity) {
                    val controller = WindowCompat.getInsetsController(ctx.window, view)
                    controller.isAppearanceLightStatusBars = !useDark
                    controller.isAppearanceLightNavigationBars = !useDark
                    break
                }
                ctx = ctx.baseContext
            }
        }
    }

    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.primaryAction,
            onPrimary = palette.onPrimaryAction,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.card,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surface,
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
            surface = palette.card,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surface,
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
