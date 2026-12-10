package com.phoneuse.agent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.device.PermissionStatus
import com.phoneuse.agent.state.ChatUiState
import com.phoneuse.agent.state.PermissionsUiState
import com.phoneuse.agent.state.SettingsUiState
import com.phoneuse.agent.ui.chat.SafetyModeSheetSpec
import com.phoneuse.agent.ui.components.SecondaryPageTopBar
import com.phoneuse.agent.ui.components.SettingsGroupCard
import com.phoneuse.agent.ui.components.SettingsGroupDivider
import com.phoneuse.agent.ui.components.SettingsGroupRow
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette

/**
 * 统一设置主页（1:1 复刻 MChat `SettingsPage` 分组圆角白卡结构）：
 * 承载 4 个核心二级子页入口：
 * 1. API 与模型
 * 2. 权限与保活
 * 3. 技能管理
 * 4. 安全与交互
 */
@Composable
fun SettingsHomeScreen(
    chatState: ChatUiState,
    settingsState: SettingsUiState,
    permissionsState: PermissionsUiState,
    onBack: () -> Unit,
    onOpenApiAndModels: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenSafetyAndInteraction: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val coreTotal = permissionsState.report.items.count { it.isRequiredCore }
    val coreGranted = permissionsState.report.items.count { it.isRequiredCore && it.status == PermissionStatus.GRANTED }
    val apiValue = chatState.activePlannerModel?.modelId?.takeIf { it.isNotBlank() } ?: "未配置"
    val permissionValue = if (permissionsState.report.allCoreReady) {
        "已就绪 $coreGranted/$coreTotal"
    } else {
        "$coreGranted/$coreTotal 待开启"
    }
    val skillsValue = "已启 ${chatState.enabledSkills.size} 项"
    val safetyValue = SafetyModeSheetSpec.labelFor(chatState.safetyMode)

    Scaffold(
        containerColor = palette.settingsBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            SecondaryPageTopBar(
                title = "设置",
                onBack = onBack
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                SettingsGroupCard {
                    SettingsGroupRow(
                        title = "API 与模型",
                        subtitle = "单 API 自动配置全角色，支持拉取模型与高级多模型分流",
                        value = apiValue,
                        icon = AppIcons.Tune,
                        onClick = onOpenApiAndModels
                    )
                    SettingsGroupDivider()
                    SettingsGroupRow(
                        title = "权限与保活",
                        subtitle = "荣耀 / 红米无障碍、悬浮窗、输入法、Shizuku、电池白名单",
                        value = permissionValue,
                        icon = AppIcons.Shield,
                        onClick = onOpenPermissions
                    )
                }
            }

            item {
                SettingsGroupCard {
                    SettingsGroupRow(
                        title = "技能管理",
                        subtitle = "学习通 / U校园 / 打卡",
                        value = skillsValue,
                        icon = AppIcons.Bolt,
                        onClick = onOpenSkills
                    )
                    SettingsGroupDivider()
                    SettingsGroupRow(
                        title = "安全与交互",
                        subtitle = "审批类目、弹窗位置、急停手势、语音触发、双机互导",
                        value = safetyValue,
                        icon = AppIcons.Settings,
                        onClick = onOpenSafetyAndInteraction
                    )
                }
            }
        }
    }
}
