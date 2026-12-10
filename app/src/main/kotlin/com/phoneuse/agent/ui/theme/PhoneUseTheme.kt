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
 * 1:1 复刻本机 MChat (`lib/theme/app_theme.dart`) 紫色视觉令牌与 UI_SPEC 四色安全语义体系：
 * - 主色紫色：浅色 `#7C5CFF`（`AppColors.accent`），深色 `#8F73FF`（`AppColors.accentDark`），白字 `#FFFFFF`；
 * - 浅紫气泡与图标容器：浅色气泡 `#EDE9F8` / 容器 `#F1ECFF`，深色气泡 `#2C283B` / 容器 `#2D2740`；
 * - 浅色表面阶梯：聊天背景 `#FFFFFF`、设置/抽屉 `#F9F9F9`、输入框 `#F4F4F4`、选中行 `#ECECEC`、细边框 `#E5E5E5`；
 * - 深色表面阶梯：聊天背景 `#212121`、设置/抽屉 `#171717`、卡片/输入框 `#2F2F2F`、细边框 `#383838`。
 */
@Immutable
data class PhoneUsePalette(
    val isDark: Boolean,
    val accent: Color,
    val accentSoft: Color,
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

val MChatLightPalette = PhoneUsePalette(
    isDark = false,
    accent = Color(0xFF7C5CFF),
    accentSoft = Color(0xFFF1ECFF),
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
    primaryAction = Color(0xFF7C5CFF),
    onPrimaryAction = Color(0xFFFFFFFF),
    sendDisabledBg = Color(0xFFD7D7D7),
    sendDisabledFg = Color(0xFFFFFFFF),
    safetyReadOnly = Color(0xFF64748B),
    safetyAuto = Color(0xFF10B981),
    safetyTurbo = Color(0xFFF59E0B),
    danger = Color(0xFFE5484D)
)

val MChatDarkPalette = PhoneUsePalette(
    isDark = true,
    accent = Color(0xFF8F73FF),
    accentSoft = Color(0xFF2D2740),
    background = Color(0xFF212121),
    settingsBackground = Color(0xFF171717),
    drawerBackground = Color(0xFF171717),
    surface = Color(0xFF2F2F2F),
    card = Color(0xFF2F2F2F),
    field = Color(0xFF2F2F2F),
    userBubble = Color(0xFF2C283B),
    sidebarSelected = Color(0xFF2F2F2F),
    codeBackground = Color(0xFF0D0D0D),
    hairline = Color(0xFF383838),
    textPrimary = Color(0xFFECECEC),
    textSecondary = Color(0xFFB4B4B4),
    placeholder = Color(0xFF8E8E8E),
    primaryAction = Color(0xFF8F73FF),
    onPrimaryAction = Color(0xFFFFFFFF),
    sendDisabledBg = Color(0xFF676767),
    sendDisabledFg = Color(0xFF2F2F2F),
    safetyReadOnly = Color(0xFF94A3B8),
    safetyAuto = Color(0xFF34D399),
    safetyTurbo = Color(0xFFFBBF24),
    danger = Color(0xFFE5484D)
)

val LocalPhoneUsePalette = staticCompositionLocalOf { MChatLightPalette }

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
    val palette = if (useDark) MChatDarkPalette else MChatLightPalette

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
            primary = palette.accent,
            onPrimary = palette.onPrimaryAction,
            secondary = palette.accent,
            onSecondary = palette.onPrimaryAction,
            primaryContainer = palette.accentSoft,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.card,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.field,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.hairline,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onPrimaryAction,
            secondary = palette.accent,
            onSecondary = palette.onPrimaryAction,
            primaryContainer = palette.accentSoft,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.card,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.field,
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
