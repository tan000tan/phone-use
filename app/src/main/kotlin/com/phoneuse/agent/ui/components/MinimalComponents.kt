package com.phoneuse.agent.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette

/**
 * 1:1 对标 MChat `SettingsCard`（圆角 22dp，极细 0.8dp 描边，纯净卡片底色）。
 */
@Composable
fun HairlineCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val shape = RoundedCornerShape(22.dp)
    val baseModifier = modifier
        .fillMaxWidth()
        .clip(shape)
        .background(palette.card)
        .border(0.8.dp, palette.hairline, shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(16.dp)
    Column(modifier = baseModifier, content = content)
}

/**
 * 1:1 对标 MChat `SettingsCard` + `SettingsRow` 分组卡片容器（圆角 22dp，行间 16dp 缩进分割线）。
 */
@Composable
fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.card)
            .border(0.8.dp, palette.hairline, shape),
        content = content
    )
}

/**
 * 1:1 对标 MChat `SettingsRow`：左图标+标题/副标题，右值+右箭头。
 */
@Composable
fun SettingsGroupRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    icon: ImageVector? = null,
    showChevron: Boolean = true
) {
    val palette = LocalPhoneUsePalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, top = 15.dp, end = 14.dp, bottom = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.textPrimary,
                modifier = Modifier.size(19.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
            }
        }
        if (!value.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = value,
                color = palette.textSecondary,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showChevron) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun SettingsGroupDivider() {
    val palette = LocalPhoneUsePalette.current
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.8.dp,
        color = palette.hairline
    )
}

/**
 * 对标 MChat `FloatingOrbButton`：圆形轻描边按钮，用于顶栏抽屉/返回/悬浮窗入口。
 */
@Composable
fun OrbIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    tint: Color? = null,
    containerColor: Color? = null
) {
    val palette = LocalPhoneUsePalette.current
    Surface(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = CircleShape,
        color = containerColor ?: palette.card,
        border = BorderStroke(0.8.dp, palette.hairline)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint ?: palette.textPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * 对标 MChat `SettingsScaffold` 规范二级页顶栏：
 * 自动适配 `statusBarsPadding()`，包含圆形 `←` 返回按钮、居中/左对齐标题与可选右侧操作。
 */
@Composable
fun SecondaryPageTopBar(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    val palette = LocalPhoneUsePalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.settingsBackground)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbIconButton(
                icon = AppIcons.ArrowBack,
                contentDescription = "返回",
                onClick = onBack,
                size = 42.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (trailing != null) {
                Spacer(modifier = Modifier.width(8.dp))
                trailing()
            }
        }
        HorizontalDivider(thickness = 0.8.dp, color = palette.hairline)
    }
}

@Composable
fun SafetyStatusDot(
    color: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun SafetyModePill(
    mode: SafetyMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPhoneUsePalette.current
    val dotColor = palette.colorForSafetyMode(mode)
    val label = when (mode) {
        SafetyMode.READ_ONLY -> "Read-Only"
        SafetyMode.AUTO -> "Auto"
        SafetyMode.TURBO -> "Turbo"
    }
    Surface(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(999.dp),
        color = palette.card,
        border = BorderStroke(0.8.dp, palette.hairline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SafetyStatusDot(color = dotColor)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = palette.textPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 对标 MChat 紫色主操作按钮（`#7C5CFF` / `#8F73FF` + 纯白文字 + 14dp/胶囊圆角）。
 */
@Composable
fun MChatPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pillShape: Boolean = false
) {
    val palette = LocalPhoneUsePalette.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(46.dp),
        shape = if (pillShape) CircleShape else RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.accent,
            contentColor = palette.onPrimaryAction,
            disabledContainerColor = palette.accent.copy(alpha = 0.45f),
            disabledContentColor = palette.onPrimaryAction.copy(alpha = 0.8f)
        )
    ) {
        Text(text = text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * 保留兼容签名，内部统一转发至 MChat 紫色主按钮（彻底清除纯黑按钮）。
 */
@Composable
fun MonochromePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) = MChatPrimaryButton(
    text = text,
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    pillShape = false
)

@Composable
fun MonochromeOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color? = null
) {
    val palette = LocalPhoneUsePalette.current
    val fg = accentColor ?: palette.textPrimary
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        border = BorderStroke(0.8.dp, accentColor?.copy(alpha = 0.65f) ?: palette.hairline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = fg)
    ) {
        Text(text = text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun SectionHeaderRow(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val palette = LocalPhoneUsePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}
