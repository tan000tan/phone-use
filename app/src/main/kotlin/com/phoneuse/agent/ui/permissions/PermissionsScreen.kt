package com.phoneuse.agent.ui.permissions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.agent.device.PermissionCheckItem
import com.phoneuse.agent.device.PermissionItemId
import com.phoneuse.agent.device.PermissionStatus
import com.phoneuse.agent.device.RomBrand
import com.phoneuse.agent.device.RomSettingsTarget
import com.phoneuse.agent.state.PermissionsUiState
import com.phoneuse.agent.ui.components.HairlineCard
import com.phoneuse.agent.ui.components.MonochromeOutlinedButton
import com.phoneuse.agent.ui.components.MonochromePrimaryButton
import com.phoneuse.agent.ui.components.SafetyStatusDot
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette

/**
 * 第 6 页（7.2）：荣耀 MagicOS / 红米 HyperOS 权限体检与 Shizuku 一键恢复页。
 */
@Composable
fun PermissionsScreen(
    uiState: PermissionsUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: (RomSettingsTarget) -> Unit,
    onRestoreAccessibilityViaShizuku: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val report = uiState.report

    LaunchedEffect(Unit) {
        onRefresh()
    }

    val coreGrantedCount = report.items.count { it.isRequiredCore && it.status == PermissionStatus.GRANTED }
    val coreTotalCount = report.items.count { it.isRequiredCore }
    val enhancedGrantedCount = report.items.count { !it.isRequiredCore && it.status == PermissionStatus.GRANTED }
    val enhancedTotalCount = report.items.count { !it.isRequiredCore }

    Scaffold(
        containerColor = palette.background,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth().background(palette.background)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.ArrowBack, contentDescription = "返回", tint = palette.textPrimary)
                    }
                    Text(
                        "权限体检与保活",
                        color = palette.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onRefresh) {
                        Text("刷新状态", color = palette.textPrimary, fontSize = 13.sp)
                    }
                }
                HorizontalDivider(color = palette.hairline)
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                HairlineCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "核心权限 $coreGrantedCount/$coreTotalCount · 增强能力 $enhancedGrantedCount/$enhancedTotalCount",
                                color = palette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "当前识别系统：${romDisplayName(report.romBrand)}",
                                color = palette.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        SafetyStatusDot(
                            color = if (report.allCoreReady) palette.safetyAuto else palette.safetyTurbo
                        )
                    }
                }
            }

            uiState.lastRestoreMessage?.let { msg ->
                item {
                    HairlineCard {
                        Text(msg, color = palette.safetyAuto, fontSize = 12.sp)
                    }
                }
            }

            items(report.items, key = { it.id.name }) { item ->
                PermissionItemCard(
                    item = item,
                    isRestoring = uiState.isRestoringAccessibility,
                    onOpenSettings = onOpenSettings,
                    onRestoreViaShizuku = onRestoreAccessibilityViaShizuku
                )
            }

            item {
                HairlineCard {
                    Text(
                        text = romGuideTitle(report.romBrand),
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = romGuideSteps(report.romBrand),
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    MonochromeOutlinedButton(
                        text = "前往系统自启动 / 后台管理",
                        onClick = { onOpenSettings(RomSettingsTarget.AUTO_START_AND_BACKGROUND) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionItemCard(
    item: PermissionCheckItem,
    isRestoring: Boolean,
    onOpenSettings: (RomSettingsTarget) -> Unit,
    onRestoreViaShizuku: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val statusColor = when (item.status) {
        PermissionStatus.GRANTED -> palette.safetyAuto
        PermissionStatus.DENIED -> palette.danger
        PermissionStatus.NEEDS_ACTION -> palette.safetyTurbo
        PermissionStatus.NOT_INSTALLED -> palette.safetyReadOnly
    }
    val statusText = when (item.status) {
        PermissionStatus.GRANTED -> "已就绪"
        PermissionStatus.DENIED -> "未开启"
        PermissionStatus.NEEDS_ACTION -> "待授权/待启动"
        PermissionStatus.NOT_INSTALLED -> "未安装"
    }
    val target = when (item.id) {
        PermissionItemId.ACCESSIBILITY_SERVICE -> RomSettingsTarget.ACCESSIBILITY_SETTINGS
        PermissionItemId.FLOATING_OVERLAY -> RomSettingsTarget.OVERLAY_PERMISSION
        PermissionItemId.HELPER_IME -> RomSettingsTarget.IME_SETTINGS
        PermissionItemId.SHIZUKU -> RomSettingsTarget.APP_DETAILS
        PermissionItemId.BATTERY_OPTIMIZATION -> RomSettingsTarget.BATTERY_OPTIMIZATION
    }

    HairlineCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SafetyStatusDot(color = statusColor)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(item.title, color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (item.isRequiredCore) "必需" else "可选",
                        color = palette.textSecondary,
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(item.description, color = palette.textSecondary, fontSize = 12.sp)
            }
            Text(statusText, color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }

        if (item.status != PermissionStatus.GRANTED) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonochromeOutlinedButton(
                    text = "前往设置",
                    onClick = { onOpenSettings(target) },
                    modifier = Modifier.weight(1f)
                )
                if (item.canAutoRestoreWithShizuku) {
                    MonochromePrimaryButton(
                        text = if (isRestoring) "恢复中…" else "一键自动恢复",
                        enabled = !isRestoring,
                        onClick = onRestoreViaShizuku,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

private fun romDisplayName(brand: RomBrand): String = when (brand) {
    RomBrand.HONOR_MAGIC_OS -> "荣耀 MagicOS"
    RomBrand.XIAOMI_REDMI_HYPER_OS -> "小米 / 红米 HyperOS"
    RomBrand.GENERIC_ANDROID -> "标准 Android"
}

private fun romGuideTitle(brand: RomBrand): String = when (brand) {
    RomBrand.HONOR_MAGIC_OS -> "荣耀 500 Pro（MagicOS）保活 2 步指引"
    RomBrand.XIAOMI_REDMI_HYPER_OS -> "红米 K90（HyperOS）保活 2 步指引"
    RomBrand.GENERIC_ANDROID -> "通用系统后台保活建议"
}

private fun romGuideSteps(brand: RomBrand): String = when (brand) {
    RomBrand.HONOR_MAGIC_OS ->
        "1. 在「应用启动管理」中关闭自动管理，手动开启允许自启动、关联启动与后台活动；\n2. 在「应用信息 -> 权限」允许悬浮窗与后台弹出界面，并在多任务卡片下拉锁定 Phone Use。"
    RomBrand.XIAOMI_REDMI_HYPER_OS ->
        "1. 在「安全中心 -> 自启动管理」开启 Phone Use 自启动，并在省电策略中设为「无限制」；\n2. 若开启无障碍遇 10 秒安全拦截或受限设置，请先在应用详情右上角允许受限制设置，或通过 Shizuku 一键恢复。"
    RomBrand.GENERIC_ANDROID ->
        "1. 请在系统电池优化中将 Phone Use 设为不受限制；\n2. 确保无障碍服务、悬浮窗权限与辅助中文输入法均处于启用状态。"
}
